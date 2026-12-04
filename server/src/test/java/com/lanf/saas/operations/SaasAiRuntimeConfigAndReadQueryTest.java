package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lanf.entity.R;
import com.lanf.saas.tenant.controller.AdminSaasSuperController;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.service.IDailyCloseService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SaasAiRuntimeConfigAndReadQueryTest {
    private JdbcTemplate db;
    private SaasAiRuntimeConfigService configService;
    private MerchantReadQueryService readQueryService;
    private AdminSaasSuperController superController;

    @BeforeEach
    void setup() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE t_api_permission(method VARCHAR(8), path_pattern VARCHAR(128), permission_code VARCHAR(64), remark VARCHAR(128))");
        db.execute("CREATE TABLE v2_saas_tenant(id BIGINT PRIMARY KEY, tenant_code VARCHAR(48), name VARCHAR(128), status VARCHAR(32))");
        db.execute("CREATE TABLE v2_saas_store(id BIGINT PRIMARY KEY, tenant_id BIGINT, name VARCHAR(128), legacy_shop_id INT, source_mode VARCHAR(32), status VARCHAR(32))");
        db.execute("CREATE TABLE t_order(id INT PRIMARY KEY, order_no VARCHAR(64), table_number VARCHAR(32), shop_id INT, transac_status VARCHAR(32), is_test INT, order_receiving VARCHAR(32), pay_time TIMESTAMP, order_time TIMESTAMP, sett_amount DOUBLE, discount_amount DOUBLE, refund_amount DOUBLE, pay_amount_wechat DOUBLE, pay_amount_alipay DOUBLE, pay_amount_balance DOUBLE, pay_amount_cash DOUBLE, pay_amount_gift DOUBLE)");
        db.execute("CREATE TABLE t_order_detail(id INT PRIMARY KEY, mId INT, name VARCHAR(128), quantity INT, refunded_quantity INT, total_price DOUBLE)");
        db.execute("CREATE TABLE t_dish(id INT PRIMARY KEY, name VARCHAR(128), unitprice DECIMAL(10,2), onsale INT)");
        db.execute("CREATE TABLE t_dish_shop(id INT PRIMARY KEY, shop_id INT, dish_id INT, unitprice DECIMAL(10,2), stock INT, onsale INT)");
        db.execute("CREATE TABLE t_material(id INT PRIMARY KEY, shop_id INT, name VARCHAR(128), unit VARCHAR(32), stock_qty DECIMAL(10,2), min_stock_qty DECIMAL(10,2))");
        db.execute("CREATE TABLE t_inventory_supplier(id INT PRIMARY KEY, shop_id INT, name VARCHAR(128))");
        db.execute("CREATE TABLE t_inventory_warehouse(id INT PRIMARY KEY, shop_id INT, name VARCHAR(128))");

        new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V201__merchant_capability_registry.sql"),
                new ClassPathResource("db/migration/V222__saas_ai_runtime_config_and_read_capabilities.sql"),
                new ClassPathResource("db/migration/V223__saas_ai_llm_diverse_config.sql"),
                new ClassPathResource("db/migration/V224__saas_ai_react_max_steps.sql")
        ).execute(ds);

        db.update("INSERT INTO v2_saas_tenant VALUES (1, 'TNT-01', '总店租户', 'ACTIVE')");
        db.update("INSERT INTO v2_saas_store VALUES (10, 1, '测试旗舰店', 101, 'POS', 'ACTIVE')");

        configService = new SaasAiRuntimeConfigService(db);
        readQueryService = new MerchantReadQueryService(db);
        superController = new AdminSaasSuperController(db);
        ReflectionTestUtils.setField(superController, "aiRuntimeConfigService", configService);
    }

    @Test
    @SuppressWarnings("unchecked")
    void superAdminUpdatesAiConfigActivatesStoreAndMasksApiKey() {
        Map<String, Object> updateBody = new LinkedHashMap<>();
        updateBody.put("registryEnabled", true);
        updateBody.put("operationsEnabled", true);
        updateBody.put("modelEnabled", true);
        updateBody.put("providerCode", "DEEPSEEK");
        updateBody.put("apiUrl", "https://api.deepseek.com/chat/completions");
        updateBody.put("modelName", "deepseek-chat");
        updateBody.put("apiKey", "sk-1234567890abcdef");

        R putRes = superController.updateAiConfig(updateBody, null);
        assertEquals(0, putRes.get("code"));
        Map<String, Object> updated = (Map<String, Object>) putRes.get("data");
        assertEquals(Boolean.TRUE, updated.get("registryEnabled"));
        assertEquals(Boolean.TRUE, updated.get("apiKeyConfigured"));
        assertEquals("sk-1****cdef", updated.get("apiKeyMasked"));
        assertNull(updated.get("apiKey"));

        int expectedCaps = CapabilitySpec.ALL_DEPLOYED.size();
        R actRes = superController.activateStoreAi(10L, Collections.singletonMap("enabled", true), null);
        assertEquals(0, actRes.get("code"));
        Map<String, Object> actData = (Map<String, Object>) actRes.get("data");
        assertEquals(expectedCaps, ((Number) actData.get("syncedCapabilities")).intValue());
        assertEquals(Boolean.TRUE, actData.get("modelBindingEnabled"));

        R getRes = superController.getAiConfig(null);
        Map<String, Object> overview = (Map<String, Object>) getRes.get("data");
        List<Map<String, Object>> caps = (List<Map<String, Object>>) overview.get("capabilities");
        assertEquals(expectedCaps, caps.size());
        List<Map<String, Object>> stores = (List<Map<String, Object>>) overview.get("stores");
        assertEquals(1, stores.size());
        assertEquals(expectedCaps, ((Number) stores.get(0).get("enabledCapabilities")).intValue());
        assertEquals(Boolean.TRUE, stores.get(0).get("modelBindingEnabled"));

        R healthRes = superController.refreshAiHealth(null);
        assertEquals(expectedCaps, ((Number) healthRes.get("refreshedCount")).intValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void merchantReadQueryServiceReadsScopedReportDailyDishAndInventory() {
        db.execute("CREATE TABLE t_shop(id INT PRIMARY KEY, settle_time VARCHAR(16))");
        db.update("INSERT INTO t_shop VALUES (101, '07:00')");
        db.update("INSERT INTO t_order VALUES (1, 'ORD20261201001', 'A01', 101, 'success', 0, 'rec_order', TIMESTAMP '2026-12-01 12:00:00', TIMESTAMP '2026-12-01 11:55:00', 200.0, 20.0, 10.0, 120.0, 50.0, 0.0, 0.0, 0.0)");
        // 03:00 订单属于 2026-11-30 营业日（切日 07:00），不应计入 2026-12-01
        db.update("INSERT INTO t_order VALUES (2, 'ORD20261201000', 'A02', 101, 'success', 0, 'rec_order', TIMESTAMP '2026-12-01 03:00:00', TIMESTAMP '2026-12-01 02:55:00', 99.0, 0.0, 0.0, 99.0, 0.0, 0.0, 0.0, 0.0)");
        db.update("INSERT INTO t_order_detail VALUES (1, 1, '招牌羊肉串', 20, 0, 140.0)");
        db.update("INSERT INTO t_order_detail VALUES (2, 1, '秘制烤茄子', 3, 1, 45.0)");
        db.update("INSERT INTO t_dish VALUES (501, '招牌羊肉串', 6.50, 1)");
        db.update("INSERT INTO t_dish_shop VALUES (1, 101, 501, 7.00, 88, 1)");
        db.update("INSERT INTO t_material VALUES (301, 101, '羊腿肉', 'kg', 2.0, 5.0)");
        db.update("INSERT INTO t_inventory_supplier VALUES (401, 101, '草原牧场直供')");
        db.update("INSERT INTO t_inventory_warehouse VALUES (601, 101, '总店冷库')");

        IDailyCloseService dailyCloseService = mock(IDailyCloseService.class);
        Map<String, Object> mockDaily = new LinkedHashMap<>();
        mockDaily.put("stat_date", "2026-11-30");
        mockDaily.put("close_state", "CLOSED");
        mockDaily.put("snapshot_no", "DSN2026113000013345");
        Map<String, Object> sum = new LinkedHashMap<>();
        sum.put("net_sales", 714.0);
        sum.put("order_count", 13);
        mockDaily.put("summary", sum);
        Map<String, Object> ver = new LinkedHashMap<>();
        ver.put("all_passed", false);
        ver.put("channel_vs_net_sales_diff_fen", 11000L);
        ver.put("unlinked_payment_net_fen", 11000L);
        mockDaily.put("verification", ver);
        when(dailyCloseService.getDailyContext(eq(101), eq(12), eq("2026-11-30"), eq(30))).thenReturn(mockDaily);
        ReflectionTestUtils.setField(readQueryService, "dailyCloseService", dailyCloseService);

        TenantContext ctx = new TenantContext(1L, "t", 2L, 12, "OWNER", 10L, 101, "POS", "Asia/Shanghai", "04:00", null);
        ObjectMapper om = new ObjectMapper();

        ObjectNode repArgs = om.createObjectNode().put("fromDate", "2026-12-01").put("toDate", "2026-12-01");
        Map<String, Object> repRes = readQueryService.executeRead(ctx, "report.overview.read", repArgs);
        // 实收净额 = sett_amount (200) - discount_amount (20) - refund_amount (10) = 170.00 (= 微信 120 + 支付宝 50)，且 03:00 跨夜单不计入 12-01 营业日
        assertTrue(repRes.get("summary").toString().contains("170.00"));
        assertTrue(repRes.get("summary").toString().contains("07:00"));
        assertTrue(repRes.get("summary").toString().contains("有效成交 1 单"));
        assertTrue(repRes.get("summary").toString().contains("微信 ¥120.00"));

        ObjectNode topArgs = om.createObjectNode().put("fromDate", "2026-12-01").put("toDate", "2026-12-01").put("limit", 5);
        Map<String, Object> topRes = readQueryService.executeRead(ctx, "report.topDishes.read", topArgs);
        assertTrue(topRes.get("summary").toString().contains("招牌羊肉串"));
        assertTrue(topRes.get("summary").toString().contains("20 份"));

        ObjectNode ordArgs = om.createObjectNode().put("fromDate", "2026-12-01").put("toDate", "2026-12-01").put("refundOnly", true);
        Map<String, Object> ordRes = readQueryService.executeRead(ctx, "order.recent.read", ordArgs);
        assertTrue(ordRes.get("summary").toString().contains("ORD20261201001"));
        assertTrue(ordRes.get("summary").toString().contains("已退 ¥10.00"));

        ObjectNode dailyArgs = om.createObjectNode().put("statDate", "2026-11-30");
        Map<String, Object> dailyRes = readQueryService.executeRead(ctx, "daily.close.read", dailyArgs);
        assertTrue(dailyRes.get("summary").toString().contains("714.00"));
        assertTrue(dailyRes.get("summary").toString().contains("110.00"));

        ObjectNode dishArgs = om.createObjectNode().put("keyword", "羊肉");
        Map<String, Object> dishRes = readQueryService.executeRead(ctx, "dish.catalog.search", dishArgs);
        assertTrue(dishRes.get("summary").toString().contains("#501"));
        assertTrue(dishRes.get("summary").toString().contains("700分"));

        ObjectNode invArgs = om.createObjectNode().put("lowStockOnly", true);
        Map<String, Object> invRes = readQueryService.executeRead(ctx, "inventory.stock.read", invArgs);
        assertTrue(invRes.get("summary").toString().contains("羊腿肉"));
        assertTrue(invRes.get("summary").toString().contains("可用供应商 1 家"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void diverseLlmConfigNormalizesEndpointsAndTestsConnectivity() throws Exception {
        assertEquals("https://ark.cn-beijing.volces.com/api/v3/chat/completions",
                SaasAiRuntimeConfigService.normalizeEndpointUrl("https://ark.cn-beijing.volces.com/api/v3", "OPENAI_COMPATIBLE"));
        assertEquals("https://api.anthropic.com/v1/messages",
                SaasAiRuntimeConfigService.normalizeEndpointUrl("https://api.anthropic.com", "ANTHROPIC_MESSAGES"));
        assertEquals("http://127.0.0.1:11434/v1/chat/completions",
                SaasAiRuntimeConfigService.normalizeEndpointUrl("http://127.0.0.1:11434/v1/", "OPENAI_COMPATIBLE"));

        com.sun.net.httpserver.HttpServer mockServer = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        try {
            mockServer.createContext("/v1/chat/completions", exchange -> {
                byte[] resp = "{\"id\":\"cmpl-1\",\"model\":\"deepseek-v4-1-flash-261017\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"OK\"},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":2}}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, resp.length);
                try (java.io.OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
            mockServer.start();
            int port = mockServer.getAddress().getPort();

            Map<String, Object> updateBody = new LinkedHashMap<>();
            updateBody.put("providerCode", "VOLCENGINE_ARK");
            updateBody.put("apiProtocol", "OPENAI_COMPATIBLE");
            updateBody.put("apiUrl", "http://127.0.0.1:" + port + "/v1");
            updateBody.put("modelName", "deepseek-v4-1-flash-261017");
            updateBody.put("temperature", 0.2);
            updateBody.put("maxTokens", 1200);
            updateBody.put("timeoutMs", 20000);
            updateBody.put("jsonModeEnabled", false);
            updateBody.put("disableThinking", true);
            updateBody.put("extraHeadersJson", "{\"X-Title\":\"OpenDine\"}");
            updateBody.put("apiKey", "sk-test-ark-123456");

            R putRes = superController.updateAiConfig(updateBody, null);
            assertEquals(0, putRes.get("code"));
            Map<String, Object> updated = (Map<String, Object>) putRes.get("data");
            assertEquals("VOLCENGINE_ARK", updated.get("providerCode"));
            assertEquals("http://127.0.0.1:" + port + "/v1/chat/completions", updated.get("resolvedApiUrl"));
            assertEquals(1200, ((Number) updated.get("maxTokens")).intValue());
            assertEquals(Boolean.FALSE, updated.get("jsonModeEnabled"));

            R testRes = superController.testAiConfig(Collections.emptyMap(), null);
            assertEquals(0, testRes.get("code"));
            Map<String, Object> diag = (Map<String, Object>) testRes.get("data");
            assertEquals(Boolean.TRUE, diag.get("ok"));
            assertEquals(200, ((Number) diag.get("httpStatus")).intValue());
            assertEquals("OK", diag.get("replyPreview"));
            assertEquals(9, ((Number) diag.get("promptTokens")).intValue());
            assertEquals(2, ((Number) diag.get("completionTokens")).intValue());
        } finally {
            mockServer.stop(0);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void entitledTenantUnlocksAllStoresForAiCapabilitiesAndModelWithoutManualStoreRows() {
        db.update("INSERT INTO v2_saas_store VALUES (11, 1, '大鹏路分店', 102, 'POS', 'ACTIVE')");
        db.update("INSERT INTO v2_saas_tenant VALUES (2, 'TNT-02', '免费租户', 'ACTIVE')");
        db.update("INSERT INTO v2_saas_store VALUES (20, 2, '免费门店', 201, 'POS', 'ACTIVE')");

        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("registryEnabled", true);
        cfg.put("operationsEnabled", true);
        cfg.put("modelEnabled", true);
        cfg.put("providerCode", "OPENAI_COMPATIBLE");
        cfg.put("apiUrl", "https://api.deepseek.com/chat/completions");
        cfg.put("modelName", "deepseek-chat");
        cfg.put("apiKey", "sk-tenant-wide-test-1234");
        configService.updateGlobalConfig(cfg, 2);

        com.lanf.saas.entitlement.service.EntitlementService entitlements = mock(com.lanf.saas.entitlement.service.EntitlementService.class);
        when(entitlements.checkFeature(eq(1L), anyLong(), eq("ai.chat.use")))
                .thenReturn(com.lanf.saas.entitlement.service.EntitlementDecision.allow("ai.chat.use", "AI_OPS", "ACTIVE", "ALLOWED"));
        when(entitlements.checkFeature(eq(2L), anyLong(), eq("ai.chat.use")))
                .thenReturn(com.lanf.saas.entitlement.service.EntitlementDecision.deny("ai.chat.use", "FREE", "FREE", "PLAN_UPGRADE_REQUIRED", "未开通", "AI_OPS"));
        ReflectionTestUtils.setField(configService, "entitlementService", entitlements);

        com.lanf.service.IAdminPermissionService perms = mock(com.lanf.service.IAdminPermissionService.class);
        when(perms.getPermissionCodesByAdminId(12)).thenReturn(new HashSet<>(Arrays.asList(
                "report:view", "dish:manage", "inventory:view", "shop:manage")));
        com.lanf.service.IAdminShopAccessService shops = mock(com.lanf.service.IAdminShopAccessService.class);
        when(shops.listAccessibleShopIds(12)).thenReturn(new HashSet<>(Arrays.asList(101, 102, 201)));
        org.springframework.beans.factory.ListableBeanFactory beans = mock(org.springframework.beans.factory.ListableBeanFactory.class);
        when(beans.containsBean(anyString())).thenReturn(true);

        CapabilityRegistry registry = new CapabilityRegistry(db, entitlements, perms, shops, beans, false, false);
        ReflectionTestUtils.setField(registry, "runtimeConfigService", configService);

        MerchantModelAdapter model = new MerchantModelAdapter(db, false, "");
        ReflectionTestUtils.setField(model, "runtimeConfigService", configService);
        ReflectionTestUtils.setField(model, "entitlementService", entitlements);

        // Tenant 1, Store 11 has NO rows in saas_ai_capability_store and NO rows in saas_ai_model_binding
        TenantContext store11Ctx = new TenantContext(1L, "TNT-01", 2L, 12, "OWNER", 11L, 102, "POS", "Asia/Shanghai", "04:00", null);
        List<ObjectNode> store11Caps = registry.discover(store11Ctx, null);
        assertTrue(store11Caps.stream().anyMatch(c -> "report.overview.read".equals(c.path("actionId").asText())));
        assertTrue(store11Caps.stream().anyMatch(c -> "daily.close.read".equals(c.path("actionId").asText())));
        assertTrue(store11Caps.stream().anyMatch(c -> "dish.catalog.search".equals(c.path("actionId").asText())));
        assertTrue(store11Caps.stream().anyMatch(c -> "inventory.stock.read".equals(c.path("actionId").asText())));
        assertTrue(store11Caps.stream().anyMatch(c -> "weather.forecast.read".equals(c.path("actionId").asText())));
        assertTrue(store11Caps.stream().anyMatch(c -> "map.poi.search".equals(c.path("actionId").asText())));
        assertTrue(store11Caps.stream().anyMatch(c -> "prep.forecast.read".equals(c.path("actionId").asText())));
        assertTrue(store11Caps.stream().anyMatch(c -> "member.summary.read".equals(c.path("actionId").asText())));
        assertTrue(store11Caps.stream().anyMatch(c -> "table.live.read".equals(c.path("actionId").asText())));
        assertTrue(model.configured(store11Ctx));

        // Tenant 2 (FREE) without ai.chat.use is still denied
        TenantContext freeStoreCtx = new TenantContext(2L, "TNT-02", 3L, 12, "OWNER", 20L, 201, "POS", "Asia/Shanghai", "04:00", null);
        assertTrue(registry.discover(freeStoreCtx, null).isEmpty());
        assertFalse(model.configured(freeStoreCtx));

        // Super-admin overview reflects tenant-wide entitlement for Store 11 automatically
        Map<String, Object> overview = configService.getSuperConfigOverview(false, false, false, "");
        List<Map<String, Object>> stores = (List<Map<String, Object>>) overview.get("stores");
        Map<String, Object> store11Row = stores.stream()
                .filter(s -> Long.valueOf(11L).equals(s.get("storeId"))).findFirst().orElseThrow(AssertionError::new);
        assertEquals(Boolean.TRUE, store11Row.get("tenantAiEntitled"));
        assertEquals(Boolean.TRUE, store11Row.get("modelBindingEnabled"));
        assertEquals(CapabilitySpec.ALL_DEPLOYED.size(), ((Number) store11Row.get("enabledCapabilities")).intValue());

        // Explicit opt-out on Store 11 is still respected
        db.update("INSERT INTO saas_ai_model_binding (tenant_id, store_id, provider_code, enabled) VALUES (1, 11, 'OPENAI_COMPATIBLE', 0)");
        assertFalse(model.configured(store11Ctx));
        db.update("INSERT INTO saas_ai_capability_store (tenant_id, store_id, action_id, version_no, enabled, health_status, health_checked_at) "
                + "VALUES (1, 11, 'store.profile.read', 1, 0, 'UNKNOWN', CURRENT_TIMESTAMP)");
        assertFalse(registry.discover(store11Ctx, "store.profile.read").stream()
                .anyMatch(c -> "store.profile.read".equals(c.path("actionId").asText())));

        // Sync tenant stores populates store 10 without overriding store 11's explicit disabled rows
        int synced = configService.syncTenantStoresAiCapabilities(1L, 2);
        assertEquals(2, synced);
        assertEquals(1, db.queryForObject("SELECT enabled FROM saas_ai_model_binding WHERE tenant_id=1 AND store_id=10", Integer.class).intValue());
        assertEquals(0, db.queryForObject("SELECT enabled FROM saas_ai_model_binding WHERE tenant_id=1 AND store_id=11", Integer.class).intValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void multiStepReactLoopRespectsConfiguredMaxStepsAndSupportsReadToWriteChaining() throws Exception {
        // 1. Verify super-admin config persists reactMaxSteps (1..10) and rejects out-of-range values
        assertEquals(4, configService.resolveReactMaxSteps());
        Map<String, Object> badSteps = new LinkedHashMap<>();
        badSteps.put("reactMaxSteps", 11);
        assertThrows(IllegalArgumentException.class, () -> configService.updateGlobalConfig(badSteps, 2));

        Map<String, Object> validCfg = new LinkedHashMap<>();
        validCfg.put("registryEnabled", true);
        validCfg.put("operationsEnabled", true);
        validCfg.put("modelEnabled", true);
        validCfg.put("reactMaxSteps", 3);
        Map<String, Object> saved = configService.updateGlobalConfig(validCfg, 2);
        assertEquals(3, ((Number) saved.get("reactMaxSteps")).intValue());
        assertEquals(3, configService.resolveReactMaxSteps());

        // 2. Multi-step Read -> Read -> ANSWER
        TenantContext ctx = new TenantContext(1L, "TNT-01", 2L, 12, "OWNER", 10L, 101, "POS", "Asia/Shanghai", "07:00", null);
        CapabilityRegistry registry = mock(CapabilityRegistry.class);
        when(registry.enabled()).thenReturn(true);
        List<ObjectNode> tools = Arrays.asList(
                CapabilitySpec.find("report.overview.read").view(),
                CapabilitySpec.find("dish.catalog.search").view(),
                CapabilitySpec.find("product.price.update").view()
        );
        when(registry.discover(ctx, null)).thenReturn(tools);
        when(registry.requireCurrent(eq(ctx), anyString(), any())).thenReturn(1);

        MerchantModelAdapter model = mock(MerchantModelAdapter.class);
        MerchantReadQueryService readMock = mock(MerchantReadQueryService.class);
        Map<String, Object> octRes = new LinkedHashMap<>();
        octRes.put("summary", "【营业概览 2026-10-01 ~ 2026-10-31】实收净额 ¥50000.00");
        octRes.put("data", Collections.singletonMap("netSalesYuan", 50000.0));
        Map<String, Object> novRes = new LinkedHashMap<>();
        novRes.put("summary", "【营业概览 2026-11-01 ~ 2026-11-30】实收净额 ¥59822.00");
        novRes.put("data", Collections.singletonMap("netSalesYuan", 59822.0));
        when(readMock.executeRead(eq(ctx), eq("report.overview.read"), any())).thenReturn(octRes, novRes);

        ObjectNode step1 = (ObjectNode) MerchantModelAdapter.JSON.readTree(
                "{\"status\":\"SUPPORTED\",\"actionId\":\"report.overview.read\",\"arguments\":{\"fromDate\":\"2026-10-01\",\"toDate\":\"2026-10-31\"}}");
        ObjectNode step2 = (ObjectNode) MerchantModelAdapter.JSON.readTree(
                "{\"status\":\"SUPPORTED\",\"actionId\":\"report.overview.read\",\"arguments\":{\"fromDate\":\"2026-11-01\",\"toDate\":\"2026-11-30\"}}");
        ObjectNode step3 = (ObjectNode) MerchantModelAdapter.JSON.readTree(
                "{\"status\":\"ANSWER\",\"reply\":\"11月实收净额 ¥59822.00，较10月 ¥50000.00 环比增长 19.64%。\"}");
        when(model.plan(eq(ctx), anyString(), anyList(), anyString(), any(), anyList(), anyInt(), eq(3)))
                .thenReturn(step1, step2, step3);

        MerchantCommandService cmdService = new MerchantCommandService(registry, model);
        ReflectionTestUtils.setField(cmdService, "readQueryService", readMock);
        ReflectionTestUtils.setField(cmdService, "runtimeConfigService", configService);

        ObjectNode compareOut = cmdService.resolve(ctx, "对比10月和11月营业额");
        assertEquals("SUPPORTED", compareOut.path("status").asText());
        assertTrue(compareOut.path("readOnly").asBoolean());
        assertEquals(2, compareOut.path("reactStepCount").asInt());
        assertEquals(3, compareOut.path("reactMaxSteps").asInt());
        assertEquals(2, compareOut.path("reactSteps").size());
        assertTrue(compareOut.path("reply").asText().contains("19.64%"));

        // 3. Read -> Write chaining halts loop immediately for human proposal confirmation
        Map<String, Object> dishRes = new LinkedHashMap<>();
        dishRes.put("summary", "检索到 #501 招牌羊肉串 ¥7.00");
        dishRes.put("data", Collections.singletonMap("dishId", 501));
        when(readMock.executeRead(eq(ctx), eq("dish.catalog.search"), any())).thenReturn(dishRes);
        ObjectNode findDish = (ObjectNode) MerchantModelAdapter.JSON.readTree(
                "{\"status\":\"SUPPORTED\",\"actionId\":\"dish.catalog.search\",\"arguments\":{\"keyword\":\"招牌羊肉串\"}}");
        ObjectNode updatePrice = (ObjectNode) MerchantModelAdapter.JSON.readTree(
                "{\"status\":\"SUPPORTED\",\"actionId\":\"product.price.update\",\"arguments\":{\"dishId\":501,\"expectedPriceFen\":700,\"priceFen\":800}}");
        when(model.plan(eq(ctx), eq("把招牌羊肉串改价8元"), anyList(), anyString(), any(), anyList(), anyInt(), eq(3)))
                .thenReturn(findDish, updatePrice);

        ObjectNode writeOut = cmdService.resolve(ctx, "把招牌羊肉串改价8元");
        assertEquals("SUPPORTED", writeOut.path("status").asText());
        assertFalse(writeOut.path("readOnly").asBoolean());
        assertEquals("product.price.update", writeOut.path("actionId").asText());
        assertEquals(501, writeOut.path("arguments").path("dishId").asInt());
        assertEquals(1, writeOut.path("reactStepCount").asInt());

        // 4. Resilient mid-loop error recovery preserves already collected single-store observations
        ObjectNode prepStep = (ObjectNode) MerchantModelAdapter.JSON.readTree(
                "{\"status\":\"SUPPORTED\",\"actionId\":\"report.overview.read\",\"arguments\":{}}");
        when(readMock.executeRead(eq(ctx), eq("report.overview.read"), any())).thenReturn(novRes);
        when(model.plan(eq(ctx), eq("你能预算今天买多少吗，要怎么备货"), anyList(), anyString(), any(), anyList(), eq(1), eq(3)))
                .thenReturn(prepStep);
        when(model.plan(eq(ctx), eq("你能预算今天买多少吗，要怎么备货"), anyList(), anyString(), any(), anyList(), eq(2), eq(3)))
                .thenThrow(new java.io.IOException("Simulated provider timeout on step 2"));

        ObjectNode recoveredOut = cmdService.resolve(ctx, "你能预算今天买多少吗，要怎么备货");
        assertEquals("SUPPORTED", recoveredOut.path("status").asText());
        assertTrue(recoveredOut.path("readOnly").asBoolean());
        assertEquals(1, recoveredOut.path("reactStepCount").asInt());
        assertTrue(recoveredOut.path("reply").asText().contains("59822.00"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void singleStoreHardIsolationNeverLeaksCrossStoreDataInNewPrepMemberAndTableTools() {
        db.execute("CREATE TABLE t_shop_member_wallet(id BIGINT PRIMARY KEY, user_id INT, shop_id INT, principal_balance DOUBLE, gift_balance DOUBLE, total_recharge_principal DOUBLE, total_recharge_gift DOUBLE)");
        db.execute("CREATE TABLE t_table(id INT PRIMARY KEY, shop_id INT, number VARCHAR(20), area_code VARCHAR(32), area_name VARCHAR(64), status INT, amount DOUBLE, open_time TIMESTAMP)");
        db.execute("CREATE TABLE t_dish_material_bom(id BIGINT PRIMARY KEY, shop_id INT, dish_id INT, material_id INT, dosage DOUBLE, loss_rate DOUBLE, is_enabled INT)");
        db.execute("CREATE TABLE t_stock_in(id BIGINT PRIMARY KEY, shop_id INT, material_id INT, quantity DOUBLE, price DOUBLE, total_amount DOUBLE, created_at TIMESTAMP)");

        // Store 101 data
        db.update("INSERT INTO t_shop_member_wallet VALUES (1, 1001, 101, 300.0, 50.0, 500.0, 80.0)");
        db.update("INSERT INTO t_table VALUES (1, 101, 'A01', 'hall', '大厅', 1, 188.0, CURRENT_TIMESTAMP)");
        db.update("INSERT INTO t_material VALUES (1, 101, '鲜羊肉', '斤', 5.0, 10.0)");
        db.update("INSERT INTO t_stock_in VALUES (1, 101, 1, 20.0, 38.0, 760.0, CURRENT_TIMESTAMP)");

        // Foreign Store 202 data (MUST NEVER mix into Store 101 queries)
        db.update("INSERT INTO t_shop_member_wallet VALUES (2, 1002, 202, 99999.0, 8888.0, 99999.0, 8888.0)");
        db.update("INSERT INTO t_table VALUES (2, 202, 'VIP99', 'vip', '包厢', 1, 8888.0, CURRENT_TIMESTAMP)");
        db.update("INSERT INTO t_material VALUES (2, 202, '澳洲龙虾', '只', 99.0, 10.0)");
        db.update("INSERT INTO t_order VALUES (99, 'ORD-FOREIGN-202', 'V99', 202, 'success', 0, 'rec_order', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 88888.0, 0.0, 0.0, 88888.0, 0.0, 0.0, 0.0, 0.0)");

        MerchantReadQueryService readSvc = new MerchantReadQueryService(db);
        TenantContext store101Ctx = new TenantContext(1L, "TNT-01", 2L, 12, "STAFF", 10L, 101, "POS", "Asia/Shanghai", "04:00", null);

        Map<String, Object> memberRes = readSvc.executeRead(store101Ctx, "member.summary.read", MerchantModelAdapter.JSON.createObjectNode());
        Map<String, Object> memberData = (Map<String, Object>) memberRes.get("data");
        assertEquals(1L, ((Number) memberData.get("walletMemberCount")).longValue());
        assertEquals(300.0, ((Number) memberData.get("principalBalancePoolYuan")).doubleValue(), 0.01);

        Map<String, Object> tableRes = readSvc.executeRead(store101Ctx, "table.live.read", MerchantModelAdapter.JSON.createObjectNode());
        Map<String, Object> tableData = (Map<String, Object>) tableRes.get("data");
        assertEquals(1, ((Number) tableData.get("totalTables")).intValue());
        assertEquals(188.0, ((Number) tableData.get("inSeatUnsettledYuan")).doubleValue(), 0.01);

        Map<String, Object> prepRes = readSvc.executeRead(store101Ctx, "prep.forecast.read", MerchantModelAdapter.JSON.createObjectNode());
        String prepSummary = String.valueOf(prepRes.get("summary"));
        assertTrue(prepSummary.contains("鲜羊肉"));
        assertFalse(prepSummary.contains("澳洲龙虾"));
        Map<String, Object> prepData = (Map<String, Object>) prepRes.get("data");
        assertTrue(((Number) prepData.get("projectedSalesYuan")).doubleValue() < 50000.0);
        Map<String, Object> scope = (Map<String, Object>) prepData.get("_storeScope");
        assertEquals(101, ((Number) scope.get("legacyShopId")).intValue());
        assertEquals(Boolean.TRUE, scope.get("singleStoreStrict"));
    }
}
