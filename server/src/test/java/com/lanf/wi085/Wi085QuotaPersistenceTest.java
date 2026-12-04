package com.lanf.wi085;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.lanf.mapper.SubscribeSendLogMapper;
import com.lanf.mapper.UserSubscribeQuotaMapper;
import com.lanf.service.impl.WechatSubscribeQuotaServiceImpl;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 独立真实配额回归：生产服务、生产 mapper SQL、真实事务及落库日志，禁止外部发送。 */
class Wi085QuotaPersistenceTest {
    private OwnedMySql db;
    private WechatSubscribeQuotaServiceImpl service;
    private TransactionTemplate transaction;

    @BeforeEach
    void prepare() throws Exception {
        // 先校验 UUID、datadir、端口和版本，再建独立合成 schema；不触碰现有业务库。
        db = new OwnedMySql();
        db.jdbc.execute("CREATE TABLE t_user_subscribe_quota (id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "openid VARCHAR(64) NOT NULL, scene_code VARCHAR(32) NOT NULL, template_id VARCHAR(64) NULL, " +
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
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("合成配额", new SpringManagedTransactionFactory(), db.dataSource));
        configuration.addMapper(UserSubscribeQuotaMapper.class);
        configuration.addMapper(SubscribeSendLogMapper.class);
        SqlSessionFactory factory = new MybatisSqlSessionFactoryBuilder().build(configuration);
        SqlSessionTemplate session = new SqlSessionTemplate(factory);
        service = new WechatSubscribeQuotaServiceImpl();
        ReflectionTestUtils.setField(service, "quotaMapper", session.getMapper(UserSubscribeQuotaMapper.class));
        ReflectionTestUtils.setField(service, "sendLogMapper", session.getMapper(SubscribeSendLogMapper.class));
        transaction = new TransactionTemplate(new DataSourceTransactionManager(db.dataSource));
        seed("user", "ORDER_PICKUP", "B", 3);
        seed("user", "ORDER_PICKUP", "C", 4);
        seed("other-user", "ORDER_PICKUP", "B", 7);
        seed("user", "OTHER_SCENE", "B", 8);
    }

    private void seed(String user, String scene, String template, int quota) {
        db.jdbc.update("INSERT INTO t_user_subscribe_quota(openid,scene_code,template_id,available_quota) VALUES(?,?,?,?)",
                user, scene, template, quota);
    }

    private int quota(String template) {
        return db.jdbc.queryForObject("SELECT available_quota FROM t_user_subscribe_quota " +
                "WHERE openid='user' AND scene_code='ORDER_PICKUP' AND template_id <=> ?", Integer.class, template);
    }

    private void send(String template, int code) {
        transaction.execute(status -> {
            service.handleSendResult("user", "ORDER_PICKUP", template, code, "合成响应", "synthetic-order", 12, "合成载荷");
            return null;
        });
    }

    private void verify(String template, int code, int before, int after, int b, int c) {
        assertEquals(1, db.jdbc.queryForObject("SELECT COUNT(*) FROM t_subscribe_send_log", Integer.class),
                "结果处理必须实际生成一条发送审计日志；缺失应是业务断言而非queryForMap缺行异常");
        Map<String, Object> log = db.jdbc.queryForMap("SELECT * FROM t_subscribe_send_log");
        System.out.println("WI085_QUOTA_DATABASE=" + db.schema + " template=" + template + " code=" + code +
                " B=" + quota("B") + " C=" + quota("C") + " log=" + log);
        assertAll("真实配额及日志必须一致",
                () -> assertEquals(b, quota("B")), () -> assertEquals(c, quota("C")),
                () -> assertEquals(before, ((Number) log.get("quota_before")).intValue()),
                () -> assertEquals(after, ((Number) log.get("quota_after")).intValue()),
                () -> assertEquals(template == null ? "" : template.trim(), log.get("template_id")),
                () -> assertEquals(code, ((Number) log.get("errcode")).intValue()),
                () -> assertEquals(code == 0 ? "SUCCESS" : "FAILED", log.get("send_status")),
                () -> assertEquals(7, db.jdbc.queryForObject("SELECT available_quota FROM t_user_subscribe_quota WHERE openid='other-user'", Integer.class)),
                () -> assertEquals(8, db.jdbc.queryForObject("SELECT available_quota FROM t_user_subscribe_quota WHERE scene_code='OTHER_SCENE'", Integer.class)));
    }

