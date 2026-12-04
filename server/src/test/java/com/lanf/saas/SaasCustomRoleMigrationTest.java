package com.lanf.saas;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SaasCustomRoleMigrationTest {
    static final String V102 = "db/migration/V102__saas_custom_roles.sql";

    @Test
    void roleAssignmentForeignKeyBlocksAnotherTenantsRole() {
        assertTrue(new ClassPathResource(V102).exists(), "SaaS custom roles require a versioned tenant-bound schema");
        EmbeddedDatabase database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                .setName("saasRoles" + UUID.randomUUID() + ";MODE=MySQL")
                .addScripts(TenantFoundationMigrationTest.MIGRATION, V102).build();
        try {
            JdbcTemplate jdbc = new JdbcTemplate(database);
            jdbc.update("INSERT INTO saas_tenant (id,name,created_by_admin,registration_key) VALUES (1,'A',7,'a'),(2,'B',8,'b')");
            jdbc.update("INSERT INTO saas_member (tenant_id,admin_id,role_code) VALUES (1,9,'MEMBER')");
            jdbc.update("INSERT INTO saas_custom_role (id,tenant_id,name,name_key) VALUES (11,1,'A','a'),(22,2,'B','b')");
            assertThrows(DataIntegrityViolationException.class,
                    () -> jdbc.update("UPDATE saas_member SET custom_role_id=22 WHERE tenant_id=1 AND admin_id=9"));
            assertEquals(1, jdbc.update("UPDATE saas_member SET custom_role_id=11 WHERE tenant_id=1 AND admin_id=9"));
        } finally {
            database.shutdown();
        }
    }
}
