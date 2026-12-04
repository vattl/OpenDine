package com.lanf.service;

import com.alibaba.druid.pool.DruidDataSource;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.lanf.common.LocalDateTimeCompatHandler;
import com.lanf.entity.MemberMergeLog;
import com.lanf.entity.MemberRecharge;
import com.lanf.entity.Order;
import com.lanf.entity.ShopMemberWallet;
import com.lanf.entity.User;
import com.lanf.entity.UserCoupon;
import com.lanf.mapper.MemberMergeLogMapper;
import com.lanf.mapper.MemberRechargeMapper;
import com.lanf.mapper.OrderMapper;
import com.lanf.mapper.ShopMemberWalletMapper;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.mapper.UserMapper;
import com.lanf.payment.channel.wechat.WechatMerchantKeyStore;
import com.lanf.payment.notify.WechatMemberRechargeNotifyHandler;
import com.lanf.payment.support.PaymentNotifyState;
import com.lanf.service.impl.IUserServiceImpl;
import com.lanf.service.impl.MemberMergeServiceImpl;
import com.lanf.service.impl.MemberRechargeServiceImpl;
import com.lanf.service.impl.ShopMemberWalletServiceImpl;
import com.lanf.service.support.MemberAssetCoordinator;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.interceptor.TransactionAttributeSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import com.lanf.common.ApiException;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** WI128 isolated real SQL privacy/asset boundary tests; no external provider calls. */
public class MemberPrivateRecordMySqlTest {

    private static final Pattern SAFE_JDBC_URL = Pattern.compile(
            "^jdbc:mysql://127\\.0\\.0\\.1:[0-9]{4,5}/wi128_synthetic(\\?[A-Za-z0-9_=&.%-]*)?$");

    private static DruidDataSource dataSource;
    private static SqlSessionTemplate sqlSessionTemplate;
    private static PlatformTransactionManager txManager;
    private static UserMapper userMapper;
    private static ShopMemberWalletMapper walletMapper;
    private static MemberMergeLogMapper mergeLogMapper;
    private static UserCouponMapper couponMapper;
    private static OrderMapper orderMapper;
    private static MemberRechargeMapper rechargeMapper;
    private static IMemberMergeService mergeService;
    private static IUserService userService;
    private static IShopMemberWalletService walletService;
    private static IMemberRechargeService rechargeService;
    private static WechatMemberRechargeNotifyHandler notifyHandler;
    private static WechatMerchantKeyStore merchantKeyStore;
    private static JdbcTemplate jdbcTemplate;

    private static void setFieldIfExists(Object target, String name, Object value) {
        java.lang.reflect.Field field = ReflectionUtils.findField(target.getClass(), name);
        if (field != null) {
            ReflectionTestUtils.setField(target, name, value);
            return;
        }
        boolean isKnownCandidateField = "merchantKeyStore".equals(name)
                || "shopMemberWalletService".equals(name)
                || "shopMemberWalletMapper".equals(name)
                || "userService".equals(name)
                || "paymentNotifyState".equals(name)
                || "memberRechargeService".equals(name)
                || "UserMapper".equals(name)
                || "memberMergeService".equals(name)
                || (target instanceof MemberRechargeServiceImpl && "assetCoordinator".equals(name));
        if (!isKnownCandidateField) {
            throw new IllegalStateException("Required core wiring field '" + name + "' missing on " + target.getClass().getName());
        }
    }

    @BeforeAll
    static void setUpDatabaseAndMappers() throws Exception {
        String url = System.getenv("WI128_JDBC_URL");
        String user = System.getenv("WI128_DB_USER");
        String pass = System.getenv("WI128_DB_PASSWORD");
        if (url == null || !SAFE_JDBC_URL.matcher(url).matches() || user == null || user.trim().isEmpty() || pass == null) {
            throw new IllegalStateException("Missing or unsafe WI105 synthetic MySQL env vars (require jdbc:mysql://127.0.0.1:[0-9]{4,5}/wi128_synthetic)");
        }

        dataSource = new DruidDataSource();
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource.setUrl(url);
        dataSource.setUsername(user);
        dataSource.setPassword(pass);
        dataSource.setInitialSize(1);
        dataSource.setMaxActive(8);
        dataSource.init();

        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            try (java.sql.ResultSet rs = st.executeQuery("SELECT DATABASE(), @@port, @@datadir")) {
                assertTrue(rs.next());
                if (!"wi128_synthetic".equals(rs.getString(1)) || rs.getInt(2) != Integer.parseInt(System.getenv("WI128_DB_PORT")) || !rs.getString(3).replace("\\", "/").replaceAll("/+$", "").equals(System.getenv("WI128_DB_DATADIR"))) {
                    throw new IllegalStateException("Connected database/port mismatch: " + rs.getString(1) + ":" + rs.getInt(2));
                }
            }
        }