    @Test void successConsumesOnlySelectedTemplateOnceAndLogsActualState() {
        send("B", 0); verify("B", 0, 3, 2, 2, 4);
        assertNotNull(db.jdbc.queryForObject("SELECT last_sent_at FROM t_user_subscribe_quota WHERE openid='user' AND scene_code='ORDER_PICKUP' AND template_id='B'", java.sql.Timestamp.class));
        assertNull(db.jdbc.queryForObject("SELECT last_sent_at FROM t_user_subscribe_quota WHERE template_id='C'", java.sql.Timestamp.class));
    }

    @Test void rejectionCalibratesOnlySelectedTemplateAndLogsActualState() {
        send("B", 43101); verify("B", 43101, 3, 0, 0, 4);
    }

    @Test void ordinaryFailurePreservesEveryQuota() {
        send("B", 45009); verify("B", 45009, 3, 3, 3, 4);
    }

    @Test void unknownTemplateSuccessDoesNotBorrowAnotherQuota() {
        send("missing", 0); verify("missing", 0, 0, 0, 3, 4);
    }

    @Test void unknownTemplateRejectionDoesNotClearOtherTemplates() {
        send("missing", 43101); verify("missing", 43101, 0, 0, 3, 4);
    }

    @Test void emptyTemplateWithoutLegacyRecordDoesNotConsumeTemplateRecords() {
        send("", 0); verify("", 0, 0, 0, 3, 4);
    }

    @Test void nullTemplateWithoutLegacyRecordDoesNotClearTemplateRecords() {
        send(null, 43101); verify(null, 43101, 0, 0, 3, 4);
    }

    @Test void zeroSelectedQuotaNeverConsumesOtherTemplate() {
        db.jdbc.update("UPDATE t_user_subscribe_quota SET available_quota=0 WHERE template_id='B' AND openid='user' AND scene_code='ORDER_PICKUP'");
        send("B", 0); verify("B", 0, 0, 0, 0, 4);
    }

    @Test void zeroQuotaRejectionKeepsOtherTemplate() {
        db.jdbc.update("UPDATE t_user_subscribe_quota SET available_quota=0 WHERE template_id='B' AND openid='user' AND scene_code='ORDER_PICKUP'");
        send("B", 43101); verify("B", 43101, 0, 0, 0, 4);
    }

    @Test void legacyEmptyTemplateSuccessConsumesOnlyLegacyRecord() {
        seed("user", "ORDER_PICKUP", "", 5);
        send("", 0); verify("", 0, 5, 4, 3, 4); assertEquals(4, quota(""));
    }

    @Test void legacyNullTemplateSuccessConsumesOnlyLegacyRecord() {
        seed("user", "ORDER_PICKUP", null, 5);
        send(null, 0); verify(null, 0, 5, 4, 3, 4); assertEquals(4, quota(null));
    }

    @Test void legacyEmptyTemplateRejectionResetsOnlyLegacyRecord() {
        seed("user", "ORDER_PICKUP", "", 5);
        send("", 43101); verify("", 43101, 5, 0, 3, 4); assertEquals(0, quota(""));
    }

    @Test void explicitUnknownTemplateNeverFallsBackToLegacyRecord() {
        seed("user", "ORDER_PICKUP", "", 5);
        send("missing", 0); verify("missing", 0, 0, 0, 3, 4); assertEquals(5, quota(""));
    }

    @Test void quotaStorageFailurePropagatesInsteadOfWritingFalseResult() {
        db.jdbc.execute("RENAME TABLE t_user_subscribe_quota TO retained_quota");
        assertThrows(RuntimeException.class, () -> send("B", 45009));
        assertEquals(0, db.jdbc.queryForObject("SELECT COUNT(*) FROM t_subscribe_send_log", Integer.class));
    }

    @Test void auditInsertFailurePropagatesAndRollsBackQuotaChange() {
        db.jdbc.execute("RENAME TABLE t_subscribe_send_log TO retained_send_log");
        assertThrows(RuntimeException.class, () -> send("B", 0));
        assertEquals(3, quota("B")); assertEquals(4, quota("C"));
    }
}
