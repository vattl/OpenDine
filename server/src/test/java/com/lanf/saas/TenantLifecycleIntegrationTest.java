package com.lanf.saas;

import com.lanf.common.ApiException;
import com.lanf.config.GlobalApiExceptionHandler;
import com.lanf.interceptor.SysInterceptor;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.sql.Connection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TenantLifecycleIntegrationTest {
    private JdbcTemplate jdbc;
    private Connection fixtureConnection;
    private TenantLifecycleService lifecycle;
    private TenantAccess access;
    private boolean holdDeletion;

    @BeforeEach
    void initialize() throws Exception {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:tenant_lifecycle_" + UUID.randomUUID() + ";MODE=MySQL");
        fixtureConnection = source.getConnection();
        new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V096__saas_tenant_foundation.sql"),
                new ClassPathResource("db/migration/V097__saas_lifecycle.sql"),
                new ClassPathResource(SaasCustomRoleMigrationTest.V102)
        ).execute(source);
        jdbc = new JdbcTemplate(source);
        jdbc.update("CREATE TABLE t_admin (id INT PRIMARY KEY, account_status VARCHAR(20))");
        jdbc.update("INSERT INTO t_admin (id, account_status) VALUES (10,'ACTIVE'),(20,'ACTIVE'),"
                + "(11,'ACTIVE'),(12,'ACTIVE'),(13,'DISABLED')");
        jdbc.update("INSERT INTO saas_tenant (id, name, created_by_admin, registration_key) "
                + "VALUES (1,'Tenant A',10,'a'),(2,'Tenant B',20,'b')");
        jdbc.update("INSERT INTO saas_store (id, tenant_id, name, onboarding_slot) "
                + "VALUES (101,1,'A one',1),(102,1,'A two',NULL),(201,2,'B one',1)");
        jdbc.update("INSERT INTO saas_member (tenant_id, admin_id, role_code) VALUES (1,10,'OWNER'),(2,20,'OWNER')");
        jdbc.update("CREATE TABLE tenant_lifecycle_fixture (id BIGINT PRIMARY KEY, tenant_id BIGINT, note VARCHAR(20))");
        jdbc.update("INSERT INTO tenant_lifecycle_fixture VALUES (1,1,'own one'),(2,1,'own two'),(3,2,'other')");
        access = new TenantAccess(jdbc);
        ProxyFactory proxy = new ProxyFactory(new TenantLifecycleService(jdbc, access,
                Collections.singletonList(new FixtureData())));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source),
                new AnnotationTransactionAttributeSource()));
        lifecycle = (TenantLifecycleService) proxy.getProxy();
    }

    @AfterEach
    void clean() throws Exception {
        if (fixtureConnection != null) {
            fixtureConnection.close();
        }
    }

    @Test
    void invitationRequiresIntendedRecipientAndCorrectTenant() {
        deny(404, () -> lifecycle.invite(20, 1, 11, 101, "ANALYST"));
        deny(404, () -> lifecycle.invite(10, 1, 11, 201, "ANALYST"));
        deny(404, () -> lifecycle.invite(10, 1, 13, 101, "ANALYST"));
        deny(400, () -> lifecycle.invite(10, 1, 11, 101, "OWNER"));
        long invite = id(lifecycle.invite(10, 1, 11, 101, "ANALYST").get("id"));
        assertEquals(invite, id(lifecycle.invite(10, 1, 11, 101, "ANALYST").get("id")));
        assertTrue(lifecycle.invitations(12, null, 0, 20).rows.isEmpty());
        assertEquals(invite, id(lifecycle.invitations(11, null, 0, 20).rows.get(0).get("id")));
        deny(404, () -> lifecycle.accept(12, 1, invite));
        deny(404, () -> lifecycle.accept(11, 2, invite));
        assertEquals("ACCEPTED", lifecycle.accept(11, 1, invite).get("status"));
        assertEquals("ACCEPTED", lifecycle.accept(11, 1, invite).get("status"));
        assertEquals(101, access.requireStore(11, 1, 101, TenantAccess.Permission.VIEW).storeId);
        deny(404, () -> access.requireStore(11, 1, 102, TenantAccess.Permission.VIEW));
        deny(404, () -> access.requireStore(11, 2, 201, TenantAccess.Permission.VIEW));
    }

    @Test
    void grantsAndLeavingTakeEffectImmediatelyAndOwnerCannotLeave() {
        long invite = id(lifecycle.invite(10, 1, 11, 101, "CASHIER").get("id"));
        lifecycle.accept(11, 1, invite);
        lifecycle.grant(10, 1, 11, 102);
        lifecycle.grant(10, 1, 11, 102);
        assertEquals(102, access.requireStore(11, 1, 102, TenantAccess.Permission.VIEW).storeId);
        deny(404, () -> access.requireStore(11, 1, 102, TenantAccess.Permission.ANALYTICS));
        deny(404, () -> lifecycle.grant(10, 1, 11, 201));
        lifecycle.revoke(10, 1, 11, 102);
        deny(404, () -> access.requireStore(11, 1, 102, TenantAccess.Permission.VIEW));
        deny(409, () -> lifecycle.leave(10, 1));
        deny(409, () -> lifecycle.remove(10, 1, 10));
        lifecycle.leave(11, 1);
        deny(404, () -> access.requireStore(11, 1, 101, TenantAccess.Permission.VIEW));
        deny(409, () -> lifecycle.accept(11, 1, invite));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM saas_store_grant WHERE tenant_id=1", Integer.class));
        assertEquals("OWNER", jdbc.queryForObject("SELECT role_code FROM saas_member WHERE tenant_id=1 AND admin_id=10", String.class));
    }

    @Test
    void replacingDecliningAndExpiringInvitesCannotCreateMemberGrants() {
        long original = id(lifecycle.invite(10, 1, 11, 101, "MANAGER").get("id"));
        long replacement = id(lifecycle.invite(10, 1, 11, 102, "MANAGER").get("id"));
        assertTrue(original != replacement);
        deny(409, () -> lifecycle.accept(11, 1, original));
        assertEquals("DECLINED", lifecycle.decline(11, 1, replacement).get("status"));
        deny(409, () -> lifecycle.accept(11, 1, replacement));
        long expired = id(lifecycle.invite(10, 1, 11, 101, "MANAGER").get("id"));
        jdbc.update("UPDATE saas_tenant_invitation SET expires_at_ms=0 WHERE id=?", expired);
        deny(409, () -> lifecycle.accept(11, 1, expired));
        assertTrue(lifecycle.invitations(11, null, 0, 20).rows.isEmpty());
        assertEquals("EXPIRED", lifecycle.invitations(10, 1L, 0, 20).rows.get(2).get("status"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM saas_member WHERE tenant_id=1 AND admin_id=11", Integer.class));
    }

    @Test
    void exportIsScopedAndDeletionRollsBackWhenLockedDataCannotBeRemoved() {
        deny(404, () -> lifecycle.export(20, 1, "fixture", 0, 20));
        deny(400, () -> lifecycle.export(10, 1, "t_admin", 0, 20));
        TenantLifecycleService.Page first = lifecycle.export(10, 1, "fixture", 0, 1);
        assertEquals(1, first.rows.size());
        assertEquals(1L, first.nextAfterId);
        TenantLifecycleService.Page second = lifecycle.export(10, 1, "fixture", first.nextAfterId, 1);
        assertEquals(1, second.rows.size());
        assertEquals(2L, id(second.rows.get(0).get("id")));
        assertNull(second.nextAfterId);
        deny(409, () -> lifecycle.delete(10, 1, "DELETE 1"));
        lifecycle.suspend(10, 1);
        deny(400, () -> lifecycle.delete(10, 1, "DELETE 2"));
        holdDeletion = true;
        deny(409, () -> lifecycle.delete(10, 1, "DELETE 1"));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM tenant_lifecycle_fixture WHERE tenant_id=1", Integer.class));
        assertEquals("SUSPENDED", jdbc.queryForObject("SELECT status FROM saas_tenant WHERE id=1", String.class));
        assertFalse(lifecycle.export(10, 1, "fixture", 0, 20).rows.isEmpty());
        holdDeletion = false;
        assertEquals("DELETED", lifecycle.delete(10, 1, "DELETE 1"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM tenant_lifecycle_fixture WHERE tenant_id=1", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM tenant_lifecycle_fixture WHERE tenant_id=2", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM saas_member WHERE tenant_id=1", Integer.class));
        assertEquals("DELETED", jdbc.queryForObject("SELECT status FROM saas_store WHERE id=101", String.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM saas_tenant_audit WHERE tenant_id=1 AND action_code='TENANT_DELETED'", Integer.class));
        deny(404, () -> lifecycle.resume(10, 1));
        deny(404, () -> lifecycle.export(10, 1, "fixture", 0, 20));
    }

    @Test
    void httpExportReauthorizesAndNeverReturnsCachedOrForeignRows() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TenantLifecycleController(lifecycle))
                .setControllerAdvice(new GlobalApiExceptionHandler()).build();
        String path = "/admin/me/saas/lifecycle";
        mvc.perform(get(path + "/export").param("tenantId", "1").param("adminId", "10"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(path + "/export").param("tenantId", "1").requestAttr(SysInterceptor.ATTR_ADMIN_ID, 20))
                .andExpect(status().isNotFound());
        mvc.perform(get(path + "/export").param("tenantId", "1").requestAttr(SysInterceptor.ATTR_ADMIN_ID, 10))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"tenant-1-export.json\""))
                .andExpect(jsonPath("$.rows[0].name").value("Tenant A"))
                .andExpect(jsonPath("$.rows[0].registration_key").doesNotExist())
                .andExpect(jsonPath("$.rows.length()").value(1));
        mvc.perform(post(path + "/delete").requestAttr(SysInterceptor.ATTR_ADMIN_ID, 10)
                        .contentType("application/json").content("{\"tenantId\":1.9,\"confirmation\":\"DELETE 1\"}"))
                .andExpect(status().isBadRequest());
        assertEquals("ACTIVE", jdbc.queryForObject("SELECT status FROM saas_tenant WHERE id=1", String.class));
    }

    private static long id(Object value) {
        return ((Number) value).longValue();
    }

    private static void deny(int status, org.junit.jupiter.api.function.Executable operation) {
        assertEquals(status, assertThrows(ApiException.class, operation).getHttpStatus());
    }

    private final class FixtureData implements TenantLifecycleData {
        public Set<String> collections() {
            return Collections.singleton("fixture");
        }

        public List<Map<String, Object>> export(long tenantId, String collection, long afterId, int limit) {
            return jdbc.query("SELECT id FROM tenant_lifecycle_fixture WHERE tenant_id=? AND id>? ORDER BY id LIMIT ?",
                    (row, index) -> Collections.singletonMap("id", row.getLong("id")), tenantId, afterId, limit);
        }

        public void beforeDelete(long tenantId) {
            if (holdDeletion) {
                throw new ApiException(409, "FIXTURE_ACTIVE", "Active fixture");
            }
        }

        public void delete(long tenantId) {
            jdbc.update("DELETE FROM tenant_lifecycle_fixture WHERE tenant_id=?", tenantId);
        }
    }
}