        MybatisSqlSessionFactoryBean factoryBean = new MybatisSqlSessionFactoryBean();
        factoryBean.setDataSource(dataSource);
        factoryBean.setMapperLocations(new Resource[]{new ClassPathResource("mybatis/mapper/UserMapper.xml"),new ClassPathResource("mybatis/mapper/InviteRecordMapper.xml")});

        GlobalConfig globalConfig = new GlobalConfig();
        globalConfig.setBanner(false);
        GlobalConfig.DbConfig dbConfig = new GlobalConfig.DbConfig();
        dbConfig.setIdType(IdType.AUTO);
        globalConfig.setDbConfig(dbConfig);

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setGlobalConfig(globalConfig);
        configuration.setMapUnderscoreToCamelCase(false);
        configuration.getTypeHandlerRegistry().register(LocalDateTime.class, new LocalDateTimeCompatHandler());
        configuration.addMapper(ShopMemberWalletMapper.class);
        configuration.addMapper(MemberMergeLogMapper.class);
        configuration.addMapper(UserCouponMapper.class);
        configuration.addMapper(OrderMapper.class);
        configuration.addMapper(MemberRechargeMapper.class);
        configuration.addMapper(com.lanf.mapper.ParkingPlateMapper.class);
        configuration.addMapper(com.lanf.mapper.InviteRecordMapper.class);
        factoryBean.setConfiguration(configuration);
        factoryBean.setGlobalConfig(globalConfig);

        SqlSessionFactory sqlSessionFactory = factoryBean.getObject();
        sqlSessionTemplate = new SqlSessionTemplate(sqlSessionFactory);
        txManager = new DataSourceTransactionManager(dataSource);
        jdbcTemplate = new JdbcTemplate(dataSource);

        userMapper = sqlSessionTemplate.getMapper(UserMapper.class);
        walletMapper = sqlSessionTemplate.getMapper(ShopMemberWalletMapper.class);
        mergeLogMapper = sqlSessionTemplate.getMapper(MemberMergeLogMapper.class);
        couponMapper = sqlSessionTemplate.getMapper(UserCouponMapper.class);
        orderMapper = sqlSessionTemplate.getMapper(OrderMapper.class);
        rechargeMapper = sqlSessionTemplate.getMapper(MemberRechargeMapper.class);

        MemberAssetCoordinator coordinator = new MemberAssetCoordinator(txManager);

        MemberMergeServiceImpl rawService = new MemberMergeServiceImpl();
        setFieldIfExists(rawService, "assetCoordinator", coordinator);
        setFieldIfExists(rawService, "userMapper", userMapper);
        setFieldIfExists(rawService, "shopMemberWalletMapper", walletMapper);
        setFieldIfExists(rawService, "memberMergeLogMapper", mergeLogMapper);
        setFieldIfExists(rawService, "userCouponMapper", couponMapper);
        setFieldIfExists(rawService, "orderMapper", orderMapper);
        setFieldIfExists(rawService, "memberRechargeMapper", rechargeMapper);

        TransactionAttributeSource tas = new AnnotationTransactionAttributeSource();
        TransactionInterceptor interceptor = new TransactionInterceptor(txManager, tas);
        ProxyFactory proxyFactory = new ProxyFactory(rawService);
        proxyFactory.addInterface(IMemberMergeService.class);
        proxyFactory.addAdvice(interceptor);
        mergeService = (IMemberMergeService) proxyFactory.getProxy();

