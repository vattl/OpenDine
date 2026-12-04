package com.lanf.controller.cashier;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lanf.config.DbApiPermissionMapping;
import com.lanf.config.WebAppConfigurer;
import com.lanf.constant.AdminDataScope;
import com.lanf.controller.admin.AdminAppVersionController;
import com.lanf.controller.admin.AdminReportController;
import com.lanf.controller.admin.AdminTakeoutController;
import com.lanf.entity.Admin;
import com.lanf.entity.AdminAppVersion;
import com.lanf.entity.Shop;
import com.lanf.entity.ApiPermission;
import com.lanf.entity.Dish;
import com.lanf.entity.TakeoutDelivery;
import com.lanf.filter.RequestBodyCacheFilter;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.interceptor.UserIdentityInterceptor;
import com.lanf.kds.interceptor.KdsDeviceAuthInterceptor;
import com.lanf.kds.interceptor.KdsLegacyWriteRetirementInterceptor;
import com.lanf.mapper.AdminAppVersionMapper;
import com.lanf.mapper.ApiPermissionMapper;
import com.lanf.security.JwtTokenService;
import com.lanf.security.SecurityAuditService;
import com.lanf.report.service.ReportOrderAggregate;
import com.lanf.service.AdminJwtLoginService;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminService;
import com.lanf.service.IAdminShopAccessService;
import com.lanf.service.IDishService;
import com.lanf.service.IShopService;
import com.lanf.service.IDailyCloseService;
import com.lanf.service.IMemberRechargeService;
import com.lanf.service.IOrderService;
import com.lanf.service.ITakeoutDeliveryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import javax.servlet.http.HttpServletRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.Collections;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.nullValue;

class CashierV2CompatibilityTest {
    private static final String MENU = "/cashier/menu/dishes";
    private static final String DELIVERY = "/cashier/takeout/delivery/list";
    private static final String VERSION = "/cashier/app/version";
    private static final String LOGIN = "/cashier/auth/login";
    private static final String PERMISSIONS = "/cashier/auth/me/permissions";
    private static final String STORES = "/cashier/auth/me/shops";
    private static final String OVERVIEW = "/cashier/report/overview";
    private static final String DASHBOARD = "/cashier/report/daily-dashboard";
    private static final String FLAG = "opendine.v2.cashier-compatibility.enabled";
    private static final Path MIGRATION = Paths.get("src/main/resources/db/migration",
            "V105__v2_cashier_read_compatibility_permissions.sql");
    private static final Path REPORT_MIGRATION = MIGRATION.resolveSibling(
            "V106__v2_cashier_report_permissions.sql");
    private static final JwtTokenService JWT =
            new JwtTokenService("test-v2-cashier-secret-must-have-at-least-32-bytes", "");
    private static final String TOKEN = "Bearer " + JWT.createToken("7", "admin", 300000,
            Collections.singletonMap("tokenVersion", 0));

    private AnnotationConfigWebApplicationContext context;
    private final IDishService dishes = mock(IDishService.class);
    private final ITakeoutDeliveryService deliveries = mock(ITakeoutDeliveryService.class);
    private final IAdminPermissionService permissions = mock(IAdminPermissionService.class);
    private DbApiPermissionMapping permissionMapping;
    private final AdminJwtLoginService loginService = mock(AdminJwtLoginService.class);
    private final IDailyCloseService dailyClose = mock(IDailyCloseService.class);
    private final ReportOrderAggregate reportOrders = mock(ReportOrderAggregate.class);
    private final IOrderService orders = mock(IOrderService.class);
    private final IMemberRechargeService recharges = mock(IMemberRechargeService.class);

