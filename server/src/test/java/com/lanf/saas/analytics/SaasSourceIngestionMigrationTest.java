package com.lanf.saas.analytics;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SaasSourceIngestionMigrationTest {
    private static final String MIGRATIONS = "db/migration/";
    private static final String SOURCE_MIGRATION = "V100__saas_source_ingestion.sql";

    @Test
    void oldUploadBatchesRemainCsvAndHistoricalSourcesHaveSeparatePersistence() {
        ClassPathResource sourceMigration = new ClassPathResource(MIGRATIONS + SOURCE_MIGRATION);
        assertThat(sourceMigration.exists())
                .as("phase-four XLSX and historical POS sources have a versioned persistence migration")
                .isTrue();

        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:saas_source_migration_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(
                new ClassPathResource(MIGRATIONS + "V096__saas_tenant_foundation.sql"),
                new ClassPathResource(MIGRATIONS + "V098__saas_billing.sql"),
                new ClassPathResource(MIGRATIONS + "V099__saas_analytics.sql")
        ).execute(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO saas_tenant(id,name,status,created_by_admin,registration_key)"
                + " VALUES(1,'Archive','ACTIVE',10,'archive-1')");
        jdbc.update("INSERT INTO saas_store(id,tenant_id,name,status) VALUES(2,1,'Archive shop','ACTIVE')");
        jdbc.update("INSERT INTO saas_analytics_batch(tenant_id,store_id,source_sha256,covered_from,"
                        + "covered_through,row_count,imported_by_admin,imported_at_ms)"
                        + " VALUES(1,2,?,'2026-11-01','2026-11-01',0,10,0)",
                String.join("", java.util.Collections.nCopies(64, "a")));
        new ResourceDatabasePopulator(sourceMigration).execute(dataSource);

        assertThat(jdbc.queryForObject("SELECT source_type FROM saas_analytics_batch", String.class))
                .isEqualTo("CSV");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM saas_analytics_pos_binding", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM saas_analytics_pos_day", Integer.class)).isZero();
    }
}