        IUserServiceImpl rawUserService = new IUserServiceImpl();
        setFieldIfExists(rawUserService, "baseMapper", userMapper);
        setFieldIfExists(rawUserService, "UserMapper", userMapper);
        setFieldIfExists(rawUserService, "assetCoordinator", coordinator);
        setFieldIfExists(rawUserService, "memberMergeService", mergeService);
        ProxyFactory userProxyFactory = new ProxyFactory(rawUserService);
        userProxyFactory.addInterface(IUserService.class);
        userProxyFactory.addAdvice(interceptor);
        userService = (IUserService) userProxyFactory.getProxy();

        ShopMemberWalletServiceImpl rawWalletService = new ShopMemberWalletServiceImpl();
        setFieldIfExists(rawWalletService, "baseMapper", walletMapper);
        setFieldIfExists(rawWalletService, "assetCoordinator", coordinator);
        setFieldIfExists(rawWalletService, "userMapper", userMapper);
        setFieldIfExists(rawWalletService, "userService", userService);
        ProxyFactory walletProxyFactory = new ProxyFactory(rawWalletService);
        walletProxyFactory.addInterface(IShopMemberWalletService.class);
        walletProxyFactory.addAdvice(interceptor);
        walletService = (IShopMemberWalletService) walletProxyFactory.getProxy();

        MemberRechargeServiceImpl rawRechargeService = new MemberRechargeServiceImpl();
        setFieldIfExists(rawRechargeService, "baseMapper", rechargeMapper);
        setFieldIfExists(rawRechargeService, "userMapper", userMapper);
        setFieldIfExists(rawRechargeService, "assetCoordinator", coordinator);
        setFieldIfExists(rawRechargeService, "userService", userService);
        setFieldIfExists(rawRechargeService, "shopMemberWalletService", walletService);
        setFieldIfExists(rawRechargeService, "shopMemberWalletMapper", walletMapper);
        ProxyFactory rechargeProxyFactory = new ProxyFactory(rawRechargeService);
        rechargeProxyFactory.addInterface(IMemberRechargeService.class);
        rechargeProxyFactory.addAdvice(interceptor);
        rechargeService = (IMemberRechargeService) rechargeProxyFactory.getProxy();

        merchantKeyStore = Mockito.mock(WechatMerchantKeyStore.class);
        resetDefaultSynthMerchant();
        setFieldIfExists(rawRechargeService, "merchantKeyStore", merchantKeyStore);

