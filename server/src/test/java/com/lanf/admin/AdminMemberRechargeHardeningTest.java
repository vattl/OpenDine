package com.lanf.admin;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.PaginationInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.audit.annotation.AuditLog;
import com.lanf.common.ApiException;
import com.lanf.constant.AdminDataScope;
import com.lanf.controller.OrderController;
import com.lanf.controller.admin.AdminCommercialAnalyticsController;
import com.lanf.controller.admin.AdminMemberController;
import com.lanf.controller.admin.AdminReportController;
import com.lanf.dto.WalletDebitResult;
import com.lanf.entity.*;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.mapper.*;
import com.lanf.payment.channel.wechat.WechatMerchantKeyStore;
import com.lanf.payment.facade.PaymentFacadeService;
import com.lanf.payment.mapper.WechatJsapiPaymentAttemptMapper;
import com.lanf.payment.mapper.WechatNativePaymentAttemptMapper;
import com.lanf.payment.notify.WechatMemberRechargeNotifyHandler;
import com.lanf.payment.notify.WechatPaymentNotifyHandler;
import com.lanf.payment.service.WechatJsapiPaymentService;
import com.lanf.report.service.ReportOrderAggregate;
import com.lanf.security.AdminShopScopeGuard;
import com.lanf.security.MemberAssetAccess;
import com.lanf.service.*;
import com.lanf.service.impl.AnalyticsServiceImpl;
import com.lanf.service.impl.MemberRechargeServiceImpl;
import com.lanf.service.impl.ShopMemberWalletServiceImpl;
import com.lanf.service.support.MemberAssetCoordinator;
import com.lanf.util.SystemConfigTableSupport;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * WI-145 Backend Recharge Hardening Test Suite (SC-01 through SC-06 + AC-01).
 */
class AdminMemberRechargeHardeningTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static class H2Harness {
        final JdbcTemplate jdbc;
        final SqlSessionTemplate sql;
        final DataSourceTransactionManager tx;
        final MemberRechargeMapper rechargeMapper;
        final UserMapper userMapper;
        final ShopMemberWalletMapper walletMapper;
        final MemberCrossShopClearingMapper clearingMapper;

        H2Harness() throws Exception {
            DriverManagerDataSource ds = new DriverManagerDataSource(
                    "jdbc:h2:mem:wi145_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=4000",
                    "sa", "");
            this.jdbc = new JdbcTemplate(ds);
            createRechargeTable(jdbc);
            createTableFromEntity(jdbc, User.class);
            createTableFromEntity(jdbc, ShopMemberWallet.class);
            createTableFromEntity(jdbc, MemberCrossShopClearing.class);
            jdbc.execute("CREATE TABLE t_member_phone_guard (phone_key VARCHAR(64) PRIMARY KEY, epoch BIGINT NOT NULL DEFAULT 0)");

            MybatisConfiguration config = new MybatisConfiguration();
            config.setMapUnderscoreToCamelCase(false);
            config.addInterceptor(new PaginationInterceptor());

            MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setConfiguration(config);
            factory.setMapperLocations(new ClassPathResource("mybatis/mapper/UserMapper.xml"));
            SqlSessionFactory sf = factory.getObject();
            assertNotNull(sf);
            sf.getConfiguration().addMapper(MemberRechargeMapper.class);
            sf.getConfiguration().addMapper(ShopMemberWalletMapper.class);
            sf.getConfiguration().addMapper(MemberCrossShopClearingMapper.class);
            this.sql = new SqlSessionTemplate(sf);
            this.tx = new DataSourceTransactionManager(ds);
            this.rechargeMapper = sql.getMapper(MemberRechargeMapper.class);
            this.userMapper = sql.getMapper(UserMapper.class);
            this.walletMapper = sql.getMapper(ShopMemberWalletMapper.class);
            this.clearingMapper = sql.getMapper(MemberCrossShopClearingMapper.class);
        }

        private static void createRechargeTable(JdbcTemplate jdbc) {
            jdbc.execute("CREATE TABLE t_member_recharge ("
                    + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                    + "user_id INT,"
                    + "openid VARCHAR(128),"
                    + "order_no VARCHAR(64),"
                    + "shop_id INT,"
                    + "operator_id INT,"
                    + "drawer_session_id BIGINT,"
                    + "channel VARCHAR(32),"
                    + "biz_type VARCHAR(24) DEFAULT 'RECHARGE',"
                    + "payment_method VARCHAR(32),"
                    + "idempotency_key VARCHAR(64),"
                    + "status VARCHAR(32),"
                    + "recharge_amount DECIMAL(18,2),"
                    + "gift_amount DECIMAL(18,2),"
                    + "total_amount DECIMAL(18,2),"
                    + "transaction_id VARCHAR(128),"
                    + "pay_time TIMESTAMP,"
                    + "remark VARCHAR(255),"
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,"
                    + "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP"
                    + ")");
            jdbc.execute("CREATE UNIQUE INDEX uk_member_recharge_idempotency_key ON t_member_recharge(idempotency_key)");
        }

