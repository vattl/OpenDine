package com.lanf.saas;

import com.lanf.common.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TenantSaasLifecycleIntegrationTest {
    @Test
    void realBillingAndAnalyticsParticipantsEnforceTenantExportAndDeletion() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(Config.class)) {
            TenantFoundationService onboarding = context.getBean(TenantFoundationService.class);
            TenantLifecycleService lifecycle = context.getBean(TenantLifecycleService.class);
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            TenantFoundationService.Store a = onboarding.onboard(7, "a", "Tenant A", "Store A");
            TenantFoundationService.Store b = onboarding.onboard(8, "b", "Tenant B", "Store B");
            seedBusinessData(jdbc, a, 7, "a", "PENDING_PAYMENT");
            seedBusinessData(jdbc, b, 8, "b", "PAID");

            TenantLifecycleService.Page exports = lifecycle.export(7, a.getTenantId(), "collections", 0, 100);
            assertTrue(exports.rows.stream().anyMatch(row -> row.containsValue("analytics-batches")));
            assertTrue(exports.rows.stream().anyMatch(row -> row.containsValue("billing-orders")));
            assertThrows(ApiException.class, () -> lifecycle.export(8, a.getTenantId(), "analytics-batches", 0, 10));
            assertEquals(1, lifecycle.export(7, a.getTenantId(), "analytics-sales", 0, 10).rows.size());
            Map<String, Object> bill = lifecycle.export(7, a.getTenantId(), "billing-orders", 0, 10).rows.get(0);
            assertEquals(a.getId(), ((Number) bill.get("storeId")).longValue());
            assertFalse(bill.containsKey("codeUrl"));

            assertEquals("SUSPENDED", lifecycle.suspend(7, a.getTenantId()));
            String confirmation = "DELETE " + a.getTenantId();
            assertEquals(409, assertThrows(ApiException.class,
                    () -> lifecycle.delete(7, a.getTenantId(), confirmation)).getHttpStatus());
            assertEquals(1, count(jdbc, "saas_analytics_sale", a.getTenantId()));
            jdbc.update("UPDATE saas_billing_order SET status='CANCELED' WHERE tenant_id=?", a.getTenantId());
            assertEquals("DELETED", lifecycle.delete(7, a.getTenantId(), confirmation));
            assertEquals(0, count(jdbc, "saas_analytics_sale", a.getTenantId()));
            assertEquals(0, count(jdbc, "saas_analytics_batch", a.getTenantId()));
            assertEquals(0, count(jdbc, "saas_member", a.getTenantId()));
            assertEquals(1, count(jdbc, "saas_billing_order", a.getTenantId()));
            assertEquals(1, count(jdbc, "saas_analytics_sale", b.getTenantId()));
            assertEquals(1, lifecycle.export(8, b.getTenantId(), "analytics-sales", 0, 10).rows.size());
            assertThrows(ApiException.class, () -> lifecycle.export(7, a.getTenantId(), "billing-orders", 0, 10));
        }
    }

    private static void seedBusinessData(JdbcTemplate jdbc, TenantFoundationService.Store store,
                                         int owner, String suffix, String status) {
        String digest = String.join("", java.util.Collections.nCopies(64, suffix));
        jdbc.update("INSERT INTO saas_analytics_batch (tenant_id,store_id,source_sha256,covered_from,covered_through,"
                        + "row_count,imported_by_admin,imported_at_ms) VALUES (?,?,?,'2026-10-01','2026-10-01',1,?,1)",
                store.getTenantId(), store.getId(), digest, owner);
        jdbc.update("INSERT INTO saas_analytics_sale (tenant_id,store_id,batch_id,external_ref_hash,closed_at_ms,"
                        + "business_day,paid_fen,refunded_fen) SELECT tenant_id,store_id,id,?,1,'2026-10-01',1000,0 "
                        + "FROM saas_analytics_batch WHERE tenant_id=? AND store_id=?", digest, store.getTenantId(), store.getId());
        jdbc.update("INSERT INTO saas_billing_order (tenant_id,store_id,order_no,request_key,plan_code,plan_revision,"
                        + "plan_name,amount_fen,currency,period_days,history_enabled,import_limit,ai_limit,"
                        + "output_token_limit,refund_terms,status,provider_mch,provider_app,created_by,created_at,payment_deadline)"
                        + " VALUES (?,?,?,'same-key','ANALYSIS',1,'Analysis',100,'CNY',30,1,2,1,128,'Test rule',?,"
                        + "'synthetic','synthetic',?,1,100000000000000)", store.getTenantId(), store.getId(),
                "AS" + digest.substring(0, 30), status, owner);
    }

    private static int count(JdbcTemplate jdbc, String table, long tenantId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Integer.class, tenantId);
    }

    @Configuration
    @EnableTransactionManagement
    @ComponentScan(basePackageClasses = TenantAccess.class, useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
                    pattern = "com\\.lanf\\.saas\\.(TenantAccess|TenantFoundationService|TenantLifecycleService|"
                            + "analytics\\.SaasAnalyticsLifecycleData|billing\\.SaasBilling(Service|Entitlements))"))
    static class Config {
        @Bean(destroyMethod = "shutdown")
        EmbeddedDatabase dataSource() {
            return new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                    .setName("saasLifecycle" + UUID.randomUUID() + ";MODE=MySQL")
                    .addScripts("db/migration/V096__saas_tenant_foundation.sql", "db/migration/V097__saas_lifecycle.sql",
                            "db/migration/V098__saas_billing.sql", "db/migration/V099__saas_analytics.sql",
                            "db/migration/V100__saas_source_ingestion.sql",
                            SaasCustomRoleMigrationTest.V102).build();
        }

        @Bean JdbcTemplate jdbc(DataSource source) {
            return new JdbcTemplate(source);
        }

        @Bean DataSourceTransactionManager tx(DataSource source) {
            return new DataSourceTransactionManager(source);
        }
    }
}
