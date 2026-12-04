package com.lanf.saas;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TenantFoundationMigrationTest {
    static final String MIGRATION = "db/migration/V096__saas_tenant_foundation.sql";
    private JdbcTemplate jdbc;

    @BeforeEach
    void migrate() {
        ClassPathResource migration = new ClassPathResource(MIGRATION);
        assertTrue(migration.exists(), "Versioned tenant migration must be present");
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:saas" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(migration).execute(dataSource);
        jdbc = new JdbcTemplate(dataSource);
    }

    @Test
    void grantForeignKeysRequireMatchingTenantOnBothSides() {
        jdbc.update("INSERT INTO saas_tenant (id, name, created_by_admin, registration_key) VALUES "
                + "(1, 'A', 11, 'a'), (2, 'B', 22, 'b')");
        jdbc.update("INSERT INTO saas_store (id, tenant_id, name) VALUES (10, 1, 'A1'), (20, 2, 'B1')");
        jdbc.update("INSERT INTO saas_member (tenant_id, admin_id, role_code) VALUES (1, 11, 'OWNER')");
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO saas_store_grant VALUES (1, 20, 11)"));
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO saas_store_grant VALUES (2, 20, 11)"));
        jdbc.update("INSERT INTO saas_store_grant VALUES (1, 10, 11)");
    }
}
