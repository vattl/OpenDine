package com.lanf.saas.tenant.service;

import com.lanf.saas.tenant.entity.SaasStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * T1-03 租户数据隔离守卫：
 * 在 opendine.v2.saas.tenant-isolation.enabled=true 时，校验跨租户访问并为新建类目/菜品/员工绑定 v2_saas_tenant_id。
 * 当开关关闭时完全透明退化为 no-op，确保 V1 存量测试与未切换流量零影响。
 */
@Service
public class TenantIsolationGuard {

    private final JdbcTemplate jdbcTemplate;
    private final boolean enabled;

    @Autowired
    public TenantIsolationGuard(
            @Autowired(required = false) JdbcTemplate jdbcTemplate,
            @Value("${opendine.v2.saas.tenant-isolation.enabled:false}") boolean enabled) {
        this.jdbcTemplate = jdbcTemplate;
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Long currentTenantIdOrNull() {
        TenantContext ctx = TenantContextHolder.get();
        return ctx == null ? null : ctx.getTenantId();
    }

    public void assertShopAccessible(Integer legacyShopId) {
        if (!enabled || legacyShopId == null) {
            return;
        }
        TenantContext ctx = TenantContextHolder.get();
        if (ctx == null) {
            return;
        }
        if (Objects.equals(ctx.getLegacyShopId(), legacyShopId)) {
            return;
        }
        List<SaasStore> stores = ctx.getAccessibleStores();
        if (stores != null) {
            for (SaasStore store : stores) {
                if (store != null && Objects.equals(store.getLegacy_shop_id(), legacyShopId)) {
                    return;
                }
            }
        }
        throw new TenantAccessDeniedException(403, "无权访问其他租户或未授权门店资源 (shop_id=" + legacyShopId + ")");
    }

    public void assertCategoryAccessible(Integer categoryId) {
        assertTableTenantMatch("t_category", categoryId, "类目");
    }

    public void assertDishAccessible(Integer dishId) {
        assertTableTenantMatch("t_dish", dishId, "菜品");
    }

    public void assertAdminAccessible(Integer adminId) {
        assertTableTenantMatch("t_admin", adminId, "员工账号");
    }

    public void assignCategoryTenant(Integer categoryId) {
        assignTableTenant("t_category", categoryId);
    }

    public void assignDishTenant(Integer dishId) {
        assignTableTenant("t_dish", dishId);
    }

    public void assignAdminTenant(Integer adminId) {
        assignTableTenant("t_admin", adminId);
    }

    public Set<Integer> findTenantVisibleIds(String tableName, Long tenantId) {
        if (jdbcTemplate == null || tenantId == null) {
            return null;
        }
        String validated = validateTableName(tableName);
        List<Integer> ids = jdbcTemplate.queryForList(
                "SELECT id FROM `" + validated + "` WHERE v2_saas_tenant_id = ?",
                Integer.class,
                tenantId);
        return new HashSet<>(ids);
    }

    private void assertTableTenantMatch(String tableName, Integer recordId, String label) {
        if (!enabled || recordId == null || jdbcTemplate == null) {
            return;
        }
        TenantContext ctx = TenantContextHolder.get();
        if (ctx == null || ctx.getTenantId() == null) {
            return;
        }
        String validated = validateTableName(tableName);
        List<Long> rows = jdbcTemplate.queryForList(
                "SELECT v2_saas_tenant_id FROM `" + validated + "` WHERE id = ? LIMIT 1",
                Long.class,
                recordId);
        if (rows.isEmpty()) {
            return;
        }
        Long ownerTenantId = rows.get(0);
        if (!Objects.equals(ownerTenantId, ctx.getTenantId())) {
            throw new TenantAccessDeniedException(403, "跨租户访问被拒绝：" + label + " (id=" + recordId + ")");
        }
    }

    private void assignTableTenant(String tableName, Integer recordId) {
        if (!enabled || recordId == null || jdbcTemplate == null) {
            return;
        }
        TenantContext ctx = TenantContextHolder.get();
        if (ctx == null || ctx.getTenantId() == null) {
            return;
        }
        String validated = validateTableName(tableName);
        jdbcTemplate.update(
                "UPDATE `" + validated + "` SET v2_saas_tenant_id = ? WHERE id = ? AND v2_saas_tenant_id IS NULL",
                ctx.getTenantId(),
                recordId);
    }

    private static String validateTableName(String tableName) {
        if ("t_category".equals(tableName) || "t_dish".equals(tableName) || "t_admin".equals(tableName)) {
            return tableName;
        }
        throw new IllegalArgumentException("Unsupported tenant-isolated table: " + tableName);
    }
}