    @BeforeEach
    void setUp() {
        when(permissions.getPermissionCodesByAdminId(7)).thenReturn(Collections.singleton("cashier:operate"));
        permissionMapping = new DbApiPermissionMapping();
        ApiPermissionMapper permissionRows = mock(ApiPermissionMapper.class);
        if (Files.exists(MIGRATION)) {
            DriverManagerDataSource dataSource = new DriverManagerDataSource(
                    "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            jdbc.execute("CREATE TABLE t_api_permission (method VARCHAR(8), path_pattern VARCHAR(255) PRIMARY KEY,"
                    + " permission_code VARCHAR(100), remark VARCHAR(255))");
            ResourceDatabasePopulator migration = new ResourceDatabasePopulator(new FileSystemResource(MIGRATION));
            migration.execute(dataSource);
            migration.execute(dataSource);
            if (Files.exists(REPORT_MIGRATION)) {
                ResourceDatabasePopulator reportMigration =
                        new ResourceDatabasePopulator(new FileSystemResource(REPORT_MIGRATION));
                reportMigration.execute(dataSource);
                reportMigration.execute(dataSource);
            }
            assertEquals(Files.exists(REPORT_MIGRATION) ? 6 : 4,
                    jdbc.queryForObject("SELECT COUNT(*) FROM t_api_permission", Integer.class));
            jdbc.update("INSERT INTO t_api_permission (method, path_pattern, permission_code) VALUES (?, ?, ?)",
                    "GET", "/admin/report/dashboard", "report:view");
            when(permissionRows.selectList(any())).thenReturn(jdbc.query("SELECT * FROM t_api_permission", (row, index) -> {
                ApiPermission entry = new ApiPermission();
                entry.setMethod(row.getString("method"));
                entry.setPath_pattern(row.getString("path_pattern"));
                entry.setPermission_code(row.getString("permission_code"));
                return entry;
            }));
        }
        ReflectionTestUtils.setField(permissionMapping, "apiPermissionMapper", permissionRows);
        permissionMapping.reload();
    }

    @AfterEach
    void close() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void registeredReadMethodsUseOnlyTheResolvedStoreAndExistingResponses() throws Exception {
        MockMvc mvc = mvc(true);
        Dish dish = new Dish();
        dish.setId(901);
        TakeoutDelivery delivery = new TakeoutDelivery();
        delivery.setId(19L);
        delivery.setOrder_id(902);
        delivery.setDispatch_status("delivering");
        Page<TakeoutDelivery> page = new Page<>(2, 15);
        page.setRecords(Collections.singletonList(delivery));
        page.setTotal(50);
        when(dishes.list(anyMap())).thenReturn(Collections.singletonList(dish));
        when(dishes.getTotal(anyMap())).thenReturn(73L);
        when(deliveries.pageByShop(eq(7), eq(2), eq(15), eq("delivering"), any(Date.class), any(Date.class)))
                .thenReturn(page);

        mvc.perform(get(MENU).header("Authorization", TOKEN).header("X-Shop-Id", "7")
                        .param("pageNum", "1").param("pageSize", "11"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.dishList[0].id").value(901))
                .andExpect(jsonPath("$.total").value(73));
        mvc.perform(post(MENU).header("Authorization", TOKEN).header("X-Shop-Id", "7")
                        .contentType("application/json").content("{\"pageNum\":2,\"pageSize\":999}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.dishList[0].id").value(901));
        verify(dishes).list(menuInput(0, 11));
        verify(dishes).list(menuInput(100, 100));
        verify(dishes).getTotal(menuInput(0, 11));
        verify(dishes).getTotal(menuInput(100, 100));

        when(permissions.getPermissionCodesByAdminId(7)).thenReturn(Collections.singleton("order:view"));
        mvc.perform(get(DELIVERY).header("Authorization", TOKEN).header("X-Shop-Id", "7")
                        .param("pageNum", "2").param("pageSize", "15").param("dispatch_status", "delivering")
                        .param("start_time", "2026-10-07").param("end_time", "2026-10-08"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.list[0].id").value(19))
                .andExpect(jsonPath("$.list[0].dispatch_status").value("delivering"))
                .andExpect(jsonPath("$.total").value(50));
        mvc.perform(post(DELIVERY).header("Authorization", TOKEN).header("X-Shop-Id", "7")
                        .contentType("application/json").content("{\"pageNum\":2,\"pageSize\":15,"
                                + "\"dispatch_status\":\"delivering\",\"startTime\":\"2026-10-07\",\"endTime\":\"2026-10-08\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.list[0].id").value(19))
                .andExpect(jsonPath("$.pageNum").value(2));
    }

    @Test
    void unauthorizedCrossStoreAndTamperedRequestsNeverReadData() throws Exception {
        MockMvc mvc = mvc(true);
        mvc.perform(get(MENU).header("X-Shop-Id", "7")).andExpect(jsonPath("$.code").value(401));
        mvc.perform(get(MENU).header("Authorization", TOKEN)).andExpect(jsonPath("$.code").value(4001));
        mvc.perform(get(MENU).header("Authorization", TOKEN).header("X-Shop-Id", "8"))
                .andExpect(jsonPath("$.code").value(4003));
        mvc.perform(post(MENU).header("Authorization", TOKEN).header("X-Shop-Id", "7")
                        .contentType("application/json").content("{\"shopId\":8,\"pageNum\":1}"))
                .andExpect(jsonPath("$.code").value(4001));
        mvc.perform(get(DELIVERY).header("Authorization", TOKEN).header("X-Shop-Id", "7"))
                .andExpect(jsonPath("$.code").value(403));
        when(permissions.getPermissionCodesByAdminId(7)).thenReturn(Collections.singleton("order:view"));
        mvc.perform(post(DELIVERY).header("Authorization", TOKEN).header("X-Shop-Id", "8")
                        .contentType("application/json").content("{}"))
                .andExpect(jsonPath("$.code").value(4003));
        verifyNoInteractions(dishes, deliveries);
    }

    @Test
    void scopedReportRoutesEnforceReportPermissionAndSelectedStore() throws Exception {
        MockMvc mvc = mvc(true);
        mvc.perform(report(OVERVIEW)).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        when(permissions.getPermissionCodesByAdminId(7)).thenReturn(Collections.singleton("report:view"));
        for (String path : Arrays.asList(OVERVIEW, DASHBOARD)) {
            mvc.perform(get(path).header("X-Shop-Id", "7")).andExpect(jsonPath("$.code").value(401));
            mvc.perform(get(path).header("Authorization", TOKEN)).andExpect(jsonPath("$.code").value(4001));
            mvc.perform(get(path).header("Authorization", TOKEN).header("X-Shop-Id", "8"))
                    .andExpect(jsonPath("$.code").value(4003));
            mvc.perform(report(path).param("shopId", "8")).andExpect(jsonPath("$.code").value(4001));
            mvc.perform(report(path).param("shop_id", "7").param("shopId", "8"))
                    .andExpect(jsonPath("$.code").value(4001));
            assertNull(permissionMapping.getRequiredPermission("POST", path));
            assertNull(permissionMapping.getRequiredPermission("GET", path + "/next"));
        }
        verifyNoInteractions(dailyClose, reportOrders, orders, recharges);
    }

    @Test
    void scopedReportRoutesKeepSalesAndSignedCollectionsDistinct() throws Exception {
        MockMvc mvc = mvc(true);
        when(permissions.getPermissionCodesByAdminId(7)).thenReturn(Collections.singleton("report:view"));
        Map<String, Object> sales = new HashMap<>();
        sales.put("gross_sales_fen", 12000L);
        sales.put("discount_amount_fen", 1000L);
        sales.put("refund_amount_fen", 1500L);
        sales.put("net_sales_fen", 9500L);
        sales.put("order_count", 2);
        Map<String, Object> bridge = new HashMap<>();
        bridge.put("status", "OBSERVED");
        bridge.put("wallet_principal_tender_fen", 2000L);
        bridge.put("wallet_gift_tender_fen", -500L);
        bridge.put("eligible_receivable_sales_fen", 3000L);
        Map<String, Object> close = new HashMap<>();
        close.put("sales_summary", sales);
        close.put("financial_bridge", bridge);
        close.put("total_collections_fen", 8200L);
        close.put("is_closed", false);
        close.put("snapshot_no", "X-PREVIEW-2026-10-07");
        when(dailyClose.generateZReport(7, "2026-10-07")).thenReturn(close);
        mvc.perform(report(OVERVIEW).param("startDate", "2026-10-07")
                        .param("includeStoredBalance", "false"))
                .andExpect(jsonPath("$.overview.metadata.shopId").value(7))
                .andExpect(jsonPath("$.overview.metadata.windowStart").value("2026-10-07 05:30:00"))
                .andExpect(jsonPath("$.overview.metadata.windowEnd").value("2026-10-08 05:30:00"))
                .andExpect(jsonPath("$.overview.metadata.snapshotNo").value(nullValue()))
                .andExpect(jsonPath("$.overview.revenue.revenue").value(95))
                .andExpect(jsonPath("$.overview.revenue.receivableAmount").value(30))
                .andExpect(jsonPath("$.overview.reconciliation.totalCollections").value(67))
                .andExpect(jsonPath("$.overview.printableText").value(nullValue()));

        close.put("is_closed", true);
        close.put("window_start", Date.from(Instant.parse("2026-10-06T21:00:00Z")));
        close.put("window_end", Date.from(Instant.parse("2026-10-07T21:00:00Z")));
        close.put("snapshot_no", "Z-REPORT-7");
        close.put("financial_bridge", Collections.singletonMap("status", "NOT_RECORDED"));
        mvc.perform(report(OVERVIEW).param("startDate", "2026-10-07"))
                .andExpect(jsonPath("$.overview.metadata.windowStart").value("2026-10-07 05:00:00"))
                .andExpect(jsonPath("$.overview.metadata.snapshotNo").value("Z-REPORT-7"))
                .andExpect(jsonPath("$.overview.metadata.salesSource").value("SEALED_DAILY_CLOSE"))
                .andExpect(jsonPath("$.overview.revenue.grossTotal").value(120))
                .andExpect(jsonPath("$.overview.reconciliation.totalCollections").value(82));
        mvc.perform(report(OVERVIEW).param("startDate", "2026-10-07")
                        .param("includeStoredBalance", "false"))
                .andExpect(jsonPath("$.overview.reconciliation.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.overview.reconciliation.totalCollections").value(nullValue()));
    }

    @Test
    void scopedReportRoutesOmitGlobalStatsAndRepresentMissingWindowSources() throws Exception {
        MockMvc mvc = mvc(true);
        when(permissions.getPermissionCodesByAdminId(7)).thenReturn(Collections.singleton("report:view"));
        Map<String, Object> paid = new HashMap<>();
        paid.put("business_revenue_net", 87d);
        paid.put("paid_order_count", 2);
        paid.put("total_refund_amount", 9d);
        paid.put("total_discount_amount", 4d);
        when(orders.aggregateOperationalDayPaidOrderMetrics(eq(7), anyString())).thenReturn(paid);
        when(orders.getTodayOrderCount(eq(7), anyString())).thenReturn(3L);
        Map<String, Object> recharge = new HashMap<>();
        recharge.put("cnt", 0L);
        recharge.put("total", 0);
        recharge.put("principal", 0);
        recharge.put("gift", 0);
        when(recharges.listMaps(any())).thenReturn(Collections.singletonList(recharge));
        mvc.perform(report(DASHBOARD))
                .andExpect(jsonPath("$.data.businessDay.todayRevenue").value(87))
                .andExpect(jsonPath("$.data.businessDay.todayOrderCount").value(3))
                .andExpect(jsonPath("$.data.register").doesNotExist())
                .andExpect(jsonPath("$.data.weeklyRepurchase").doesNotExist());
        mvc.perform(report("/admin/report/dashboard").param("scope", "shop"))
                .andExpect(jsonPath("$.data.businessDay.todayRevenue").value(87))
                .andExpect(jsonPath("$.data.register").doesNotExist());
        mvc.perform(get("/admin/report/dashboard").header("Authorization", TOKEN).param("shop_id", "7"))
                .andExpect(jsonPath("$.data.businessDay.todayRevenue").value(87))
                .andExpect(jsonPath("$.data.shopId").value(7))
                .andExpect(jsonPath("$.data.register").doesNotExist())
                .andExpect(jsonPath("$.data.weeklyRepurchase").doesNotExist());

        when(reportOrders.rowForShop(7, "2026-10-07~2026-10-08",
                "2026-10-07 05:30:00", "2026-10-09 05:30:00"))
                .thenReturn(Arrays.asList("2026-10-07~2026-10-08", "4", "103", "92", "5", "0", "10"));
        mvc.perform(report(OVERVIEW).param("startDate", "2026-10-07").param("endDate", "2026-10-08"))
                .andExpect(jsonPath("$.overview.revenue.revenue").value(92))
                .andExpect(jsonPath("$.overview.revenue.grossTotal").value(107))
                .andExpect(jsonPath("$.overview.metadata.salesSource").value("PAID_ORDER_AGGREGATE"))
                .andExpect(jsonPath("$.overview.reconciliation.totalCollections").value(nullValue()))
                .andExpect(jsonPath("$.overview.reconciliation.status").value("UNAVAILABLE"));
        mvc.perform(report(OVERVIEW).param("startDate", "2026-10-08").param("endDate", "2026-10-07"))
                .andExpect(jsonPath("$.code").value(400));
        verifyNoInteractions(dailyClose);
    }

    private static MockHttpServletRequestBuilder report(String path) {
        return get(path).header("Authorization", TOKEN).header("X-Shop-Id", "7");
    }

    @Test
    void exactMethodGrantsDoNotAuthorizeWritesOrNearbyPaths() {
        assertEquals("dish:manage|cashier:operate", permissionMapping.getRequiredPermission("GET", MENU));
        assertEquals("dish:manage|cashier:operate", permissionMapping.getRequiredPermission("POST", MENU));
        assertEquals("order:view", permissionMapping.getRequiredPermission("GET", DELIVERY));
        assertEquals("order:view", permissionMapping.getRequiredPermission("POST", DELIVERY));
        for (String path : new String[]{MENU, DELIVERY}) {
            assertNull(permissionMapping.getRequiredPermission("PUT", path));
            assertNull(permissionMapping.getRequiredPermission("DELETE", path));
            assertNull(permissionMapping.getRequiredPermission("POST", path + "/next"));
        }
    }

    @Test
    void publicStartupVersionOnlyReadsVersionPolicy() throws Exception {
        MockMvc mvc = mvc(true);
        mvc.perform(get(VERSION).param("platform", "windows").param("currentVersion", "1.9.0"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.latest").value("2.1.0"))
                .andExpect(jsonPath("$.data.upgradeType").value("FORCE"))
                .andExpect(jsonPath("$.data.relativePath").value("/admin/app/packages/windows/pos.exe"));
        mvc.perform(post(VERSION).contentType("application/json").content("{}"))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(get("/cashier/app/versions")).andExpect(status().isNotFound());
    }

    @Test
    void loginAndSessionBootstrapDelegateToCanonicalAuthentication() throws Exception {
        when(loginService.login(any(Admin.class), any(HttpServletRequest.class)))
                .thenReturn(com.lanf.entity.R.error(423, "locked by canonical login"));
        MockMvc mvc = mvc(true);
        mvc.perform(post(LOGIN).contentType("application/json")
                        .content("{\"workNo\":\"test-cashier\",\"password\":\"synthetic\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(423));
        verify(loginService).login(any(Admin.class), any(HttpServletRequest.class));
        mvc.perform(get(LOGIN)).andExpect(status().isMethodNotAllowed());
        mvc.perform(get(PERMISSIONS)).andExpect(jsonPath("$.code").value(401));
        mvc.perform(get(STORES)).andExpect(jsonPath("$.code").value(401));
        mvc.perform(get(PERMISSIONS).header("Authorization", TOKEN).param("adminId", "99"))
                .andExpect(jsonPath("$.adminId").value(7))
                .andExpect(jsonPath("$.permissions[0]").value("cashier:operate"));
        mvc.perform(get(STORES).header("Authorization", TOKEN).param("adminId", "99"))
                .andExpect(jsonPath("$.list[0].id").value(7))
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void nativeCashierRoutesRemainAvailableWithTheLegacyFlagDisabled() throws Exception {
        MockMvc mvc = mvc(false);
        for (String path : new String[]{MENU, DELIVERY, OVERVIEW, DASHBOARD}) {
            mvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(401));
        }
        mvc.perform(get(VERSION).param("platform", "windows")).andExpect(status().isOk());
        verifyNoInteractions(dishes, deliveries);
    }

    private MockMvc mvc(boolean enabled) {
        SysInterceptor interceptor = new SysInterceptor();
        IAdminService admins = mock(IAdminService.class);
        Admin admin = new Admin();
        admin.setId(7);
        admin.setTokenVersion(0);
        when(admins.getById(7)).thenReturn(admin);
        IAdminShopAccessService stores = mock(IAdminShopAccessService.class);
        when(stores.resolveScope(7)).thenReturn(AdminDataScope.SHOP);
        when(stores.listAccessibleShopIds(7)).thenReturn(Collections.singleton(7));
        Shop allowedShop = new Shop();
        allowedShop.setId(7);
        allowedShop.setSettle_time("05:30");
        when(stores.listAccessibleShops(7)).thenReturn(Collections.singletonList(allowedShop));
        when(stores.listAccessibleRegionIds(7)).thenReturn(Collections.emptyList());
        when(stores.toShopSummaries(Collections.singletonList(allowedShop)))
                .thenReturn(Collections.singletonList(Collections.<String, Object>singletonMap("id", 7)));
        IShopService shops = mock(IShopService.class);
        when(shops.getById(7)).thenReturn(allowedShop);
        ReflectionTestUtils.setField(interceptor, "adminPermissionService", permissions);
        ReflectionTestUtils.setField(interceptor, "dbApiPermissionMapping", permissionMapping);
        ReflectionTestUtils.setField(interceptor, "shopService", shops);
        ReflectionTestUtils.setField(interceptor, "adminService", admins);
        ReflectionTestUtils.setField(interceptor, "jwtTokenService", JWT);
        ReflectionTestUtils.setField(interceptor, "adminShopAccessService", stores);

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(anyString())).thenAnswer(call ->
                ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes())
                        .getRequest().getAttribute(call.getArgument(0)));
        when(request.getParameter(anyString())).thenAnswer(call ->
                ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes())
                        .getRequest().getParameter(call.getArgument(0)));
        when(request.getHeader(anyString())).thenAnswer(call ->
                ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes())
                        .getRequest().getHeader(call.getArgument(0)));
        when(request.getParameterValues(anyString())).thenAnswer(call ->
                ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes())
                        .getRequest().getParameterValues(call.getArgument(0)));
        when(request.getRequestURI()).thenAnswer(call -> ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest().getRequestURI());
        when(request.getContextPath()).thenReturn("");
        AdminReportController reports = new AdminReportController();
        ReflectionTestUtils.setField(reports, "httpServletRequest", request);
        ReflectionTestUtils.setField(reports, "shopService", shops);
        ReflectionTestUtils.setField(reports, "orderService", orders);
        ReflectionTestUtils.setField(reports, "memberRechargeService", recharges);
        ReflectionTestUtils.setField(reports, "dailyCloseService", dailyClose);
        ReflectionTestUtils.setField(reports, "reportOrderAggregate", reportOrders);
        CashierMenuController menu = new CashierMenuController();
        ReflectionTestUtils.setField(menu, "dishService", dishes);
        ReflectionTestUtils.setField(menu, "request", request);
        AdminTakeoutController delivery = new AdminTakeoutController();
        ReflectionTestUtils.setField(delivery, "takeoutDeliveryService", deliveries);
        ReflectionTestUtils.setField(delivery, "httpServletRequest", request);
        ReflectionTestUtils.setField(delivery, "shopService", shops);

        CashierAuthController login = new CashierAuthController();
        ReflectionTestUtils.setField(login, "adminJwtLoginService", loginService);
        ReflectionTestUtils.setField(login, "securityAuditService", mock(SecurityAuditService.class));

        ReflectionTestUtils.setField(login, "adminService", admins);
        ReflectionTestUtils.setField(login, "adminPermissionService", permissions);
        ReflectionTestUtils.setField(login, "adminShopAccessService", stores);
        AdminAppVersionController version = new AdminAppVersionController();
        AdminAppVersionMapper versions = mock(AdminAppVersionMapper.class);
        AdminAppVersion policy = new AdminAppVersion();
        policy.setLatest("2.1.0");
        policy.setMin_supported("2.0.0");
        policy.setDownload_url("/admin/app/packages/windows/pos.exe");
        when(versions.findCurrent("windows", "pos")).thenReturn(policy);
        ReflectionTestUtils.setField(version, "versionMapper", versions);
        ReflectionTestUtils.setField(version, "httpServletRequest", request);
        WebAppConfigurer web = new WebAppConfigurer();
        ReflectionTestUtils.setField(web, "sysInterceptor", interceptor);
        ReflectionTestUtils.setField(web, "kdsDeviceAuthInterceptor", mock(KdsDeviceAuthInterceptor.class));
        ReflectionTestUtils.setField(web, "kdsLegacyWriteRetirementInterceptor",
                mock(KdsLegacyWriteRetirementInterceptor.class));
        ReflectionTestUtils.setField(web, "userIdentityInterceptor", mock(UserIdentityInterceptor.class));

        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        if (enabled) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test",
                    Collections.singletonMap(FLAG, "true")));
        }
        context.addBeanFactoryPostProcessor(beans -> {
            beans.registerSingleton("testMenuReader", menu);
            beans.registerSingleton("testDeliveryReader", delivery);
            beans.registerSingleton("testLogin", login);
            beans.registerSingleton("testVersionReader", version);
            beans.registerSingleton("testReportReader", reports);
            beans.registerSingleton("testCloseReader", dailyClose);
            beans.registerSingleton("testReportOrders", reportOrders);
            beans.registerSingleton("testShopReader", shops);
            beans.registerSingleton("testWeb", web);
        });
        context.register(CompatibilityTestConfiguration.class);
        context.refresh();
        return MockMvcBuilders.webAppContextSetup(context).addFilters(new RequestBodyCacheFilter()).build();
    }

    private static Map<String, Object> menuInput(int start, int size) {
        Map<String, Object> result = new HashMap<>();
        result.put("shop_id", 7);
        result.put("start", start);
        result.put("pageSize", size);
        return result;
    }

    @Configuration
    @EnableWebMvc
    @ComponentScan(basePackageClasses = CashierV2CompatibilityTest.class, useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
                    pattern = "com\\.lanf\\.controller\\.cashier\\.CashierV2(?:Report)?CompatibilityController"))
    static class CompatibilityTestConfiguration {
    }
}
