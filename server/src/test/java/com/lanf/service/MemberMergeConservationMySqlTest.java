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

/**
 * WI-105 Real MySQL integration & concurrency test suite.
 * Covered here: single-statement UserMapper balance deltas, V071 NULL phone release, asset-branch OpenID inheritance,
 * generic updateById stale snapshot guard, audit-failure rollback, and 3 real-MySQL concurrency races:
 * (1) merge vs concurrent primary/secondary atomic credit via IUserService (initial wrong-layered raw UserMapper
 *     call in race #1 was corrected before production GREEN so canonical routing is tested at the service boundary),
 * (2) same secondary into distinct targets conflict, (3) reverse-pair (A<-B vs B<-A) merge lock ordering & conservation.
 * Not yet implemented in this test file (tracked for full service wiring in T01):
 * - WechatMemberRechargeNotifyHandler late callback routing & atomic ACK
 * - IUserService/ShopMemberWalletService secondary debit fail-closed & TestDataIsolationServiceImpl credit routing
 * - CustomerProfileService / WechatMiniProgramAuthServiceImpl / InviteServiceImpl full service partial updates
 */
public class MemberMergeConservationMySqlTest {

    private static final Pattern SAFE_JDBC_URL = Pattern.compile(
            "^jdbc:mysql://127\\.0\\.0\\.1:[0-9]{4,5}/wi105_synthetic(\\?[A-Za-z0-9_=&.%-]*)?$");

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
        String url = System.getenv("WI105_JDBC_URL");
        String user = System.getenv("WI105_DB_USER");
        String pass = System.getenv("WI105_DB_PASSWORD");
        if (url == null || !SAFE_JDBC_URL.matcher(url).matches() || user == null || user.trim().isEmpty() || pass == null || System.getenv("WI105_DB_PORT") == null || System.getenv("WI105_DB_DATADIR") == null) {
            throw new IllegalStateException("Missing or unsafe WI105 synthetic MySQL env vars (require owned loopback MySQL port/datadir and wi105_synthetic)");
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
                if (!"wi105_synthetic".equals(rs.getString(1)) || rs.getInt(2) != Integer.parseInt(System.getenv("WI105_DB_PORT")) || !rs.getString(3).replace("\\", "/").replaceAll("/+$", "").equals(System.getenv("WI105_DB_DATADIR"))) {
                    throw new IllegalStateException("Connected database/port mismatch: " + rs.getString(1) + ":" + rs.getInt(2));
                }
            }
        }

        MybatisSqlSessionFactoryBean factoryBean = new MybatisSqlSessionFactoryBean();
        factoryBean.setDataSource(dataSource);
        factoryBean.setMapperLocations(new Resource[]{new ClassPathResource("mybatis/mapper/UserMapper.xml")});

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

    @Test
    void testSingleStatementMapperBalanceDeltaAccuracy() {
        User u = insertUser("DeltaUser", "oid_delta", "13800000001", "100.00", "20.00", 10);

        assertEquals(1, userMapper.addBalance(u.getId(), new BigDecimal("50.00")));
        User afterAddPrin = userMapper.selectById(u.getId());
        assertEquals(new BigDecimal("150.00"), afterAddPrin.getPrincipal_balance());
        assertEquals(new BigDecimal("20.00"), afterAddPrin.getGift_balance());
        assertEquals(new BigDecimal("170.00"), afterAddPrin.getBalance(),
                "Single-statement addBalance must not double-add principal into total balance");

        assertEquals(1, userMapper.addBalanceAndGift(u.getId(), new BigDecimal("30.00"), new BigDecimal("10.00")));
        User afterAddBoth = userMapper.selectById(u.getId());
        assertEquals(new BigDecimal("180.00"), afterAddBoth.getPrincipal_balance());
        assertEquals(new BigDecimal("30.00"), afterAddBoth.getGift_balance());
        assertEquals(new BigDecimal("210.00"), afterAddBoth.getBalance(),
                "Single-statement addBalanceAndGift must keep balance == principal + gift without reconcile");

        assertEquals(1, userMapper.subtractBalanceSplitIfEnough(u.getId(), new BigDecimal("40.00"), new BigDecimal("5.00")));
        User afterSub = userMapper.selectById(u.getId());
        assertEquals(new BigDecimal("140.00"), afterSub.getPrincipal_balance());
        assertEquals(new BigDecimal("25.00"), afterSub.getGift_balance());
        assertEquals(new BigDecimal("165.00"), afterSub.getBalance(),
                "Single-statement subtractBalanceSplitIfEnough must not double-subtract from total balance");
    }

    @Test
    void testSourcePhoneExplicitNullReleaseUnderV071UniqueConstraint() {
        User primary = insertUser("PrimaryNoPhone", "oid_p_v071", null, "10.00", "0.00", 5);
        User secondary = insertUser("SecondaryWithPhone", "oid_s_v071", "13800000002", "25.00", "5.00", 15);

        assertDoesNotThrow(() -> mergeService.mergeUsers(primary.getId(), secondary.getId(), "HQ_ADMIN", "V071 phone transfer"),
                "Secondary phone must be explicitly set to SQL NULL before primary inherits unified phone under V071 uk_user_phone");

        User pAfter = userMapper.selectById(primary.getId());
        User sAfter = userMapper.selectById(secondary.getId());
        assertEquals("13800000002", pAfter.getPhone());
        assertNull(sAfter.getPhone(), "Merged secondary phone must be SQL NULL in t_user");
        assertEquals(new BigDecimal("40.00"), pAfter.getBalance());
    }

    @Test
    void testLegacyPhoneConflictRequiresManualReviewWithoutIdentityInheritance() {
        User existingLegacy = insertUser("LegacyPhoneMember", null, "13800000003", "100.00", "20.00", 50);
        User currentMiniAppWithAssets = insertUser("MiniAppAssetUser", "oid_mini_asset_03", null, "30.00", "10.00", 20);
        List<Map<String,Object>> before=jdbcTemplate.queryForList("SELECT * FROM t_user ORDER BY id");
        ApiException conflict=assertThrows(ApiException.class,()->
                mergeService.bindOrMergeOfficialPhoneNumber(currentMiniAppWithAssets,"13800000003"));
        assertEquals("PHONE_REVIEW_REQUIRED",conflict.getErrorCode());
        assertEquals(before,jdbcTemplate.queryForList("SELECT * FROM t_user ORDER BY id"));
        ApiException unsupported=assertThrows(ApiException.class,()->
                mergeService.mergeUsers(existingLegacy.getId(),currentMiniAppWithAssets.getId(),"HQ","review required"));
        assertEquals("MERGE_IDENTITY_REVIEW_REQUIRED",unsupported.getErrorCode());
        assertEquals(before,jdbcTemplate.queryForList("SELECT * FROM t_user ORDER BY id"));
    }

    @Test
    void testStaleGenericUpdateByIdDoesNotOverwriteLedgerBalancesOrPoints() {
        User u = insertUser("ProfileUser", "oid_profile_04", "13800000004", "50.00", "10.00", 100);
        User staleSnapshot = userMapper.selectById(u.getId());

        assertEquals(1, userMapper.addBalanceAndGift(u.getId(), new BigDecimal("100.00"), new BigDecimal("20.00")));
        assertEquals(1, userMapper.reconcileUserBalanceTotal(u.getId()));

        staleSnapshot.setName("UpdatedNickname");
        staleSnapshot.setAvatar("https://example.invalid/avatar.png");
        userMapper.updateById(staleSnapshot);

        User reloaded = userMapper.selectById(u.getId());
        assertEquals("UpdatedNickname", reloaded.getName());
        assertEquals(new BigDecimal("150.00"), reloaded.getPrincipal_balance(),
                "Generic UserMapper.updateById must not overwrite concurrent principal_balance with stale snapshot");
        assertEquals(new BigDecimal("30.00"), reloaded.getGift_balance(),
                "Generic UserMapper.updateById must not overwrite concurrent gift_balance with stale snapshot");
        assertEquals(new BigDecimal("180.00"), reloaded.getBalance(),
                "Generic UserMapper.updateById must not overwrite concurrent balance with stale snapshot");
    }

    @Test
    void testTransactionRollbackRestoresUserAndShopWalletsWhenAuditInsertFails() {
        User primary = insertUser("TxPrimary", "oid_tx_p", "13800000005", "80.00", "20.00", 10);
        User secondary = insertUser("TxSecondary", "oid_tx_s", null, "40.00", "10.00", 30);

        walletMapper.insert(ShopMemberWallet.builder()
                .user_id(primary.getId()).shop_id(1)
                .principal_balance(new BigDecimal("80.00")).gift_balance(new BigDecimal("20.00"))
                .total_recharge_principal(new BigDecimal("80.00")).total_recharge_gift(new BigDecimal("20.00"))
                .created_at(new Date()).updated_at(new Date()).build());
        walletMapper.insert(ShopMemberWallet.builder()
                .user_id(secondary.getId()).shop_id(1)
                .principal_balance(new BigDecimal("40.00")).gift_balance(new BigDecimal("10.00"))
                .total_recharge_principal(new BigDecimal("40.00")).total_recharge_gift(new BigDecimal("10.00"))
                .created_at(new Date()).updated_at(new Date()).build());

        String overlongOperator = new String(new char[120]).replace('\0', 'X');
        assertThrows(Exception.class, () ->
                mergeService.mergeUsers(primary.getId(), secondary.getId(), overlongOperator, "Force audit insert failure"));

        User pAfter = userMapper.selectById(primary.getId());
        User sAfter = userMapper.selectById(secondary.getId());
        assertEquals(new BigDecimal("100.00"), pAfter.getBalance());
        assertEquals(new BigDecimal("50.00"), sAfter.getBalance());

        ShopMemberWallet pWallet = walletMapper.selectByUserAndShop(primary.getId(), 1);
        ShopMemberWallet sWallet = walletMapper.selectByUserAndShop(secondary.getId(), 1);
        assertNotNull(pWallet);
        assertNotNull(sWallet, "Secondary shop wallet deletion must roll back when audit log insert fails");
        assertEquals(new BigDecimal("80.00"), pWallet.getPrincipal_balance());
        assertEquals(new BigDecimal("40.00"), sWallet.getPrincipal_balance());
        assertEquals(0, mergeLogMapper.selectCount(null).intValue());
    }

    private void assertTypedTotalsConserved(List<Integer> userIds, String expPrin, String expGift, int expPoints) {
        BigDecimal sumPrin = BigDecimal.ZERO;
        BigDecimal sumGift = BigDecimal.ZERO;
        BigDecimal sumBal = BigDecimal.ZERO;
        int sumPts = 0;
        for (Integer id : userIds) {
            User u = userMapper.selectById(id);
            assertNotNull(u);
            BigDecimal p = u.getPrincipal_balance() != null ? u.getPrincipal_balance() : BigDecimal.ZERO;
            BigDecimal g = u.getGift_balance() != null ? u.getGift_balance() : BigDecimal.ZERO;
            BigDecimal b = u.getBalance() != null ? u.getBalance() : BigDecimal.ZERO;
            assertEquals(p.add(g), b, "User " + id + " balance must equal principal + gift");
            sumPrin = sumPrin.add(p);
            sumGift = sumGift.add(g);
            sumBal = sumBal.add(b);
            sumPts += (u.getPoints() != null ? u.getPoints() : 0);
        }
        assertEquals(new BigDecimal(expPrin), sumPrin, "Total principal_balance not conserved");
        assertEquals(new BigDecimal(expGift), sumGift, "Total gift_balance not conserved");
        assertEquals(new BigDecimal(expPrin).add(new BigDecimal(expGift)), sumBal, "Total balance not conserved");
        assertEquals(expPoints, sumPts, "Total points not conserved");
    }

    @Test
    void testConcurrentMergeAndAtomicCreditsConserveAllTypedBalances() throws Exception {
        User primary = insertUser("ConcPrimary", "oid_cp_1", "13800000011", "100.00", "20.00", 50);
        User secondary = insertUser("ConcSecondary", "oid_cs_1", null, "60.00", "15.00", 30);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> mergeFut = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mergeService.mergeUsers(primary.getId(), secondary.getId(), "CONC_OP", "Merge under credit race");
            });
            Future<?> creditFut = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                assertTrue(userService.addBalanceAndGift(primary.getId(), new BigDecimal("25.00"), new BigDecimal("5.00")));
                assertTrue(userService.addBalanceAndGift(secondary.getId(), new BigDecimal("10.00"), new BigDecimal("5.00")));
                return null;
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            assertDoesNotThrow(() -> mergeFut.get(10, TimeUnit.SECONDS));
            assertDoesNotThrow(() -> creditFut.get(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertTypedTotalsConserved(Arrays.asList(primary.getId(), secondary.getId()), "195.00", "45.00", 80);
        User sAfter = userMapper.selectById(secondary.getId());
        assertEquals(new BigDecimal("0.00"), sAfter.getBalance(), "Merged secondary must not retain stranded balance");
    }

    @Test
    void testConcurrentSameSourceIntoDifferentTargetsRejectsOneAndConservesAssets() throws Exception {
        User targetA = insertUser("TargetA", "oid_ta_2", null, "50.00", "10.00", 10);
        User targetB = insertUser("TargetB", "oid_tb_2", null, "70.00", "20.00", 20);
        User source = insertUser("SharedSource", "oid_src_2", "13800000012", "40.00", "5.00", 15);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        int successes = 0;
        int businessRejects = 0;
        try {
            Future<?> f1 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mergeService.mergeUsers(targetA.getId(), source.getId(), "OP_A", "Target A");
            });
            Future<?> f2 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mergeService.mergeUsers(targetB.getId(), source.getId(), "OP_B", "Target B");
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            for (Future<?> f : Arrays.asList(f1, f2)) {
                try {
                    f.get(10, TimeUnit.SECONDS);
                    successes++;
                } catch (ExecutionException ex) {
                    if (ex.getCause() instanceof ApiException) {
                        businessRejects++;
                    } else {
                        fail("Unexpected non-business failure (deadlock/SQL error not allowed): " + ex.getCause());
                    }
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, successes, "Exactly one target may merge the source account");
        assertEquals(1, businessRejects, "Conflicting concurrent target merge must fail closed with ApiException");
        assertTypedTotalsConserved(Arrays.asList(targetA.getId(), targetB.getId(), source.getId()), "160.00", "35.00", 45);
    }

    @Test
    void testConcurrentReversePairMergeOrderingAvoidsDeadlockAndConservesTotal() throws Exception {
        User userA = insertUser("ReverseA", "oid_ra_3", "13800000013", "80.00", "10.00", 25);
        User userB = insertUser("ReverseB", "oid_rb_3", null, "30.00", "5.00", 15);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        int successes = 0;
        int businessRejects = 0;
        try {
            Future<?> ab = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mergeService.mergeUsers(userA.getId(), userB.getId(), "OP_AB", "A<-B");
            });
            Future<?> ba = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mergeService.mergeUsers(userB.getId(), userA.getId(), "OP_BA", "B<-A");
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            for (Future<?> f : Arrays.asList(ab, ba)) {
                try {
                    f.get(10, TimeUnit.SECONDS);
                    successes++;
                } catch (ExecutionException ex) {
                    if (ex.getCause() instanceof ApiException) {
                        businessRejects++;
                    } else {
                        fail("Reverse-pair merge threw non-ApiException (deadlock/lock failure): " + ex.getCause());
                    }
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, successes, "Exactly one direction of reverse-pair merge must succeed");
        assertEquals(1, businessRejects, "Opposite direction must reject cleanly with ApiException");
        assertTypedTotalsConserved(Arrays.asList(userA.getId(), userB.getId()), "110.00", "15.00", 40);
    }

    @Test
    void testMergeIdempotentRetryReturnsExistingAuditAndConservesBalances() {
        User primary = insertUser("IdemPrimary", "oid_idem_p", "13800000021", "100.00", "20.00", 10);
        User secondary = insertUser("IdemSecondary", "oid_idem_s", null, "50.00", "10.00", 5);

        walletMapper.insert(ShopMemberWallet.builder()
                .user_id(primary.getId()).shop_id(1)
                .principal_balance(new BigDecimal("100.00")).gift_balance(new BigDecimal("20.00"))
                .total_recharge_principal(new BigDecimal("100.00")).total_recharge_gift(new BigDecimal("20.00"))
                .created_at(new Date()).updated_at(new Date()).build());
        walletMapper.insert(ShopMemberWallet.builder()
                .user_id(secondary.getId()).shop_id(1)
                .principal_balance(new BigDecimal("50.00")).gift_balance(new BigDecimal("10.00"))
                .total_recharge_principal(new BigDecimal("50.00")).total_recharge_gift(new BigDecimal("10.00"))
                .created_at(new Date()).updated_at(new Date()).build());

        com.lanf.dto.MemberMergeResultDTO r1 = assertDoesNotThrow(() ->
                mergeService.mergeUsers(primary.getId(), secondary.getId(), "ADMIN", "First merge"));
        assertNotNull(r1);
        assertEquals(new BigDecimal("180.00"), r1.getMergedTotalBalance());
        assertEquals(1, mergeLogMapper.selectCount(null).intValue());

        com.lanf.dto.MemberMergeResultDTO r2 = assertDoesNotThrow(() ->
                mergeService.mergeUsers(primary.getId(), secondary.getId(), "ADMIN", "Duplicate merge"));
        assertNotNull(r2);
        assertEquals(new BigDecimal("180.00"), r2.getMergedTotalBalance());
        assertEquals(1, mergeLogMapper.selectCount(null).intValue(), "Duplicate merge must return existing audit log idempotently");
        assertEquals(r1.getAuditLogId(), r2.getAuditLogId());

        User sAfter = userMapper.selectById(secondary.getId());
        assertEquals(new BigDecimal("0.00"), sAfter.getBalance());
        assertNull(sAfter.getPhone());
        assertEquals(primary.getId(), sAfter.getMerged_into_user_id());
        assertTypedTotalsConserved(Arrays.asList(primary.getId(), secondary.getId()), "150.00", "30.00", 15);
    }

    @Test
    void testConflictingMappedDebitsReject() {
        User primary = insertUser("DebitPrimary", "oid_db_p", "13800000022", "100.00", "20.00", 10);
        User secondary = insertUser("DebitSecondary", "oid_db_s", null, "50.00", "10.00", 5);
        mergeService.mergeUsers(primary.getId(), secondary.getId(), "ADMIN", "Merge for debit rejection");

        assertFalse(userService.subtractBalanceIfEnough(secondary.getId(), new BigDecimal("10.00")),
                "Direct debit on merged secondary user must fail closed");
        assertFalse(userService.subtractGiftBalanceIfEnough(secondary.getId(), new BigDecimal("5.00")),
                "Gift debit on merged secondary user must fail closed");
        assertFalse(userService.subtractBalanceSplitIfEnough(secondary.getId(), new BigDecimal("5.00"), new BigDecimal("5.00")),
                "Split debit on merged secondary user must fail closed");
        assertFalse(walletService.deductBalance(secondary.getId(), 1, new BigDecimal("10.00")),
                "Shop wallet debit on merged secondary user must fail closed");
        assertFalse(walletService.deductAndClearBalance(secondary.getId(), 1, new BigDecimal("5.00"), new BigDecimal("5.00"), "ORD_DEBIT_TEST"),
                "Shop wallet deductAndClearBalance on merged secondary user must fail closed");
    }

    @Test
    void testCanonicalLateUserServiceCreditsRouteToPrimaryAndKeepSecondaryZero() {
        User primary = insertUser("RoutePrimary", "oid_rt_p", "13800000023", "50.00", "10.00", 20);
        User secondary = insertUser("RouteSecondary", "oid_rt_s", null, "30.00", "5.00", 10);
        mergeService.mergeUsers(primary.getId(), secondary.getId(), "ADMIN", "Merge for late credit");

        assertTrue(userService.addBalance(secondary.getId(), new BigDecimal("20.00")),
                "Late balance credit on merged secondary should route to canonical primary");
        User sAfterPrin = userMapper.selectById(secondary.getId());
        assertEquals(new BigDecimal("0.00"), sAfterPrin.getBalance(), "Secondary balance must remain zero");

        assertTrue(userService.addGiftBalance(secondary.getId(), new BigDecimal("10.00")),
                "Late gift credit on merged secondary should route to canonical primary");
        User sAfterGift = userMapper.selectById(secondary.getId());
        assertEquals(new BigDecimal("0.00"), sAfterGift.getBalance(), "Secondary balance must remain zero");

        assertTrue(userService.addPoints(secondary.getId(), 50),
                "Late points credit on merged secondary should route to canonical primary");
        User sAfterPts = userMapper.selectById(secondary.getId());
        assertEquals(0, sAfterPts.getPoints().intValue(), "Secondary points must remain zero");

        assertTypedTotalsConserved(Arrays.asList(primary.getId(), secondary.getId()), "100.00", "25.00", 80);
    }

    @Test
    void testMergePreservesLinkedOrdersCouponsRechargesAndImmutablePayIdentity() {
        User primary = insertUser("LinkedPrimary", "oid_pri_linked", "13800000031", "100.00", "20.00", 100);
        User secondary = insertUser("LinkedSecondary", "oid_sec_linked", null, "50.00", "10.00", 50);

        UserCoupon coupon = new UserCoupon();
        coupon.setUser_openid("oid_sec_linked");
        coupon.setStatus(0);
        coupon.setOrder_no("ORD_CPN_1");
        couponMapper.insert(coupon);

        Order order = new Order();
        order.setOrder_no("ORD_HIST_1");
        order.setShop_id(1);
        order.setOpenid("oid_sec_linked");
        order.setPay_openid("oid_sec_linked");
        order.setTransac_status("success");
        order.setSett_amount(88.0);
        orderMapper.insert(order);

        MemberRecharge recharge = new MemberRecharge();
        recharge.setUser_id(secondary.getId());
        recharge.setOpenid("oid_sec_linked");
        recharge.setOrder_no("RCH_HIST_1");
        recharge.setShop_id(1);
        recharge.setChannel("wechat");
        recharge.setStatus("pending");
        recharge.setRecharge_amount(new BigDecimal("100.00"));
        recharge.setGift_amount(new BigDecimal("20.00"));
        recharge.setTotal_amount(new BigDecimal("120.00"));
        recharge.setCreated_at(new Date());
        rechargeMapper.insert(recharge);

        mergeService.mergeUsers(primary.getId(), secondary.getId(), "ADMIN", "Linked transfer test");

        assertTypedTotalsConserved(Arrays.asList(primary.getId(), secondary.getId()), "150.00", "30.00", 150);

        Map<String, Object> cAfter = jdbcTemplate.queryForMap(
                "SELECT id, user_openid, status, order_no FROM t_user_coupon WHERE id = ?", coupon.getId());
        assertEquals("oid_pri_linked", cAfter.get("user_openid"), "Coupon user_openid should be transferred to primary openid");

        Map<String, Object> oAfter = jdbcTemplate.queryForMap(
                "SELECT id, openid, pay_openid, transac_status FROM t_order WHERE id = ?", order.getId());
        assertEquals("oid_sec_linked", oAfter.get("openid"), "Personal order owner must remain the original WeChat identity");
        assertEquals("oid_sec_linked", oAfter.get("pay_openid"), "Order pay_openid must remain immutable historical payer identity");

        MemberRecharge rAfter = rechargeMapper.selectById(recharge.getId());
        assertEquals(primary.getId(), rAfter.getUser_id(), "Recharge user_id must be transferred to primary");
    }

    @Test
    void testV074MigrationIdempotencyPreservesUsersAndMoney() throws Exception {
        User u = insertUser("V074IdemUser", "oid_v074_idem", "13800000041", "123.45", "67.89", 77);
        Resource[] v074Scripts = new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/V074__*.sql");
        assertTrue(v074Scripts.length > 0 && v074Scripts[0].exists());

        try (Connection conn = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(conn, v074Scripts[0]);
        }

        User reloaded = userMapper.selectById(u.getId());
        assertNotNull(reloaded);
        assertEquals(new BigDecimal("123.45"), reloaded.getPrincipal_balance());
        assertEquals(new BigDecimal("67.89"), reloaded.getGift_balance());
        assertEquals(new BigDecimal("191.34"), reloaded.getBalance());
        assertEquals(77, reloaded.getPoints().intValue());
    }

    @Test
    void testWechatCallbackWalletFailureRollsBackGlobalCreditAndPendingState() throws Exception {
        User u = insertUser("RechargeRollbackUser", "oid_rc_fail", "13800000088", "100.00", "20.00", 10);

        walletMapper.insert(ShopMemberWallet.builder()
                .user_id(u.getId()).shop_id(1)
                .principal_balance(new BigDecimal("100.00")).gift_balance(new BigDecimal("20.00"))
                .total_recharge_principal(new BigDecimal("100.00")).total_recharge_gift(new BigDecimal("20.00"))
                .created_at(new Date()).updated_at(new Date()).build());

        MemberRecharge r = new MemberRecharge();
        r.setUser_id(u.getId());
        r.setOpenid("oid_rc_fail");
        r.setOrder_no("RCH105FAIL");
        r.setShop_id(1);
        r.setChannel("wechat");
        r.setStatus("pending");
        r.setRecharge_amount(new BigDecimal("50.00"));
        r.setGift_amount(new BigDecimal("10.00"));
        r.setTotal_amount(new BigDecimal("60.00"));
        r.setCreated_at(new Date());
        assertEquals(1, rechargeMapper.insert(r));

        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("ALTER TABLE t_shop_member_wallet ADD CONSTRAINT chk_wallet_fail CHECK (principal_balance <= 100.00)");
        }

        try {
            Map<String, Object> paymentResult = new HashMap<>();
            paymentResult.put("trade_state", "SUCCESS");
            paymentResult.put("out_trade_no", "RCH105FAIL");
            paymentResult.put("transaction_id", "tx_fail_001");
            paymentResult.put("success_time", "2026-11-11T20:00:00+08:00");
            paymentResult.put("mchid", "test-mch");
            paymentResult.put("appid", "test-app");
            Map<String, Object> amountMap = new HashMap<>();
            amountMap.put("total", 5000);
            amountMap.put("currency", "CNY");
            paymentResult.put("amount", amountMap);
            Map<String, Object> payerMap = new HashMap<>();
            payerMap.put("openid", "oid_rc_fail");
            paymentResult.put("payer", payerMap);

            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);

            try {
                notifyHandler.handle(pw, "notif_fail_001", "RCH105FAIL", "RCH105FAIL", paymentResult);
            } catch (Exception ignored) {
            }
            pw.flush();
            String response = sw.toString();

            assertFalse(response.contains("\"code\":\"SUCCESS\""), "Handler must NOT send SUCCESS ACK when wallet update fails");

            User uAfter = userMapper.selectById(u.getId());
            assertEquals(new BigDecimal("100.00"), uAfter.getPrincipal_balance(),
                    "User principal_balance must remain unchanged when wallet credit fails");
            assertEquals(new BigDecimal("20.00"), uAfter.getGift_balance(),
                    "User gift_balance must remain unchanged when wallet credit fails");
            assertEquals(new BigDecimal("120.00"), uAfter.getBalance(),
                    "User total balance must remain unchanged when wallet credit fails");

            MemberRecharge rAfter = rechargeMapper.selectById(r.getId());
            assertEquals("pending", rAfter.getStatus(),
                    "Recharge status must remain 'pending' when wallet credit fails");
            assertNull(rAfter.getTransaction_id());
        } finally {
            try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
                st.execute("ALTER TABLE t_shop_member_wallet DROP CHECK chk_wallet_fail");
            } catch (Exception ignored) {
            }
        }
    }

    @Test
    void testValidLateCallbackForMergedSecondaryCreditsCanonicalUserAndPreservesPayerIdentity() throws Exception {
        User primary = insertUser("LateCbPrimary", "oid_pri_late", "13800000091", "100.00", "20.00", 50);
        User secondary = insertUser("LateCbSecondary", "oid_sec_late", null, "30.00", "10.00", 20);

        walletMapper.insert(ShopMemberWallet.builder()
                .user_id(primary.getId()).shop_id(1)
                .principal_balance(new BigDecimal("100.00")).gift_balance(new BigDecimal("20.00"))
                .total_recharge_principal(new BigDecimal("100.00")).total_recharge_gift(new BigDecimal("20.00"))
                .created_at(new Date()).updated_at(new Date()).build());
        walletMapper.insert(ShopMemberWallet.builder()
                .user_id(secondary.getId()).shop_id(1)
                .principal_balance(new BigDecimal("30.00")).gift_balance(new BigDecimal("10.00"))
                .total_recharge_principal(new BigDecimal("30.00")).total_recharge_gift(new BigDecimal("10.00"))
                .created_at(new Date()).updated_at(new Date()).build());

        MemberRecharge pendingRecharge = new MemberRecharge();
        pendingRecharge.setUser_id(secondary.getId());
        pendingRecharge.setOpenid("oid_sec_late");
        pendingRecharge.setOrder_no("RCH105X");
        pendingRecharge.setShop_id(1);
        pendingRecharge.setChannel("wechat");
        pendingRecharge.setStatus("pending");
        pendingRecharge.setRecharge_amount(new BigDecimal("50.00"));
        pendingRecharge.setGift_amount(new BigDecimal("10.00"));
        pendingRecharge.setTotal_amount(new BigDecimal("60.00"));
        pendingRecharge.setCreated_at(new Date());
        assertEquals(1, rechargeMapper.insert(pendingRecharge));

        mergeService.mergeUsers(primary.getId(), secondary.getId(), "ADMIN", "Merge prior to late callback");

        MemberRecharge postMergeRecharge = rechargeMapper.selectById(pendingRecharge.getId());
        assertEquals("oid_sec_late", postMergeRecharge.getOpenid(),
                "Original recharge.openid identity must be preserved permanently as payer identity");

        Map<String, Object> paymentResult = new HashMap<>();
        paymentResult.put("trade_state", "SUCCESS");
        paymentResult.put("out_trade_no", "RCH105X");
        paymentResult.put("transaction_id", "wx_tx_late_105x");
        paymentResult.put("success_time", "2026-11-11T20:30:00+08:00");
        paymentResult.put("mchid", "test-mch");
        paymentResult.put("appid", "test-app");
        Map<String, Object> amountMap = new HashMap<>();
        amountMap.put("total", 5000);
        amountMap.put("currency", "CNY");
        paymentResult.put("amount", amountMap);
        Map<String, Object> payerMap = new HashMap<>();
        payerMap.put("openid", "oid_sec_late");
        paymentResult.put("payer", payerMap);

        StringWriter sw1 = new StringWriter();
        PrintWriter pw1 = new PrintWriter(sw1);
        notifyHandler.handle(pw1, "notif_late_001", "RCH105X", "RCH105X", paymentResult);
        pw1.flush();
        assertTrue(sw1.toString().contains("\"code\":\"SUCCESS\""));

        User pAfter = userMapper.selectById(primary.getId());
        User sAfter = userMapper.selectById(secondary.getId());
        assertEquals(new BigDecimal("180.00"), pAfter.getPrincipal_balance(), "Primary principal should be 100+30+50");
        assertEquals(new BigDecimal("40.00"), pAfter.getGift_balance(), "Primary gift should be 20+10+10");
        assertEquals(new BigDecimal("220.00"), pAfter.getBalance());
        assertEquals(new BigDecimal("0.00"), sAfter.getBalance(), "Secondary must remain zero balance");

        ShopMemberWallet pWallet = walletMapper.selectByUserAndShop(primary.getId(), 1);
        assertNotNull(pWallet);
        assertEquals(new BigDecimal("180.00"), pWallet.getPrincipal_balance());
        assertEquals(new BigDecimal("40.00"), pWallet.getGift_balance());

        ShopMemberWallet sWallet = walletMapper.selectByUserAndShop(secondary.getId(), 1);
        assertTrue(sWallet == null || sWallet.getPrincipal_balance().compareTo(BigDecimal.ZERO) == 0,
                "Secondary shop wallet must remain zero or deleted");

        StringWriter sw2 = new StringWriter();
        PrintWriter pw2 = new PrintWriter(sw2);
        notifyHandler.handle(pw2, "notif_late_001_dup", "RCH105X", "RCH105X", paymentResult);
        pw2.flush();
        assertTrue(sw2.toString().contains("\"code\":\"SUCCESS\""));

        User pAfterDup = userMapper.selectById(primary.getId());
        assertEquals(new BigDecimal("220.00"), pAfterDup.getBalance(), "Duplicate callback must credit exactly once");
    }

    private static void resetDefaultSynthMerchant() {
        WechatMerchantKeyStore.ResolvedMerchant synthMerchant = new WechatMerchantKeyStore.ResolvedMerchant();
        synthMerchant.dbShopId = 1;
        synthMerchant.mchId = "test-mch";
        synthMerchant.appId = "test-app";
        Mockito.when(merchantKeyStore.resolveForPay(Mockito.any(), Mockito.any(), Mockito.any()))
                .thenReturn(synthMerchant);
    }

    @Test
    void testWechatRechargeSettlementRejectionPreservesAllBalancesAndPendingState() throws Exception {
        resetDefaultSynthMerchant();
        User u = insertUser("RechargeValidateUser", "oid_val_payer", "13800000099", "100.00", "20.00", 10);

        walletMapper.insert(ShopMemberWallet.builder()
                .user_id(u.getId()).shop_id(1)
                .principal_balance(new BigDecimal("100.00")).gift_balance(new BigDecimal("20.00"))
                .total_recharge_principal(new BigDecimal("100.00")).total_recharge_gift(new BigDecimal("20.00"))
                .created_at(new Date()).updated_at(new Date()).build());

        MemberRecharge pendingRecharge = new MemberRecharge();
        pendingRecharge.setUser_id(u.getId());
        pendingRecharge.setOpenid("oid_val_payer");
        pendingRecharge.setOrder_no("RCH105VALIDATE");
        pendingRecharge.setShop_id(1);
        pendingRecharge.setChannel("wechat");
        pendingRecharge.setStatus("pending");
        pendingRecharge.setRecharge_amount(new BigDecimal("50.00"));
        pendingRecharge.setGift_amount(new BigDecimal("10.00"));
        pendingRecharge.setTotal_amount(new BigDecimal("60.00"));
        pendingRecharge.setCreated_at(new Date());
        assertEquals(1, rechargeMapper.insert(pendingRecharge));

        Map<String, Object> basePayment = new HashMap<>();
        basePayment.put("trade_state", "SUCCESS");
        basePayment.put("out_trade_no", "RCH105VALIDATE");
        basePayment.put("transaction_id", "wx_tx_val_001");
        basePayment.put("success_time", "2026-11-11T20:00:00+08:00");
        basePayment.put("mchid", "test-mch");
        basePayment.put("appid", "test-app");
        Map<String, Object> amtMap = new HashMap<>();
        amtMap.put("total", 5000);
        amtMap.put("currency", "CNY");
        basePayment.put("amount", amtMap);
        Map<String, Object> payerMap = new HashMap<>();
        payerMap.put("openid", "oid_val_payer");
        basePayment.put("payer", payerMap);

        try {
            // Case 1: underpaid amount (10.00 vs expected 50.00 principal)
            Map<String, Object> underpaidPayment = new HashMap<>(basePayment);
            Map<String, Object> badAmt = new HashMap<>(amtMap);
            badAmt.put("total", 1000);
            underpaidPayment.put("amount", badAmt);
            executeAndAssertRejection("notif_rej_underpaid", underpaidPayment, u, pendingRecharge);

            // Case 2: wrong mchid
            Map<String, Object> wrongMchPayment = new HashMap<>(basePayment);
            wrongMchPayment.put("mchid", "wrong-mch");
            executeAndAssertRejection("notif_rej_mch", wrongMchPayment, u, pendingRecharge);

            // Case 3: wrong appid
            Map<String, Object> wrongAppPayment = new HashMap<>(basePayment);
            wrongAppPayment.put("appid", "wrong-app");
            executeAndAssertRejection("notif_rej_app", wrongAppPayment, u, pendingRecharge);

            // Case 4: merchant resolved shop mismatch (dbShopId 9 vs recharge shop 1)
            WechatMerchantKeyStore.ResolvedMerchant mismatchMerchant = new WechatMerchantKeyStore.ResolvedMerchant();
            mismatchMerchant.dbShopId = 9;
            mismatchMerchant.mchId = "test-mch";
            mismatchMerchant.appId = "test-app";
            Mockito.when(merchantKeyStore.resolveForPay(Mockito.any(), Mockito.any(), Mockito.any()))
                    .thenReturn(mismatchMerchant);
            try {
                executeAndAssertRejection("notif_rej_shop", basePayment, u, pendingRecharge);
            } finally {
                resetDefaultSynthMerchant();
            }

            // Case 5: wrong payer openid
            Map<String, Object> wrongPayerPayment = new HashMap<>(basePayment);
            Map<String, Object> badPayer = new HashMap<>(payerMap);
            badPayer.put("openid", "wrong-payer-oid");
            wrongPayerPayment.put("payer", badPayer);
            executeAndAssertRejection("notif_rej_payer", wrongPayerPayment, u, pendingRecharge);

        } finally {
            resetDefaultSynthMerchant();
        }
    }

    private void executeAndAssertRejection(String notifyId, Map<String, Object> payment, User u, MemberRecharge expectedPending) throws Exception {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        assertThrows(RuntimeException.class, () -> notifyHandler.handle(pw, notifyId, "RCH105VALIDATE", "RCH105VALIDATE", payment), "Settlement rejection must reach the transport boundary: " + notifyId);
        pw.flush();
        String resp = sw.toString();
        assertFalse(resp.contains("\"code\":\"SUCCESS\""), "Rejection must NOT return SUCCESS ACK: " + notifyId);
        assertEquals("", resp, "Handler must leave HTTP failure rendering to the outer transport: " + notifyId);

        User uAfter = userMapper.selectById(u.getId());
        assertEquals(new BigDecimal("100.00"), uAfter.getPrincipal_balance(), "Principal balance must remain unchanged: " + notifyId);
        assertEquals(new BigDecimal("20.00"), uAfter.getGift_balance(), "Gift balance must remain unchanged: " + notifyId);
        assertEquals(new BigDecimal("120.00"), uAfter.getBalance(), "Total balance must remain unchanged: " + notifyId);

        ShopMemberWallet wAfter = walletMapper.selectByUserAndShop(u.getId(), 1);
        assertNotNull(wAfter);
        assertEquals(new BigDecimal("100.00"), wAfter.getPrincipal_balance());
        assertEquals(new BigDecimal("20.00"), wAfter.getGift_balance());
        assertEquals(new BigDecimal("100.00"), wAfter.getTotal_recharge_principal());
        assertEquals(new BigDecimal("20.00"), wAfter.getTotal_recharge_gift());

        MemberRecharge rAfter = rechargeMapper.selectById(expectedPending.getId());
        assertNotNull(rAfter);
        assertEquals("pending", rAfter.getStatus(), "Status must remain pending on rejection: " + notifyId);
        assertNull(rAfter.getTransaction_id(), "Transaction ID must remain null on rejection: " + notifyId);
    }

    private com.lanf.controller.admin.AdminMemberController freshAdminMemberController() {
        org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setAttribute(com.lanf.interceptor.SysInterceptor.ATTR_ADMIN_ID, 100);
        request.setAttribute(com.lanf.interceptor.SysInterceptor.ATTR_RESOLVED_SHOP_ID, 1);

        com.lanf.service.IAdminShopAccessService accessService = org.mockito.Mockito.mock(com.lanf.service.IAdminShopAccessService.class);
        org.mockito.Mockito.when(accessService.resolveScope(100)).thenReturn(com.lanf.constant.AdminDataScope.HQ);
        Set<Integer> shops = new HashSet<>();
        shops.add(1);
        org.mockito.Mockito.when(accessService.listAccessibleShopIds(100)).thenReturn(shops);

        com.lanf.security.AdminShopScopeGuard guard = new com.lanf.security.AdminShopScopeGuard(request, accessService);

        com.lanf.controller.admin.AdminMemberController controller = new com.lanf.controller.admin.AdminMemberController();
        setFieldIfExists(controller, "userService", userService);
        setFieldIfExists(controller, "shopMemberWalletService", walletService);
        setFieldIfExists(controller, "memberRechargeService", rechargeService);
        setFieldIfExists(controller, "httpServletRequest", request);
        setFieldIfExists(controller, "adminShopScopeGuard", guard);
        controller.clearStatsCache();
        return controller;
    }

    @Test
    void testAdminDeductBalance_proportionalMirroringAcrossGlobalAndShopWallet() {
        User u = insertUser("AdminMirrorUser", "oid_admin_mirror", "13800000111", "100.00", "20.00", 0);
        Date now = new Date();
        ShopMemberWallet w = ShopMemberWallet.builder()
                .user_id(u.getId())
                .shop_id(1)
                .principal_balance(new BigDecimal("100.00"))
                .gift_balance(new BigDecimal("20.00"))
                .total_recharge_principal(new BigDecimal("100.00"))
                .total_recharge_gift(new BigDecimal("20.00"))
                .created_at(now)
                .updated_at(now)
                .build();
        walletMapper.insert(w);

        com.lanf.controller.admin.AdminMemberController controller = freshAdminMemberController();

        Map<String, Object> body = new HashMap<>();
        body.put("shop_id", 1);
        body.put("phone", "13800000111");
        body.put("amount", new BigDecimal("60.00"));
        body.put("reason", "test");

        org.springframework.transaction.support.TransactionTemplate txTemplate =
                new org.springframework.transaction.support.TransactionTemplate(txManager);
        com.lanf.entity.R res = txTemplate.execute(status -> controller.deductBalance(body));

        assertNotNull(res, "deductBalance result must not be null");
        assertEquals(0, ((Number) res.get("code")).intValue(), "Expected success response");

        User uAfter = userMapper.selectById(u.getId());
        assertEquals(new BigDecimal("50.00"), uAfter.getPrincipal_balance(), "Global principal must be 50.00");
        assertEquals(new BigDecimal("10.00"), uAfter.getGift_balance(), "Global gift must be 10.00");
        assertEquals(new BigDecimal("60.00"), uAfter.getBalance(), "Global total balance must be 60.00");

        ShopMemberWallet wAfter = walletMapper.selectByUserAndShop(u.getId(), 1);
        assertNotNull(wAfter, "Shop wallet must exist");
        assertEquals(new BigDecimal("50.00"), wAfter.getPrincipal_balance(), "Shop wallet principal must mirror global 50.00");
        assertEquals(new BigDecimal("10.00"), wAfter.getGift_balance(), "Shop wallet gift must mirror global 10.00");
        assertEquals(new BigDecimal("60.00"), wAfter.getPrincipal_balance().add(wAfter.getGift_balance()), "Shop wallet total must be 60.00");

        List<MemberRecharge> recharges = rechargeMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<MemberRecharge>().eq("user_id", u.getId()));
        assertEquals(1, recharges.size(), "Exactly one recharge adjustment record must exist");
        MemberRecharge rec = recharges.get(0);
        assertEquals("admin", rec.getChannel(), "Adjustment channel must be admin");
        assertEquals("success", rec.getStatus(), "Adjustment status must be success");
        assertEquals(new BigDecimal("-50.00"), rec.getRecharge_amount(), "Adjustment record principal must be -50.00");
        assertEquals(new BigDecimal("-10.00"), rec.getGift_amount(), "Adjustment record gift must be -10.00");
        assertEquals(new BigDecimal("-60.00"), rec.getTotal_amount(), "Adjustment record total must be -60.00");
    }

    @Test
    void testAdminDeductBalance_insufficientShopWalletRejectsAndRollsBackGlobalBalance() {
        User u = insertUser("AdminInsufficientUser", "oid_admin_insufficient", "13800000222", "100.00", "20.00", 0);
        Date now = new Date();
        ShopMemberWallet w = ShopMemberWallet.builder()
                .user_id(u.getId())
                .shop_id(1)
                .principal_balance(new BigDecimal("10.00"))
                .gift_balance(new BigDecimal("0.00"))
                .total_recharge_principal(new BigDecimal("10.00"))
                .total_recharge_gift(new BigDecimal("0.00"))
                .created_at(now)
                .updated_at(now)
                .build();
        walletMapper.insert(w);

        com.lanf.controller.admin.AdminMemberController controller = freshAdminMemberController();

        Map<String, Object> body = new HashMap<>();
        body.put("shop_id", 1);
        body.put("phone", "13800000222");
        body.put("amount", new BigDecimal("60.00"));
        body.put("reason", "test");

        org.springframework.transaction.support.TransactionTemplate txTemplate =
                new org.springframework.transaction.support.TransactionTemplate(txManager);
        com.lanf.entity.R res = null;
        RuntimeException thrown = null;
        try {
            res = txTemplate.execute(status -> controller.deductBalance(body));
        } catch (RuntimeException e) {
            thrown = e;
        }

        boolean rejected = (thrown != null) || (res != null && ((Number) res.get("code")).intValue() != 0);
        assertTrue(rejected, "Deduct balance must be rejected when shop wallet is insufficient");

        User uAfter = userMapper.selectById(u.getId());
        assertEquals(new BigDecimal("100.00"), uAfter.getPrincipal_balance(), "Global principal must remain unchanged on rejection");
        assertEquals(new BigDecimal("20.00"), uAfter.getGift_balance(), "Global gift must remain unchanged on rejection");
        assertEquals(new BigDecimal("120.00"), uAfter.getBalance(), "Global total balance must remain unchanged on rejection");

        ShopMemberWallet wAfter = walletMapper.selectByUserAndShop(u.getId(), 1);
        assertNotNull(wAfter, "Shop wallet must exist");
        assertEquals(new BigDecimal("10.00"), wAfter.getPrincipal_balance(), "Shop wallet principal must remain 10.00 on rejection");
        assertEquals(new BigDecimal("0.00"), wAfter.getGift_balance(), "Shop wallet gift must remain 0.00 on rejection");

        List<MemberRecharge> recharges = rechargeMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<MemberRecharge>().eq("user_id", u.getId()));
        assertTrue(recharges.isEmpty(), "No recharge adjustment record should exist on rejection");
    }
}