        PaymentNotifyState notifyState = new PaymentNotifyState();
        WechatMemberRechargeNotifyHandler handler = new WechatMemberRechargeNotifyHandler();
        setFieldIfExists(handler, "paymentNotifyState", notifyState);
        setFieldIfExists(handler, "memberRechargeService", rechargeService);
        setFieldIfExists(handler, "userService", userService);
        setFieldIfExists(handler, "shopMemberWalletService", walletService);
        setFieldIfExists(handler, "merchantKeyStore", merchantKeyStore);
        notifyHandler = handler;
    }

    @AfterAll
    static void tearDownDataSource() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @BeforeEach
    void recreateFixtureTables() throws Exception {
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("DROP TABLE IF EXISTS t_member_recharge");
            st.execute("DROP TABLE IF EXISTS t_user_coupon");
            st.execute("DROP TABLE IF EXISTS t_order");
            st.execute("DROP TABLE IF EXISTS t_member_merge_log");
            st.execute("DROP TABLE IF EXISTS t_shop_member_wallet");
            st.execute("DROP TABLE IF EXISTS t_user");

            st.execute("CREATE TABLE t_user (" +
                    "id INT AUTO_INCREMENT PRIMARY KEY, " +
                    "avatar VARCHAR(255) NULL, " +
                    "name VARCHAR(100) NULL, " +
                    "openid VARCHAR(128) NULL, " +
                    "phone VARCHAR(32) NULL, " +
                    "points INT DEFAULT 0, " +
                    "balance DECIMAL(10,2) DEFAULT 0.00, " +
                    "principal_balance DECIMAL(10,2) DEFAULT 0.00, " +
                    "gift_balance DECIMAL(10,2) DEFAULT 0.00, " +
                    "session_key VARCHAR(128) NULL, " +
                    "time DATETIME NULL, " +
                    "user_type INT DEFAULT 0, " +
                    "level INT DEFAULT 0, " +
                    "invite_code VARCHAR(64) NULL, " +
                    "birthday VARCHAR(10) NULL, " +
                    "UNIQUE KEY uk_user_phone (phone)" +
                    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            Resource[] v074Scripts = new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/V074__*.sql");
            if (v074Scripts.length == 0 || !v074Scripts[0].exists()) {
                throw new IllegalStateException("V074 migration script not found");
            }
            ScriptUtils.executeSqlScript(conn, v074Scripts[0]);

            st.execute("CREATE TABLE t_shop_member_wallet (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                    "user_id INT NOT NULL, " +
                    "shop_id INT NOT NULL, " +
                    "principal_balance DECIMAL(10,2) NOT NULL DEFAULT 0.00, " +
                    "gift_balance DECIMAL(10,2) NOT NULL DEFAULT 0.00, " +
                    "total_recharge_principal DECIMAL(10,2) NOT NULL DEFAULT 0.00, " +
                    "total_recharge_gift DECIMAL(10,2) NOT NULL DEFAULT 0.00, " +
                    "created_at DATETIME NULL, " +
                    "updated_at DATETIME NULL, " +
                    "UNIQUE KEY uk_user_shop (user_id, shop_id)" +
                    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");

            st.execute("CREATE TABLE t_member_merge_log (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                    "primary_user_id INT NOT NULL, " +
                    "secondary_user_id INT NOT NULL, " +
                    "phone VARCHAR(32) NULL, " +
                    "primary_openid VARCHAR(128) NULL, " +
                    "secondary_openid VARCHAR(128) NULL, " +
                    "merged_balance DECIMAL(10,2) DEFAULT 0.00, " +
                    "merged_principal DECIMAL(10,2) DEFAULT 0.00, " +
                    "merged_gift DECIMAL(10,2) DEFAULT 0.00, " +
                    "merged_points INT DEFAULT 0, " +
                    "transferred_coupons_count INT DEFAULT 0, " +
                    "transferred_orders_count INT DEFAULT 0, " +
                    "operator VARCHAR(64) NOT NULL, " +
                    "reason VARCHAR(255) NULL, " +
                    "created_at DATETIME NULL" +
                    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");

            st.execute("CREATE TABLE t_order (" +
                    "id INT AUTO_INCREMENT PRIMARY KEY, " +
                    "order_no VARCHAR(64) NULL, " +
                    "shop_id INT NULL, " +
                    "openid VARCHAR(128) NULL, " +
                    "pay_openid VARCHAR(128) NULL, " +
                    "transac_status VARCHAR(32) NULL, " +
                    "transaction_id VARCHAR(128) NULL, " +
                    "sett_amount DECIMAL(10,2) DEFAULT 0.00, " +
                    "discount_amount DECIMAL(10,2) DEFAULT 0.00, " +
                    "refund_amount DECIMAL(10,2) DEFAULT 0.00, " +
                    "service_fee DECIMAL(10,2) DEFAULT 0.00, " +
                    "pay_amount_gift DECIMAL(10,2) DEFAULT 0.00, " +
                    "pay_time DATETIME NULL, " +
                    "is_test INT DEFAULT 0" +
                    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");

            st.execute("CREATE TABLE t_user_coupon (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                    "user_openid VARCHAR(128) NULL, " +
                    "status INT DEFAULT 0, " +
                    "order_no VARCHAR(64) NULL, " +
                    "coupon_id BIGINT NULL, " +
                    "expire_time DATETIME NULL, " +
                    "use_time DATETIME NULL, " +
                    "created_at DATETIME NULL" +
                    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");

            st.execute("CREATE TABLE t_member_recharge (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                    "user_id INT NULL, " +
                    "openid VARCHAR(128) NULL, " +
                    "order_no VARCHAR(64) NULL, " +
                    "shop_id INT NULL, " +
                    "operator_id INT NULL, " +
                    "drawer_session_id BIGINT NULL, " +
                    "channel VARCHAR(32) NULL, " +
                    "status VARCHAR(32) NULL, " +
                    "recharge_amount DECIMAL(10,2) DEFAULT 0.00, " +
                    "gift_amount DECIMAL(10,2) DEFAULT 0.00, " +
                    "total_amount DECIMAL(10,2) DEFAULT 0.00, " +
                    "transaction_id VARCHAR(128) NULL, " +
                    "pay_time DATETIME NULL, " +
                    "remark VARCHAR(255) NULL, " +
                    "created_at DATETIME NULL, " +
                    "updated_at DATETIME NULL, " +
                    "UNIQUE KEY uk_recharge_order_no (order_no)" +
                    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        }
    }

    private User insertUser(String name, String openid, String phone, String principal, String gift, int points) {
        User u = new User();
        u.setName(name);
        u.setOpenid(openid);
        u.setPhone(phone);
        BigDecimal p = new BigDecimal(principal);
        BigDecimal g = new BigDecimal(gift);
        u.setPrincipal_balance(p);
        u.setGift_balance(g);
        u.setBalance(p.add(g));
        u.setPoints(points);
        u.setTime(new Date());
        assertEquals(1, userMapper.insert(u));
        return u;
    }

    private static void resetDefaultSynthMerchant() { }

    private User[] pair() {
        User primary = insertUser("Primary", "wx_primary", "13800000128", "10.00", "2.00", 3);
        User secondary = insertUser("Secondary", "wx_secondary", null, "20.00", "4.00", 5);
        jdbcTemplate.update("INSERT INTO t_order(order_no,openid,pay_openid) VALUES ('OWN_P','wx_primary','wx_payer_p'),('OWN_S','wx_secondary','wx_payer_s')");
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS t_parking_plate (id BIGINT PRIMARY KEY, user_id BIGINT, plate_number VARCHAR(32), plate_type INT, province VARCHAR(16), is_default INT DEFAULT 0, create_time DATETIME, update_time DATETIME, is_delete INT DEFAULT 0) ENGINE=InnoDB");
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS t_invite_record (id BIGINT PRIMARY KEY, inviter_openid VARCHAR(128), invitee_openid VARCHAR(128), invite_code VARCHAR(32), create_time DATETIME, status INT, reward_type VARCHAR(16), reward_id BIGINT, reward_time DATETIME, first_order_reward_amount DOUBLE, first_order_reward_time DATETIME, first_order_no VARCHAR(64)) ENGINE=InnoDB");
        jdbcTemplate.update("DELETE FROM t_parking_plate"); jdbcTemplate.update("DELETE FROM t_invite_record");
        jdbcTemplate.update("INSERT INTO t_parking_plate(id,user_id,plate_number) VALUES (1,?,'PLATE_P'),(2,?,'PLATE_S')",primary.getId(),secondary.getId());
        jdbcTemplate.update("INSERT INTO t_invite_record(id,inviter_openid,invitee_openid) VALUES (1,'wx_primary','wx_invitee_p'),(2,'wx_secondary','wx_invitee_s')");
        jdbcTemplate.update("INSERT INTO t_user_coupon(user_openid,status) VALUES ('wx_primary',0),('wx_secondary',0)");
        jdbcTemplate.update("INSERT INTO t_member_recharge(user_id,openid,order_no,status,recharge_amount,gift_amount,total_amount) VALUES (?,'wx_secondary','RECHARGE_S','success',20,4,24)",secondary.getId());
        jdbcTemplate.update("INSERT INTO t_shop_member_wallet(user_id,shop_id,principal_balance,gift_balance,total_recharge_principal,total_recharge_gift) VALUES (?,1,10,2,10,2),(?,1,20,4,20,4)",primary.getId(),secondary.getId());
        return new User[]{primary,secondary};
    }
    private Map<String,Object> row(String table, String where) {
        return jdbcTemplate.queryForMap("SELECT * FROM "+table+" WHERE "+where);
    }
    private List<Map<String,Object>> privateRows() {
        List<Map<String,Object>> out=new ArrayList<>();
        out.addAll(jdbcTemplate.queryForList("SELECT * FROM t_order ORDER BY id"));
        out.addAll(jdbcTemplate.queryForList("SELECT * FROM t_parking_plate ORDER BY id"));
        out.addAll(jdbcTemplate.queryForList("SELECT * FROM t_invite_record ORDER BY id"));
        return out;
    }
    private List<Map<String,Object>> allRows() {
        List<Map<String,Object>> out=privateRows();
        for(String table:Arrays.asList("t_user","t_shop_member_wallet","t_user_coupon","t_member_recharge","t_member_merge_log"))
            out.addAll(jdbcTemplate.queryForList("SELECT * FROM "+table+" ORDER BY id"));
        return out;
    }
    private com.lanf.dto.MemberMergeResultDTO merge(User[] p) {
        return mergeService.mergeUsers(p[0].getId(),p[1].getId(),"HQ_VERIFIED_OPERATOR","independently reviewed asset-only pair");
    }
    private void assertPrivate(List<Map<String,Object>> before) {
        assertEquals(before,privateRows(),"PRIVATE_RECORD_OWNERSHIP must remain original, including immutable payer");
        assertEquals("wx_primary",userService.getUserByOpenid("wx_primary").getOpenid());
        assertEquals("wx_secondary",userService.getUserByOpenid("wx_secondary").getOpenid());
        for(String oid:Arrays.asList("wx_primary","wx_secondary")) {
            User owner=userService.getUserByOpenid(oid);
            List<com.lanf.entity.ParkingPlate> plates=sqlSessionTemplate.getMapper(com.lanf.mapper.ParkingPlateMapper.class).selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.lanf.entity.ParkingPlate>().eq("user_id",owner.getId()));
            assertEquals(1,plates.size()); assertEquals(owner.getId().longValue(),plates.get(0).getUser_id().longValue());
            List<com.lanf.entity.InviteRecord> invites=sqlSessionTemplate.getMapper(com.lanf.mapper.InviteRecordMapper.class).selectByInviterOpenid(oid);
            assertEquals(1,invites.size());assertEquals(oid,invites.get(0).getInviter_openid());
        }
        assertEquals(1,jdbcTemplate.queryForObject("SELECT COUNT(*) FROM t_order WHERE openid='wx_primary'",Integer.class));
        assertEquals(1,jdbcTemplate.queryForObject("SELECT COUNT(*) FROM t_order WHERE openid='wx_secondary'",Integer.class));
    }
    @Test void explicitMergePreservesPrivateRecordsAndAllAssets() {
        User[] p=pair(); List<Map<String,Object>> before=privateRows();
        com.lanf.dto.MemberMergeResultDTO result=merge(p);
        assertPrivate(before);
        assertEquals(0,result.getTransferredOrdersCount());
        assertEquals(0,jdbcTemplate.queryForObject("SELECT transferred_orders_count FROM t_member_merge_log",Integer.class));
        assertEquals(new BigDecimal("30.00"),userMapper.selectById(p[0].getId()).getPrincipal_balance());
        assertEquals(new BigDecimal("6.00"),userMapper.selectById(p[0].getId()).getGift_balance());
        assertEquals(new BigDecimal("36.00"),userMapper.selectById(p[0].getId()).getBalance());
        assertEquals(8,userMapper.selectById(p[0].getId()).getPoints());
        assertEquals(BigDecimal.ZERO.setScale(2),userMapper.selectById(p[1].getId()).getBalance());
        assertEquals(new BigDecimal("30.00"),walletMapper.selectByUserAndShop(p[0].getId(),1).getPrincipal_balance());
        assertEquals(new BigDecimal("6.00"),walletMapper.selectByUserAndShop(p[0].getId(),1).getGift_balance());
        assertEquals(1,jdbcTemplate.queryForObject("SELECT COUNT(*) FROM t_shop_member_wallet",Integer.class));
        assertEquals(2,jdbcTemplate.queryForObject("SELECT COUNT(*) FROM t_user_coupon WHERE user_openid='wx_primary'",Integer.class));
        assertEquals(p[0].getId(),jdbcTemplate.queryForObject("SELECT user_id FROM t_member_recharge",Integer.class));
        assertEquals("wx_secondary",jdbcTemplate.queryForObject("SELECT openid FROM t_member_recharge",String.class));
        assertEquals(new BigDecimal("24.00"),jdbcTemplate.queryForObject("SELECT total_amount FROM t_member_recharge",BigDecimal.class));
    }
    @Test void repeatedAndNewServiceReplayPreserveAuditAndPrivateOwners() {
        User[] p=pair();List<Map<String,Object>> before=privateRows();
        Long audit=merge(p).getAuditLogId();List<Map<String,Object>> once=allRows();
        assertEquals(audit,merge(p).getAuditLogId());
        // New application-service/coordinator instance, persisted SQL state, no in-memory idempotency.
        MemberMergeServiceImpl restarted=new MemberMergeServiceImpl();
        ReflectionTestUtils.setField(restarted,"assetCoordinator",new MemberAssetCoordinator(txManager));
        ReflectionTestUtils.setField(restarted,"userMapper",userMapper);
        ReflectionTestUtils.setField(restarted,"memberMergeLogMapper",mergeLogMapper);
        ReflectionTestUtils.setField(restarted,"shopMemberWalletMapper",walletMapper);
        ReflectionTestUtils.setField(restarted,"userCouponMapper",couponMapper);
        ReflectionTestUtils.setField(restarted,"orderMapper",orderMapper);
        ReflectionTestUtils.setField(restarted,"memberRechargeMapper",rechargeMapper);
        assertEquals(audit,restarted.mergeUsers(p[0].getId(),p[1].getId(),"HQ","replay").getAuditLogId());
        assertEquals(once,allRows());assertPrivate(before);
    }
    @Test void historicalAuditFactsAreNeverRewrittenOnReplay() {
        User[] p=pair();Long audit=merge(p).getAuditLogId();
        jdbcTemplate.update("UPDATE t_member_merge_log SET transferred_orders_count=17 WHERE id=?",audit);
        assertEquals(17,merge(p).getTransferredOrdersCount());
        assertEquals(17,jdbcTemplate.queryForObject("SELECT transferred_orders_count FROM t_member_merge_log WHERE id=?",Integer.class,audit));
    }
    @Test void legacyPhoneCollisionHasNoIdentityOrAssetEffects() {
        User[] p=pair();List<Map<String,Object>> before=allRows();
        ApiException ex=assertThrows(ApiException.class,()->mergeService.bindOrMergeOfficialPhoneNumber(p[1],p[0].getPhone()),"LEGACY_PHONE_REVIEW must reject another holder");
        assertEquals("PHONE_REVIEW_REQUIRED",ex.getErrorCode()); assertEquals(before,allRows());
        assertEquals(p[1].getId(),userService.getUserByOpenid("wx_secondary").getId());
        assertEquals(p[0].getId(),userService.getUserByOpenid("wx_primary").getId());
    }
    @Test void legacyCollisionViaUserEntryRollsBackSessionAndIdentity() {
        User[] p=pair();List<Map<String,Object>> before=allRows();
        assertThrows(ApiException.class,()->userService.bindPhoneToOpenid("wx_secondary",p[0].getPhone(),"synthetic_new_session"),"PHONE_ENTRY must reject legacy collision");
        assertEquals(before,allRows());
    }
    @Test void ownOfficialPhoneAndFreeNumberRemainSupported() {
        User[] p=pair();List<Map<String,Object>> before=privateRows();
        assertEquals(p[0].getId(),mergeService.bindOrMergeOfficialPhoneNumber(p[0],p[0].getPhone()).getId());
        assertEquals(p[1].getId(),userService.bindPhoneToOpenid("wx_secondary","13800000228","synthetic_session").getId());
        assertEquals("13800000228",userMapper.selectById(p[1].getId()).getPhone());
        assertPrivate(before);assertEquals(0,jdbcTemplate.queryForObject("SELECT COUNT(*) FROM t_member_merge_log",Integer.class));
    }
    @Test void mergedIdentityCannotResolveToCanonicalPersonOnPhoneBind() {
        User[] p=pair();merge(p);List<Map<String,Object>> before=allRows();
        ApiException ex=assertThrows(ApiException.class,()->mergeService.bindOrMergeOfficialPhoneNumber(userMapper.selectById(p[1].getId()),p[0].getPhone()),"MERGED_IDENTITY must not return canonical person");
        assertEquals("CURRENT_USER_ALREADY_MERGED",ex.getErrorCode());assertEquals(before,allRows());
        assertEquals(p[1].getId(),userService.getUserByOpenid("wx_secondary").getId());
    }
    @Test void mergedOriginalUserEntryCannotCreateDuplicateOrSetOtherSession() {
        User[] p=pair();merge(p);List<Map<String,Object>> before=allRows();
        assertThrows(ApiException.class,()->userService.bindPhoneToOpenid("wx_secondary",p[0].getPhone(),"must_not_copy"),"MERGED_ENTRY must reject before creation/session writes");
        assertEquals(before,allRows());
        assertEquals(1,jdbcTemplate.queryForObject("SELECT COUNT(*) FROM t_user WHERE openid='wx_secondary'",Integer.class));
    }
    @Test void missingPrimaryWechatRequiresIdentityReviewBeforeAnyEffects() {
        User[] p=pair();jdbcTemplate.update("UPDATE t_user SET openid=NULL WHERE id=?",p[0].getId());List<Map<String,Object>> before=allRows();
        ApiException ex=assertThrows(ApiException.class,()->merge(p),"IDENTITY_INHERITANCE must reject duplicate OpenID");
        assertEquals("MERGE_IDENTITY_REVIEW_REQUIRED",ex.getErrorCode());assertEquals(before,allRows());
    }
    @Test void auditSqlFailureRollsBackEveryAssetAndPrivateRow() {
        User[] p=pair();List<Map<String,Object>> before=allRows();
        jdbcTemplate.execute("CREATE TRIGGER wi128_reject_audit BEFORE INSERT ON t_member_merge_log FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic audit failure'");
        assertThrows(RuntimeException.class,()->merge(p));assertEquals(before,allRows());
    }
    @Test void concurrentMergeAndPhoneBindKeepPrivateOwnersAndExactOnceAssets() throws Exception {
        User[] p=pair();List<Map<String,Object>> before=privateRows();CountDownLatch start=new CountDownLatch(1);ExecutorService workers=Executors.newFixedThreadPool(3);
        try {
            Future<?> a=workers.submit(()->{try {start.await();merge(p);}catch(InterruptedException e){throw new RuntimeException(e);}});
            Future<?> b=workers.submit(()->{try {start.await();merge(p);}catch(InterruptedException e){throw new RuntimeException(e);}});
            Future<?> c=workers.submit(()->{try {start.await();assertThrows(ApiException.class,()->mergeService.bindOrMergeOfficialPhoneNumber(p[1],p[0].getPhone()));}catch(InterruptedException e){throw new RuntimeException(e);}});
            start.countDown();
            try { a.get(20,TimeUnit.SECONDS);b.get(20,TimeUnit.SECONDS);c.get(20,TimeUnit.SECONDS); }
            catch(ExecutionException e) { if(e.getCause() instanceof AssertionError) throw (AssertionError)e.getCause(); throw e; }
        } finally {workers.shutdownNow();}
        assertPrivate(before);assertEquals(new BigDecimal("36.00"),userMapper.selectById(p[0].getId()).getBalance());
        assertEquals(1,jdbcTemplate.queryForObject("SELECT COUNT(*) FROM t_member_merge_log",Integer.class));
    }
    @Test void bulkPhoneEqualityIsNotPairVerification() {
        User[] p=pair();jdbcTemplate.execute("ALTER TABLE t_user DROP INDEX uk_user_phone");
        jdbcTemplate.update("UPDATE t_user SET phone=? WHERE id=?",p[0].getPhone(),p[1].getId());List<Map<String,Object>> before=allRows();
        ApiException ex=assertThrows(ApiException.class,()->mergeService.mergeAllDuplicates("HQ"),"BULK_PHONE_REVIEW must precede all effects");
        assertEquals("PHONE_REVIEW_REQUIRED",ex.getErrorCode());assertEquals(before,allRows());
    }
    @Test void emptyBulkIsRealNoOp() {
        pair();List<Map<String,Object>> before=allRows();assertEquals(0,mergeService.mergeAllDuplicates("HQ"));assertEquals(before,allRows());
    }
}
