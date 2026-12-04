package com.lanf.wi085;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.lanf.mapper.SubscribeSendLogMapper;
import com.lanf.mapper.UserSubscribeQuotaMapper;
import com.lanf.service.impl.WechatSubscribeQuotaServiceImpl;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** 真实提交后资源仍绑定时调用生产事务代理，验证配额与日志的原子持久化。 */
class Wi085QuotaAfterCommitTest {
    private OwnedMySql db;
    private WechatSubscribeQuotaServiceImpl proxy;
    private TransactionTemplate outer;

    @BeforeEach
    void prepare() throws Exception {
        db = new OwnedMySql();
        db.jdbc.execute("CREATE TABLE synthetic_business_marker (id INT PRIMARY KEY) ENGINE=InnoDB");
        db.jdbc.execute("CREATE TABLE t_user_subscribe_quota (id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "openid VARCHAR(64) NOT NULL, scene_code VARCHAR(32) NOT NULL, template_id VARCHAR(64) NOT NULL, " +
                "available_quota INT NOT NULL DEFAULT 0, accept_count INT NOT NULL DEFAULT 0, " +
                "reject_count INT NOT NULL DEFAULT 0, ban_status INT NOT NULL DEFAULT 0, " +
                "last_authorized_at DATETIME NULL, last_sent_at DATETIME NULL, " +
                "created_at DATETIME DEFAULT CURRENT_TIMESTAMP, updated_at DATETIME DEFAULT CURRENT_TIMESTAMP, " +
                "UNIQUE KEY uk_user_scene_tmpl(openid,scene_code,template_id)) ENGINE=InnoDB");
        db.jdbc.execute("CREATE TABLE t_subscribe_send_log (id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "biz_no VARCHAR(64), openid VARCHAR(64) NOT NULL, scene_code VARCHAR(32) NOT NULL, " +
                "template_id VARCHAR(64) NOT NULL, send_status VARCHAR(32) NOT NULL, errcode INT, " +
                "errmsg VARCHAR(255), quota_before INT, quota_after INT, duration_ms BIGINT, " +
                "payload_summary TEXT, created_at DATETIME) ENGINE=InnoDB");
        db.jdbc.update("INSERT INTO t_user_subscribe_quota(openid,scene_code,template_id,available_quota) " +
                "VALUES('user','ORDER_PICKUP','B',3),('user','ORDER_PICKUP','C',4)");
        MybatisConfiguration configuration = new MybatisConfiguration();
        // 与application.yml部署配置一致；原15项保持其既有默认配置，二者证据分开。
        configuration.setMapUnderscoreToCamelCase(false);
        configuration.setEnvironment(new Environment("提交后合成配额", new SpringManagedTransactionFactory(), db.dataSource));
        configuration.addMapper(UserSubscribeQuotaMapper.class);
        configuration.addMapper(SubscribeSendLogMapper.class);
        SqlSessionTemplate session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
        WechatSubscribeQuotaServiceImpl target = new WechatSubscribeQuotaServiceImpl();
        ReflectionTestUtils.setField(target, "quotaMapper", session.getMapper(UserSubscribeQuotaMapper.class));
        ReflectionTestUtils.setField(target, "sendLogMapper", session.getMapper(SubscribeSendLogMapper.class));
        DataSourceTransactionManager manager = new DataSourceTransactionManager(db.dataSource);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        proxy = (WechatSubscribeQuotaServiceImpl) factory.getProxy();
        outer = new TransactionTemplate(manager);
    }

    private int quota(String template) {
        return db.jdbc.queryForObject("SELECT available_quota FROM t_user_subscribe_quota " +
                "WHERE openid='user' AND scene_code='ORDER_PICKUP' AND template_id=?", Integer.class, template);
    }

