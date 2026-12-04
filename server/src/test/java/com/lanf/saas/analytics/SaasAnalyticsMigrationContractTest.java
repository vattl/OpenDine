package com.lanf.saas.analytics;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SaasAnalyticsMigrationContractTest {
    static final String V099 = "db/migration/V099__saas_analytics.sql";

    @Test
    void normalizedFactCannotReferenceABatchFromAnotherTenantStore() {
        ClassPathResource migration = new ClassPathResource(V099);
        assertTrue(migration.exists(), "Analytics must ship a tenant-scoped fact and report migration");
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:analytics" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V096__saas_tenant_foundation.sql"),
                migration).execute(source);
        JdbcTemplate jdbc = new JdbcTemplate(source);
        for (int i = 1; i <= 2; i++) {
            jdbc.update("INSERT INTO saas_tenant(id,name,created_by_admin,registration_key) VALUES (?,?,?,'r')", i, "tenant", i);
            jdbc.update("INSERT INTO saas_store(id,tenant_id,name) VALUES (?,?,'store')", i, i);
        }
        jdbc.update("INSERT INTO saas_analytics_batch(id,tenant_id,store_id,source_sha256,covered_from,covered_through,"
                + "row_count,imported_by_admin,imported_at_ms) VALUES (5,1,1,?, '2026-10-01','2026-10-01',1,1,10)",
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO saas_analytics_sale(tenant_id,store_id,batch_id,external_ref_hash,closed_at_ms,business_day,"
                        + "paid_fen,refunded_fen) VALUES (2,2,5,'external',10,'2026-10-01',100,0)"));
    }
}
