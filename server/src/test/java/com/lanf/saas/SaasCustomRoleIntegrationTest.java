package com.lanf.saas;

import com.lanf.common.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.lanf.saas.TenantAccess.Permission.*;
import static org.junit.jupiter.api.Assertions.*;

class SaasCustomRoleIntegrationTest {
    private AnnotationConfigApplicationContext context;
    private JdbcTemplate jdbc;
    private TenantRoleService roles;
    private TenantLifecycleService lifecycle;
    private TenantFoundationService foundation;
    private TenantAccess access;
    private long tenant;
    private long store;
    private long otherTenant;
    private long otherStore;

    @BeforeEach
    void initialize() {
        context = new AnnotationConfigApplicationContext(Config.class);
        jdbc = context.getBean(JdbcTemplate.class);
        roles = context.getBean(TenantRoleService.class);
        access = context.getBean(TenantAccess.class);
        lifecycle = context.getBean(TenantLifecycleService.class);
        foundation = context.getBean(TenantFoundationService.class);
        TenantFoundationService.Store first = foundation.onboard(7, "a", "Tenant A", "Store A");
        TenantFoundationService.Store second = foundation.onboard(8, "b", "Tenant B", "Store B");
        tenant = first.getTenantId();
        store = first.getId();
        otherTenant = second.getTenantId();
        otherStore = second.getId();
        jdbc.update("INSERT INTO saas_member(tenant_id,admin_id,role_code) VALUES (?,?, 'MANAGER')", tenant, 9);
        jdbc.update("INSERT INTO saas_store_grant VALUES (?,?,?)", tenant, store, 9);
    }

    @AfterEach
    void close() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void overridesDoNotFallBackToBuiltInPermissionsAndCanBeRevoked() {
        assertTrue(access.hasStorePermission(9, tenant, store, ANALYTICS));
        long custom = roleId(roles.save(7, tenant, null, "Review only", flags("VIEW")));
        roles.assign(7, tenant, 9, custom);
        assertEquals(custom, ((Number) roles.tenants(9).get(0).get("customRoleId")).longValue());
        assertTrue(access.hasStorePermission(9, tenant, store, VIEW));
        assertFalse(access.hasStorePermission(9, tenant, store, ANALYTICS));

        roles.save(7, tenant, custom, "Analysis without costs", flags("VIEW", "ANALYTICS"));
        assertTrue(access.hasStorePermission(9, tenant, store, ANALYTICS));
        assertFalse(access.hasStorePermission(9, tenant, store, IMPORT));
        assertFalse(access.hasStorePermission(9, tenant, store, COST));
        assertFalse(access.hasStorePermission(9, tenant, store, BILLING));
        assertFalse(access.hasStorePermission(9, tenant, otherStore, VIEW));

        assertEquals("DISABLED", roles.disable(7, tenant, custom).get("status"));
        assertTrue(foundation.listStores(9).isEmpty());
        assertEquals(Collections.emptyList(), roles.tenants(9).get(0).get("permissions"));
        roles.assign(7, tenant, 9, null);
        assertTrue(access.hasStorePermission(9, tenant, store, COST));
    }

    @Test
    void mutationsProtectOwnershipTenantBindingsAndPermissionDependencies() {
        long foreign = roleId(roles.save(8, otherTenant, null, "Foreign role", flags("VIEW")));
        long local = roleId(roles.save(7, tenant, null, "Local role", flags("VIEW")));
        assertEquals(404, assertThrows(ApiException.class, () -> roles.assign(7, tenant, 9, foreign)).getHttpStatus());
        assertEquals(404, assertThrows(ApiException.class, () -> roles.assign(7, tenant, 7, local)).getHttpStatus());
        assertEquals(404, assertThrows(ApiException.class, () -> roles.list(9, tenant)).getHttpStatus());
        assertEquals(400, assertThrows(ApiException.class,
                () -> roles.save(7, tenant, null, "Unbound cost", flags("VIEW", "COST"))).getHttpStatus());
        assertEquals(400, assertThrows(ApiException.class,
                () -> roles.save(7, tenant, null, "Unsafe", flags("VIEW", "BILLING"))).getHttpStatus());
        assertEquals(1, roles.list(7, tenant).size());
    }

    @Test
    void suspendedRosterAndPurgePreserveOnlyTheOtherTenant() {
        long local = roleId(roles.save(7, tenant, null, "Local report", flags("VIEW", "ANALYTICS")));
        roles.save(8, otherTenant, null, "Other report", flags("VIEW"));
        roles.assign(7, tenant, 9, local);
        lifecycle.suspend(7, tenant);
        assertEquals("SUSPENDED", roles.tenants(7).get(0).get("status"));
        assertTrue(roles.tenants(9).isEmpty());
        assertTrue(foundation.listStores(7).isEmpty());
        assertEquals(store, foundation.listStores(7, true).get(0).getId());
        assertTrue(foundation.listStores(9, true).isEmpty());
        assertEquals(local, roleId(lifecycle.export(7, tenant, "custom-roles", 0, 20).rows.get(0)));
        assertEquals("DELETED", lifecycle.delete(7, tenant, "DELETE " + tenant));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM saas_custom_role WHERE tenant_id=?",
                Integer.class, tenant));
        assertEquals(1, roles.list(8, otherTenant).size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void costsAndUnredactedEvidenceHashAreRemovedRecursively() {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("paidFen", 420L);
        metrics.put("grossMarginFen", 120L);
        metrics.put("ordersWithKnownCost", 4);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("evidenceSha256", "private-hash");
        report.put("evidence", Collections.singletonList(metrics));
        Map<String, Object> safe = SaasReadProjection.withoutCosts(report);
        assertFalse(safe.containsKey("evidenceSha256"));
        assertEquals(Collections.singletonMap("paidFen", 420L), ((List<Object>) safe.get("evidence")).get(0));
        assertTrue(metrics.containsKey("grossMarginFen"));
    }

    private static long roleId(Map<String, Object> row) {
        return ((Number) row.get("id")).longValue();
    }

    private static Set<String> flags(String... permissions) {
        return new LinkedHashSet<>(Arrays.asList(permissions));
    }

    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    static class Config {
        @Bean(destroyMethod = "shutdown") EmbeddedDatabase dataSource() {
            return new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                    .setName("customRoles" + UUID.randomUUID() + ";MODE=MySQL")
                    .addScripts(TenantFoundationMigrationTest.MIGRATION,
                            "db/migration/V097__saas_lifecycle.sql", SaasCustomRoleMigrationTest.V102).build();
        }
        @Bean JdbcTemplate jdbc(DataSource source) { return new JdbcTemplate(source); }
        @Bean DataSourceTransactionManager tx(DataSource source) { return new DataSourceTransactionManager(source); }
        @Bean TenantAccess access(JdbcTemplate jdbc) { return new TenantAccess(jdbc); }
        @Bean TenantFoundationService foundation(JdbcTemplate jdbc) { return new TenantFoundationService(jdbc); }
        @Bean TenantRoleService roles(JdbcTemplate jdbc, TenantAccess access) { return new TenantRoleService(jdbc, access); }
        @Bean TenantLifecycleService lifecycle(JdbcTemplate jdbc, TenantAccess access, TenantRoleService roles) {
            return new TenantLifecycleService(jdbc, access, Collections.singletonList(roles));
        }
    }
}