        private static void createTableFromEntity(JdbcTemplate jdbc, Class<?> entity) {
            List<String> cols = new ArrayList<>();
            for (Field f : entity.getDeclaredFields()) {
                TableField a = f.getAnnotation(TableField.class);
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || (a != null && !a.exist())) {
                    continue;
                }
                Class<?> t = f.getType();
                String type = t == BigDecimal.class ? "DECIMAL(18,2)"
                        : (t == Integer.class || t == int.class) ? "INT"
                        : (t == Long.class || t == long.class) ? "BIGINT"
                        : t == Date.class ? "TIMESTAMP" : "VARCHAR(255)";
                cols.add(f.getName() + " " + type + ("id".equals(f.getName()) ? " AUTO_INCREMENT PRIMARY KEY" : ""));
            }
            jdbc.execute("CREATE TABLE " + entity.getAnnotation(TableName.class).value() + "(" + String.join(",", cols) + ")");
        }
    }

    private static Field findField(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    private static BigDecimal mapBd(Map<String, Object> row, String key) {
        if (row == null) return BigDecimal.ZERO;
        Object v = row.get(key);
        if (v == null) {
            for (Map.Entry<String, Object> e : row.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(key)) {
                    v = e.getValue();
                    break;
                }
            }
        }
        if (v == null) return BigDecimal.ZERO;
        if (v instanceof BigDecimal) return (BigDecimal) v;
        return new BigDecimal(v.toString());
    }

    private static long mapLong(Map<String, Object> row, String key) {
        return mapBd(row, key).longValue();
    }

    // ==================== AC-01: Flyway V214 Migration ====================

    @Test
    void ac01_v214MigrationExistsAndDefinesColumnsIndexesAndBackfill() throws Exception {
        Path migration = Paths.get("src/main/resources/db/migration/V214__member_recharge_biz_type_payment_idempotency.sql");
        assertTrue(Files.isRegularFile(migration), "V214 migration file must exist at " + migration.toAbsolutePath());
        String sql = new String(Files.readAllBytes(migration), StandardCharsets.UTF_8);
        assertTrue(sql.contains("biz_type"), "V214 must add biz_type");
        assertTrue(sql.contains("payment_method"), "V214 must add payment_method");
        assertTrue(sql.contains("idempotency_key"), "V214 must add idempotency_key");
        assertTrue(sql.contains("uk_member_recharge_idempotency_key"), "V214 must add unique index on idempotency_key");
        assertTrue(sql.contains("idx_recharge_shop_biz_status_pay"), "V214 must add composite reporting index");
        assertTrue(sql.contains("ADMIN_DEDUCT"), "V214 must backfill negative rows to ADMIN_DEDUCT");
        assertTrue(sql.contains("INFORMATION_SCHEMA"), "V214 must be idempotent via INFORMATION_SCHEMA");
    }

    // ==================== SC-01: Positive-Only Recharge Aggregation ====================

    @Test
    void sc01_mapperSummariesExcludeAdminDeductRowsOnRealH2Sql() throws Exception {
        H2Harness h2 = new H2Harness();
        Timestamp payTime = Timestamp.valueOf("2026-11-28 12:00:00");
        Timestamp start = Timestamp.valueOf("2026-11-28 00:00:00");
        Timestamp end = Timestamp.valueOf("2026-11-29 00:00:00");

        // 1) Positive recharge (biz_type='RECHARGE')
        h2.jdbc.update("INSERT INTO t_member_recharge(user_id,openid,shop_id,drawer_session_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                + "VALUES (10,'oid-10',7,88,'admin','RECHARGE','CASH','success',100.00,10.00,110.00,?)", payTime);
        // 2) Admin deduction (biz_type='ADMIN_DEDUCT', negative amounts, status='success')
        h2.jdbc.update("INSERT INTO t_member_recharge(user_id,openid,shop_id,drawer_session_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                + "VALUES (10,'oid-10',7,88,'admin','ADMIN_DEDUCT',NULL,'success',-50.00,0.00,-50.00,?)", payTime);
        // 3) Legacy positive row with biz_type NULL (must still count!)
        h2.jdbc.update("INSERT INTO t_member_recharge(user_id,openid,shop_id,drawer_session_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                + "VALUES (10,'oid-10',7,88,'wechat',NULL,'WECHAT','success',200.00,20.00,220.00,?)", payTime);

        Map<String, Object> byWindow = h2.rechargeMapper.summarizeSuccessfulByWindow(7, start, end);
        assertEquals(2L, mapLong(byWindow, "success_count"), "Window summary must exclude ADMIN_DEDUCT rows");
        assertEquals(0, new BigDecimal("300.00").compareTo(mapBd(byWindow, "principal_amount")),
                "Window principal must sum only positive recharges (300.00), got " + byWindow);
        assertEquals(0, new BigDecimal("30.00").compareTo(mapBd(byWindow, "gift_amount")),
                "Window gift must sum only positive recharges (30.00)");

        Map<String, Object> byDrawer = h2.rechargeMapper.summarizeSuccessfulByDrawerSession(88L);
        assertEquals(2L, mapLong(byDrawer, "success_count"), "Drawer summary must exclude ADMIN_DEDUCT rows");
        assertEquals(0, new BigDecimal("300.00").compareTo(mapBd(byDrawer, "principal_amount")),
                "Drawer principal must sum only positive recharges (300.00), got " + byDrawer);
        assertEquals(0, new BigDecimal("30.00").compareTo(mapBd(byDrawer, "gift_amount")));
    }

    @Test
    void sc01_adminReportControllerBusinessOverviewAndDashboardExcludeAdminDeduct() throws Exception {
        H2Harness h2 = new H2Harness();
        Timestamp payTime = Timestamp.valueOf("2026-11-28 12:00:00");
        h2.jdbc.update("INSERT INTO t_member_recharge(user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                + "VALUES (10,'oid-10',7,'admin','RECHARGE','CASH','success',100.00,10.00,110.00,?)", payTime);
        h2.jdbc.update("INSERT INTO t_member_recharge(user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                + "VALUES (10,'oid-10',7,'admin','ADMIN_DEDUCT',NULL,'success',-50.00,0.00,-50.00,?)", payTime);

        MemberRechargeServiceImpl realRechargeService = new MemberRechargeServiceImpl();
        ReflectionTestUtils.setField(realRechargeService, "baseMapper", h2.rechargeMapper);

        AdminReportController controller = new AdminReportController();
        IOrderService orderService = mock(IOrderService.class);
        IShopService shopService = mock(IShopService.class);
        IUserService userService = mock(IUserService.class);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 1);
        req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 7);

        Shop shop = new Shop();
        shop.setId(7);
        shop.setName("测试店");
        shop.setSettle_time("04:00");
        when(shopService.getById(7)).thenReturn(shop);
        when(orderService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(Collections.emptyList());
        when(orderService.statisticsDishSales(any())).thenReturn(Collections.emptyList());
        when(orderService.getTodayOrderCount(eq(7), anyString())).thenReturn(0L);
        Map<String, Object> paidSummary = new HashMap<>();
        paidSummary.put("business_revenue_net", 0.0);
        paidSummary.put("total_refund_amount", 0.0);
        paidSummary.put("total_discount_amount", 0.0);
        paidSummary.put("paid_order_count", 0L);
        when(orderService.aggregateOperationalDayPaidOrderMetrics(eq(7), anyString())).thenReturn(paidSummary);

        ReflectionTestUtils.setField(controller, "memberRechargeService", realRechargeService);
        ReflectionTestUtils.setField(controller, "orderService", orderService);
        ReflectionTestUtils.setField(controller, "shopService", shopService);
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "httpServletRequest", req);

        R overview = ReflectionTestUtils.invokeMethod(
                controller, "buildComprehensiveDailyReport", shop, java.time.LocalDate.of(2026, 11, 28));
        assertNotNull(overview);
        assertEquals(0, overview.get("code"), "buildComprehensiveDailyReport should succeed: " + overview);
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) overview.get("report");
        assertNotNull(data);
        @SuppressWarnings("unchecked")
        Map<String, Object> memberMap = (Map<String, Object>) data.get("member");
        assertNotNull(memberMap);
        assertEquals(1L, ((Number) memberMap.get("rechargeCount")).longValue(),
                "Business overview rechargeCount must exclude ADMIN_DEDUCT");
        assertEquals(100.0, ((Number) memberMap.get("rechargePrincipal")).doubleValue(), 0.001,
                "Business overview rechargePrincipal must exclude ADMIN_DEDUCT");
        assertEquals(110.0, ((Number) memberMap.get("rechargeTotal")).doubleValue(), 0.001,
                "Business overview rechargeTotal must exclude ADMIN_DEDUCT");

        @SuppressWarnings("unchecked")
        Map<String, Object> dash = (Map<String, Object>) ReflectionTestUtils.invokeMethod(
                controller, "buildOperationalSummary",
                7, shop, java.time.LocalDate.of(2026, 11, 28), true);
        assertNotNull(dash);
        assertEquals(1L, ((Number) dash.get("todayMemberRechargeSuccessCount")).longValue(),
                "Dashboard recharge count must exclude ADMIN_DEDUCT");
        assertEquals(100.0, ((Number) dash.get("todayMemberRechargePrincipal")).doubleValue(), 0.001,
                "Dashboard recharge principal must exclude ADMIN_DEDUCT");
        assertEquals(110.0, ((Number) dash.get("todayMemberRechargeTotal")).doubleValue(), 0.001,
                "Dashboard recharge total must exclude ADMIN_DEDUCT");
    }

    // ==================== SC-02: Local-Only Deduction Ratio Split ====================

    @Test
    void sc02_deductBalanceLocalOnlyUsesLocalWalletRatioNotGlobalRatio() {
        AdminMemberController controller = new AdminMemberController();
        IUserService userService = mock(IUserService.class);
        IMemberRechargeService rechargeService = mock(IMemberRechargeService.class);
        IShopMemberWalletService walletService = mock(IShopMemberWalletService.class);
        AdminShopScopeGuard guard = mock(AdminShopScopeGuard.class);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 9);
        req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 2);

        when(guard.resolveTargetShopId(any(), any())).thenAnswer(inv -> {
            int[] holder = inv.getArgument(1);
            holder[0] = 2;
            return null;
        });

        // Global wallet: 100P / 100G (total 200)
        User u = new User();
        u.setId(10);
        u.setOpenid("oid-10");
        u.setPhone("13800138000");
        u.setPrincipal_balance(new BigDecimal("100.00"));
        u.setGift_balance(new BigDecimal("100.00"));
        u.setBalance(new BigDecimal("200.00"));
        when(userService.getUserByPhone("13800138000")).thenReturn(u);

        User afterUser = new User();
        afterUser.setId(10);
        afterUser.setPrincipal_balance(new BigDecimal("20.00"));
        afterUser.setGift_balance(new BigDecimal("100.00"));
        afterUser.setBalance(new BigDecimal("120.00"));
        when(userService.getById(10)).thenReturn(afterUser);

        // Local-only mode at Shop 2: local wallet has 100P / 0G
        when(walletService.isCrossShopBalanceEnabled(2)).thenReturn(false);
        when(walletService.getAvailableBalanceForShop(10, 2)).thenReturn(new BigDecimal("100.00"));
        ShopMemberWallet localWallet = ShopMemberWallet.builder()
                .id(2L).user_id(10).shop_id(2)
                .principal_balance(new BigDecimal("100.00"))
                .gift_balance(BigDecimal.ZERO.setScale(2))
                .total_recharge_principal(new BigDecimal("100.00"))
                .total_recharge_gift(BigDecimal.ZERO.setScale(2))
                .build();
        when(walletService.lockLocalWalletForUpdate(10, 2)).thenReturn(localWallet);

        // If controller mistakenly uses global 50/50 split (40P/40G), walletService rejects it!
        when(userService.debitWalletProportionalIfEnough(eq(10), eq(new BigDecimal("80.00"))))
                .thenReturn(new WalletDebitResult(10, new BigDecimal("40.00"), new BigDecimal("40.00")));
        when(userService.subtractBalanceSplitIfEnough(10, new BigDecimal("80.00"), new BigDecimal("0.00")))
                .thenReturn(true);
        when(walletService.deductBalanceSplitIfEnough(10, 2, new BigDecimal("80.00"), new BigDecimal("0.00")))
                .thenReturn(true);
        when(walletService.deductBalanceSplitIfEnough(10, 2, new BigDecimal("40.00"), new BigDecimal("40.00")))
                .thenReturn(false);

        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "memberRechargeService", rechargeService);
        ReflectionTestUtils.setField(controller, "shopMemberWalletService", walletService);
        ReflectionTestUtils.setField(controller, "adminShopScopeGuard", guard);
        ReflectionTestUtils.setField(controller, "httpServletRequest", req);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("phone", "13800138000");
        body.put("amount", "80.00");
        body.put("reason", "本地扣减");

        R res = assertDoesNotThrow(() -> controller.deductBalance(body),
                "Local-only deduct must split by local wallet (80P/0G) instead of failing with 409 WALLET_DEDUCT_FAILED");
        assertEquals(0, res.get("code"), "Expected success: " + res);
        assertEquals("ADMIN_DEDUCT", res.get("bizType"));
        assertEquals(0, new BigDecimal("80.00").compareTo(new BigDecimal(res.get("deductPrincipal").toString())));
        assertEquals(0, BigDecimal.ZERO.compareTo(new BigDecimal(res.get("deductGift").toString())));
        assertEquals(0, new BigDecimal("120.00").compareTo(new BigDecimal(res.get("newBalance").toString())));
        verify(walletService).lockLocalWalletForUpdate(10, 2);
        verify(userService).subtractBalanceSplitIfEnough(10, new BigDecimal("80.00"), new BigDecimal("0.00"));
        verify(walletService).deductBalanceSplitIfEnough(10, 2, new BigDecimal("80.00"), new BigDecimal("0.00"));
    }

    // ==================== SC-03: Cross-Shop Deduction & Clearing ====================

    @Test
    void sc03_deductBalanceCrossShopClearsFromSourceShopWallet() {
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        lenient().when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        MemberAssetCoordinator coordinator = new MemberAssetCoordinator(txManager);

        UserMapper userMapper = mock(UserMapper.class);
        ShopMemberWalletMapper walletMapper = mock(ShopMemberWalletMapper.class);
        MemberCrossShopClearingMapper clearingMapper = mock(MemberCrossShopClearingMapper.class);
        SystemConfigMapper systemConfigMapper = mock(SystemConfigMapper.class);
        IUserService userService = mock(IUserService.class);
        IMemberRechargeService rechargeService = mock(IMemberRechargeService.class);
        AdminShopScopeGuard guard = mock(AdminShopScopeGuard.class);

        // Cross-shop enabled by default (null config)
        when(systemConfigMapper.selectByShopAndKey(anyInt(), eq("member_balance_cross_shop_enabled"))).thenReturn(null);

        User u = new User();
        u.setId(10);
        u.setOpenid("oid-10");
        u.setPhone("13800138000");
        u.setPrincipal_balance(new BigDecimal("100.00"));
        u.setGift_balance(BigDecimal.ZERO.setScale(2));
        u.setBalance(new BigDecimal("100.00"));
        when(userService.getUserByPhone("13800138000")).thenReturn(u);
        when(userMapper.selectByIdForUpdate(10)).thenReturn(u);
        when(userService.debitWalletProportionalIfEnough(10, new BigDecimal("50.00")))
                .thenReturn(new WalletDebitResult(10, new BigDecimal("50.00"), BigDecimal.ZERO.setScale(2)));

        // User recharged at Shop 1 (100P/0G), has NO wallet at Shop 2
        ShopMemberWallet shop1Wallet = ShopMemberWallet.builder()
                .id(1L).user_id(10).shop_id(1)
                .principal_balance(new BigDecimal("100.00"))
                .gift_balance(BigDecimal.ZERO.setScale(2))
                .total_recharge_principal(new BigDecimal("100.00"))
                .total_recharge_gift(BigDecimal.ZERO.setScale(2))
                .build();
        when(walletMapper.selectByUserAndShopForUpdate(10, 2)).thenReturn(null);
        when(walletMapper.selectWalletsByUserForUpdate(10)).thenReturn(Collections.singletonList(shop1Wallet));
        when(walletMapper.subtractWalletSplitIfEnough(eq(1L), eq(new BigDecimal("50.00")), eq(new BigDecimal("0.00")), any()))
                .thenReturn(1);
        when(clearingMapper.insert(any(MemberCrossShopClearing.class))).thenReturn(1);

        ShopMemberWalletServiceImpl walletService = new ShopMemberWalletServiceImpl();
        ReflectionTestUtils.setField(walletService, "baseMapper", walletMapper);
        ReflectionTestUtils.setField(walletService, "userMapper", userMapper);
        ReflectionTestUtils.setField(walletService, "assetCoordinator", coordinator);
        ReflectionTestUtils.setField(walletService, "systemConfigMapper", systemConfigMapper);
        ReflectionTestUtils.setField(walletService, "systemConfigTableSupport", mock(SystemConfigTableSupport.class));
        ReflectionTestUtils.setField(walletService, "crossShopClearingMapper", clearingMapper);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 9);
        req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 2);
        when(guard.resolveTargetShopId(any(), any())).thenAnswer(inv -> {
            int[] holder = inv.getArgument(1);
            holder[0] = 2;
            return null;
        });

        AdminMemberController controller = new AdminMemberController();
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "memberRechargeService", rechargeService);
        ReflectionTestUtils.setField(controller, "shopMemberWalletService", walletService);
        ReflectionTestUtils.setField(controller, "adminShopScopeGuard", guard);
        ReflectionTestUtils.setField(controller, "httpServletRequest", req);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("phone", "13800138000");
        body.put("amount", "50.00");
        body.put("reason", "跨店人工扣减");

        R res = assertDoesNotThrow(() -> controller.deductBalance(body),
                "Cross-shop admin deduct must clear from Shop 1 wallet instead of throwing 409 WALLET_DEDUCT_FAILED");
        assertEquals(0, res.get("code"), "Expected success: " + res);
        assertEquals("ADMIN_DEDUCT", res.get("bizType"));
        verify(clearingMapper).insert(argThat(c ->
                Integer.valueOf(1).equals(c.getSource_shop_id())
                        && Integer.valueOf(2).equals(c.getConsume_shop_id())
                        && c.getTotal_amount().compareTo(new BigDecimal("50.00")) == 0));
    }

    // ==================== SC-04: Payment Method, Idempotency, Validation & AuditLog ====================

    @Test
    void sc04_manualRechargePaymentMethodIdempotencyValidationAndAuditLog() throws Exception {
        H2Harness h2 = new H2Harness();
        MemberRechargeServiceImpl realRechargeService = new MemberRechargeServiceImpl();
        ReflectionTestUtils.setField(realRechargeService, "baseMapper", h2.rechargeMapper);
        ReflectionTestUtils.setField(realRechargeService, "userMapper", h2.userMapper);

        IUserService userService = mock(IUserService.class);
        IShopMemberWalletService walletService = mock(IShopMemberWalletService.class);
        IShiftService shiftService = mock(IShiftService.class);
        AdminShopScopeGuard guard = mock(AdminShopScopeGuard.class);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 9);
        req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 7);

        when(guard.resolveTargetShopId(any(), any())).thenAnswer(inv -> {
            int[] holder = inv.getArgument(1);
            holder[0] = 7;
            return null;
        });

        User u = new User();
        u.setId(3);
        u.setOpenid("oid-3");
        u.setPhone("13800138000");
        u.setPrincipal_balance(BigDecimal.ZERO.setScale(2));
        u.setGift_balance(BigDecimal.ZERO.setScale(2));
        u.setBalance(BigDecimal.ZERO.setScale(2));

        User credited = new User();
        credited.setId(3);
        credited.setOpenid("oid-3");
        credited.setPhone("13800138000");
        credited.setPrincipal_balance(new BigDecimal("200.00"));
        credited.setGift_balance(new BigDecimal("10.00"));
        credited.setBalance(new BigDecimal("210.00"));

        when(userService.getUserByPhone("13800138000")).thenReturn(u);
        when(userService.addBalanceAndGift(eq(3), any(), any())).thenReturn(true);
        when(userService.getById(3)).thenReturn(credited);

        AdminMemberController controller = new AdminMemberController();
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "memberRechargeService", realRechargeService);
        ReflectionTestUtils.setField(controller, "shopMemberWalletService", walletService);
        ReflectionTestUtils.setField(controller, "shiftService", shiftService);
        ReflectionTestUtils.setField(controller, "adminShopScopeGuard", guard);
        ReflectionTestUtils.setField(controller, "httpServletRequest", req);

        // 1) @AuditLog target fix
        Method rechargeMethod = AdminMemberController.class.getMethod("recharge", Map.class);
        AuditLog rechargeAudit = rechargeMethod.getAnnotation(AuditLog.class);
        assertNotNull(rechargeAudit);
        assertEquals("#p0['phone']", rechargeAudit.target(), "recharge @AuditLog target must reference phone");

        Method deductMethod = AdminMemberController.class.getMethod("deductBalance", Map.class);
        AuditLog deductAudit = deductMethod.getAnnotation(AuditLog.class);
        assertNotNull(deductAudit);
        assertEquals("#p0['phone']", deductAudit.target(), "deductBalance @AuditLog target must reference phone");

        // 2) Negative gift / invalid payment_method / >50000 / NaN rejected
        Map<String, Object> badGift = new LinkedHashMap<>();
        badGift.put("phone", "13800138000");
        badGift.put("amount", "100");
        badGift.put("gift_amount", "-10");
        assertNotEquals(0, controller.recharge(badGift).get("code"), "Negative gift_amount must be rejected");

        Map<String, Object> badPay = new LinkedHashMap<>();
        badPay.put("phone", "13800138000");
        badPay.put("amount", "100");
        badPay.put("payment_method", "CRYPTO");
        assertNotEquals(0, controller.recharge(badPay).get("code"), "Invalid payment_method must be rejected");

        Map<String, Object> overMax = new LinkedHashMap<>();
        overMax.put("phone", "13800138000");
        overMax.put("amount", "50001");
        assertNotEquals(0, controller.recharge(overMax).get("code"), "Amount > 50000 must be rejected");

        Map<String, Object> nanBody = new LinkedHashMap<>();
        nanBody.put("phone", "13800138000");
        nanBody.put("amount", Double.NaN);
        R nanRes = assertDoesNotThrow(() -> controller.recharge(nanBody));
        assertNotEquals(0, nanRes.get("code"), "NaN amount must be rejected");

        // 3) First valid recharge with payment_method=CASH & idempotency_key=k1
        Map<String, Object> valid = new LinkedHashMap<>();
        valid.put("phone", "13800138000");
        valid.put("amount", "200.00");
        valid.put("gift_amount", "10.00");
        valid.put("payment_method", "CASH");
        valid.put("idempotency_key", "wi145-k1");
        valid.put("remark", "柜台现金充值");

        R first = controller.recharge(valid);
        assertEquals(0, first.get("code"), "First recharge should succeed: " + first);
        assertNotNull(first.get("rechargeId"), "Response must include rechargeId");
        assertEquals("RECHARGE", first.get("bizType"));
        assertEquals("CASH", first.get("paymentMethod"));
        assertEquals(Boolean.FALSE, first.get("idempotentReplay"));
        assertEquals(0, new BigDecimal("210.00").compareTo(new BigDecimal(first.get("newBalance").toString())));
        assertEquals(0, new BigDecimal("200.00").compareTo(new BigDecimal(first.get("principalBalance").toString())));
        assertEquals(0, new BigDecimal("10.00").compareTo(new BigDecimal(first.get("giftBalance").toString())));

        // 4) Identical replay -> idempotentReplay=true without double-crediting
        R replay = controller.recharge(valid);
        assertEquals(0, replay.get("code"));
        assertEquals(Boolean.TRUE, replay.get("idempotentReplay"));
        assertEquals(first.get("rechargeId"), replay.get("rechargeId"));
        verify(userService, times(1)).addBalanceAndGift(eq(3), eq(new BigDecimal("200.00")), eq(new BigDecimal("10.00")));
        verify(walletService, times(1)).addBalance(eq(3), eq(7), eq(new BigDecimal("200.00")), eq(new BigDecimal("10.00")));

        // 5) Conflicting payload with same idempotency_key -> 409 IDEMPOTENCY_CONFLICT
        Map<String, Object> conflict = new LinkedHashMap<>(valid);
        conflict.put("amount", "300.00");
        ApiException ex = assertThrows(ApiException.class, () -> controller.recharge(conflict));
        assertEquals(409, ex.getHttpStatus());
        assertEquals("IDEMPOTENCY_CONFLICT", ex.getErrorCode());

        // 6) OwnershipChainChangedException translates to 409 MEMBER_MERGE_CHAIN_CHANGED
        Map<String, Object> raceReq = new LinkedHashMap<>();
        raceReq.put("phone", "13800138000");
        raceReq.put("amount", "100.00");
        raceReq.put("idempotency_key", "wi145-race-1");
        doThrow(new MemberAssetCoordinator.OwnershipChainChangedException("chain changed"))
                .when(walletService).addBalance(eq(3), eq(7), eq(new BigDecimal("100.00")), eq(new BigDecimal("0.00")));
        ApiException raceEx = assertThrows(ApiException.class, () -> controller.recharge(raceReq));
        assertEquals(409, raceEx.getHttpStatus());
        assertEquals("MEMBER_MERGE_CHAIN_CHANGED", raceEx.getErrorCode());
    }

    @Test
    void sc03_deductBalanceIdempotencyReplayAndConflict() throws Exception {
        H2Harness h2 = new H2Harness();
        MemberRechargeServiceImpl realRechargeService = new MemberRechargeServiceImpl();
        ReflectionTestUtils.setField(realRechargeService, "baseMapper", h2.rechargeMapper);

        IUserService userService = mock(IUserService.class);
        IShopMemberWalletService walletService = mock(IShopMemberWalletService.class);
        AdminShopScopeGuard guard = mock(AdminShopScopeGuard.class);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 9);
        req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 1);

        when(guard.resolveTargetShopId(any(), any())).thenAnswer(inv -> {
            int[] holder = inv.getArgument(1);
            holder[0] = 1;
            return null;
        });

        User u = new User();
        u.setId(10);
        u.setOpenid("oid-10");
        u.setPrincipal_balance(new BigDecimal("100.00"));
        u.setGift_balance(BigDecimal.ZERO.setScale(2));
        u.setBalance(new BigDecimal("100.00"));
        when(userService.getUserByPhone("13800138000")).thenReturn(u);

        User after = new User();
        after.setId(10);
        after.setPrincipal_balance(new BigDecimal("60.00"));
        after.setGift_balance(BigDecimal.ZERO.setScale(2));
        after.setBalance(new BigDecimal("60.00"));
        when(userService.getById(10)).thenReturn(after);

        when(walletService.isCrossShopBalanceEnabled(1)).thenReturn(true);
        when(userService.debitWalletProportionalIfEnough(10, new BigDecimal("40.00")))
                .thenReturn(new WalletDebitResult(10, new BigDecimal("40.00"), BigDecimal.ZERO.setScale(2)));
        when(walletService.deductBalanceForAdmin(eq(10), eq(1), eq(new BigDecimal("40.00")), eq(new BigDecimal("0.00")), anyString()))
                .thenReturn(true);

        AdminMemberController controller = new AdminMemberController();
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "memberRechargeService", realRechargeService);
        ReflectionTestUtils.setField(controller, "shopMemberWalletService", walletService);
        ReflectionTestUtils.setField(controller, "adminShopScopeGuard", guard);
        ReflectionTestUtils.setField(controller, "httpServletRequest", req);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("phone", "13800138000");
        body.put("amount", "40.00");
        body.put("reason", "人工退差");
        body.put("idempotency_key", "wi145-ded-1");

        R first = controller.deductBalance(body);
        assertEquals(0, first.get("code"));
        assertEquals(Boolean.FALSE, first.get("idempotentReplay"));
        assertEquals("ADMIN_DEDUCT", first.get("bizType"));
        assertNotNull(first.get("rechargeId"));

        R replay = controller.deductBalance(body);
        assertEquals(0, replay.get("code"));
        assertEquals(Boolean.TRUE, replay.get("idempotentReplay"));
        assertEquals(first.get("rechargeId"), replay.get("rechargeId"));
        verify(userService, times(1)).debitWalletProportionalIfEnough(10, new BigDecimal("40.00"));

        Map<String, Object> conflict = new LinkedHashMap<>(body);
        conflict.put("amount", "45.00");
        ApiException ex = assertThrows(ApiException.class, () -> controller.deductBalance(conflict));
        assertEquals(409, ex.getHttpStatus());
        assertEquals("IDEMPOTENCY_CONFLICT", ex.getErrorCode());
    }

    // ==================== SC-05: Query List Date, Merged Member, Isolation, Name, Summary ====================

    @Test
    void sc05_rechargeListFixesDateStartMergedPhoneScopeLeakNameAndSummary() throws Exception {
        H2Harness h2 = new H2Harness();
        // Primary user 10 (current openid="primary_oid", merged secondary had "secondary_oid")
        h2.jdbc.update("INSERT INTO t_user(id,openid,phone,name,balance,principal_balance,gift_balance) "
                + "VALUES (10,'primary_oid','13800138000','张三',100.00,100.00,0.00)");

        Timestamp t1 = Timestamp.valueOf("2026-11-28 10:00:00");
        Timestamp t2 = Timestamp.valueOf("2026-11-28 11:00:00");
        Timestamp t3 = Timestamp.valueOf("2026-11-28 12:00:00");

        // Row 1: merged secondary openid row, user_id already transferred to 10, Shop 1, RECHARGE CASH
        h2.jdbc.update("INSERT INTO t_member_recharge(user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time,created_at,remark) "
                + "VALUES (10,'secondary_oid',1,'admin','RECHARGE','CASH','success',100.00,10.00,110.00,?,?,'现金充值')", t1, t1);
        // Row 2: Shop 1 ADMIN_DEDUCT
        h2.jdbc.update("INSERT INTO t_member_recharge(user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time,created_at,remark) "
                + "VALUES (10,'primary_oid',1,'admin','ADMIN_DEDUCT',NULL,'success',-30.00,0.00,-30.00,?,?,'扣减')", t2, t2);
        // Row 3: Legacy shop_id=NULL admin row (must NOT leak to scoped Shop 1)
        h2.jdbc.update("INSERT INTO t_member_recharge(user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time,created_at,remark) "
                + "VALUES (10,'primary_oid',NULL,'admin','RECHARGE','OTHER','success',500.00,0.00,500.00,?,?,'总部历史')", t3, t3);

        MemberRechargeServiceImpl realRechargeService = new MemberRechargeServiceImpl();
        ReflectionTestUtils.setField(realRechargeService, "baseMapper", h2.rechargeMapper);
        ReflectionTestUtils.setField(realRechargeService, "userMapper", h2.userMapper);

        IUserService userService = mock(IUserService.class);
        User primary = new User();
        primary.setId(10);
        primary.setOpenid("primary_oid");
        primary.setPhone("13800138000");
        primary.setName("张三");
        when(userService.getUserByPhone("13800138000")).thenReturn(primary);

        AdminShopScopeGuard guard = mock(AdminShopScopeGuard.class);
        when(guard.resolveTargetShopId(eq(1), any())).thenAnswer(inv -> {
            int[] holder = inv.getArgument(1);
            holder[0] = 1;
            return null;
        });

        AdminMemberController controller = new AdminMemberController();
        ReflectionTestUtils.setField(controller, "memberRechargeService", realRechargeService);
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "adminShopScopeGuard", guard);
        ReflectionTestUtils.setField(controller, "httpServletRequest", new MockHttpServletRequest());

        R res = controller.rechargeList(
                "13800138000", null, null, null, null, null, null,
                1, false,
                "2026-11-28", "2026-11-28",
                null, null,
                null, null, null, null,
                "created_at", "desc", 1, 20);

        assertEquals(0, res.get("code"), "rechargeList should succeed: " + res);
        @SuppressWarnings("unchecked")
        List<MemberRecharge> list = (List<MemberRecharge>) res.get("list");
        assertNotNull(list);
        assertEquals(2, list.size(),
                "Date-only start (00:00:00) + merged user_id lookup + no shop_id IS NULL leak must return exactly 2 rows, got " + list.size());

        // Check phone and name populated via wire JSON view
        @SuppressWarnings("unchecked")
        Map<String, Object> firstRowMap = JSON.convertValue(list.get(0), Map.class);
        assertEquals("13800138000", firstRowMap.get("phone"));
        assertEquals("张三", firstRowMap.get("name"), "attachMemberPhones must also populate member name");

        // Check summary map
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) res.get("summary");
        assertNotNull(summary, "rechargeList response must include filtered summary");
        assertEquals(1L, ((Number) summary.get("successCount")).longValue());
        assertEquals(0, new BigDecimal("100.00").compareTo(new BigDecimal(summary.get("principalTotal").toString())));
        assertEquals(0, new BigDecimal("10.00").compareTo(new BigDecimal(summary.get("giftTotal").toString())));
        assertEquals(0, new BigDecimal("110.00").compareTo(new BigDecimal(summary.get("creditedTotal").toString())));
        assertEquals(1L, ((Number) summary.get("deductCount")).longValue());
        assertEquals(0, new BigDecimal("30.00").compareTo(new BigDecimal(summary.get("deductTotal").toString())));

        // Verify bizType & paymentMethod query params via MockMvc
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        MvcResult mvcResult = mvc.perform(get("/admin/member/recharge/list")
                        .param("shopId", "1")
                        .param("bizType", "RECHARGE")
                        .param("paymentMethod", "CASH")
                        .param("payTimeStart", "2026-11-28")
                        .param("payTimeEnd", "2026-11-28"))
                .andExpect(status().isOk())
                .andReturn();
        @SuppressWarnings("unchecked")
        Map<String, Object> filtered = JSON.readValue(mvcResult.getResponse().getContentAsString(), Map.class);
        @SuppressWarnings("unchecked")
        List<?> filteredList = (List<?>) filtered.get("list");
        assertEquals(1, filteredList.size(), "bizType=RECHARGE & paymentMethod=CASH must return only 1 row");
    }

    // ==================== SC-06: NaN/Infinity, FAIL/CLOSED Cancel, Dead Legacy Removal, History Projection ====================

    @Test
    void sc06_nonFiniteRejectionFailClosedCancelLegacyRemovedAndHistoryProjection() throws Exception {
        // 1) Legacy vulnerable handleWechatMemberRechargePaymentNotify must be absent from OrderController
        for (Method m : OrderController.class.getDeclaredMethods()) {
            assertNotEquals("handleWechatMemberRechargePaymentNotify", m.getName(),
                    "Vulnerable legacy handleWechatMemberRechargePaymentNotify must be removed from OrderController");
        }

        // 2) PaymentFacadeService.memberRechargeWechat rejects NaN / Infinity cleanly (no NumberFormatException)
        PaymentFacadeService facade = new PaymentFacadeService();
        IUserService userService = mock(IUserService.class);
        User u = new User();
        u.setId(10);
        u.setOpenid("oid-10");
        when(userService.getUserByOpenid("oid-10")).thenReturn(u);
        ReflectionTestUtils.setField(facade, "userService", userService);

        Map<String, String> nanReq = new HashMap<>();
        nanReq.put("openid", "oid-10");
        nanReq.put("amount", "NaN");
        R facadeNan = assertDoesNotThrow(() -> facade.memberRechargeWechat(nanReq, new MockHttpServletRequest()),
                "PaymentFacadeService must reject NaN with business R.error, not uncaught NumberFormatException");
        assertNotEquals(0, facadeNan.get("code"));

        Map<String, String> nanGiftReq = new HashMap<>();
        nanGiftReq.put("openid", "oid-10");
        nanGiftReq.put("amount", "100");
        nanGiftReq.put("gift_amount", "NaN");
        R facadeNanGift = assertDoesNotThrow(() -> facade.memberRechargeWechat(nanGiftReq, new MockHttpServletRequest()),
                "PaymentFacadeService must reject NaN gift_amount with business R.error");
        assertNotEquals(0, facadeNanGift.get("code"));

        // 3) OrderController.paymentMemberRechargeWechat rejects NaN / Infinity cleanly
        OrderController orderController = new OrderController();
        ReflectionTestUtils.setField(orderController, "userService", userService);
        R ocNan = assertDoesNotThrow(() -> orderController.paymentMemberRechargeWechat(nanReq, new MockHttpServletRequest()));
        assertNotEquals(0, ocNan.get("code"), "OrderController.paymentMemberRechargeWechat must reject NaN");

        // 4) WechatPaymentNotifyHandler.handleFailOrClosed cancels pending RCH* rows (without touching success rows)
        H2Harness h2 = new H2Harness();
        h2.jdbc.update("INSERT INTO t_member_recharge(id,user_id,openid,order_no,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount) "
                + "VALUES (1,10,'oid-10','RCH202611280001',1,'wechat','RECHARGE','WECHAT','pending',100.00,0.00,100.00)");
        h2.jdbc.update("INSERT INTO t_member_recharge(id,user_id,openid,order_no,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount) "
                + "VALUES (2,10,'oid-10','RCH202611280002',1,'wechat','RECHARGE','WECHAT','success',100.00,0.00,100.00)");

        MemberRechargeServiceImpl realRechargeService = new MemberRechargeServiceImpl();
        ReflectionTestUtils.setField(realRechargeService, "baseMapper", h2.rechargeMapper);

        Field mrField = findField(WechatPaymentNotifyHandler.class, "memberRechargeService");
        assertNotNull(mrField, "WechatPaymentNotifyHandler must have memberRechargeService field to close pending RCH*");

        WechatPaymentNotifyHandler notifyHandler = new WechatPaymentNotifyHandler();
        WechatMerchantKeyStore keyStore = mock(WechatMerchantKeyStore.class);
        WechatJsapiPaymentService jsapi = mock(WechatJsapiPaymentService.class);
        String key = "01234567890123456789012345678901";
        String nonce = "012345678901";
        String aad = "wi145";

        WechatMerchantKeyStore.NotifyContext ctx = new WechatMerchantKeyStore.NotifyContext();
        ctx.signatureValid = true;
        ctx.apiV3KeyCandidates.add(key);
        when(keyStore.resolveNotifyContext(any(), any())).thenReturn(ctx);

        ReflectionTestUtils.setField(notifyHandler, "merchantKeyStore", keyStore);
        ReflectionTestUtils.setField(notifyHandler, "objectMapper", JSON);
        ReflectionTestUtils.setField(notifyHandler, "jsapiPaymentService", jsapi);
        ReflectionTestUtils.setField(notifyHandler, "userCouponMapper", mock(UserCouponMapper.class));
        ReflectionTestUtils.setField(notifyHandler, "memberRechargeService", realRechargeService);

        sendClosedCallback(notifyHandler, key, nonce, aad, "RCH202611280001");
        sendClosedCallback(notifyHandler, key, nonce, aad, "RCH202611280002");

        assertEquals("cancelled",
                h2.jdbc.queryForObject("SELECT status FROM t_member_recharge WHERE order_no='RCH202611280001'", String.class),
                "Pending RCH* must transition to cancelled on TRANSACTION.CLOSED");
        assertEquals("success",
                h2.jdbc.queryForObject("SELECT status FROM t_member_recharge WHERE order_no='RCH202611280002'", String.class),
                "Already succeeded RCH* must remain success on late TRANSACTION.CLOSED");

        // 5) pageAuthorizedHistory must project biz_type, payment_method, remark
        h2.jdbc.update("UPDATE t_member_recharge SET remark='测试备注' WHERE order_no='RCH202611280002'");
        MemberAssetAccess access = mock(MemberAssetAccess.class);
        when(access.requireOwner("oid-10")).thenReturn(10);
        ReflectionTestUtils.setField(realRechargeService, "memberAssets", access);

        IPage<MemberRecharge> hist = realRechargeService.pageAuthorizedHistory("oid-10", 1, 10, "success");
        assertEquals(1, hist.getRecords().size());
        @SuppressWarnings("unchecked")
        Map<String, Object> histRow = JSON.convertValue(hist.getRecords().get(0), Map.class);
        assertEquals("RECHARGE", histRow.get("biz_type"), "pageAuthorizedHistory must project biz_type");
        assertEquals("WECHAT", histRow.get("payment_method"), "pageAuthorizedHistory must project payment_method");
        assertEquals("测试备注", histRow.get("remark"), "pageAuthorizedHistory must project remark");
    }

    private static void sendClosedCallback(WechatPaymentNotifyHandler handler, String key, String nonce, String aad, String outTradeNo)
            throws Exception {
        Map<String, Object> plain = new LinkedHashMap<>();
        plain.put("out_trade_no", outTradeNo);
        plain.put("trade_state", "CLOSED");

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,
                new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES"),
                new GCMParameterSpec(128, nonce.getBytes(StandardCharsets.UTF_8)));
        cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));

        Map<String, Object> resource = new LinkedHashMap<>();
        resource.put("algorithm", "AEAD_AES_256_GCM");
        resource.put("nonce", nonce);
        resource.put("associated_data", aad);
        resource.put("ciphertext", Base64.getEncoder().encodeToString(cipher.doFinal(JSON.writeValueAsBytes(plain))));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", "notify-close-" + outTradeNo);
        body.put("event_type", "TRANSACTION.CLOSED");
        body.put("resource_type", "encrypt-resource");
        body.put("resource", resource);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setContent(JSON.writeValueAsBytes(body));
        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.handle(request, response);
        assertTrue(response.getContentAsString().contains("SUCCESS"));
    }

    // ==================== Cycle 2 Hardening: Real H2 Transactional & V214 Backfill Tests ====================

    @Test
    void medium6_realH2TransactionalIdempotencyRollbackReplayCrossShopAndCrossBizConflict() throws Exception {
        H2Harness h2 = new H2Harness();
        MemberAssetCoordinator coordinator = new MemberAssetCoordinator(h2.tx);

        h2.jdbc.update("INSERT INTO t_user(id,openid,phone,name,balance,principal_balance,gift_balance) "
                + "VALUES (10,'oid-10','13800138000','张三',0.00,0.00,0.00)");

        com.lanf.service.impl.IUserServiceImpl realUserService = new com.lanf.service.impl.IUserServiceImpl();
        ReflectionTestUtils.setField(realUserService, "baseMapper", h2.userMapper);
        ReflectionTestUtils.setField(realUserService, "UserMapper", h2.userMapper);
        ReflectionTestUtils.setField(realUserService, "assetCoordinator", coordinator);

        SystemConfigMapper cfgMapper = mock(SystemConfigMapper.class);
        when(cfgMapper.selectByShopAndKey(anyInt(), eq("member_balance_cross_shop_enabled"))).thenReturn(null);

        ShopMemberWalletServiceImpl realWalletService = new ShopMemberWalletServiceImpl();
        ReflectionTestUtils.setField(realWalletService, "baseMapper", h2.walletMapper);
        ReflectionTestUtils.setField(realWalletService, "userMapper", h2.userMapper);
        ReflectionTestUtils.setField(realWalletService, "assetCoordinator", coordinator);
        ReflectionTestUtils.setField(realWalletService, "systemConfigMapper", cfgMapper);
        ReflectionTestUtils.setField(realWalletService, "crossShopClearingMapper", h2.clearingMapper);

        MemberRechargeServiceImpl realRechargeService = new MemberRechargeServiceImpl();
        ReflectionTestUtils.setField(realRechargeService, "baseMapper", h2.rechargeMapper);
        ReflectionTestUtils.setField(realRechargeService, "userMapper", h2.userMapper);
        ReflectionTestUtils.setField(realRechargeService, "assetCoordinator", coordinator);
        ReflectionTestUtils.setField(realRechargeService, "userService", realUserService);
        ReflectionTestUtils.setField(realRechargeService, "shopMemberWalletService", realWalletService);

        AdminShopScopeGuard guard = mock(AdminShopScopeGuard.class);
        when(guard.resolveTargetShopId(any(), any())).thenAnswer(inv -> {
            Integer reqShop = inv.getArgument(0);
            int[] holder = inv.getArgument(1);
            holder[0] = reqShop != null ? reqShop : 1;
            return null;
        });

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 9);

        AdminMemberController controller = new AdminMemberController();
        ReflectionTestUtils.setField(controller, "assetCoordinator", coordinator);
        ReflectionTestUtils.setField(controller, "userService", realUserService);
        ReflectionTestUtils.setField(controller, "memberRechargeService", realRechargeService);
        ReflectionTestUtils.setField(controller, "shopMemberWalletService", realWalletService);
        ReflectionTestUtils.setField(controller, "adminShopScopeGuard", guard);
        ReflectionTestUtils.setField(controller, "httpServletRequest", req);

        // 1) Initial recharge with idempotency_key commits across all 3 tables
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("phone", "13800138000");
        body.put("amount", "200.00");
        body.put("gift_amount", "10.00");
        body.put("payment_method", "CASH");
        body.put("idempotency_key", "tx-idem-001");
        body.put("shop_id", 1);

        R first = controller.recharge(body);
        assertEquals(0, first.get("code"));
        assertEquals(Boolean.FALSE, first.get("idempotentReplay"));
        assertEquals(0, new BigDecimal("210.00").compareTo(
                h2.jdbc.queryForObject("SELECT balance FROM t_user WHERE id=10", BigDecimal.class)));

        // 2) Simulated concurrent DuplicateKeyException race: spy bypasses initial lookup so insert hits real H2 UNIQUE constraint,
        //    outer transaction MUST roll back the duplicate balance credit AND replay idempotently!
        MemberRechargeServiceImpl raceSpy = spy(realRechargeService);
        doReturn(null).doCallRealMethod().when(raceSpy).findByIdempotencyKey("tx-idem-001");
        ReflectionTestUtils.setField(controller, "memberRechargeService", raceSpy);

        R raceReplay = controller.recharge(body);
        assertEquals(0, raceReplay.get("code"), "Concurrent identical idempotency key must replay cleanly after rollback");
        assertEquals(Boolean.TRUE, raceReplay.get("idempotentReplay"));
        assertEquals(first.get("rechargeId"), raceReplay.get("rechargeId"));
        assertEquals(0, new BigDecimal("210.00").compareTo(
                h2.jdbc.queryForObject("SELECT balance FROM t_user WHERE id=10", BigDecimal.class)),
                "Rolled-back concurrent retry must NOT double-credit t_user.balance");
        assertEquals(0, new BigDecimal("200.00").compareTo(
                h2.jdbc.queryForObject("SELECT principal_balance FROM t_shop_member_wallet WHERE user_id=10 AND shop_id=1", BigDecimal.class)),
                "Rolled-back concurrent retry must NOT double-credit t_shop_member_wallet");

        // Restore real service for conflict checks
        ReflectionTestUtils.setField(controller, "memberRechargeService", realRechargeService);

        // 3) Cross-shop idempotency_key conflict (Shop 2 vs Shop 1) -> 409 IDEMPOTENCY_CONFLICT
        Map<String, Object> otherShop = new LinkedHashMap<>(body);
        otherShop.put("shop_id", 2);
        ApiException shopConflict = assertThrows(ApiException.class, () -> controller.recharge(otherShop));
        assertEquals(409, shopConflict.getHttpStatus());
        assertEquals("IDEMPOTENCY_CONFLICT", shopConflict.getErrorCode());

        // 4) Cross-bizType idempotency_key conflict (RECHARGE key reused on ADMIN_DEDUCT) -> 409 IDEMPOTENCY_CONFLICT
        Map<String, Object> deductWithRechargeKey = new LinkedHashMap<>();
        deductWithRechargeKey.put("phone", "13800138000");
        deductWithRechargeKey.put("amount", "210.00");
        deductWithRechargeKey.put("reason", "冲突测试");
        deductWithRechargeKey.put("idempotency_key", "tx-idem-001");
        deductWithRechargeKey.put("shop_id", 1);
        ApiException bizConflict = assertThrows(ApiException.class, () -> controller.deductBalance(deductWithRechargeKey));
        assertEquals(409, bizConflict.getHttpStatus());
        assertEquals("IDEMPOTENCY_CONFLICT", bizConflict.getErrorCode());
    }

    @Test
    void medium6_realH2OwnershipChainChangedRetriesAndTranslatesTo409() throws Exception {
        H2Harness h2 = new H2Harness();
        MemberAssetCoordinator coordinator = new MemberAssetCoordinator(h2.tx);
        h2.jdbc.update("INSERT INTO t_user(id,openid,phone,name,balance,principal_balance,gift_balance) "
                + "VALUES (10,'oid-10','13800138000','张三',0.00,0.00,0.00)");

        com.lanf.service.impl.IUserServiceImpl realUserService = new com.lanf.service.impl.IUserServiceImpl();
        ReflectionTestUtils.setField(realUserService, "baseMapper", h2.userMapper);
        ReflectionTestUtils.setField(realUserService, "UserMapper", h2.userMapper);
        ReflectionTestUtils.setField(realUserService, "assetCoordinator", coordinator);

        IShopMemberWalletService flakyWallet = mock(IShopMemberWalletService.class);
        MemberRechargeServiceImpl realRechargeService = new MemberRechargeServiceImpl();
        ReflectionTestUtils.setField(realRechargeService, "baseMapper", h2.rechargeMapper);

        AdminShopScopeGuard guard = mock(AdminShopScopeGuard.class);
        when(guard.resolveTargetShopId(any(), any())).thenAnswer(inv -> {
            int[] holder = inv.getArgument(1);
            holder[0] = 1;
            return null;
        });

        AdminMemberController controller = new AdminMemberController();
        ReflectionTestUtils.setField(controller, "assetCoordinator", coordinator);
        ReflectionTestUtils.setField(controller, "userService", realUserService);
        ReflectionTestUtils.setField(controller, "memberRechargeService", realRechargeService);
        ReflectionTestUtils.setField(controller, "shopMemberWalletService", flakyWallet);
        ReflectionTestUtils.setField(controller, "adminShopScopeGuard", guard);
        ReflectionTestUtils.setField(controller, "httpServletRequest", new MockHttpServletRequest());

        // Case A: transient OwnershipChainChangedException on attempt 1 rolls back and succeeds on attempt 2
        doThrow(new MemberAssetCoordinator.OwnershipChainChangedException("transient merge"))
                .doNothing()
                .when(flakyWallet).addBalance(eq(10), eq(1), eq(new BigDecimal("100.00")), eq(new BigDecimal("0.00")));
        Map<String, Object> retryBody = new LinkedHashMap<>();
        retryBody.put("phone", "13800138000");
        retryBody.put("amount", "100.00");
        retryBody.put("idempotency_key", "retry-ok-1");
        R ok = controller.recharge(retryBody);
        assertEquals(0, ok.get("code"));
        assertEquals(0, new BigDecimal("100.00").compareTo(
                h2.jdbc.queryForObject("SELECT balance FROM t_user WHERE id=10", BigDecimal.class)),
                "Attempt 1 rollback + attempt 2 commit must credit exactly 100.00");

        // Case B: persistent OwnershipChainChangedException exhausts retries -> 409 MEMBER_MERGE_CHAIN_CHANGED, zero partial writes
        doThrow(new MemberAssetCoordinator.OwnershipChainChangedException("persistent merge"))
                .when(flakyWallet).addBalance(eq(10), eq(1), eq(new BigDecimal("50.00")), eq(new BigDecimal("0.00")));
        Map<String, Object> failBody = new LinkedHashMap<>();
        failBody.put("phone", "13800138000");
        failBody.put("amount", "50.00");
        failBody.put("idempotency_key", "retry-fail-1");
        ApiException exhausted = assertThrows(ApiException.class, () -> controller.recharge(failBody));
        assertEquals(409, exhausted.getHttpStatus());
        assertEquals("MEMBER_MERGE_CHAIN_CHANGED", exhausted.getErrorCode());
        assertEquals(0, new BigDecimal("100.00").compareTo(
                h2.jdbc.queryForObject("SELECT balance FROM t_user WHERE id=10", BigDecimal.class)),
                "Exhausted retries must leave t_user.balance untouched at 100.00");
    }

    @Test
    void medium6_realH2PartialLocalPlusCrossShopDeductWritesClearingAndConservesBalances() throws Exception {
        H2Harness h2 = new H2Harness();
        MemberAssetCoordinator coordinator = new MemberAssetCoordinator(h2.tx);

        // User 10: global 130P/0G; Shop 1 wallet 100P/0G, Shop 2 wallet 30P/0G
        h2.jdbc.update("INSERT INTO t_user(id,openid,phone,name,balance,principal_balance,gift_balance) "
                + "VALUES (10,'oid-10','13800138000','张三',130.00,130.00,0.00)");
        h2.jdbc.update("INSERT INTO t_shop_member_wallet(id,user_id,shop_id,principal_balance,gift_balance,total_recharge_principal,total_recharge_gift) "
                + "VALUES (1,10,1,100.00,0.00,100.00,0.00)");
        h2.jdbc.update("INSERT INTO t_shop_member_wallet(id,user_id,shop_id,principal_balance,gift_balance,total_recharge_principal,total_recharge_gift) "
                + "VALUES (2,10,2,30.00,0.00,30.00,0.00)");

        com.lanf.service.impl.IUserServiceImpl realUserService = new com.lanf.service.impl.IUserServiceImpl();
        ReflectionTestUtils.setField(realUserService, "baseMapper", h2.userMapper);
        ReflectionTestUtils.setField(realUserService, "UserMapper", h2.userMapper);
        ReflectionTestUtils.setField(realUserService, "assetCoordinator", coordinator);

        SystemConfigMapper cfgMapper = mock(SystemConfigMapper.class);
        when(cfgMapper.selectByShopAndKey(anyInt(), eq("member_balance_cross_shop_enabled"))).thenReturn(null);

        ShopMemberWalletServiceImpl realWalletService = new ShopMemberWalletServiceImpl();
        ReflectionTestUtils.setField(realWalletService, "baseMapper", h2.walletMapper);
        ReflectionTestUtils.setField(realWalletService, "userMapper", h2.userMapper);
        ReflectionTestUtils.setField(realWalletService, "assetCoordinator", coordinator);
        ReflectionTestUtils.setField(realWalletService, "systemConfigMapper", cfgMapper);
        ReflectionTestUtils.setField(realWalletService, "crossShopClearingMapper", h2.clearingMapper);

        MemberRechargeServiceImpl realRechargeService = new MemberRechargeServiceImpl();
        ReflectionTestUtils.setField(realRechargeService, "baseMapper", h2.rechargeMapper);

        AdminShopScopeGuard guard = mock(AdminShopScopeGuard.class);
        when(guard.resolveTargetShopId(any(), any())).thenAnswer(inv -> {
            int[] holder = inv.getArgument(1);
            holder[0] = 2;
            return null;
        });
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 9);

        AdminMemberController controller = new AdminMemberController();
        ReflectionTestUtils.setField(controller, "assetCoordinator", coordinator);
        ReflectionTestUtils.setField(controller, "userService", realUserService);
        ReflectionTestUtils.setField(controller, "memberRechargeService", realRechargeService);
        ReflectionTestUtils.setField(controller, "shopMemberWalletService", realWalletService);
        ReflectionTestUtils.setField(controller, "adminShopScopeGuard", guard);
        ReflectionTestUtils.setField(controller, "httpServletRequest", req);

        // Deduct 80.00 at Shop 2 -> takes 30.00 from Shop 2 (local) + 50.00 from Shop 1 (cross-shop clearing)
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("phone", "13800138000");
        body.put("amount", "80.00");
        body.put("reason", "跨店混合扣减");
        body.put("idempotency_key", "cross-ded-80");

        R res = controller.deductBalance(body);
        assertEquals(0, res.get("code"), "Cross-shop partial-local deduct should succeed: " + res);
        assertEquals("ADMIN_DEDUCT", res.get("bizType"));
        assertEquals(0, new BigDecimal("50.00").compareTo(new BigDecimal(res.get("newBalance").toString())));

        assertEquals(0, new BigDecimal("50.00").compareTo(
                h2.jdbc.queryForObject("SELECT balance FROM t_user WHERE id=10", BigDecimal.class)));
        assertEquals(0, BigDecimal.ZERO.compareTo(
                h2.jdbc.queryForObject("SELECT principal_balance FROM t_shop_member_wallet WHERE shop_id=2", BigDecimal.class)));
        assertEquals(0, new BigDecimal("50.00").compareTo(
                h2.jdbc.queryForObject("SELECT principal_balance FROM t_shop_member_wallet WHERE shop_id=1", BigDecimal.class)));

        Integer clearingCount = h2.jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_member_cross_shop_clearing WHERE source_shop_id=1 AND consume_shop_id=2 AND total_amount=50.00",
                Integer.class);
        assertEquals(Integer.valueOf(1), clearingCount, "Exactly one 50.00 cross-shop clearing row must be recorded");

        String savedBizType = h2.jdbc.queryForObject(
                "SELECT biz_type FROM t_member_recharge WHERE idempotency_key='cross-ded-80'", String.class);
        assertEquals("ADMIN_DEDUCT", savedBizType);
    }

    @Test
    void medium6_v214BackfillSqlExecutesOnH2AndStrictDateAndScopeOrderEnforced() throws Exception {
        H2Harness h2 = new H2Harness();
        // Pre-migration historical rows
        h2.jdbc.update("INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount) "
                + "VALUES (1,10,'oid',1,'admin','RECHARGE',NULL,'success',-50.00,0.00,-50.00)");
        h2.jdbc.update("INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount) "
                + "VALUES (2,10,'oid',1,'wechat',NULL,NULL,'success',100.00,0.00,100.00)");
        h2.jdbc.update("INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount) "
                + "VALUES (3,10,'oid',1,'admin',NULL,NULL,'success',200.00,10.00,210.00)");

        // Execute actual UPDATE backfill statements from V214 file on H2
        Path migration = Paths.get("src/main/resources/db/migration/V214__member_recharge_biz_type_payment_idempotency.sql");
        String sqlText = new String(Files.readAllBytes(migration), StandardCharsets.UTF_8);
        int updateCount = 0;
        for (String stmt : sqlText.split(";")) {
            String trimmed = stmt.replaceAll("(?m)^--.*$", "").trim();
            if (trimmed.toUpperCase(Locale.ROOT).startsWith("UPDATE ")) {
                h2.jdbc.execute(trimmed);
                updateCount++;
            }
        }
        assertTrue(updateCount >= 4, "V214 must execute backfill UPDATE statements");

        assertEquals("ADMIN_DEDUCT", h2.jdbc.queryForObject("SELECT biz_type FROM t_member_recharge WHERE id=1", String.class));
        assertNull(h2.jdbc.queryForObject("SELECT payment_method FROM t_member_recharge WHERE id=1", String.class));
        assertEquals("RECHARGE", h2.jdbc.queryForObject("SELECT biz_type FROM t_member_recharge WHERE id=2", String.class));
        assertEquals("WECHAT", h2.jdbc.queryForObject("SELECT payment_method FROM t_member_recharge WHERE id=2", String.class));
        assertEquals("RECHARGE", h2.jdbc.queryForObject("SELECT biz_type FROM t_member_recharge WHERE id=3", String.class));
        assertEquals("OTHER", h2.jdbc.queryForObject("SELECT payment_method FROM t_member_recharge WHERE id=3", String.class));

        // Verify strict date parsing rejects trailing garbage and invalid calendar dates, AND shop scope runs before userService.getUserByPhone
        AdminMemberController controller = new AdminMemberController();
        IUserService userService = mock(IUserService.class);
        AdminShopScopeGuard guard = mock(AdminShopScopeGuard.class);
        when(guard.resolveTargetShopId(eq(99), any())).thenReturn(R.error(4003, "无权访问该门店"));
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "adminShopScopeGuard", guard);
        ReflectionTestUtils.setField(controller, "httpServletRequest", new MockHttpServletRequest());

        R deniedList = controller.rechargeList(
                "13800138000", null, null, null, null, null, null,
                99, false, null, null, null, null, null, null, null, null,
                "created_at", "desc", 1, 20);
        assertEquals(4003, deniedList.get("code"));
        verify(userService, never()).getUserByPhone(anyString());

        when(guard.resolveTargetShopId(eq(1), any())).thenAnswer(inv -> {
            int[] holder = inv.getArgument(1);
            holder[0] = 1;
            return null;
        });
        R trailingGarbage = controller.rechargeList(
                null, null, null, null, null, null, null,
                1, false, "2026-11-28abc", null, null, null, null, null, null, null,
                "created_at", "desc", 1, 20);
        assertNotEquals(0, trailingGarbage.get("code"), "Trailing garbage date must be rejected");

        R invalidCalDate = controller.rechargeList(
                null, null, null, null, null, null, null,
                1, false, "2026-02-30", null, null, null, null, null, null, null,
                "created_at", "desc", 1, 20);
        assertNotEquals(0, invalidCalDate.get("code"), "Invalid calendar date 2026-02-30 must be rejected");
    }

    @Test
    @SuppressWarnings("unchecked")
    void h01_businessOverviewLiveWindowExcludesAdminDeductFromReconciliationAndMemberTabs() throws Exception {
        H2Harness h2 = new H2Harness();
        Timestamp insideWindow = Timestamp.valueOf("2026-11-27 12:00:00");
        h2.jdbc.update(
                "INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                        + "VALUES (1,10,'o1',1,'admin','RECHARGE','CASH','success',200.00,20.00,220.00,?)",
                insideWindow);
        h2.jdbc.update(
                "INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                        + "VALUES (2,10,'o1',1,'wechat',NULL,'WECHAT','paid',100.00,10.00,110.00,?)",
                insideWindow);
        h2.jdbc.update(
                "INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                        + "VALUES (3,10,'o1',1,'admin','ADMIN_DEDUCT',NULL,'success',-80.00,-5.00,-85.00,?)",
                insideWindow);
        h2.jdbc.update(
                "INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                        + "VALUES (4,10,'o1',1,'admin',NULL,NULL,'success',-30.00,0.00,-30.00,?)",
                insideWindow);

        MemberRechargeServiceImpl rechargeService = new MemberRechargeServiceImpl();
        ReflectionTestUtils.setField(rechargeService, "baseMapper", h2.rechargeMapper);
        ReflectionTestUtils.setField(rechargeService, "userMapper", h2.userMapper);

        AdminReportController reportController = new AdminReportController();
        IShopService shopService = mock(IShopService.class);
        Shop shop = new Shop();
        shop.setId(1);
        shop.setName("Shop-1");
        shop.setSettle_time("00:00");
        when(shopService.getById(1)).thenReturn(shop);

        ReportOrderAggregate reportOrderAggregate = mock(ReportOrderAggregate.class);
        when(reportOrderAggregate.rowForShop(eq(1), anyString(), anyString(), anyString()))
                .thenReturn(Arrays.asList("2026-11-26~2026-11-28", "0", "0", "0.00", "0.00", "0.00", "0.00"));

        IOrderService orderService = mock(IOrderService.class);
        when(orderService.list(any(QueryWrapper.class))).thenReturn(Collections.emptyList());

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Shop-Id", "1");
        req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 1);

        ReflectionTestUtils.setField(reportController, "httpServletRequest", req);
        ReflectionTestUtils.setField(reportController, "shopService", shopService);
        ReflectionTestUtils.setField(reportController, "reportOrderAggregate", reportOrderAggregate);
        ReflectionTestUtils.setField(reportController, "orderService", orderService);
        ReflectionTestUtils.setField(reportController, "memberRechargeService", rechargeService);

        R res = reportController.businessOverview("2026-11-26", "2026-11-28", 1, true);
        assertEquals(0, res.get("code"), "businessOverview must succeed: " + res);
        Map<String, Object> data = (Map<String, Object>) res.get("data");
        assertNotNull(data);

        Map<String, Object> reconciliation = (Map<String, Object>) data.get("reconciliation");
        assertNotNull(reconciliation);
        assertEquals(0, new BigDecimal("300.00").compareTo((BigDecimal) reconciliation.get("memberRechargeCollections")),
                "Tab 3 reconciliation.memberRechargeCollections must exclude ADMIN_DEDUCT and negative rows");
        assertEquals(0, new BigDecimal("300.00").compareTo((BigDecimal) reconciliation.get("totalCollections")),
                "Tab 3 reconciliation.totalCollections must not be reduced by ADMIN_DEDUCT rows");

        Map<String, Object> member = (Map<String, Object>) data.get("member");
        assertNotNull(member);
        assertEquals(0, new BigDecimal("300.00").compareTo((BigDecimal) member.get("rechargePrincipal")),
                "Tab 4 member.rechargePrincipal must sum only positive RECHARGE rows");
        assertEquals(0, new BigDecimal("30.00").compareTo((BigDecimal) member.get("rechargeGift")),
                "Tab 4 member.rechargeGift must exclude ADMIN_DEDUCT gift rows");
        assertEquals(0, new BigDecimal("330.00").compareTo((BigDecimal) member.get("rechargeTotal")),
                "Tab 4 member.rechargeTotal must sum only positive RECHARGE rows");

        // Also verify AdminMemberController.parseDateTimeLoose endOfDay aligns to DATETIME(0) 23:59:59.000
        Method parseMethod = AdminMemberController.class.getDeclaredMethod("parseDateTimeLoose", String.class, boolean.class);
        parseMethod.setAccessible(true);
        Date endBoundary = (Date) parseMethod.invoke(null, "2026-11-28", true);
        assertEquals(Timestamp.valueOf("2026-11-28 23:59:59").getTime(), endBoundary.getTime(),
                "endOfDay date-only boundary must be 23:59:59.000 for MySQL DATETIME(0)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tpaH01_commercialAnalyticsOverviewExcludesAdminDeductAndLegacyNegativeRows() throws Exception {
        H2Harness h2 = new H2Harness();
        h2.jdbc.execute("CREATE TABLE t_order ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                + "shop_id INT, openid VARCHAR(128), transac_status VARCHAR(32), is_test INT, "
                + "sett_amount DECIMAL(18,2), refund_amount DECIMAL(18,2), discount_amount DECIMAL(18,2), "
                + "pay_time TIMESTAMP, order_time TIMESTAMP)");
        Timestamp insideWindow = Timestamp.valueOf("2026-11-27 12:00:00");
        h2.jdbc.update(
                "INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                        + "VALUES (1,10,'o1',1,'admin','RECHARGE','CASH','success',200.00,20.00,220.00,?)",
                insideWindow);
        h2.jdbc.update(
                "INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                        + "VALUES (2,10,'o1',1,'wechat',NULL,'WECHAT','paid',100.00,10.00,110.00,?)",
                insideWindow);
        h2.jdbc.update(
                "INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                        + "VALUES (3,10,'o1',1,'admin','ADMIN_DEDUCT',NULL,'success',-80.00,-5.00,-85.00,?)",
                insideWindow);
        h2.jdbc.update(
                "INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                        + "VALUES (4,10,'o1',1,'admin',NULL,NULL,'success',-30.00,0.00,-30.00,?)",
                insideWindow);

        AdminCommercialAnalyticsController controller = new AdminCommercialAnalyticsController(h2.jdbc);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 1);

        R res = controller.overview("2026-11-26", "2026-11-28", req);
        assertEquals(0, res.get("code"), "commercial overview must succeed: " + res);
        Map<String, Object> data = (Map<String, Object>) res.get("data");
        assertNotNull(data);
        assertEquals(30000L, data.get("rechargePrincipalFen"),
                "commercial overview rechargePrincipalFen must exclude ADMIN_DEDUCT and negative legacy rows");
        assertEquals(3000L, data.get("rechargeGiftFen"),
                "commercial overview rechargeGiftFen must exclude ADMIN_DEDUCT gift rows");
        assertEquals(33000L, data.get("rechargeAmountFen"),
                "commercial overview rechargeAmountFen must sum only positive RECHARGE rows");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tpaH01_analyticsServiceMemberAnalysisExcludesAdminDeductAndLegacyNegativeRows() throws Exception {
        H2Harness h2 = new H2Harness();
        Timestamp insideWindow = Timestamp.valueOf("2026-11-27 12:00:00");
        h2.jdbc.update(
                "INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                        + "VALUES (1,10,'o1',1,'admin','RECHARGE','CASH','success',200.00,20.00,220.00,?)",
                insideWindow);
        h2.jdbc.update(
                "INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                        + "VALUES (2,10,'o1',1,'wechat',NULL,'WECHAT','success',100.00,10.00,110.00,?)",
                insideWindow);
        h2.jdbc.update(
                "INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                        + "VALUES (3,10,'o1',1,'admin','ADMIN_DEDUCT',NULL,'success',-80.00,-5.00,-85.00,?)",
                insideWindow);
        h2.jdbc.update(
                "INSERT INTO t_member_recharge(id,user_id,openid,shop_id,channel,biz_type,payment_method,status,recharge_amount,gift_amount,total_amount,pay_time) "
                        + "VALUES (4,10,'o1',1,'admin',NULL,NULL,'success',-30.00,0.00,-30.00,?)",
                insideWindow);

        MemberRechargeServiceImpl rechargeService = new MemberRechargeServiceImpl();
        ReflectionTestUtils.setField(rechargeService, "baseMapper", h2.rechargeMapper);
        ReflectionTestUtils.setField(rechargeService, "userMapper", h2.userMapper);

        AnalyticsServiceImpl analyticsService = new AnalyticsServiceImpl();
        AnalyticsMapper analyticsMapper = mock(AnalyticsMapper.class);
        IShopService shopService = mock(IShopService.class);
        Shop shop = new Shop();
        shop.setId(1);
        shop.setSettle_time("00:00");
        when(shopService.getById(1)).thenReturn(shop);
        when(analyticsMapper.selectMemberOrderContribution(anyString(), anyString(), eq(1), anyString(), anyString()))
                .thenReturn(new LinkedHashMap<>());
        ReflectionTestUtils.setField(analyticsService, "analyticsMapper", analyticsMapper);
        ReflectionTestUtils.setField(analyticsService, "memberRechargeService", rechargeService);
        ReflectionTestUtils.setField(analyticsService, "shopService", shopService);

        Map<String, Object> result = analyticsService.memberAnalysis("2026-11-26 00:00:00", "2026-11-29 00:00:00", 1);
        Map<String, Object> recharge = (Map<String, Object>) result.get("recharge");
        assertNotNull(recharge);
        assertEquals(2, recharge.get("recharge_order_count"),
                "memberAnalysis recharge_order_count must exclude ADMIN_DEDUCT and negative rows");
        assertEquals(0, new BigDecimal("300.00").compareTo((BigDecimal) recharge.get("recharge_amount_sum")),
                "memberAnalysis recharge_amount_sum must sum only positive RECHARGE rows");
        assertEquals(0, new BigDecimal("30.00").compareTo((BigDecimal) recharge.get("gift_amount_sum")),
                "memberAnalysis gift_amount_sum must exclude ADMIN_DEDUCT gift rows");
    }

    @Test
    void tpaL01AndM01_invalidBizTypeRejected400AndLocalDeductLocksUserBeforeWallet() {
        AdminMemberController controller = new AdminMemberController();
        IUserService userService = mock(IUserService.class);
        IMemberRechargeService rechargeService = mock(IMemberRechargeService.class);
        IShopMemberWalletService walletService = mock(IShopMemberWalletService.class);
        AdminShopScopeGuard guard = mock(AdminShopScopeGuard.class);
        MemberAssetCoordinator coordinator = mock(MemberAssetCoordinator.class);
        UserMapper userMapper = mock(UserMapper.class);

        when(guard.resolveTargetShopId(eq(1), any())).thenAnswer(inv -> {
            int[] holder = inv.getArgument(1);
            holder[0] = 1;
            return null;
        });
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "memberRechargeService", rechargeService);
        ReflectionTestUtils.setField(controller, "shopMemberWalletService", walletService);
        ReflectionTestUtils.setField(controller, "adminShopScopeGuard", guard);
        ReflectionTestUtils.setField(controller, "assetCoordinator", coordinator);
        ReflectionTestUtils.setField(controller, "userMapper", userMapper);
        ReflectionTestUtils.setField(controller, "httpServletRequest", new MockHttpServletRequest());

        // TPA-L-01: invalid bizType must return 400
        R badBiz = controller.rechargeList(
                null, null, null, null, null, null, null,
                "INVALID", null,
                1, false, null, null, null, null, null, null, null, null,
                "created_at", "desc", 1, 20);
        assertEquals(400, badBiz.get("code"), "Invalid bizType must be rejected with HTTP/business code 400");
        assertTrue(String.valueOf(badBiz.get("msg")).contains("RECHARGE"),
                "Error message must state allowed bizType values");

        // TPA-M-01: local-only deductBalance must lock t_user BEFORE t_shop_member_wallet and use locked user snapshot
        when(coordinator.executeInTransactionWithRetry(any())).thenAnswer(inv -> {
            java.util.function.Function<Integer, Object> fn = inv.getArgument(0);
            return fn.apply(1);
        });
        User staleUser = new User();
        staleUser.setId(10);
        staleUser.setOpenid("oid-lock");
        staleUser.setBalance(new BigDecimal("200.00"));
        staleUser.setPrincipal_balance(new BigDecimal("200.00"));
        staleUser.setGift_balance(BigDecimal.ZERO);
        when(userService.getUserByPhone("13800138010")).thenReturn(staleUser);

        User lockedUser = new User();
        lockedUser.setId(10);
        lockedUser.setOpenid("oid-lock");
        lockedUser.setBalance(new BigDecimal("100.00"));
        lockedUser.setPrincipal_balance(new BigDecimal("60.00"));
        lockedUser.setGift_balance(new BigDecimal("40.00"));
        when(coordinator.lockActiveUserForDebit(userMapper, 10)).thenReturn(lockedUser);

        ShopMemberWallet lockedWallet = new ShopMemberWallet();
        lockedWallet.setUser_id(10);
        lockedWallet.setShop_id(1);
        lockedWallet.setPrincipal_balance(new BigDecimal("60.00"));
        lockedWallet.setGift_balance(new BigDecimal("40.00"));
        when(walletService.isCrossShopBalanceEnabled(1)).thenReturn(false);
        when(walletService.lockLocalWalletForUpdate(10, 1)).thenReturn(lockedWallet);
        when(userService.subtractBalanceSplitIfEnough(eq(10), any(BigDecimal.class), any(BigDecimal.class))).thenReturn(true);
        when(walletService.deductBalanceSplitIfEnough(eq(10), eq(1), any(BigDecimal.class), any(BigDecimal.class))).thenReturn(true);
        MemberRecharge savedEntry = new MemberRecharge();
        savedEntry.setId(901L);
        when(rechargeService.recordAdminEntry(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(savedEntry);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("phone", "13800138010");
        body.put("amount", "50.00");
        body.put("reason", "lock-order check");
        body.put("shop_id", 1);

        R deductRes = controller.deductBalance(body);
        assertEquals(0, deductRes.get("code"), "Local deduct must succeed: " + deductRes);
        assertEquals(0, new BigDecimal("30.00").compareTo((BigDecimal) deductRes.get("deductPrincipal")),
                "Split must use locked user snapshot (60/40 -> 30/20), not stale snapshot (200/0)");
        assertEquals(0, new BigDecimal("20.00").compareTo((BigDecimal) deductRes.get("deductGift")),
                "Split must use locked user snapshot (60/40 -> 30/20)");

        InOrder order = inOrder(coordinator, walletService);
        order.verify(coordinator).lockActiveUserForDebit(userMapper, 10);
        order.verify(walletService).lockLocalWalletForUpdate(10, 1);
    }
}
