package com.lanf.saas.analytics;

import com.lanf.common.ApiException;
import com.lanf.config.GlobalApiExceptionHandler;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.TenantAccess;
import com.lanf.saas.billing.SaasBillingEntitlements;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SaasScheduledReportIntegrationTest {
    private final AdjustableClock clock = new AdjustableClock(Instant.parse("2026-10-04T22:44:59Z"));
    private JdbcTemplate jdbc;
    private Connection keepOpen;
    private DataSourceTransactionManager transactions;
    private TenantAccess access;
    private SaasAnalyticsService analytics;
    private SaasAnalyticsProvider provider;
    private SaasBillingEntitlements entitlements;
    private SaasScheduledReportService reports;

    @BeforeEach
    void initialize() throws SQLException {
        JdbcDataSource db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:scheduled" + UUID.randomUUID() + ";MODE=MySQL;LOCK_TIMEOUT=5000");
        keepOpen = db.getConnection();
        jdbc = new JdbcTemplate(db);
        transactions = new DataSourceTransactionManager(db);
        jdbc.execute("CREATE TABLE t_admin(id INT PRIMARY KEY,account_status VARCHAR(16))");
        ResourceDatabasePopulator migrations = new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V096__saas_tenant_foundation.sql"),
                new ClassPathResource("db/migration/V097__saas_lifecycle.sql"),
                new ClassPathResource("db/migration/V098__saas_billing.sql"),
                new ClassPathResource(SaasAnalyticsMigrationContractTest.V099),
                new ClassPathResource("db/migration/V100__saas_source_ingestion.sql"),
                new ClassPathResource(SaasScheduledReportMigrationContractTest.V101),
                new ClassPathResource("db/migration/V102__saas_custom_roles.sql"));
        migrations.execute(db);
        for (int tenant : new int[]{1, 2}) {
            jdbc.update("INSERT INTO t_admin(id,account_status) VALUES (?,'ACTIVE')", tenant * 10);
            jdbc.update("INSERT INTO saas_tenant(id,name,created_by_admin,registration_key) VALUES (?,'tenant',?,'r')",
                    tenant, tenant * 10);
            jdbc.update("INSERT INTO saas_store(id,tenant_id,name) VALUES (?,?,'store')", tenant, tenant);
            jdbc.update("INSERT INTO saas_member(tenant_id,admin_id,role_code) VALUES (?,?,'OWNER')", tenant, tenant * 10);
        }
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO saas_billing_order(tenant_id,store_id,order_no,request_key,plan_code,plan_revision,"
                        + "plan_name,amount_fen,currency,period_days,history_enabled,import_limit,ai_limit,"
                        + "output_token_limit,refund_terms,status,provider_mch,provider_app,created_by,created_at,"
                        + "payment_deadline,provider_txn,paid_at,period_from,period_until) VALUES (1,1,'report-fixture',"
                        + "'r','r',1,'r',100,'CNY',30,1,20,10,256,'r','PAID','m','a',10,?,?,'tx',?,?,?)",
                now - 1000, now - 500, now - 900, now - 900, now + 86_400_000);
        access = new TenantAccess(jdbc);
        entitlements = new SaasBillingEntitlements(jdbc);
        provider = mock(SaasAnalyticsProvider.class);
        analytics = new SaasAnalyticsService(jdbc, access, entitlements, provider, transactions, clock);
        reports = runner();
    }

    @AfterEach
    void shutdown() throws SQLException {
        if (keepOpen != null) {
            keepOpen.close();
        }
    }

    @Test
    void closesDailyAndWeeklyWindowsAndTwoRunnersCannotDuplicateOrSpendCredits() throws Exception {
        importHistory("2026-09-21", "2026-09-27", "old,2026-09-27T00:00:00Z,600,0,200");
        importHistory("2026-09-28", "2026-10-04", "sat,2026-10-03T01:00:00Z,400,20,100",
                "sun,2026-10-04T01:00:00Z,1000,100,350");
        Map<String, Object> settings = reports.saveSettings(10, 1, 1, true, true, 1, 45);
        assertEquals(Instant.parse("2026-10-04T22:45:00Z").toEpochMilli(), settings.get("nextDailyAtMs"));
        assertEquals(settings.get("nextDailyAtMs"), settings.get("nextWeeklyAtMs"));
        reports.runDue();
        assertEquals(0, count("saas_scheduled_report", 1));
        clock.advance(Duration.ofSeconds(1));

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = executor.submit(() -> runAt(start, reports));
            Future<?> second = executor.submit(() -> runAt(start, runner()));
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        runner().runDue(); // Service restart has no in-memory pointer state.
        assertEquals(2, count("saas_scheduled_report", 1));
        Map<String, Object> daily = detail(reports, "DAILY");
        Map<String, Object> weekly = detail(reports, "WEEKLY");
        assertEquals("2026-10-04", daily.get("from"));
        assertEquals("2026-09-28", weekly.get("from"));
        assertEquals("2026-10-04", weekly.get("through"));
        assertEquals("READY", weekly.get("status"));
        assertEquals(1280, ((Number) metric(weekly, "current").get("netReceiptsFen")).intValue());
        assertEquals(600, ((Number) metric(weekly, "baseline").get("netReceiptsFen")).intValue());
        assertEquals(380, ((Number) metric(daily, "baseline").get("netReceiptsFen")).intValue());
        assertFalse(((List<?>) evidence(weekly).get("actions")).isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT ai_used FROM saas_billing_order WHERE tenant_id=1", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT import_used FROM saas_billing_order WHERE tenant_id=1", Integer.class));
        verifyNoInteractions(provider);
    }

    @Test
    void retriesIncompleteCoverageInPlaceAndReportsUnknownWithoutFabricatedValues() {
        reports.saveSettings(10, 1, 1, true, false, 1, 45);
        clock.advance(Duration.ofSeconds(1));
        reports.runDue();
        Map<String, Object> unknown = detail(reports, "DAILY");
        assertEquals("UNKNOWN", unknown.get("status"));
        assertNull(metric(unknown, "current").get("netReceiptsFen"));
        assertTrue(((List<?>) evidence(unknown).get("actions")).isEmpty());
        runner().runDue();
        assertEquals(unknown.get("generatedAtMs"), detail(reports, "DAILY").get("generatedAtMs"));

        importHistory("2026-10-04", "2026-10-04", "arrived,2026-10-04T00:00:00Z,900,100,");
        clock.advance(Duration.ofMinutes(29));
        reports.runDue();
        assertEquals("UNKNOWN", detail(reports, "DAILY").get("status"));
        clock.advance(Duration.ofMinutes(1));
        reports.runDue();
        Map<String, Object> ready = detail(reports, "DAILY");
        assertEquals("READY", ready.get("status"));
        assertEquals(unknown.get("id"), ready.get("id"));
        assertNotEquals(unknown.get("evidenceSha256"), ready.get("evidenceSha256"));
        assertEquals(800, ((Number) metric(ready, "current").get("netReceiptsFen")).intValue());
        assertEquals("UNKNOWN", metric(ready, "current").get("costCoverage"));
        assertTrue(((List<?>) evidence(ready).get("actions")).isEmpty());
        assertEquals(1, count("saas_scheduled_report", 1));
    }

    @Test
    void expiresAndSuspendsGenerationAndDeletionPurgesOnlyTheTargetTenant() {
        reports.saveSettings(10, 1, 1, true, false, 1, 45);
        reports.saveSettings(20, 2, 2, true, false, 1, 45);
        jdbc.update("UPDATE saas_billing_order SET period_until=1");
        clock.advance(Duration.ofMinutes(1));
        reports.runDue();
        assertEquals(0, count("saas_scheduled_report", 1));

        jdbc.update("UPDATE saas_billing_order SET period_until=?", System.currentTimeMillis() + 86_400_000);
        jdbc.update("UPDATE t_admin SET account_status='DISABLED' WHERE id=10");
        clock.advance(Duration.ofHours(1));
        reports.runDue();
        assertEquals(0, count("saas_scheduled_report", 1));

        jdbc.update("UPDATE t_admin SET account_status='ACTIVE' WHERE id=10");
        jdbc.update("UPDATE saas_tenant SET status='SUSPENDED' WHERE id=1");
        clock.advance(Duration.ofHours(1));
        reports.runDue();
        assertEquals(0, count("saas_scheduled_report", 1));
        jdbc.update("UPDATE saas_tenant SET status='ACTIVE' WHERE id=1");
        reports.runDue();
        assertEquals(1, count("saas_scheduled_report", 1));
        assertEquals(1, reports.export(1, "scheduled-reports", 0, 20).size());
        assertEquals(0, reports.export(2, "scheduled-reports", 0, 20).size());

        new TransactionTemplate(transactions).execute(status -> {
            access.lockTenant(1);
            reports.delete(1);
            return null;
        });
        assertEquals(0, count("saas_scheduled_report", 1));
        assertEquals(0, count("saas_report_schedule", 1));
        assertEquals(1, count("saas_report_schedule", 2));
        assertEquals(1, count("saas_billing_order", 1));
    }

    @Test
    void settingsAndReadsAreTenantAndRoleScopedAndRequestValidationIsStrict() throws Exception {
        jdbc.update("INSERT INTO saas_member(tenant_id,admin_id,role_code) VALUES (1,11,'ANALYST')");
        jdbc.update("INSERT INTO saas_store_grant(tenant_id,store_id,admin_id) VALUES (1,1,11)");
        assertApi(404, () -> reports.settings(20, 1, 1));
        assertApi(404, () -> reports.saveSettings(11, 1, 1, true, false, 1, 45));
        assertApi(400, () -> reports.saveSettings(10, 1, 1, true, false, 0, 45));
        assertApi(400, () -> reports.list(10, 1, 1, 0, 101, null));
        assertEquals(false, reports.settings(11, 1, 1).get("dailyEnabled"));
        assertNull(reports.settings(11, 1, 1).get("nextDailyAtMs"));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SaasScheduledReportController(reports))
                .setControllerAdvice(new GlobalApiExceptionHandler()).build();
        String base = "/admin/me/saas/tenants/1/stores/1/scheduled-reports";
        mvc.perform(get(base)).andExpect(status().isUnauthorized());
        mvc.perform(put(base + "/settings").requestAttr(SysInterceptor.ATTR_ADMIN_ID, 10)
                        .contentType("application/json").content("{\"dailyEnabled\":1,\"weeklyEnabled\":false,"
                                + "\"weekStartsOn\":1,\"delayMinutes\":45}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(base + "/settings").requestAttr(SysInterceptor.ATTR_ADMIN_ID, 10)
                        .contentType("application/json").content("{\"dailyEnabled\":true,\"weeklyEnabled\":false,"
                                + "\"weekStartsOn\":1,\"delayMinutes\":45}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.dailyEnabled").value(true));
        mvc.perform(get(base).requestAttr(SysInterceptor.ATTR_ADMIN_ID, 11))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.rows").isEmpty());
    }

    @Test
    void observesLaterCutoffAcrossRepeatedDstHour() {
        jdbc.update("UPDATE saas_store SET timezone='Europe/London',settle_time='01:30:00' WHERE id=1");
        clock.set(Instant.parse("2026-10-25T01:45:00Z"));
        Map<String, Object> settings = reports.saveSettings(10, 1, 1, true, false, 1, 45);
        assertEquals(Instant.parse("2026-10-25T02:15:00Z").toEpochMilli(), settings.get("nextDailyAtMs"));
        reports.runDue();
        assertEquals(0, count("saas_scheduled_report", 1));
        clock.advance(Duration.ofMinutes(30));
        reports.runDue();
        assertEquals("2026-10-24", detail(reports, "DAILY").get("through"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aCostRestrictedRoleCannotReadCostsOrTheFullEvidenceDigest() {
        jdbc.update("INSERT INTO saas_custom_role(id,tenant_id,name,name_key,can_view,can_analyze,can_view_cost)"
                + " VALUES (50,1,'Performance','performance',1,1,0)");
        jdbc.update("INSERT INTO saas_member(tenant_id,admin_id,role_code,custom_role_id) VALUES (1,11,'MEMBER',50)");
        jdbc.update("INSERT INTO saas_store_grant(tenant_id,store_id,admin_id) VALUES (1,1,11)");
        importHistory("2026-10-04", "2026-10-04", "a,2026-10-04T00:00:00Z,900,100,320");
        reports.saveSettings(10, 1, 1, true, false, 1, 45);
        clock.advance(Duration.ofSeconds(1));
        reports.runDue();
        Map<String, Object> ownerReport = detail(reports, "DAILY");
        assertEquals(480, ((Number) metric(ownerReport, "current").get("grossMarginFen")).intValue());
        long id = ((Number) ownerReport.get("id")).longValue();
        Map<String, Object> restricted = reports.report(11, 1, 1, id);
        Map<String, Object> restrictedEvidence = (Map<String, Object>) restricted.get("evidence");
        Map<String, Object> current = (Map<String, Object>) restrictedEvidence.get("current");
        assertEquals(800, ((Number) current.get("netReceiptsFen")).intValue());
        assertFalse(current.containsKey("grossMarginFen"));
        assertFalse(current.containsKey("costCoverage"));
        assertFalse(restricted.containsKey("evidenceSha256"));
        List<Map<String, Object>> listed = (List<Map<String, Object>>) reports.list(11, 1, 1, 0, 10, null).get("rows");
        assertEquals(1, listed.size());
        assertFalse(listed.get(0).containsKey("evidenceSha256"));
        jdbc.update("UPDATE saas_custom_role SET status='ARCHIVED' WHERE id=50");
        assertApi(404, () -> reports.report(11, 1, 1, id));
    }

    private void importHistory(String from, String through, String... rows) {
        String csv = SaasAnalyticsCsv.HEADER + "\n" + String.join("\n", rows) + "\n";
        analytics.importBatch(10, 1, 1, from, through, csv.getBytes(StandardCharsets.UTF_8));
    }

    private SaasScheduledReportService runner() {
        return new SaasScheduledReportService(jdbc, access, analytics, entitlements, transactions, clock);
    }

    private static void runAt(CountDownLatch start, SaasScheduledReportService runner) {
        try {
            assertTrue(start.await(5, TimeUnit.SECONDS));
            runner.runDue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> detail(SaasScheduledReportService runner, String kind) {
        List<Map<String, Object>> rows = (List<Map<String, Object>>) runner.list(10, 1, 1, 0, 10, kind).get("rows");
        assertEquals(1, rows.size());
        long id = ((Number) rows.get(0).get("id")).longValue();
        return runner.report(10, 1, 1, id);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> evidence(Map<String, Object> report) {
        assertNotNull(report.get("evidenceSha256"));
        return (Map<String, Object>) report.get("evidence");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> metric(Map<String, Object> report, String period) {
        return (Map<String, Object>) evidence(report).get(period);
    }

    private int count(String table, long tenantId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Integer.class, tenantId);
    }

    private static void assertApi(int expected, Runnable operation) {
        assertEquals(expected, assertThrows(ApiException.class, operation::run).getHttpStatus());
    }

    private static final class AdjustableClock extends Clock {
        private final AtomicReference<Instant> instant;

        AdjustableClock(Instant initial) {
            instant = new AtomicReference<>(initial);
        }

        void set(Instant value) {
            instant.set(value);
        }

        void advance(Duration amount) {
            instant.updateAndGet(previous -> previous.plus(amount));
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return instant.get(); }
    }
}
