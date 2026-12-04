package com.lanf.controller.admin;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.config.ApiPermissionMapping;
import com.lanf.config.ZsqSystemSettings;
import com.lanf.dto.CategorySalesDTO;
import com.lanf.dto.DishSalesDTO;
import com.lanf.entity.*;
import com.lanf.integration.config.ZsqProperties;
import com.lanf.integration.remote.ZsqRemoteClient;
import com.lanf.integration.remote.dto.ZsqLoginRequest;
import com.lanf.integration.remote.dto.ZsqLoginTokenData;
import com.lanf.integration.security.CourierCredentialCipher;
import com.lanf.integration.service.CourierPlatformCredentialRepository;
import com.lanf.integration.service.ZsqAuthService;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.mapper.ChannelStatementBatchMapper;
import com.lanf.mapper.ChannelStatementEntryMapper;
import com.lanf.mapper.PaymentLedgerMapper;
import com.lanf.mapper.ReconciliationCaseMapper;
import com.lanf.receivable.model.ReceivableWindowSummary;
import com.lanf.receivable.service.ReceivableService;
import com.lanf.report.service.ReportOrderAggregate;
import com.lanf.service.*;
import com.lanf.service.impl.ReconciliationServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class Wi144AdminBackendTest {

    private static JdbcTemplate newCourierH2Jdbc() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:wi144_" + UUID.randomUUID().toString().replace("-", "")
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE t_takeout_courier_platform ("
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
        return jdbc;
    }

    private static MockHttpServletRequest shopRequest(int shopId) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, shopId);
        req.addHeader("X-Shop-Id", String.valueOf(shopId));
        return req;
    }

    @Test
    void courierCredentialCipherEnforcesShopPlatformAadAndMasking() {
        CourierCredentialCipher cipher = new CourierCredentialCipher("wi144-test-master-secret-32bytes-minimum!!");
        assertTrue(cipher.isConfigured());

        String encrypted = cipher.encrypt(1, "ZSQ", "Secret#2026");
        assertTrue(encrypted.startsWith("enc:v1:"));
        assertEquals("Secret#2026", cipher.decrypt(1, "zsq", encrypted));

        // Cross-shop and cross-platform AAD mismatch must fail closed
        assertThrows(IllegalStateException.class, () -> cipher.decrypt(2, "ZSQ", encrypted));
        assertThrows(IllegalStateException.class, () -> cipher.decrypt(1, "SF_CITY", encrypted));

        // Key fallback chain
        CourierCredentialCipher fallbackCipher = new CourierCredentialCipher(
                "", "", "", "jwt-fallback-secret-for-wi144-32-bytes");
        assertTrue(fallbackCipher.isConfigured());

        // Account masking
        assertEquals("159****7545", CourierCredentialCipher.maskAccount("15912347545"));
        assertEquals("me****01", CourierCredentialCipher.maskAccount("merchant01"));
        assertTrue(CourierCredentialCipher.isMaskPlaceholder("159****7545"));
        assertTrue(CourierCredentialCipher.isMaskPlaceholder("******"));
        assertFalse(CourierCredentialCipher.isMaskPlaceholder("NewPass!123"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void platformControllerManagesEncryptedBuiltinZsqAndBlocksBuiltinDeletion() {
        JdbcTemplate jdbc = newCourierH2Jdbc();
        CourierCredentialCipher cipher = new CourierCredentialCipher("wi144-platform-master-key-32-bytes-ok");
        ZsqProperties zsqProps = new ZsqProperties();
        CourierPlatformCredentialRepository repo = new CourierPlatformCredentialRepository(jdbc, cipher, zsqProps);
        ZsqRemoteClient remoteClient = mock(ZsqRemoteClient.class);
        ZsqAuthService authService = spy(new ZsqAuthService(remoteClient, zsqProps, repo));
        ZsqSystemSettings settings = new ZsqSystemSettings(false, true);

        AdminTakeoutCourierPlatformController controller = new AdminTakeoutCourierPlatformController(
                jdbc, cipher, repo, authService, settings);

        MockHttpServletRequest req = shopRequest(3);

        // 1. List auto-seeds built-in ZSQ row in DB (no id=0 ZSQ_BUILTIN)
        R listRes = controller.list(req);
        assertEquals(0, listRes.get("code"));
        List<Map<String, Object>> items = (List<Map<String, Object>>) listRes.get("items");
        assertEquals(1, items.size());
        Map<String, Object> zsqItem = items.get(0);
        long zsqId = ((Number) zsqItem.get("id")).longValue();
        assertTrue(zsqId > 0L);
        assertEquals("ZSQ", zsqItem.get("platformCode"));
        assertEquals(true, zsqItem.get("builtin"));
        assertEquals(false, zsqItem.get("hasPassword"));
        assertFalse(zsqItem.containsKey("account_password_cipher"));
        assertFalse(zsqItem.containsKey("accountPassword"));

        // 2. PUT updates ZSQ credentials, encrypts password, syncs autoDispatch, and invalidates shop session
        Map<String, Object> updateBody = new LinkedHashMap<>();
        updateBody.put("accountUsername", "15988887545");
        updateBody.put("accountPassword", "ZsqShop3Pwd!");
        updateBody.put("accountRole", "merchant");
        updateBody.put("loginMode", "password");
        updateBody.put("autoDispatch", true);
        updateBody.put("baseFeeFen", 600);

        R updatedRes = controller.update(zsqId, updateBody, req);
        assertEquals(0, updatedRes.get("code"));
        Map<String, Object> updated = (Map<String, Object>) updatedRes.get("platform");
        assertEquals("15988887545", updated.get("accountUsername"));
        assertEquals("159****7545", updated.get("accountUsernameMasked"));
        assertEquals(true, updated.get("hasPassword"));
        assertEquals(true, updated.get("autoDispatch"));
        assertFalse(updated.containsKey("account_password_cipher"));
        assertFalse(updated.containsKey("accountPassword"));
        assertTrue(settings.isAutoDispatchEnabled(3));
        verify(authService, atLeastOnce()).invalidateShopAuthorization(3);

        String storedCipher = jdbc.queryForObject(
                "SELECT account_password_cipher FROM t_takeout_courier_platform WHERE id = ?",
                String.class, zsqId);
        assertNotNull(storedCipher);
        assertTrue(storedCipher.startsWith("enc:v1:"));
        assertEquals("ZsqShop3Pwd!", cipher.decrypt(3, "ZSQ", storedCipher));

        // 3. Subsequent PUT with blank or masked password preserves existing cipher
        Map<String, Object> partialUpdate = new LinkedHashMap<>();
        partialUpdate.put("baseFeeFen", 700);
        partialUpdate.put("accountPassword", "******");
        R partialRes = controller.update(zsqId, partialUpdate, req);
        assertEquals(0, partialRes.get("code"));
        String preservedCipher = jdbc.queryForObject(
                "SELECT account_password_cipher FROM t_takeout_courier_platform WHERE id = ?",
                String.class, zsqId);
        assertEquals(storedCipher, preservedCipher);

        // 4. Built-in ZSQ row cannot be deleted
        R deleteBuiltin = controller.delete(zsqId, req);
        assertEquals(400, deleteBuiltin.get("code"));

        // 5. Permission inventory includes PUT /admin/takeout/platforms/* and POST /admin/order/invoice/insert-card
        assertEquals("order:config", ApiPermissionMapping.getRequiredPermission("/admin/takeout/platforms/" + zsqId));
        assertEquals("order:operate|order:invoice:operate",
                ApiPermissionMapping.getRequiredPermission("/admin/order/invoice/insert-card"));
    }

    @Test
    void zsqAuthServiceIsolatesCredentialsAndTokensPerShop() {
        JdbcTemplate jdbc = newCourierH2Jdbc();
        CourierCredentialCipher cipher = new CourierCredentialCipher("wi144-zsq-per-shop-secret-key-32b!!");
        ZsqProperties props = new ZsqProperties();
        CourierPlatformCredentialRepository repo = new CourierPlatformCredentialRepository(jdbc, cipher, props);

        repo.ensureBuiltinZsqRow(1);
        repo.ensureBuiltinZsqRow(2);
        jdbc.update("UPDATE t_takeout_courier_platform SET account_username=?, account_password_cipher=? WHERE shop_id=1 AND platform_code='ZSQ'",
                "13800000001", cipher.encrypt(1, "ZSQ", "pwd-shop-1"));
        jdbc.update("UPDATE t_takeout_courier_platform SET account_username=?, account_password_cipher=? WHERE shop_id=2 AND platform_code='ZSQ'",
                "13800000002", cipher.encrypt(2, "ZSQ", "pwd-shop-2"));

        ZsqRemoteClient remote = mock(ZsqRemoteClient.class);
        when(remote.merchantLogin(any(ZsqLoginRequest.class))).thenAnswer(inv -> {
            ZsqLoginRequest req = inv.getArgument(0);
            ZsqLoginTokenData tok = new ZsqLoginTokenData();
            tok.setTokenHead("Bearer ");
            tok.setToken("tok-" + req.getUsername() + "-" + req.getPassword());
            return tok;
        });

        ZsqAuthService authService = new ZsqAuthService(remote, props, repo);
        String auth1 = authService.executeWithShopAuth(1, a -> a);
        String auth2 = authService.executeWithShopAuth(2, a -> a);
        assertEquals("Bearer tok-13800000001-pwd-shop-1", auth1);
        assertEquals("Bearer tok-13800000002-pwd-shop-2", auth2);

        // Cached calls do not re-login until invalidated
        assertEquals(auth1, authService.getShopAuthorization(1));
        assertEquals(auth2, authService.getShopAuthorization(2));
        verify(remote, times(2)).merchantLogin(any());

        authService.invalidateShopAuthorization(1);
        authService.getShopAuthorization(1);
        authService.getShopAuthorization(2);
        verify(remote, times(3)).merchantLogin(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void businessOverviewPopulatesAllFourTabsForSingleAndMultiDayWindows() {
        AdminReportController controller = new AdminReportController();
        IShopService shopService = mock(IShopService.class);
        IOrderService orderService = mock(IOrderService.class);
        IMemberRechargeService rechargeService = mock(IMemberRechargeService.class);
        IUserService userService = mock(IUserService.class);
        IShopMemberWalletService walletService = mock(IShopMemberWalletService.class);
        ITableService tableService = mock(ITableService.class);
        ReceivableService receivableService = mock(ReceivableService.class);
        IDailyCloseService dailyCloseService = mock(IDailyCloseService.class);
        ReportOrderAggregate aggregate = mock(ReportOrderAggregate.class);

        MockHttpServletRequest request = shopRequest(5);
        Shop shop = new Shop();
        shop.setId(5);
        shop.setName("五号直营店");
        shop.setSettle_time("04:00");
        when(shopService.getById(5)).thenReturn(shop);

        ReflectionTestUtils.setField(controller, "httpServletRequest", request);
        ReflectionTestUtils.setField(controller, "shopService", shopService);
        ReflectionTestUtils.setField(controller, "orderService", orderService);
        ReflectionTestUtils.setField(controller, "memberRechargeService", rechargeService);
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "shopMemberWalletService", walletService);
        ReflectionTestUtils.setField(controller, "tableService", tableService);
        ReflectionTestUtils.setField(controller, "receivableService", receivableService);
        ReflectionTestUtils.setField(controller, "dailyCloseService", dailyCloseService);
        ReflectionTestUtils.setField(controller, "reportOrderAggregate", aggregate);

        Order dineIn = new Order();
        dineIn.setId(101);
        dineIn.setShop_id(5);
        dineIn.setTransac_status("success");
        dineIn.setDineInOrTakeOut("堂食");
        dineIn.setTable_number("A01");
        dineIn.setNumber_of_diners("4");
        dineIn.setSett_amount(120.0d);
        dineIn.setService_fee(10.0d);
        dineIn.setDiscount_amount(10.0d);
        dineIn.setRefund_amount(0.0d);
        dineIn.setPay_amount_wechat(100.0d);
        dineIn.setPay_amount_balance(20.0d);

        Order delivery = new Order();
        delivery.setId(102);
        delivery.setShop_id(5);
        delivery.setTransac_status("success");
        delivery.setDineInOrTakeOut("外卖");
        delivery.setNumber_of_diners("1");
        delivery.setSett_amount(50.0d);
        delivery.setService_fee(0.0d);
        delivery.setDiscount_amount(5.0d);
        delivery.setRefund_amount(0.0d);
        delivery.setPay_amount_alipay(45.0d);

        Order openTable = new Order();
        openTable.setId(103);
        openTable.setShop_id(5);
        openTable.setTransac_status("unsettled");
        openTable.setTable_number("B02");
        openTable.setNumber_of_diners("3");
        openTable.setSett_amount(80.0d);
        openTable.setDiscount_amount(0.0d);

        when(orderService.list(any(Wrapper.class))).thenAnswer(inv -> {
            com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<?> w = inv.getArgument(0);
            if (w != null) {
                w.getCustomSqlSegment();
                if (w.getParamNameValuePairs().containsValue("unsettled")) {
                    return Collections.singletonList(openTable);
                }
            }
            return Arrays.asList(dineIn, delivery);
        });

        DishSalesDTO d1 = new DishSalesDTO();
        d1.setDish_name("招牌烤鱼");
        d1.setTotal_quantity(3L);
        d1.setTotal_sales("160.00");
        when(orderService.statisticsDishSales(anyMap())).thenReturn(Collections.singletonList(d1));

        CategorySalesDTO c1 = new CategorySalesDTO();
        c1.setCid("cat-1");
        c1.setCategory_name("招牌主菜");
        c1.setTotal_sales("160.00");
        when(orderService.statisticsCategorySales(anyMap())).thenReturn(Collections.singletonList(c1));

        Table t1 = new Table(); t1.setId(1); t1.setShop_id(5); t1.setStatus(1);
        Table t2 = new Table(); t2.setId(2); t2.setShop_id(5); t2.setStatus(0);
        when(tableService.list(any(Wrapper.class))).thenReturn(Arrays.asList(t1, t2));

        MemberRecharge mr = new MemberRecharge();
        mr.setShop_id(5);
        mr.setStatus("success");
        mr.setRecharge_amount(new BigDecimal("200.00"));
        mr.setGift_amount(new BigDecimal("30.00"));
        mr.setTotal_amount(new BigDecimal("230.00"));
        when(rechargeService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(mr));

        when(userService.count(any(Wrapper.class))).thenReturn(2, 18);
        ShopMemberWallet wallet = ShopMemberWallet.builder()
                .shop_id(5).user_id(9).principal_balance(new BigDecimal("300.00"))
                .gift_balance(new BigDecimal("50.00")).build();
        when(walletService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(wallet));
        when(receivableService.summarizeWindow(any(), eq(5), any(), any()))
                .thenReturn(new ReceivableWindowSummary(0L, 1500L, 0L, 0L, 0L, 1L));

        when(aggregate.rowForShop(eq(5), anyString(), anyString(), anyString()))
                .thenReturn(Arrays.asList("2026-10-01~2026-10-03", "2", "180.00", "165.00", "15.00", "10.00", "0.00"));

        R res = controller.businessOverview("2026-10-01", "2026-10-03", 5, true);
        assertEquals(0, res.get("code"));
        Map<String, Object> ov = (Map<String, Object>) res.get("overview");
        List<String> unavailable = (List<String>) ov.get("unavailable");
        assertFalse(unavailable.contains("unsettled"));
        assertFalse(unavailable.contains("discounts"));
        assertFalse(unavailable.contains("dishSales"));
        assertFalse(unavailable.contains("member"));
        assertFalse(unavailable.contains("reconciliation.channelGroups"));

        Map<String, Object> unsettled = (Map<String, Object>) ov.get("unsettled");
        assertEquals(1, unsettled.get("unsettledOrders"));
        assertEquals(80.0d, unsettled.get("unsettledTotal"));
        assertEquals(2, unsettled.get("totalTables"));

        Map<String, Object> kpis = (Map<String, Object>) ov.get("operationalKpis");
        Map<String, Object> byChannel = (Map<String, Object>) kpis.get("byChannel");
        assertNotNull(byChannel);
        assertTrue(byChannel.containsKey("dineIn"));
        assertTrue(byChannel.containsKey("delivery"));

        Map<String, Object> dishSales = (Map<String, Object>) ov.get("dishSales");
        assertEquals(3L, dishSales.get("soldQuantity"));
        assertEquals(1, ((List<?>) dishSales.get("majorCategories")).size());
        assertEquals(1, ((List<?>) dishSales.get("middleCategories")).size());

        Map<String, Object> reconIncl = (Map<String, Object>) ov.get("reconciliation");
        // 100 wx + 45 ali + 20 bal + 200 rechargePrincipal + 15 receivableRepay = 380.00
        assertEquals(new BigDecimal("380.00"), reconIncl.get("totalCollections"));
        assertFalse(((List<?>) reconIncl.get("channelGroups")).isEmpty());

        // Excluding stored balance drops the 20.00 balance tender -> 360.00
        R resExcl = controller.businessOverview("2026-10-01", "2026-10-03", 5, false);
        Map<String, Object> reconExcl = (Map<String, Object>) ((Map<?, ?>) resExcl.get("overview")).get("reconciliation");
        assertEquals(new BigDecimal("360.00"), reconExcl.get("totalCollections"));

        Map<String, Object> member = (Map<String, Object>) ov.get("member");
        assertEquals(new BigDecimal("230.00"), member.get("rechargeTotal"));
        assertEquals(new BigDecimal("350.00"), member.get("storedBalancePool"));
        assertEquals(1L, member.get("activeBalanceMembers"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void reconciliationControllerAndServiceSupportDateRanges() {
        ReconciliationServiceImpl service = new ReconciliationServiceImpl();
        ChannelStatementBatchMapper batchMapper = mock(ChannelStatementBatchMapper.class);
        ChannelStatementEntryMapper entryMapper = mock(ChannelStatementEntryMapper.class);
        ReconciliationCaseMapper caseMapper = mock(ReconciliationCaseMapper.class);
        PaymentLedgerMapper ledgerMapper = mock(PaymentLedgerMapper.class);
        IOrderService orderService = mock(IOrderService.class);
        IShopService shopService = mock(IShopService.class);

        Shop shop = new Shop();
        shop.setId(1);
        shop.setName("总店");
        shop.setSettle_time("04:00");
        when(shopService.getById(1)).thenReturn(shop);

        ReflectionTestUtils.setField(service, "batchMapper", batchMapper);
        ReflectionTestUtils.setField(service, "entryMapper", entryMapper);
        ReflectionTestUtils.setField(service, "caseMapper", caseMapper);
        ReflectionTestUtils.setField(service, "ledgerMapper", ledgerMapper);
        ReflectionTestUtils.setField(service, "orderService", orderService);
        ReflectionTestUtils.setField(service, "shopService", shopService);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());

        when(batchMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());
        when(ledgerMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(caseMapper.selectList(any())).thenReturn(Collections.emptyList());

        AdminReconciliationController controller = new AdminReconciliationController();
        MockHttpServletRequest req = shopRequest(1);
        ReflectionTestUtils.setField(controller, "reconciliationService", service);
        ReflectionTestUtils.setField(controller, "request", req);

        R overviewRes = controller.getOverview(null, "2026-10-01", "2026-10-07", null, null);
        assertEquals(0, overviewRes.get("code"));
        assertEquals("2026-10-01~2026-10-07", overviewRes.get("business_day"));
        assertEquals("2026-10-01", overviewRes.get("start_date"));
        assertEquals("2026-10-07", overviewRes.get("end_date"));

        R batchesRes = controller.getBatches(null, "2026-10-01", "2026-10-07", null, null, "WECHAT");
        assertEquals(0, batchesRes.get("code"));

        R casesRes = controller.getCases(null, "2026-10-01", "2026-10-07", null, null, "OPEN", null);
        assertEquals(0, casesRes.get("code"));

        // Invalid reversed range returns 400
        R badRange = controller.getOverview(null, "2026-10-08", "2026-10-01", null, null);
        assertEquals(400, badRange.get("code"));
    }

    @Test
    void auditLogMaskRedactsAccountPasswordAndUpdateRebindsAadOnPlatformRename() {
        String rawJson = "{\"accountUsername\":\"15915897545\",\"accountPassword\":\"SuperSecret#2026\",\"account_password\":\"AltSecret!\",\"appSecret\":\"AppSec99\"}";
        String masked = com.lanf.adminlog.util.LogMaskUtil.mask(rawJson);
        assertFalse(masked.contains("SuperSecret#2026"));
        assertFalse(masked.contains("AltSecret!"));
        assertFalse(masked.contains("AppSec99"));
        assertTrue(masked.contains("\"accountPassword\":\"****\""));
        assertTrue(masked.contains("\"account_password\":\"****\""));
        assertTrue(masked.contains("\"appSecret\":\"****\""));

        // Verify AAD re-binds cleanly when custom platformCode changes while accountPassword is masked
        JdbcTemplate jdbc = newCourierH2Jdbc();
        CourierCredentialCipher cipher = new CourierCredentialCipher("Wi144UnitTestMasterKey_2026_Secret_32B!");
        ZsqProperties props = new ZsqProperties();
        CourierPlatformCredentialRepository repo = new CourierPlatformCredentialRepository(jdbc, cipher, props);
        ZsqAuthService authService = mock(ZsqAuthService.class);
        AdminTakeoutCourierPlatformController ctrl = new AdminTakeoutCourierPlatformController(
                jdbc, cipher, repo, authService, null);

        MockHttpServletRequest req = shopRequest(1);
        Map<String, Object> createBody = new LinkedHashMap<>();
        createBody.put("platformName", "达达快送");
        createBody.put("platformCode", "DADA_OLD");
        createBody.put("integrationType", "DIRECT_API");
        createBody.put("accountUsername", "dada_user");
        createBody.put("accountPassword", "CustomPass#77");
        R createRes = ctrl.create(createBody, req);
        assertEquals(0, createRes.get("code"));

        Long customId = jdbc.queryForObject(
                "SELECT id FROM t_takeout_courier_platform WHERE shop_id = 1 AND platform_code = 'DADA_OLD'",
                Long.class);
        String oldCipher = jdbc.queryForObject(
                "SELECT account_password_cipher FROM t_takeout_courier_platform WHERE id = ?",
                String.class, customId);
        assertNotNull(oldCipher);
        assertEquals("CustomPass#77", cipher.decrypt(1, "DADA_OLD", oldCipher));

        Map<String, Object> renameBody = new LinkedHashMap<>();
        renameBody.put("platformCode", "DADA_NEW");
        renameBody.put("platformName", "达达快送新版");
        renameBody.put("accountPassword", "******");

        R updateRes = ctrl.update(customId, renameBody, req);
        assertEquals(0, updateRes.get("code"));
        String newCipher = jdbc.queryForObject(
                "SELECT account_password_cipher FROM t_takeout_courier_platform WHERE id = ?",
                String.class, customId);
        assertNotNull(newCipher);
        assertNotEquals(oldCipher, newCipher);
        assertEquals("CustomPass#77", cipher.decrypt(1, "DADA_NEW", newCipher));
    }
}
