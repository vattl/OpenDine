package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collections;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CapabilityRegistryTest {
    private final ListableBeanFactory beans = mock(ListableBeanFactory.class);
    private final EntitlementService plan = mock(EntitlementService.class);
    private final IAdminPermissionService perms = mock(IAdminPermissionService.class);
    private final IAdminShopAccessService shops = mock(IAdminShopAccessService.class);
    private final TenantContext actor = scope(7L, 18L, "OWNER", "POS");
    private JdbcTemplate db;
    private CapabilityRegistry registry;

    static TenantContext scope(long tenant, long store, String role, String mode) {
        return new TenantContext(tenant, "test", 3L, 12, role, store, 14, mode, "Asia/Shanghai", "06:00", null);
    }
    @BeforeEach void setup() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE t_api_permission(method VARCHAR(8), path_pattern VARCHAR(128), permission_code VARCHAR(64), remark VARCHAR(100))");
        ResourceDatabasePopulator ddl = new ResourceDatabasePopulator(new ClassPathResource("db/migration/V201__merchant_capability_registry.sql"));
        ddl.execute(ds);
        ddl.execute(ds);
        registry = new CapabilityRegistry(db, plan, perms, shops, beans, true, true);
        when(shops.listAccessibleShopIds(12)).thenReturn(Collections.singleton(14));
        when(beans.containsBean("merchantActionDomains")).thenReturn(true);
        when(perms.getPermissionCodesByAdminId(12)).thenReturn(Collections.singleton("dish:manage"));
        when(plan.checkFeature(7L, 18L, "ai.chat.use"))
                .thenReturn(EntitlementDecision.allow("ai.chat.use", "AI", "ACTIVE", "ALLOW"));
    }

    private void publish() {
        db.update("UPDATE saas_ai_capability_release SET status='ENABLED', reviewed_by='test-reviewer', reviewed_at=CURRENT_TIMESTAMP WHERE action_id='product.price.update'");
        db.update("INSERT INTO saas_ai_capability_store(tenant_id,store_id,action_id,version_no,enabled,health_status,health_checked_at) VALUES(7,18,'product.price.update',1,1,'UP',CURRENT_TIMESTAMP)");
    }
    private void denied(TenantContext ctx, HttpStatus expected) {
        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> registry.requireCurrent(ctx, "product.price.update", null));
        assertEquals(expected, error.getStatus());
    }

    @Test void migrationIsDefaultOffRepeatableAndDigestsMatchPackagedManifests() {
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM saas_ai_capability_store", Integer.class).intValue());
        for (CapabilitySpec s : CapabilitySpec.DEPLOYED.values()) {
            assertEquals(s.fingerprint, db.queryForObject("SELECT manifest_sha256 FROM saas_ai_capability_release WHERE action_id=?",
                    String.class, s.text("actionId")));
        }
        assertTrue(registry.discover(actor, null).isEmpty());
        denied(actor, HttpStatus.SERVICE_UNAVAILABLE);
        assertEquals(3, db.queryForObject("SELECT COUNT(*) FROM t_api_permission", Integer.class).intValue());
    }

    @Test void onlyScopedDeployedReviewedVersionsAreVisibleAndCopiesCannotMutateManifest() {
        publish();
        assertEquals(1, registry.requireCurrent(actor, "product.price.update", 1));
        assertEquals(1, registry.discover(actor, "价格").size());
        assertFalse(registry.discover(actor, null).get(0).has("executorKey"));
        registry.discover(actor, null).get(0).remove("inputSchema");
        assertTrue(registry.discover(actor, null).get(0).has("inputSchema"));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> registry.requireCurrent(actor, "product.price.update", 2)).getStatus());
        assertThrows(ResponseStatusException.class, () -> registry.requireCurrent(actor, "proposal.approve", null));
        when(plan.checkFeature(8L,18L,"ai.chat.use")).thenReturn(EntitlementDecision.allow("ai.chat.use","AI","ACTIVE","ALLOW"));
        when(plan.checkFeature(7L,19L,"ai.chat.use")).thenReturn(EntitlementDecision.allow("ai.chat.use","AI","ACTIVE","ALLOW"));
        denied(scope(8,18,"OWNER","POS"), HttpStatus.SERVICE_UNAVAILABLE);
        denied(scope(7,19,"OWNER","POS"), HttpStatus.SERVICE_UNAVAILABLE);
        denied(scope(7,18,"STAFF","POS"), HttpStatus.FORBIDDEN);
        denied(scope(7,18,"OWNER","IMPORT_ONLY"), HttpStatus.FORBIDDEN);
        when(perms.getPermissionCodesByAdminId(12)).thenReturn(Collections.emptySet());
        denied(actor, HttpStatus.FORBIDDEN);
    }

    @Test void runtimeFlagVersionHealthAndPlanAllFailClosed() {
        publish();
        registry = new CapabilityRegistry(db, plan, perms, shops, beans, true, false);
        denied(actor, HttpStatus.SERVICE_UNAVAILABLE);
        registry.requireHistoryAccess(actor, "product.price.update");
        registry = new CapabilityRegistry(db, plan, perms, shops, beans, true, true);
        db.update("UPDATE saas_ai_capability_store SET health_checked_at='2000-01-01 00:00:00'");
        denied(actor, HttpStatus.SERVICE_UNAVAILABLE);
        db.update("UPDATE saas_ai_capability_store SET health_checked_at=CURRENT_TIMESTAMP");
        db.update("UPDATE saas_ai_capability_release SET manifest_sha256='changed'");
        denied(actor, HttpStatus.SERVICE_UNAVAILABLE);
        when(plan.checkFeature(7L,18L,"ai.chat.use")).thenReturn(null);
        denied(actor, HttpStatus.FORBIDDEN);
    }

    @Test void modelSelectionIsPerStoreTrustedAndOptIn() {
        MerchantModelAdapter model = new MerchantModelAdapter(db, true, "test-fixture");
        assertFalse(model.configured(actor));
        db.update("INSERT INTO saas_ai_model_binding VALUES(7,18,'CUSTOM',1)");
        assertFalse(model.configured(actor));
        db.update("UPDATE saas_ai_model_binding SET provider_code='DEEPSEEK'");
        assertTrue(model.configured(actor));
        assertFalse(model.configured(scope(9,18,"OWNER","POS")));
        assertFalse(new MerchantModelAdapter(db, false, "test-fixture").configured(actor));
        assertFalse(new MerchantModelAdapter(db, true, "").configured(actor));
    }

    @Test void revokingLegacyPosGrantRemovesToolFromResolvedCatalogImmediately() {
        publish();
        assertEquals(1, registry.discover(actor, "product.price.update").size());
        when(shops.listAccessibleShopIds(12)).thenReturn(Collections.emptySet());
        denied(actor, HttpStatus.FORBIDDEN);
        assertTrue(registry.discover(actor, "product.price.update").isEmpty());
        MerchantModelAdapter model = mock(MerchantModelAdapter.class);
        assertEquals("DENIED",new MerchantCommandService(registry,model).resolve(actor,"修改商品价格").path("status").asText());
        verifyNoInteractions(model);
    }

    @Test void enforcedBusinessSchemaRejectsExtraNestedFieldsAndMissingFields() throws Exception {
        JsonNode valid = MerchantModelAdapter.JSON.readTree("{\"supplierId\":1,\"warehouseId\":2,\"items\":[{\"materialId\":3,\"qty\":1.5}]}");
        registry.validateArguments("purchase.create", valid);
        ((com.fasterxml.jackson.databind.node.ObjectNode) valid.at("/items/0")).put("approved",true);
        assertThrows(ResponseStatusException.class, () -> registry.validateArguments("purchase.create", valid));
        assertThrows(ResponseStatusException.class, () -> registry.validateArguments("expense.create", MerchantModelAdapter.JSON.createObjectNode()));
    }

    @Test void highRiskCapabilityRequiresItsExactDomainBeanOwnerAndNarrowParameters() throws Exception {
        String action = "payment.channel.update";
        when(perms.getPermissionCodesByAdminId(12)).thenReturn(Collections.singleton("payment:config:write"));
        db.update("UPDATE saas_ai_capability_release SET status='ENABLED', reviewed_by='reviewer', reviewed_at=CURRENT_TIMESTAMP WHERE action_id=?",action);
        db.update("INSERT INTO saas_ai_capability_store(tenant_id,store_id,action_id,version_no,enabled,health_status,health_checked_at) VALUES(7,18,?,1,1,'UP',CURRENT_TIMESTAMP)",action);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class, () ->
                registry.requireCurrent(actor,action,null)).getStatus());
        when(beans.containsBean("merchantCashierWechatClosure")).thenReturn(true);
        assertEquals(1, registry.requireCurrent(actor,action,1));
        assertEquals(HttpStatus.FORBIDDEN,assertThrows(ResponseStatusException.class, () ->
                registry.requireCurrent(scope(7,18,"MANAGER","POS"),action,1)).getStatus());
        com.fasterxml.jackson.databind.node.ObjectNode args = MerchantModelAdapter.JSON.createObjectNode()
                .put("terminal","CASHIER").put("channel","WECHAT").put("enabled",false);
        registry.validateArguments(action,args);
        args.put("enabled",true);
        assertThrows(ResponseStatusException.class, () -> registry.validateArguments(action,args));
        args.put("enabled","false");
        assertThrows(ResponseStatusException.class, () -> registry.validateArguments(action,args));
        args.put("enabled",false).put("terminal","MINI_PROGRAM");
        assertThrows(ResponseStatusException.class, () -> registry.validateArguments(action,args));
    }

    @Test void extendedCapabilitiesRejectZeroInventoryAdjustmentAndMissingTimezone() throws Exception {
        com.fasterxml.jackson.databind.node.ObjectNode args = MerchantModelAdapter.JSON.createObjectNode()
                .put("dishId",1).put("expectedStock",8).put("lastLogId",2).put("delta",0L).put("reason","盘点");
        assertThrows(ResponseStatusException.class, () -> registry.validateArguments("inventory.adjustDishStock",args));
        args.put("delta",-1);
        registry.validateArguments("inventory.adjustDishStock",args);
        JsonNode localShift = MerchantModelAdapter.JSON.readTree("{\"memberId\":2,\"startsAt\":\"2026-12-01T09:00:00\",\"endsAt\":\"2026-12-01T17:00:00+08:00\",\"job\":\"前台\"}");
        assertThrows(ResponseStatusException.class, () -> registry.validateArguments("staff.scheduleShift",localShift));
    }
}
