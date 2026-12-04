package com.lanf.saas.analytics;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SaasScheduledReportMigrationContractTest {
    static final String V101 = "db/migration/V101__saas_scheduled_reports.sql";

    @Test
    void scheduleAndDigestAreTenantBoundAndPeriodsCannotBeDuplicated() throws SQLException {
        ClassPathResource migration = new ClassPathResource(V101);
        assertTrue(migration.exists(), "A durable schedule and a unique keyed report must ship with the feature");
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        JdbcTemplate jdbc = new JdbcTemplate(source);
        try (Connection keepOpen = source.getConnection()) {
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/V096__saas_tenant_foundation.sql"),
                    migration).execute(source);
            jdbc.update("INSERT INTO saas_tenant(id,name,created_by_admin,registration_key) VALUES"
                    + " (10,'A',7,'a'),(20,'B',8,'b')");
            jdbc.update("INSERT INTO saas_store(id,tenant_id,name) VALUES (101,10,'A1'),(201,20,'B1')");
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO saas_report_schedule(tenant_id,store_id,daily_enabled,weekly_enabled,"
                            + "week_starts_on,delay_minutes,updated_by_admin,updated_at_ms) VALUES (10,201,1,0,1,45,7,1)"));
            String insert = "INSERT INTO saas_scheduled_report(tenant_id,store_id,kind,covered_from,covered_through,"
                    + "status,evidence_sha256,evidence_json,generated_at_ms) "
                    + "VALUES (?,?,'DAILY','2026-10-05','2026-10-05','UNKNOWN',?,'{}',1)";
            String fingerprint = String.join("", java.util.Collections.nCopies(64, "a"));
            jdbc.update(insert, 10, 101, fingerprint);
            jdbc.update(insert, 20, 201, fingerprint);
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(insert, 10, 101, fingerprint));
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(insert, 10, 201, fingerprint));
        }
    }
}
