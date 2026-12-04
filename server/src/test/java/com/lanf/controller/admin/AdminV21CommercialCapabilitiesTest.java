package com.lanf.controller.admin;

import com.lanf.config.ApiPermissionMapping;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.payment.PaymentChannels;
import com.lanf.payment.support.PaymentChannelCatalog;
import com.lanf.saas.tenant.controller.AdminSaasSuperController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class AdminV21CommercialCapabilitiesTest {

    private JdbcTemplate jdbcTemplate;
    private AdminTakeoutCourierPlatformController platformController;
    private AdminCommercialAnalyticsController analyticsController;
    private AdminSaasSuperController saasSuperController;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("org.h2.Driver");
        ds.setUrl("jdbc:h2:mem:wi139_" + UUID.randomUUID().toString().replace("-", "") + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUsername("sa");
        ds.setPassword("");
        jdbcTemplate = new JdbcTemplate(ds);

        jdbcTemplate.execute("CREATE TABLE t_takeout_courier_platform ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "shop_id INT NOT NULL,"
                + "platform_code VARCHAR(64) NOT NULL,"
                + "platform_name VARCHAR(100) NOT NULL,"
                + "integration_type VARCHAR(32) NOT NULL DEFAULT 'DIRECT_API',"
                + "api_base_url VARCHAR(255),"
                + "merchant_code VARCHAR(128),"
                + "base_fee_fen INT NOT NULL DEFAULT 500,"
                + "auto_dispatch TINYINT NOT NULL DEFAULT 0,"
                + "enabled TINYINT NOT NULL DEFAULT 1,"
                + "is_builtin TINYINT NOT NULL DEFAULT 0,"
                + "account_username VARCHAR(128),"
                + "account_password_cipher VARCHAR(512),"
                + "account_role VARCHAR(32) NOT NULL DEFAULT 'merchant',"
                + "login_mode VARCHAR(32) NOT NULL DEFAULT 'password',"
                + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,"
                + "UNIQUE (shop_id, platform_code))");

        jdbcTemplate.execute("CREATE TABLE t_order ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "order_no VARCHAR(100) NOT NULL,"
                + "shop_id INT NOT NULL,"
                + "openid VARCHAR(128),"
                + "sett_amount DECIMAL(10,2) NOT NULL DEFAULT 0,"
                + "discount_amount DECIMAL(10,2) DEFAULT 0,"
                + "refund_amount DECIMAL(10,2) DEFAULT 0,"
                + "transac_status VARCHAR(32) NOT NULL,"
                + "order_time TIMESTAMP NOT NULL,"
                + "pay_time TIMESTAMP,"
                + "is_test TINYINT NOT NULL DEFAULT 0)");

        jdbcTemplate.execute("CREATE TABLE t_member_recharge ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "shop_id INT NOT NULL,"
                + "status VARCHAR(32) NOT NULL,"
                + "biz_type VARCHAR(32),"
                + "recharge_amount DECIMAL(10,2) NOT NULL DEFAULT 0,"
                + "gift_amount DECIMAL(10,2) NOT NULL DEFAULT 0,"
                + "total_amount DECIMAL(10,2) NOT NULL DEFAULT 0,"
                + "pay_time TIMESTAMP,"
                + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

        jdbcTemplate.execute("CREATE TABLE t_coupon ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "coupon_name VARCHAR(100) NOT NULL,"
                + "coupon_type VARCHAR(32) NOT NULL,"
                + "discount_value DECIMAL(10,2) NOT NULL DEFAULT 0)");

        jdbcTemplate.execute("CREATE TABLE t_user_coupon ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "coupon_id BIGINT NOT NULL,"
                + "user_openid VARCHAR(100) NOT NULL,"
                + "order_no VARCHAR(100),"
                + "status TINYINT NOT NULL DEFAULT 0,"
                + "use_time TIMESTAMP)");

        jdbcTemplate.execute("CREATE TABLE v2_saas_tenant ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "tenant_code VARCHAR(48) NOT NULL UNIQUE,"
                + "name VARCHAR(128) NOT NULL,"
                + "status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',"
                + "platform_balance_fen BIGINT NOT NULL DEFAULT 0,"
                + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

        jdbcTemplate.execute("CREATE TABLE v2_saas_store ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "tenant_id BIGINT NOT NULL,"
                + "name VARCHAR(128) NOT NULL,"
                + "source_mode VARCHAR(16) NOT NULL,"
                + "timezone VARCHAR(64) NOT NULL,"
                + "settle_time VARCHAR(16) NOT NULL,"
                + "status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE')");

        jdbcTemplate.execute("CREATE TABLE v2_saas_plan ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "plan_code VARCHAR(32) NOT NULL UNIQUE,"
                + "name VARCHAR(64) NOT NULL,"
                + "description VARCHAR(255),"
                + "status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',"
                + "sort_order INT NOT NULL DEFAULT 0)");

        jdbcTemplate.execute("CREATE TABLE v2_saas_plan_version ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "plan_id BIGINT NOT NULL,"
                + "version_no INT NOT NULL DEFAULT 1,"
                + "monthly_price_fen INT NOT NULL DEFAULT 0,"
                + "yearly_price_fen INT NOT NULL DEFAULT 0,"
                + "is_active TINYINT NOT NULL DEFAULT 1)");

        jdbcTemplate.execute("CREATE TABLE v2_saas_subscription ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "tenant_id BIGINT NOT NULL,"
                + "plan_version_id BIGINT NOT NULL,"
                + "plan_code VARCHAR(32) NOT NULL,"
                + "status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',"
                + "billing_cycle VARCHAR(16) NOT NULL DEFAULT 'YEARLY',"
                + "expires_at TIMESTAMP,"
                + "auto_renew TINYINT NOT NULL DEFAULT 0)");

        jdbcTemplate.execute("CREATE TABLE v2_saas_platform_ledger ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "tenant_id BIGINT NOT NULL,"
                + "entry_type VARCHAR(32) NOT NULL,"
                + "amount_fen BIGINT NOT NULL DEFAULT 0,"
                + "balance_after_fen BIGINT NOT NULL DEFAULT 0,"
                + "operator_admin_id INT,"
                + "remark VARCHAR(255),"
                + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

        jdbcTemplate.update("INSERT INTO v2_saas_plan (id, plan_code, name, description, status, sort_order) VALUES (1, 'FREE', '基础版', '免费版', 'ACTIVE', 1)");
        jdbcTemplate.update("INSERT INTO v2_saas_plan (id, plan_code, name, description, status, sort_order) VALUES (2, 'PRO', '专业版', '连锁专业版', 'ACTIVE', 2)");
        jdbcTemplate.update("INSERT INTO v2_saas_plan_version (id, plan_id, version_no, monthly_price_fen, yearly_price_fen, is_active) VALUES (10, 1, 1, 0, 0, 1)");
        jdbcTemplate.update("INSERT INTO v2_saas_plan_version (id, plan_id, version_no, monthly_price_fen, yearly_price_fen, is_active) VALUES (20, 2, 1, 19900, 199900, 1)");

        platformController = new AdminTakeoutCourierPlatformController(jdbcTemplate);
        analyticsController = new AdminCommercialAnalyticsController(jdbcTemplate);
        saasSuperController = new AdminSaasSuperController(jdbcTemplate);
    }

    private MockHttpServletRequest shopRequest(int shopId, int adminId) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, shopId);
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID, adminId);
        return req;
    }

    @Test
    @SuppressWarnings("unchecked")
    void courierPlatformCrudLifecycle() {
        MockHttpServletRequest req = shopRequest(1, 1);

        R initial = platformController.list(req);
        assertEquals(0, initial.get("code"));
        List<Map<String, Object>> initItems = (List<Map<String, Object>>) initial.get("items");
        assertEquals(1, initItems.size());
        assertEquals("ZSQ", initItems.get(0).get("platformCode"));
        assertEquals(true, initItems.get(0).get("builtin"));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("platformCode", "SF_CITY");
        body.put("platformName", "顺丰同城急送");
        body.put("integrationType", "DIRECT_API");
        body.put("apiBaseUrl", "https://commit-openic.sf-express.com");
        body.put("merchantCode", "SF-SHOP-001");
        body.put("baseFeeFen", 650);
        body.put("autoDispatch", true);

        R created = platformController.create(body, req);
        assertEquals(0, created.get("code"));
        Map<String, Object> createdObj = (Map<String, Object>) created.get("platform");
        long id = ((Number) createdObj.get("id")).longValue();
        assertTrue(id > 0);
        assertEquals("SF_CITY", createdObj.get("platformCode"));

        // Duplicate code rejected with 409
        R dup = platformController.create(body, req);
        assertEquals(409, dup.get("code"));

        R toggled = platformController.toggle(id, Collections.singletonMap("enabled", false), req);
        assertEquals(0, toggled.get("code"));
        assertEquals(false, toggled.get("enabled"));

        R deleted = platformController.delete(id, req);
        assertEquals(0, deleted.get("code"));
        assertEquals(id, deleted.get("deletedId"));

        // Missing shop context fails closed with 400
        R missingShop = platformController.list(new MockHttpServletRequest());
        assertEquals(400, missingShop.get("code"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void commercialOverviewAndCouponAttributionComputeRealMetrics() {
        LocalDate today = LocalDate.now();
        String ts1 = today.minusDays(2) + " 12:00:00";
        String ts2 = today.minusDays(1) + " 13:30:00";

        // Customer A has 2 real orders (repeat customer), Customer B has 1 real order; 1 test order ignored
        jdbcTemplate.update("INSERT INTO t_order (order_no, shop_id, openid, sett_amount, discount_amount, refund_amount, transac_status, order_time, pay_time, is_test) "
                + "VALUES ('ORD-1', 1, 'wx_a', 100.00, 15.00, 10.00, 'success', ?, ?, 0)", ts1, ts1);
        jdbcTemplate.update("INSERT INTO t_order (order_no, shop_id, openid, sett_amount, discount_amount, refund_amount, transac_status, order_time, pay_time, is_test) "
                + "VALUES ('ORD-2', 1, 'wx_a', 80.00, 10.00, 0.00, 'success', ?, ?, 0)", ts2, ts2);
        jdbcTemplate.update("INSERT INTO t_order (order_no, shop_id, openid, sett_amount, discount_amount, refund_amount, transac_status, order_time, pay_time, is_test) "
                + "VALUES ('ORD-3', 1, 'wx_b', 50.00, 0.00, 0.00, 'success', ?, ?, 0)", ts2, ts2);
        jdbcTemplate.update("INSERT INTO t_order (order_no, shop_id, openid, sett_amount, discount_amount, refund_amount, transac_status, order_time, pay_time, is_test) "
                + "VALUES ('ORD-TEST', 1, 'wx_test', 999.00, 0.00, 0.00, 'success', ?, ?, 1)", ts2, ts2);

        jdbcTemplate.update("INSERT INTO t_member_recharge (shop_id, status, recharge_amount, gift_amount, total_amount, pay_time) "
                + "VALUES (1, 'paid', 200.00, 30.00, 230.00, ?)", ts2);

        jdbcTemplate.update("INSERT INTO t_coupon (id, coupon_name, coupon_type, discount_value) VALUES (101, '满80减15券', 'full_reduction', 15.00)");
        jdbcTemplate.update("INSERT INTO t_user_coupon (coupon_id, user_openid, order_no, status, use_time) VALUES (101, 'wx_a', 'ORD-1', 1, ?)", ts1);

        MockHttpServletRequest req = shopRequest(1, 1);
        R overviewRes = analyticsController.overview(null, null, req);
        assertEquals(0, overviewRes.get("code"));
        Map<String, Object> data = (Map<String, Object>) overviewRes.get("data");
        assertEquals(3L, data.get("orderCount"));
        // 230.00 gross - 25.00 discount - 10.00 refund = 195.00 true net revenue (never gross!)
        assertEquals(19500L, data.get("netRevenueFen"));
        assertEquals(23000L, data.get("grossRevenueFen"));
        assertEquals(1000L, data.get("refundAmountFen"));
        assertEquals(2500L, data.get("discountAmountFen"));
        // rechargeAmountFen must be actual cash principal (200.00), NOT inflated with virtual gift (30.00)
        assertEquals(20000L, data.get("rechargeAmountFen"));
        assertEquals(20000L, data.get("rechargePrincipalFen"));
        assertEquals(3000L, data.get("rechargeGiftFen"));
        assertEquals(23000L, data.get("rechargeTotalFen"));
        assertEquals(50.0, data.get("repeatCustomerRate")); // 1 of 2 customers repeated
        List<Map<String, Object>> trend = (List<Map<String, Object>>) data.get("dailyTrend");
        assertEquals(7, trend.size());
        long trendSumFen = trend.stream().mapToLong(p -> ((Number) p.get("netRevenueFen")).longValue()).sum();
        assertEquals(19500L, trendSumFen, "Daily trend sum must equal netRevenueFen exactly");

        R attrRes = analyticsController.couponAttribution(null, null, req);
        assertEquals(0, attrRes.get("code"));
        Map<String, Object> attr = (Map<String, Object>) attrRes.get("data");
        assertEquals(1L, attr.get("totalOrders"));
        // ORD-1: sett=100.00, discount=15.00, refund=10.00 => GMV=100.00, net=75.00, ROI=75/15=5.0
        assertEquals(7500L, attr.get("totalNetContributionFen"));
        assertEquals(1500L, attr.get("totalDiscountFen"));
        assertEquals(10000L, attr.get("totalGmvFen"));
        assertEquals(5.0, attr.get("roi"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void saasSuperTenantFullLifecycleWithConfirmedDelete() {
        MockHttpServletRequest req = shopRequest(1, 1);

        Map<String, Object> regBody = new LinkedHashMap<>();
        regBody.put("tenantCode", "TNT-WI139");
        regBody.put("name", "云味火锅连锁");
        regBody.put("storeName", "云味火锅（春熙路店）");
        regBody.put("planCode", "FREE");
        regBody.put("initialBalanceFen", 50000);
        regBody.put("durationDays", 365);

        R reg = saasSuperController.registerTenant(regBody, req);
        assertEquals(0, reg.get("code"));
        Map<String, Object> tenant = (Map<String, Object>) reg.get("tenant");
        long tenantId = ((Number) tenant.get("id")).longValue();

        R recharge = saasSuperController.rechargeTenant(tenantId, Collections.singletonMap("amountFen", 100000), req);
        assertEquals(0, recharge.get("code"));
        assertEquals(150000L, recharge.get("platformBalanceFen"));

        Map<String, Object> planBody = new LinkedHashMap<>();
        planBody.put("planCode", "PRO");
        planBody.put("expiresAt", "2027-12-31");
        R planRes = saasSuperController.changeTenantPlan(tenantId, planBody, req);
        assertEquals(0, planRes.get("code"));
        assertEquals("PRO", planRes.get("planCode"));

        R suspendRes = saasSuperController.updateTenantStatus(tenantId, Collections.singletonMap("status", "SUSPENDED"), req);
        assertEquals(0, suspendRes.get("code"));
        assertEquals("SUSPENDED", suspendRes.get("status"));

        // Wrong confirm code must fail closed
        R badDel = saasSuperController.deleteTenant(tenantId, "WRONG-CODE", req);
        assertEquals(400, badDel.get("code"));

        // Exact confirm code soft-deletes cleanly
        R okDel = saasSuperController.deleteTenant(tenantId, "TNT-WI139", req);
        assertEquals(0, okDel.get("code"));

        R listAfter = saasSuperController.listTenants();
        assertEquals(0, listAfter.get("totalCount"));

        R plansRes = saasSuperController.listPlansAndLedger();
        assertEquals(0, plansRes.get("code"));
        assertEquals(2, ((List<?>) plansRes.get("plans")).size());
        assertEquals(5, ((List<?>) plansRes.get("ledger")).size());
    }

    @Test
    void unionPayCatalogAndApiPermissionMappingRegistered() {
        assertEquals(PaymentChannelCatalog.NAME_UNIONPAY_PAY, PaymentChannelCatalog.normalizePaymentMethod("unionpay"));
        assertEquals(PaymentChannelCatalog.ONLINE_UNIONPAY, PaymentChannelCatalog.codeFromPaymentMethod("银联云闪付"));
        assertEquals(PaymentChannelCatalog.REPORT_UNIONPAY, PaymentChannelCatalog.reportingCode("unionpay", null));
        assertEquals(PaymentChannels.UNIONPAY, "unionpay");

        assertEquals("order:config", ApiPermissionMapping.getRequiredPermission("/admin/takeout/platforms"));
        assertEquals("order:config", ApiPermissionMapping.getRequiredPermission("/admin/takeout/platforms/12/toggle"));
        assertEquals("statistics:view", ApiPermissionMapping.getRequiredPermission("/admin/analytics/commercial/overview"));
        assertEquals("coupon:manage", ApiPermissionMapping.getRequiredPermission("/admin/analytics/commercial/coupon-attribution"));
        assertEquals("admin:manage", ApiPermissionMapping.getRequiredPermission("/admin/saas/super/tenants"));
        assertEquals("admin:manage", ApiPermissionMapping.getRequiredPermission("/admin/saas/super/tenants/register"));
        assertEquals("admin:manage", ApiPermissionMapping.getRequiredPermission("/admin/saas/super/tenants/9/recharge"));
        assertEquals("admin:manage", ApiPermissionMapping.getRequiredPermission("/admin/saas/super/plans"));

        // Verify SysInterceptor exempts /admin/saas/super/* from X-Shop-Id shop-context gate
        try {
            java.lang.reflect.Field f = SysInterceptor.class.getDeclaredField("ADMIN_SHOP_CONTEXT_EXEMPT_PREFIXES");
            f.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<String> prefixes = (List<String>) f.get(null);
            assertTrue(prefixes.contains("/admin/saas/super/"),
                    "SysInterceptor must exempt /admin/saas/super/ from X-Shop-Id requirement");
        } catch (Exception ex) {
            fail("Failed to inspect SysInterceptor exempt prefixes: " + ex.getMessage());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void fullSchemaOverviewAlignsWithCanonicalOrderNetRevenueAndFiltersUnreceived() {
        jdbcTemplate.execute("ALTER TABLE t_order ADD COLUMN service_fee DECIMAL(10,2) DEFAULT 0");
        jdbcTemplate.execute("ALTER TABLE t_order ADD COLUMN pay_amount_gift DECIMAL(10,2) DEFAULT 0");
        jdbcTemplate.execute("ALTER TABLE t_order ADD COLUMN order_receiving VARCHAR(32) DEFAULT 'off_order'");

        LocalDate today = LocalDate.now();
        String ts = today.minusDays(1) + " 18:00:00";

        // Paid & accepted order: sett=121, service_fee=4, discount=7, refund=5, gift=9.11 => net = 125 - 21.11 = 103.89 (10389 fen)
        jdbcTemplate.update("INSERT INTO t_order (order_no, shop_id, openid, sett_amount, service_fee, discount_amount, refund_amount, pay_amount_gift, order_receiving, transac_status, order_time, pay_time, is_test) "
                + "VALUES ('ORD-FULL-1', 1, 'wx_u1', 121.00, 4.00, 7.00, 5.00, 9.11, 'off_order', 'success', ?, ?, 0)", ts, ts);
        // Unreceived / missed orders must NOT be counted into commercial overview
        jdbcTemplate.update("INSERT INTO t_order (order_no, shop_id, openid, sett_amount, service_fee, discount_amount, refund_amount, pay_amount_gift, order_receiving, transac_status, order_time, pay_time, is_test) "
                + "VALUES ('ORD-UNREC', 1, 'wx_u2', 300.00, 0.00, 0.00, 0.00, 0.00, 'unreceived', 'success', ?, ?, 0)", ts, ts);
        jdbcTemplate.update("INSERT INTO t_order (order_no, shop_id, openid, sett_amount, service_fee, discount_amount, refund_amount, pay_amount_gift, order_receiving, transac_status, order_time, pay_time, is_test) "
                + "VALUES ('ORD-MIS', 1, 'wx_u3', 200.00, 0.00, 0.00, 0.00, 0.00, 'mis_order', 'success', ?, ?, 0)", ts, ts);

        R res = analyticsController.overview(today.minusDays(1).toString(), today.minusDays(1).toString(), shopRequest(1, 1));
        assertEquals(0, res.get("code"));
        Map<String, Object> data = (Map<String, Object>) res.get("data");
        assertEquals(1L, data.get("orderCount"));
        assertEquals(12500L, data.get("grossRevenueFen"));
        assertEquals(400L, data.get("serviceFeeFen"));
        assertEquals(700L, data.get("discountAmountFen"));
        assertEquals(500L, data.get("refundAmountFen"));
        assertEquals(911L, data.get("giftPayAmountFen"));
        assertEquals(1611L, data.get("totalDeductionFen"));
        assertEquals(10389L, data.get("netRevenueFen"));
        List<Map<String, Object>> trend = (List<Map<String, Object>>) data.get("dailyTrend");
        assertEquals(1, trend.size());
        assertEquals(10389L, trend.get(0).get("netRevenueFen"));
    }
}