    private RuntimeException callDuringActualCompletion() {
        AtomicBoolean callbackRan = new AtomicBoolean();
        AtomicBoolean templateReturned = new AtomicBoolean();
        AtomicBoolean ranBeforeReturn = new AtomicBoolean();
        AtomicBoolean resourceWasBound = new AtomicBoolean();
        AtomicInteger completion = new AtomicInteger(-1);
        AtomicReference<RuntimeException> failure = new AtomicReference<>();
        outer.execute(status -> {
            db.jdbc.update("INSERT INTO synthetic_business_marker VALUES(1)");
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int completionStatus) {
                    callbackRan.set(true);
                    completion.set(completionStatus);
                    ranBeforeReturn.set(!templateReturned.get());
                    resourceWasBound.set(TransactionSynchronizationManager.hasResource(db.dataSource));
                    try {
                        proxy.handleSendResult("user", "ORDER_PICKUP", "B", 0, "合成成功", "synthetic-order", 12, "合成载荷");
                    } catch (RuntimeException ex) {
                        failure.set(ex);
                    }
                }
            });
            return null;
        });
        templateReturned.set(true);
        assertAll("必须经过真实外层提交回调及资源清理",
                () -> assertTrue(callbackRan.get()),
                () -> assertEquals(TransactionSynchronization.STATUS_COMMITTED, completion.get()),
                () -> assertTrue(ranBeforeReturn.get()),
                () -> assertTrue(resourceWasBound.get()),
                () -> assertFalse(TransactionSynchronizationManager.hasResource(db.dataSource)),
                () -> assertEquals(1, db.jdbc.queryForObject("SELECT COUNT(*) FROM synthetic_business_marker WHERE id=1", Integer.class)));
        System.out.println("WI085_AFTER_COMPLETION schema=" + db.schema + " status=" + completion.get() +
                " bound=" + resourceWasBound.get() + " before_return=" + ranBeforeReturn.get() +
                " B=" + quota("B") + " C=" + quota("C") + " callback_failure=" + failure.get());
        return failure.get();
    }

    @Test
    void committedCallbackSuccessPersistsSelectedQuotaAndMatchingLog() {
        RuntimeException failure = callDuringActualCompletion();
        if (failure != null) {
            // 非预期SQL/框架异常保留为ERROR，不能把环境故障包装成业务RED。
            throw failure;
        }
        assertAll("提交后额度必须独立持久化且不误减C",
                () -> assertEquals(2, quota("B")),
                () -> assertEquals(4, quota("C")),
                () -> assertEquals(1, db.jdbc.queryForObject("SELECT COUNT(*) FROM t_subscribe_send_log", Integer.class)));
        Map<String, Object> log = db.jdbc.queryForMap("SELECT * FROM t_subscribe_send_log");
        System.out.println("WI085_AFTER_COMPLETION_LOG=" + log);
        assertAll("日志记录真实已持久化状态",
                () -> assertEquals(3, ((Number) log.get("quota_before")).intValue()),
                () -> assertEquals(2, ((Number) log.get("quota_after")).intValue()),
                () -> assertEquals("B", log.get("template_id")),
                () -> assertEquals(0, ((Number) log.get("errcode")).intValue()));
    }

    @Test
    void committedCallbackAuditFailureRollsBackQuotaButKeepsCommittedBusiness() {
        db.jdbc.execute("RENAME TABLE t_subscribe_send_log TO retained_send_log");
        RuntimeException failure = callDuringActualCompletion();
        assertNotNull(failure, "真实日志表缺失必须被回调捕获，不能假成功");
        Throwable cause = failure;
        while (cause.getCause() != null && !(cause instanceof SQLException)) cause = cause.getCause();
        if (!(cause instanceof SQLException) || ((SQLException) cause).getErrorCode() != 1146
                || !cause.getMessage().contains("t_subscribe_send_log")) {
            throw failure;
        }
        assertAll("日志失败必须只回滚独立配额事务，不能由外层清理隐式提交部分扣减",
                () -> assertEquals(3, quota("B")),
                () -> assertEquals(4, quota("C")),
                () -> assertEquals(1, db.jdbc.queryForObject("SELECT COUNT(*) FROM synthetic_business_marker WHERE id=1", Integer.class)),
                () -> assertEquals(0, db.jdbc.queryForObject("SELECT COUNT(*) FROM retained_send_log", Integer.class)));
    }
}
