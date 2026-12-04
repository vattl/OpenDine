package com.lanf.saas.analytics;

import com.fasterxml.jackson.databind.JsonNode;
import com.lanf.common.ApiException;
import com.lanf.config.GlobalApiExceptionHandler;
import com.lanf.entity.Shop;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.TenantAccess;
import com.lanf.saas.billing.SaasBillingEntitlements;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SaasAnalyticsIntegrationTest {
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private JdbcTemplate jdbc;
    private SaasAnalyticsProvider provider;
    private SaasAnalyticsService service;
    private DataSourceTransactionManager transactions;
    private byte[] earlyMorningSale;

    @BeforeEach
    void start() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:analytics" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V096__saas_tenant_foundation.sql"),
                new ClassPathResource("db/migration/V098__saas_billing.sql"),
                new ClassPathResource(SaasAnalyticsMigrationContractTest.V099),
                new ClassPathResource("db/migration/V100__saas_source_ingestion.sql"),
                new ClassPathResource("db/migration/V102__saas_custom_roles.sql")).execute(dataSource);
        jdbc = new JdbcTemplate(dataSource);
        transactions = new DataSourceTransactionManager(dataSource);
        for (int tenant : new int[]{1, 2}) {
            jdbc.update("INSERT INTO saas_tenant(id,name,created_by_admin,registration_key) VALUES (?,?,?,'fixture')",
                    tenant, "fixture", tenant * 10);
            jdbc.update("INSERT INTO saas_store(id,tenant_id,name) VALUES (?,?,'fixture')", tenant, tenant);
            jdbc.update("INSERT INTO saas_member(tenant_id,admin_id,role_code) VALUES (?,?,'OWNER')", tenant, tenant * 10);
        }
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO saas_billing_order(tenant_id,store_id,order_no,request_key,plan_code,plan_revision,"
                        + "plan_name,amount_fen,currency,period_days,history_enabled,import_limit,ai_limit,"
                        + "output_token_limit,refund_terms,status,provider_mch,provider_app,created_by,created_at,"
                        + "payment_deadline,provider_txn,paid_at,period_from,period_until) "
                        + "VALUES (1,1,'fixture-order','fixture','fixture',1,'fixture',100,'CNY',30,1,20,10,256,"
                        + "'fixture','PAID','fixture-mch','fixture-app',10,?,?,'payment-fixture',?,?,?)",
                now - 1000, now - 500, now - 900, now - 900, now + 86_400_000);
        provider = mock(SaasAnalyticsProvider.class);
        service = new SaasAnalyticsService(jdbc, new TenantAccess(jdbc), new SaasBillingEntitlements(jdbc),
                provider, transactions, Clock.fixed(Instant.parse("2026-11-19T12:00:00Z"), ZoneOffset.UTC));
        earlyMorningSale = csv("bill-1,2026-10-02T21:59:59Z,1000,380,");
    }

    @Test
    void cutoffDeduplicationAmountsAndMissingCostAreAccurate() {
        Map<String, Object> imported = importDaily("2026-10-02", earlyMorningSale);
        Map<String, Object> replay = importDaily("2026-10-02", earlyMorningSale);
        assertEquals(imported.get("id"), replay.get("id"));
        assertEquals(true, replay.get("replayed"));
        assertEquals(1, billingCounter("import_used"));
        assertEquals("2026-10-02", jdbc.queryForObject("SELECT business_day FROM saas_analytics_sale", String.class));
        assertFalse(jdbc.queryForObject("SELECT external_ref_hash FROM saas_analytics_sale", String.class).contains("bill-1"));
        Map<String, Object> summary = service.metrics(10, 1, 1, "2026-10-02", "2026-10-02");
        assertEquals(620L, summary.get("netReceiptsFen"));
        assertEquals(620L, summary.get("averageOrderFen"));
        assertEquals("UNKNOWN", summary.get("costCoverage"));
        assertNull(summary.get("grossMarginFen"));
        assertEquals(1, ((List<?>) summary.get("sources")).size());
        assertEquals("UNKNOWN", service.metrics(10, 1, 1, "2026-10-02", "2026-10-03").get("coverage"));
        assertNull(service.metrics(10, 1, 1, "2026-10-02", "2026-10-03").get("netReceiptsFen"));
    }

    @Test
    void invalidOverlapAndDuplicateOrderDoNotSpendImportQuotaOrLeaveBatches() {
        assertApi(400, () -> importDaily("2026-10-02", csv("wrong,2026-10-02T00:00:00Z,100,101,")));
        assertApi(413, () -> importDaily("2026-10-02", new byte[SaasAnalyticsCsv.MAX_BYTES + 1]));
        assertApi(400, () -> importDaily("2026-11-19", csv("future,2026-11-19T00:00:00Z,100,0,")));
        importDaily("2026-10-02", earlyMorningSale);
        assertApi(409, () -> importDaily("2026-10-02", csv("another,2026-10-02T00:00:00Z,100,0,")));
        assertApi(409, () -> importDaily("2026-10-03", csv("bill-1,2026-10-03T00:00:00Z,100,0,")));
        assertEquals(1, billingCounter("import_used"));
        assertEquals(1, count("saas_analytics_batch"));
        assertEquals(1, count("saas_analytics_sale"));
    }

    @Test
    void activeScopeAndPaidRightsAreRequiredBeforeExposureOrProviderDispatch() {
        importDaily("2026-10-02", earlyMorningSale);
        jdbc.update("INSERT INTO saas_member(tenant_id,admin_id,role_code) VALUES (1,11,'ANALYST'),(1,12,'CASHIER')");
        jdbc.update("INSERT INTO saas_store_grant(tenant_id,store_id,admin_id) VALUES (1,1,12)");
        assertApi(404, () -> service.metrics(20, 1, 1, "2026-10-02", "2026-10-02"));
        assertApi(404, () -> service.metrics(10, 2, 2, "2026-10-02", "2026-10-02"));
        assertApi(404, () -> service.metrics(11, 1, 1, "2026-10-02", "2026-10-02"));
        assertApi(404, () -> service.metrics(12, 1, 1, "2026-10-02", "2026-10-02"));
        jdbc.update("INSERT INTO saas_store_grant(tenant_id,store_id,admin_id) VALUES (1,1,11)");
        assertEquals(620L, service.metrics(11, 1, 1, "2026-10-02", "2026-10-02").get("netReceiptsFen"));
        assertApi(403, () -> service.metrics(20, 2, 2, "2026-10-02", "2026-10-02"));
        assertApi(403, () -> service.diagnose(20, 2, 2, "2026-10-02", "2026-10-02"));
        assertEquals(0, billingCounter("ai_used"));
        verifyNoInteractions(provider);
    }

    @Test
    void unknownAndNoMaterialChangeDoNotCallModelOrSpend() {
        assertEquals("UNKNOWN", service.diagnose(10, 1, 1, "2026-10-01", "2026-10-07").get("status"));
        importWeek("2026-09-24", 1000);
        importWeek("2026-10-01", 1000);
        assertEquals("NO_MATERIAL_CHANGE", service.diagnose(10, 1, 1, "2026-10-01", "2026-10-07").get("status"));
        assertEquals(0, billingCounter("ai_used"));
        assertEquals(0, count("saas_analytics_report"));
        verifyNoInteractions(provider);
    }

    @Test
    void providerSeesOnlyNumericFactsAndCompletedReportSurvivesExpiryButNotLostMembership() throws Exception {
        importWeek("2026-09-24", 1000);
        importWeek("2026-10-01", 2000);
        SaasAnalyticsProvider.Quote quote = fixtureQuote(30, 100);
        when(provider.choose(eq(quote), any())).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals("RUNNING", jdbc.queryForObject("SELECT status FROM saas_analytics_report", String.class));
            assertEquals(1, billingCounter("ai_used"));
            Map<String, List<Long>> evidence = call.getArgument(1);
            assertEquals(2, evidence.size());
            assertEquals(java.util.Arrays.asList(59_700L, 29_700L), evidence.get("NET_RECEIPTS"));
            return new SaasAnalyticsProvider.Reply(80, 30, SaasAnalyticsProvider.checkedActions(
                    "{\"actions\":[{\"evidence\":\"NET_RECEIPTS\",\"action\":\"CHECK_SALES_MIX\"}]}", evidence.keySet()));
        });
        Map<String, Object> first = diagnosis("2026-10-01", "2026-10-07");
        assertEquals("COMPLETED", first.get("status"));
        assertEquals(80, ((Number) first.get("inputTokens")).intValue());
        assertEquals("CHECK_SALES_MIX", ((JsonNode) first.get("actions")).get(0).path("action").asText());
        assertEquals(30L, first.get("reservedCostMicros"));
        jdbc.update("UPDATE saas_billing_order SET period_until = 0");
        long id = ((Number) first.get("id")).longValue();
        assertEquals(id, service.report(10, 1, 1, id).get("id"));
        assertEquals(id, diagnosis("2026-10-01", "2026-10-07").get("id"));
        verify(provider, times(1)).choose(eq(quote), any());
        jdbc.update("UPDATE saas_member SET status='LEFT' WHERE tenant_id=1 AND admin_id=10");
        assertApi(404, () -> service.report(10, 1, 1, id));
    }

    @Test
    void failureAndTimeoutKeepCumulativeBudgetAndNeverRedispatchSameFacts() throws Exception {
        importWeek("2026-09-24", 1000);
        importWeek("2026-10-01", 2000);
        importWeek("2026-10-08", 3000);
        SaasAnalyticsProvider.Quote quote = fixtureQuote(30, 50);
        when(provider.choose(eq(quote), any())).thenThrow(new IOException("private upstream error"));
        Map<String, Object> failed = diagnosis("2026-10-01", "2026-10-07");
        assertEquals("FAILED", failed.get("status"));
        assertNull(failed.get("actions"));
        assertEquals(failed.get("id"), diagnosis("2026-10-01", "2026-10-07").get("id"));
        ApiException cap = assertThrows(ApiException.class, () -> diagnosis("2026-10-08", "2026-10-14"));
        assertEquals("SAAS_AI_BUDGET_EXHAUSTED", cap.getErrorCode());
        assertEquals(1, count("saas_analytics_report"));
        assertEquals(1, billingCounter("ai_used"));
        verify(provider, times(1)).choose(eq(quote), any());
    }

    @Test
    void exportAndDeletionAreScopedAndPendingCannotBeErased() {
        importDaily("2026-10-02", earlyMorningSale);
        jdbc.update("INSERT INTO saas_analytics_batch(tenant_id,store_id,source_sha256,covered_from,covered_through,"
                + "row_count,imported_by_admin,imported_at_ms) VALUES (2,2,'hash-two','2026-10-02','2026-10-02',1,20,1)");
        SaasAnalyticsLifecycleData lifecycle = new SaasAnalyticsLifecycleData(jdbc);
        assertEquals(1, lifecycle.export(1, "analytics-batches", 0, 20).size());
        assertEquals(2L, ((Number) lifecycle.export(2, "analytics-batches", 0, 20).get(0).get("store_id")).longValue());
        jdbc.update("INSERT INTO saas_analytics_report(tenant_id,store_id,evidence_sha256,evidence_json,status,model,"
                        + "prompt_version,billing_order_no,reserved_cost_micros,requested_by_admin,started_at_ms) "
                        + "VALUES (1,1,'h','{}','RUNNING','test','v1','o',10,10,?)", System.currentTimeMillis());
        assertApi(409, () -> lifecycle.beforeDelete(1));
        lifecycle.beforeDelete(2);
        jdbc.update("UPDATE saas_analytics_report SET started_at_ms = 0");
        new TransactionTemplate(transactions).execute(status -> {
            new TenantAccess(jdbc).lockTenant(1);
            lifecycle.beforeDelete(1);
            lifecycle.delete(1);
            return null;
        });
        assertEquals(0, count("saas_analytics_sale"));
        assertEquals(0, count("saas_analytics_report"));
        assertEquals(1, count("saas_analytics_batch"));
        assertEquals(1, count("saas_billing_order"));
    }

    @Test
    void httpUsesAuthenticatedRequestAttributeAndNoStore() throws Exception {
        String url = "/admin/me/saas/tenants/1/stores/1/analytics";
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SaasAnalyticsController(service, new TenantAccess(jdbc)))
                .setControllerAdvice(new GlobalApiExceptionHandler()).build();
        mvc.perform(post(url + "/imports").contentType("text/csv").content(earlyMorningSale)
                        .param("from", "2026-10-02").param("through", "2026-10-02").param("adminId", "10"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(url + "/imports").contentType("text/csv").content(earlyMorningSale)
                        .param("from", "2026-10-02").param("through", "2026-10-02")
                        .requestAttr(SysInterceptor.ATTR_ADMIN_ID, 10))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.rowCount").value(1));
        mvc.perform(get(url + "/metrics").param("from", "2026-10-02").param("through", "2026-10-02")
                        .requestAttr(SysInterceptor.ATTR_ADMIN_ID, 10))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.netReceiptsFen").value(620));
        mvc.perform(get(url + "/metrics").param("from", "2026-10-02").param("through", "2026-10-02")
                        .requestAttr(SysInterceptor.ATTR_ADMIN_ID, 20))
                .andExpect(status().isNotFound());
    }

    @Test
    void modelValidationRejectsUnknownEvidenceAndInventedAmounts() {
        assertThrows(IOException.class, () -> SaasAnalyticsProvider.checkedActions(
                "{\"actions\":[{\"evidence\":\"REFUNDS\",\"action\":\"REVIEW_REFUND_WORKFLOW\"}]}",
                Collections.singleton("AVERAGE_ORDER")));
        assertThrows(IOException.class, () -> SaasAnalyticsProvider.checkedActions(
                "{\"actions\":[{\"evidence\":\"NET_RECEIPTS\",\"action\":\"CHECK_SALES_MIX\",\"lossFen\":999}]}",
                Collections.singleton("NET_RECEIPTS")));
        assertThrows(IOException.class, () -> SaasAnalyticsProvider.checkedActions(
                "{\"actions\":[{\"evidence\":\"REFUNDS\",\"evidence\":\"NET_RECEIPTS\",\"action\":\"CHECK_SALES_MIX\"}]}",
                Collections.singleton("NET_RECEIPTS")));
    }

    @Test
    void excelUsesSameCoverageOrderDedupAndBillingRulesAsCsv() throws Exception {
        byte[] workbook = workbook("book-1", "2026-10-03T05:00:00+08:00", false);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SaasAnalyticsImportController(service, null))
                .setControllerAdvice(new GlobalApiExceptionHandler()).build();
        String url = "/admin/me/saas/tenants/1/stores/1/analytics/imports/excel";
        mvc.perform(post(url).contentType(XLSX).content(workbook).param("from", "2026-10-02")
                        .param("through", "2026-10-02").requestAttr(SysInterceptor.ATTR_ADMIN_ID, 20))
                .andExpect(status().isNotFound());
        mvc.perform(post(url).contentType(XLSX).content(workbook).param("from", "2026-10-02")
                        .param("through", "2026-10-02").requestAttr(SysInterceptor.ATTR_ADMIN_ID, 10))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.sourceType").value("EXCEL"))
                .andExpect(jsonPath("$.data.rowCount").value(1))
                .andExpect(jsonPath("$.data.sourceSha256").value(SaasAnalyticsCsv.sha256(workbook)));
        assertEquals(true, service.importWorkbook(10, 1, 1, "2026-10-02", "2026-10-02", workbook).get("replayed"));
        assertEquals("2026-10-02", jdbc.queryForObject("SELECT business_day FROM saas_analytics_sale", String.class));
        assertEquals(800L, service.metrics(10, 1, 1, "2026-10-02", "2026-10-02").get("netReceiptsFen"));
        assertEquals(500L, service.metrics(10, 1, 1, "2026-10-02", "2026-10-02").get("grossMarginFen"));
        assertApi(409, () -> importDaily("2026-10-02", csv("different,2026-10-02T08:00:00Z,100,0,")));
        assertApi(409, () -> importDaily("2026-10-03", csv("book-1,2026-10-03T08:00:00Z,100,0,")));
        byte[] formula = workbook("formula-1", "2026-10-04T08:00:00Z", true);
        ApiException invalid = assertThrows(ApiException.class,
                () -> service.importWorkbook(10, 1, 1, "2026-10-04", "2026-10-04", formula));
        assertEquals("SAAS_INVALID_XLSX", invalid.getErrorCode());
        assertEquals(1, count("saas_analytics_batch"));
        assertEquals(1, count("saas_analytics_sale"));
        assertEquals(1, billingCounter("import_used"));
    }

    @Test
    void posUsesExplicitLiveShopGrantAndImportsClosedActualReceiptsWithoutCostOrTestTender() {
        createLegacySource();
        Shop authorizedShop = new Shop();
        authorizedShop.setId(701);
        authorizedShop.setStatus(1);
        authorizedShop.setSettle_time("04:00");
        IAdminShopAccessService legacyScope = mock(IAdminShopAccessService.class);
        IAdminPermissionService legacyPermission = mock(IAdminPermissionService.class);
        when(legacyPermission.getPermissionCodesByAdminId(10)).thenReturn(Collections.singleton("report:export"));
        when(legacyPermission.getPermissionCodesByAdminId(20)).thenReturn(Collections.singleton("report:export"));
        when(legacyScope.listAccessibleShops(10)).thenReturn(Collections.singletonList(authorizedShop));
        when(legacyScope.listAccessibleShops(20)).thenReturn(Collections.singletonList(authorizedShop));
        SaasPosSourceService pos = new SaasPosSourceService(jdbc, new TenantAccess(jdbc),
                new SaasBillingEntitlements(jdbc), legacyScope, legacyPermission, service, transactions);
        jdbc.update("INSERT INTO saas_member(tenant_id,admin_id,role_code) VALUES (1,11,'MANAGER')");
        jdbc.update("INSERT INTO saas_store_grant(tenant_id,store_id,admin_id) VALUES (1,1,11)");
        assertApi(404, () -> pos.bind(10, 1, 2, 701));
        assertApi(404, () -> pos.bind(11, 1, 1, 701));
        assertApi(404, () -> pos.bind(10, 1, 1, 702));
        assertEquals(true, pos.bind(10, 1, 1, 701).get("active"));
        assertEquals(701, pos.binding(10, 1, 1).get("legacyShopId"));
        assertApi(409, () -> pos.bind(20, 2, 2, 701));

        closedDay(501, 701, "2026-10-02", 10, 1, 1000, "CLOSED");
        closedDay(502, 701, "2026-10-03", 20, 0, -250, "CLOSED");
        closedDay(503, 701, "2026-10-04", 30, 0, 0, "REOPENED");
        closedDay(504, 702, "2026-10-02", 99, 50, 9999, "CLOSED");
        jdbc.update("INSERT INTO t_order(id,shop_id,order_no,is_test) VALUES (44,701,'native-1',0),"
                + "(45,702,'other-shop',0)");
        ledger(8, 701, 44, "native-1", "PAYMENT", "CASH", 1000, false, "2026-10-03T03:59:59");
        ledger(9, 701, 44, "native-1", "PAYMENT", "GIFT", 300, false, "2026-10-03T03:59:59");
        ledger(10, 701, 44, "native-1", "PAYMENT", "CASH", 600, true, "2026-10-03T03:00:00");
        ledger(11, 701, 44, "native-1", "PAYMENT", "CASH", 500, false, "2026-10-03T03:59:59");
        ledger(12, 701, 44, "native-1", "REFUND", "CASH", -250, false, "2026-10-03T04:00:00");
        ledger(13, 702, 45, "other-shop", "PAYMENT", "CASH", 9999, false, "2026-10-02T07:00:00");

        ApiException missingDay = assertThrows(ApiException.class,
                () -> pos.importClosedDays(10, 1, 1, "2026-10-02", "2026-10-04"));
        assertEquals("SAAS_POS_CLOSE_REQUIRED", missingDay.getErrorCode());
        assertEquals(0, count("saas_analytics_batch"));
        Map<String, Object> imported = pos.importClosedDays(10, 1, 1, "2026-10-02", "2026-10-03");
        assertEquals("POS", imported.get("sourceType"));
        assertEquals(2, imported.get("rowCount"));
        assertEquals(true, pos.importClosedDays(10, 1, 1, "2026-10-02", "2026-10-03").get("replayed"));
        assertEquals(0, billingCounter("import_used"));
        Map<String, Object> refundDay = service.metrics(10, 1, 1, "2026-10-03", "2026-10-03");
        assertEquals(0L, refundDay.get("orders"));
        assertEquals(-250L, refundDay.get("netReceiptsFen"));
        assertNull(refundDay.get("averageOrderFen"));
        importDaily("2026-10-04", csv("native-4,2026-10-04T08:00:00Z,400,0,100"));
        Map<String, Object> totals = service.metrics(10, 1, 1, "2026-10-02", "2026-10-04");
        assertEquals(1150L, totals.get("netReceiptsFen"));
        assertEquals(250L, totals.get("refundedFen"));
        assertEquals("UNKNOWN", totals.get("costCoverage"));
        assertNull(totals.get("grossMarginFen"));
        assertApi(409, () -> importDaily("2026-10-03", csv("other,2026-10-03T07:00:00Z,100,0,30")));

        SaasAnalyticsLifecycleData lifecycle = new SaasAnalyticsLifecycleData(jdbc);
        assertEquals(2, lifecycle.export(1, "analytics-pos-days", 0, 20).size());
        assertTrue(lifecycle.export(2, "analytics-pos-days", 0, 20).isEmpty());
        when(legacyScope.listAccessibleShops(10)).thenReturn(Collections.emptyList());
        assertEquals(true, pos.binding(10, 1, 1).get("bound"));
        assertFalse(pos.binding(10, 1, 1).containsKey("legacyShopId"));
        assertApi(404, () -> pos.importClosedDays(10, 1, 1, "2026-10-02", "2026-10-03"));
        assertEquals(false, pos.revoke(10, 1, 1).get("bound"));
        assertApi(409, () -> pos.bind(20, 2, 2, 701));

        new TransactionTemplate(transactions).execute(state -> {
            new TenantAccess(jdbc).lockTenant(1);
            lifecycle.delete(1);
            return null;
        });
        assertEquals(0, count("saas_analytics_pos_binding"));
        assertEquals(0, count("saas_analytics_pos_day"));
        assertEquals(6, count("t_payment_ledger"));
    }

    private static byte[] workbook(String id, String timestamp, boolean formula) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet sheet = workbook.createSheet("Orders");
            Row header = sheet.createRow(0);
            String[] columns = SaasAnalyticsCsv.HEADER.split(",");
            for (int i = 0; i < columns.length; i++) {
                header.createCell(i).setCellValue(columns[i]);
            }
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue(id);
            row.createCell(1).setCellValue(timestamp);
            if (formula) {
                row.createCell(2).setCellFormula("1000+100");
            } else {
                row.createCell(2).setCellValue(1000);
            }
            row.createCell(3).setCellValue("200");
            row.createCell(4).setCellValue(300);
            workbook.write(bytes);
            return bytes.toByteArray();
        }
    }

    private void createLegacySource() {
        jdbc.execute("CREATE TABLE t_daily_close_snapshot(id BIGINT PRIMARY KEY,shop_id INT,business_day VARCHAR(16),"
                + "merchant_key VARCHAR(64),state VARCHAR(16),window_start DATETIME,window_end DATETIME,"
                + "order_count INT,cutoff_ledger_id BIGINT,snapshot_hash CHAR(64),financial_bridge_json TEXT)");
        jdbc.execute("CREATE TABLE t_order(id BIGINT PRIMARY KEY,shop_id INT,order_no VARCHAR(64),is_test INT)");
        jdbc.execute("CREATE TABLE t_payment_ledger(id BIGINT PRIMARY KEY,shop_id INT,order_id BIGINT,"
                + "order_no VARCHAR(64),entry_type VARCHAR(24),channel VARCHAR(32),amount_fen INT,status VARCHAR(24),"
                + "source VARCHAR(32),trust_level VARCHAR(32),is_test INT,occurred_at DATETIME)");
    }

    private void closedDay(long id, int shop, String date, long cutoff, int orders, long bridgeNet, String state) {
        LocalDateTime start = LocalDate.parse(date).atTime(4, 0);
        jdbc.update("INSERT INTO t_daily_close_snapshot VALUES (?,?,?,'ALL',?,?,?,?,?,?,?)", id, shop, date, state,
                start, start.plusDays(1), orders, cutoff, String.join("", Collections.nCopies(64, "c")),
                "{\"status\":\"OBSERVED\",\"external_tender_net_fen\":" + bridgeNet + ",\"wallet_principal_tender_fen\":0}");
    }

    private void ledger(long id, int shop, int order, String reference, String type, String channel, int amount,
                        boolean test, String time) {
        jdbc.update("INSERT INTO t_payment_ledger VALUES (?,?,?,?,?,?,?,'SUCCEEDED','NATIVE','TRUST_HIGH',?,?)",
                id, shop, order, reference, type, channel, amount, test ? 1 : 0, LocalDateTime.parse(time));
    }

    private Map<String, Object> importDaily(String day, byte[] data) {
        return service.importBatch(10, 1, 1, day, day, data);
    }

    private void importWeek(String start, int paid) {
        LocalDate day = LocalDate.parse(start);
        StringBuilder data = new StringBuilder(SaasAnalyticsCsv.HEADER);
        for (int i = 0; i < 30; i++) {
            data.append('\n').append(start).append('-').append(i).append(',').append(day.plusDays(i % 7))
                    .append("T00:00:00Z,").append(paid).append(",10,500");
        }
        service.importBatch(10, 1, 1, start, day.plusDays(6).toString(), data.toString().getBytes(StandardCharsets.UTF_8));
    }

    private SaasAnalyticsProvider.Quote fixtureQuote(long reserved, long cap) {
        SaasAnalyticsProvider.Quote quote = new SaasAnalyticsProvider.Quote(
                URI.create("https://llm.invalid/v1/chat/completions"), "fixture", 256, reserved, cap);
        when(provider.quote(256)).thenReturn(quote);
        return quote;
    }

    private Map<String, Object> diagnosis(String from, String through) {
        return service.diagnose(10, 1, 1, from, through);
    }

    private int billingCounter(String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM saas_billing_order", Integer.class);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private static void assertApi(int status, Runnable operation) {
        assertEquals(status, assertThrows(ApiException.class, operation::run).getHttpStatus());
    }

    private static byte[] csv(String row) {
        return (SaasAnalyticsCsv.HEADER + "\n" + row).getBytes(StandardCharsets.UTF_8);
    }
}
