package com.lanf.saas;

import com.lanf.common.ApiException;
import com.lanf.interceptor.SysInterceptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TenantFoundationIntegrationTest {
    private AnnotationConfigApplicationContext context;
    private TenantFoundationService service;
    private JdbcTemplate jdbc;

    @BeforeEach
    void start() {
        context = new AnnotationConfigApplicationContext(Config.class);
        service = context.getBean(TenantFoundationService.class);
        jdbc = context.getBean(JdbcTemplate.class);
    }

    @AfterEach
    void close() {
        context.close();
    }

    @Test
    void concurrentReplayAndIndependentOwnerKeysCreateOneStorePerTenant() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<TenantFoundationService.Store> initial = executor.submit(() -> {
                start.await();
                return service.onboard(7, "First_key", "甲公司", "一号店");
            });
            Future<TenantFoundationService.Store> retry = executor.submit(() -> {
                start.await();
                return service.onboard(7, "first_key", "甲公司", "一号店");
            });
            start.countDown();
            TenantFoundationService.Store store = initial.get(10, TimeUnit.SECONDS);
            assertEquals(store.getId(), retry.get(10, TimeUnit.SECONDS).getId());
            assertEquals(1, count("saas_tenant"));
            assertEquals(1, count("saas_member"));
            assertEquals(1, count("saas_store"));
            assertThrows(TenantFoundationService.RegistrationConflict.class,
                    () -> service.onboard(7, "first_key", "甲公司", "另一间店"));
            TenantFoundationService.Store independent = service.onboard(8, "first_key", "乙公司", "二号店");
            assertEquals(store.getId(), service.listStores(7).get(0).getId());
            assertEquals(independent.getId(), service.listStores(8).get(0).getId());
            assertTrue(service.listStores(9).isEmpty());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void failedStoreCreationRollsBackTenantAndMembership() {
        jdbc.execute("ALTER TABLE saas_store ADD CONSTRAINT test_store_name CHECK (name <> 'rejected')");
        assertThrows(DataIntegrityViolationException.class, () -> service.onboard(7, "test", "甲公司", "rejected"));
        assertEquals(0, count("saas_tenant"));
        assertEquals(0, count("saas_member"));
        assertEquals(0, count("saas_store"));
        assertEquals("retry-safe", service.onboard(7, "test", "甲公司", "retry-safe").getName());
    }

    @Test
    void membershipAndGrantMustStayActiveInTheSameTenant() {
        TenantFoundationService.Store first = service.onboard(7, "a", "甲公司", "一号店");
        service.onboard(8, "b", "乙公司", "二号店");
        jdbc.update("INSERT INTO saas_store (tenant_id, name) VALUES (?, '备用店')", first.getTenantId());
        jdbc.update("INSERT INTO saas_member (tenant_id, admin_id, role_code) VALUES (?, 9, 'MEMBER')", first.getTenantId());
        assertEquals(2, service.listStores(7).size());
        assertTrue(service.listStores(9).isEmpty());
        jdbc.update("INSERT INTO saas_store_grant VALUES (?, ?, 9)", first.getTenantId(), first.getId());
        assertEquals(Collections.singletonList(first.getId()),
                service.listStores(9).stream().map(TenantFoundationService.Store::getId).collect(Collectors.toList()));
        jdbc.update("UPDATE saas_store SET status = 'SUSPENDED' WHERE id = ?", first.getId());
        assertTrue(service.listStores(9).isEmpty());
        jdbc.update("UPDATE saas_store SET status = 'ACTIVE' WHERE id = ?", first.getId());
        jdbc.update("UPDATE saas_member SET status = 'SUSPENDED' WHERE tenant_id = ? AND admin_id = 9", first.getTenantId());
        assertTrue(service.listStores(9).isEmpty());
        jdbc.update("UPDATE saas_tenant SET status = 'SUSPENDED' WHERE id = ?", first.getTenantId());
        assertTrue(service.listStores(7).isEmpty());
        assertThrows(TenantFoundationService.RegistrationConflict.class,
                () -> service.onboard(7, "a", "甲公司", "一号店"));
        assertEquals(1, service.listStores(8).size());
    }

    @Test
    void managerAndAnalystSeeOnlyExplicitlyGrantedActiveStores() {
        TenantFoundationService.Store first = service.onboard(7, "a", "甲公司", "一号店");
        service.onboard(8, "b", "乙公司", "二号店");
        jdbc.update("INSERT INTO saas_store (tenant_id, name) VALUES (?, '备用店')", first.getTenantId());
        jdbc.update("INSERT INTO saas_member (tenant_id, admin_id, role_code) VALUES (?, 9, 'MANAGER'),"
                + " (?, 10, 'ANALYST')", first.getTenantId(), first.getTenantId());
        assertTrue(service.listStores(9).isEmpty());
        jdbc.update("INSERT INTO saas_store_grant VALUES (?, ?, 9), (?, ?, 10)",
                first.getTenantId(), first.getId(), first.getTenantId(), first.getId());
        assertEquals(Collections.singletonList(first.getId()),
                service.listStores(9).stream().map(TenantFoundationService.Store::getId).collect(Collectors.toList()));
        assertEquals(Collections.singletonList(first.getId()),
                service.listStores(10).stream().map(TenantFoundationService.Store::getId).collect(Collectors.toList()));
    }

    @Test
    void resourceAuthorizationBindsTenantStoreRoleAndCurrentLifecycle() {
        TenantFoundationService.Store owned = service.onboard(7, "a", "甲公司", "一号店");
        TenantFoundationService.Store other = service.onboard(8, "a", "乙公司", "一号店");
        long tenant = owned.getTenantId();
        long store = owned.getId();
        jdbc.update("INSERT INTO saas_member (tenant_id, admin_id, role_code) VALUES (?, 9, 'CASHIER'), "
                + "(?, 10, 'ANALYST')", tenant, tenant);
        jdbc.update("INSERT INTO saas_store_grant VALUES (?, ?, 9), (?, ?, 10)", tenant, store, tenant, store);
        TenantAccess access = new TenantAccess(jdbc);
        assertEquals(store, access.requireStore(9, tenant, store, TenantAccess.Permission.VIEW).storeId);
        assertEquals(store, access.requireStore(10, tenant, store, TenantAccess.Permission.ANALYTICS).storeId);
        assertEquals(404, assertThrows(ApiException.class,
                () -> access.requireStore(9, tenant, store, TenantAccess.Permission.ANALYTICS)).getHttpStatus());
        assertEquals(404, assertThrows(ApiException.class,
                () -> access.requireStore(10, tenant, store, TenantAccess.Permission.BILLING)).getHttpStatus());
        assertEquals(404, assertThrows(ApiException.class,
                () -> access.requireStore(7, tenant, other.getId(), TenantAccess.Permission.EXPORT)).getHttpStatus());
        assertThrows(IllegalStateException.class, () -> access.lockTenant(tenant));

        TransactionTemplate transaction = new TransactionTemplate(context.getBean(DataSourceTransactionManager.class));
        transaction.executeWithoutResult(status -> {
            access.requireActiveTenant(tenant);
            jdbc.update("UPDATE saas_tenant SET status = 'SUSPENDED' WHERE id = ?", tenant);
            access.requireOwner(7, tenant, true);
            assertThrows(ApiException.class, () -> access.requireActiveTenant(tenant));
            assertThrows(ApiException.class, () -> access.requireOwner(7, tenant, false));
            assertThrows(ApiException.class, () -> access.requireStore(7, tenant, store, TenantAccess.Permission.VIEW));
        });
        assertThrows(TenantFoundationService.RegistrationConflict.class,
                () -> service.onboard(7, "a", "甲公司", "一号店"));
        assertEquals(2, count("saas_tenant"));
    }

    @Test
    void featureFlagAndHttpRequestsUseVerifiedIdentity() throws Exception {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(TenantFoundationService.class, () -> service)
                .withUserConfiguration(TenantFoundationController.class);
        runner.run(application -> assertTrue(application.getBeansOfType(TenantFoundationController.class).isEmpty()));
        runner.withPropertyValues("opendine.saas.foundation.enabled=true").run(application -> {
            MockMvc mvc = MockMvcBuilders.standaloneSetup(application.getBean(TenantFoundationController.class)).build();
            String path = "/admin/me/saas/tenants";
            String body = "{\"tenantName\":\"甲公司\",\"storeName\":\"一号店\",\"adminId\":8}";
            mvc.perform(post(path).contentType("application/json").content(body).header("Idempotency-Key", "http"))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post(path).contentType("application/json").content(body)
                            .requestAttr(SysInterceptor.ATTR_ADMIN_ID, 7))
                    .andExpect(status().isBadRequest());
            mvc.perform(post(path).contentType("application/json").content(body).header("Idempotency-Key", "http")
                            .requestAttr(SysInterceptor.ATTR_ADMIN_ID, 7))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.store.sourceMode").value("IMPORT_ONLY"))
                    .andExpect(jsonPath("$.store.timezone").value("Asia/Shanghai"))
                    .andExpect(jsonPath("$.store.settleTime").value("06:00"));
            mvc.perform(get("/admin/me/saas/stores").requestAttr(SysInterceptor.ATTR_ADMIN_ID, 7))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.list.length()").value(1));
            mvc.perform(get("/admin/me/saas/stores").requestAttr(SysInterceptor.ATTR_ADMIN_ID, 8))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.list.length()").value(0));
            mvc.perform(get("/admin/me/saas/stores").param("adminId", "7"))
                    .andExpect(status().isUnauthorized());
        });
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    @Configuration
    @EnableTransactionManagement
    static class Config {
        @Bean DataSource dataSource() {
            return new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                    .setName("saas" + UUID.randomUUID() + ";MODE=MySQL")
                    .addScripts(TenantFoundationMigrationTest.MIGRATION, SaasCustomRoleMigrationTest.V102).build();
        }
        @Bean JdbcTemplate jdbc(DataSource source) {
            return new JdbcTemplate(source);
        }
        @Bean DataSourceTransactionManager tx(DataSource source) {
            return new DataSourceTransactionManager(source);
        }
        @Bean TenantFoundationService service(JdbcTemplate jdbc) {
            return new TenantFoundationService(jdbc);
        }
    }
}
