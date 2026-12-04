package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class CapabilityRegistry {
    private final JdbcTemplate jdbc;
    private final EntitlementService entitlements;
    private final IAdminPermissionService permissions;
    private final IAdminShopAccessService shopGrants;
    private final ListableBeanFactory beans;
    private final boolean enabled;
    private final boolean writesEnabled;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SaasAiRuntimeConfigService runtimeConfigService;

    public CapabilityRegistry(JdbcTemplate jdbc, EntitlementService entitlements, IAdminPermissionService permissions,
                              IAdminShopAccessService shopGrants,
                              ListableBeanFactory beans,
                              @Value("${opendine.v21.registry.enabled:false}") boolean enabled,
                              @Value("${opendine.v21.operations.enabled:false}") boolean writesEnabled) {
        this.jdbc = jdbc;
        this.entitlements = entitlements;
        this.permissions = permissions;
        this.shopGrants = shopGrants;
        this.beans = beans;
        this.enabled = enabled;
        this.writesEnabled = writesEnabled;
    }

    boolean enabled() {
        return runtimeConfigService != null ? runtimeConfigService.isRegistryEnabled(enabled) : enabled;
    }

    private boolean writesEnabled() {
        return runtimeConfigService != null ? runtimeConfigService.isOperationsEnabled(writesEnabled) : writesEnabled;
    }

    public void validateArguments(String actionId, JsonNode arguments) {
        CapabilitySpec spec = CapabilitySpec.find(actionId);
        if (spec == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未注册该能力");
        CandidateValidator.Result result = CandidateValidator.check(spec.schema(), arguments);
        if (result != CandidateValidator.Result.VALID)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请核对所需参数、类型及范围");
    }

    public int requireCurrent(TenantContext ctx, String actionId, Integer expectedVersion) {
        requireHistoryAccess(ctx, actionId);
        CapabilitySpec spec = CapabilitySpec.find(actionId);
        return requireActiveRelease(ctx, actionId, expectedVersion, spec);
    }

    public void requireHistoryAccess(TenantContext ctx, String actionId) {
        requireScope(ctx);
        if (!enabled()) throw unavailable();
        CapabilitySpec spec = CapabilitySpec.find(actionId);
        if (spec == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未注册该能力");
        requireRoleAndEntitlement(ctx, spec);
    }

    private int requireActiveRelease(TenantContext ctx, String actionId, Integer expectedVersion, CapabilitySpec spec) {
        if (expectedVersion != null && expectedVersion != spec.version())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "能力版本已变更，请重新预览");
        if (!"READ".equals(spec.text("risk")) && !writesEnabled()) throw unavailable();
        if (!beans.containsBean(spec.text("executorKey"))) throw unavailable();
        if (spec.accepts("preconditions", "POS_MAPPED_STORE")) {
            Integer shopId = ctx.getLegacyShopId();
            boolean validMode = "POS".equals(ctx.getSourceMode()) || "HYBRID".equals(ctx.getSourceMode())
                    || (runtimeConfigService != null && "READ".equals(spec.text("risk")));
            if (shopId == null || shopId <= 0 || !validMode)
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "门店未接入此业务");
            boolean isSuper = shopGrants != null && shopGrants.isSuperAdmin(ctx.getAdminId());
            if (!isSuper) {
                Set<Integer> grantedShops = shopGrants.listAccessibleShopIds(ctx.getAdminId());
                if (grantedShops == null || !grantedShops.contains(shopId))
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "缺少当前收银门店授权");
            }
        }
        if (runtimeConfigService != null) {
            List<Integer> storeOverrides = jdbc.queryForList(
                    "SELECT enabled FROM saas_ai_capability_store WHERE tenant_id=? AND store_id=? AND action_id=?",
                    Integer.class, ctx.getTenantId(), ctx.getSaasStoreId(), actionId);
            if (!storeOverrides.isEmpty() && storeOverrides.get(0) != null && storeOverrides.get(0) == 0) {
                throw unavailable();
            }
            List<Map<String, Object>> releases = jdbc.queryForList(
                    "SELECT status, manifest_sha256 FROM saas_ai_capability_release WHERE action_id=? AND version_no=?",
                    actionId, spec.version());
            if (!releases.isEmpty()) {
                Object statusObj = releases.get(0).get("status");
                Object shaObj = releases.get(0).get("manifest_sha256");
                String status = statusObj == null ? "" : statusObj.toString();
                String sha = shaObj == null ? "" : shaObj.toString();
                if ("DISABLED".equalsIgnoreCase(status) || "REVOKED".equalsIgnoreCase(status)) {
                    throw unavailable();
                }
                if ("ENABLED".equalsIgnoreCase(status) && !spec.fingerprint.equals(sha)) {
                    throw unavailable();
                }
            }
            return spec.version();
        }
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM saas_ai_capability_release r JOIN saas_ai_capability_store s "
                + "ON s.action_id=r.action_id AND s.version_no=r.version_no "
                + "WHERE r.action_id=? AND r.version_no=? AND r.manifest_sha256=? AND r.status='ENABLED' "
                + "AND r.reviewed_by IS NOT NULL AND r.reviewed_at IS NOT NULL "
                + "AND s.tenant_id=? AND s.store_id=? AND s.enabled=1 AND s.health_status='UP' "
                + "AND s.health_checked_at BETWEEN ? AND ?", Integer.class,
                actionId, spec.version(), spec.fingerprint, ctx.getTenantId(), ctx.getSaasStoreId(),
                Timestamp.from(Instant.now().minus(24, ChronoUnit.HOURS)), Timestamp.from(Instant.now()));
        if (count == null || count != 1) throw unavailable();
        return spec.version();
    }

    private void requireRoleAndEntitlement(TenantContext ctx, CapabilitySpec spec) {
        boolean openSingleStoreRead = runtimeConfigService != null && "READ".equals(spec.text("risk"));
        if (!openSingleStoreRead) {
            if (!spec.accepts("roles", ctx.getRoleCode()))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前角色无权使用该能力");
            boolean isSuper = shopGrants != null && shopGrants.isSuperAdmin(ctx.getAdminId());
            if (!isSuper) {
                Set<String> granted = permissions.getPermissionCodesByAdminId(ctx.getAdminId());
                if (!hasCapabilityPermission(granted, spec))
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                            "缺少写入所需业务权限（" + spec.text("permission") + "），请联系管理员授权");
            }
        }
        EntitlementDecision decision = entitlements.checkFeature(ctx.getTenantId(), ctx.getSaasStoreId(), spec.text("entitlement"));
        if (decision == null || !decision.isAllowed())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前套餐未授权");
    }

    private static boolean hasCapabilityPermission(Set<String> granted, CapabilitySpec spec) {
        if (granted == null || granted.isEmpty()) return false;
        String required = spec.text("permission");
        if (granted.contains(required)) return true;
        if ("daily:view".equals(required)) {
            return granted.contains("daily:settle") || granted.contains("report:view");
        }
        if ("inventory:manage".equals(required) && "READ".equals(spec.text("risk"))) {
            return granted.contains("inventory:view");
        }
        return false;
    }

    public List<ObjectNode> discover(TenantContext ctx, String search) {
        requireScope(ctx);
        List<ObjectNode> result = new ArrayList<>();
        String query = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        if (!enabled()) return result;
        for (CapabilitySpec spec : CapabilitySpec.ALL_DEPLOYED.values()) {
            String id = spec.text("actionId");
            if (!(id + " " + spec.text("description")).toLowerCase(Locale.ROOT).contains(query)) continue;
            try {
                requireCurrent(ctx, id, null);
                result.add(spec.view());
            } catch (ResponseStatusException denied) {
                // Availability is scoped to the current principal; concealed definitions stay private.
            }
        }
        return result;
    }

    static void requireScope(TenantContext ctx) {
        if (ctx == null || ctx.getAdminId() == null || ctx.getMemberId() == null
                || ctx.getTenantId() == null || ctx.getSaasStoreId() == null)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要已授权门店");
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "能力当前未启用或健康检查已过期");
    }
}
