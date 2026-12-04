package com.lanf.saas;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.sql.Connection;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TenantLifecycleMigrationTest {
    @Test
    void invitationAndAuditAreDurableAndInvitationStoreMustBelongToTenant() throws Exception {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:lifecycle_migration_" + UUID.randomUUID() + ";MODE=MySQL");
        try (Connection connection = source.getConnection()) {
            ResourceDatabasePopulator schema = new ResourceDatabasePopulator(
                    new ClassPathResource("db/migration/V096__saas_tenant_foundation.sql"));
            ClassPathResource migration = new ClassPathResource("db/migration/V097__saas_lifecycle.sql");
            if (migration.exists()) {
                schema.addScript(migration);
            }
            schema.populate(connection);
            JdbcTemplate jdbc = new JdbcTemplate(source);
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES "
                    + "WHERE TABLE_SCHEMA='PUBLIC' AND TABLE_NAME IN ('SAAS_TENANT_INVITATION','SAAS_TENANT_AUDIT')",
                    Integer.class), "Lifecycle needs durable invitation and audit records");
            jdbc.update("INSERT INTO saas_tenant (id,name,created_by_admin,registration_key) VALUES (1,'A',10,'a'),(2,'B',20,'b')");
            jdbc.update("INSERT INTO saas_store (id,tenant_id,name) VALUES (1,1,'AS'),(2,2,'BS')");
            String insert = "INSERT INTO saas_tenant_invitation "
                    + "(tenant_id,store_id,recipient_admin_id,inviter_admin_id,role_code,created_at_ms,expires_at_ms) "
                    + "VALUES (1,?,11,10,'ANALYST',100,200)";
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(insert, 2));
            assertEquals(1, jdbc.update(insert, 1));
        }
    }
}
