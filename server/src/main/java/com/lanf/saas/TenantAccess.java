package com.lanf.saas;

import com.lanf.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

@Component
public class TenantAccess {
    static final String SCOPED_ROLE_CODES = "'MEMBER','MANAGER','ANALYST','CASHIER'";
    static final String STORE_GRANT = "EXISTS (SELECT 1 FROM saas_store_grant g"
            + " WHERE g.tenant_id = s.tenant_id AND g.store_id = s.id AND g.admin_id = m.admin_id)";
    static final String VISIBLE_STORE = scopedPermission(SCOPED_ROLE_CODES, "can_view");
    private static final String ADVANCED_ROLES = "'MANAGER','ANALYST'";

    private final JdbcTemplate jdbc;

    public TenantAccess(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public String lockTenant(long tenantId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A transaction is required to lock a tenant");
        }
        List<String> status = jdbc.query("SELECT status FROM saas_tenant WHERE id = ? FOR UPDATE",
                (row, index) -> row.getString("status"), tenantId);
        if (status.isEmpty()) {
            throw unavailable();
        }
        return status.get(0);
    }

    public void requireActiveTenant(long tenantId) {
        if (!"ACTIVE".equals(lockTenant(tenantId))) {
            throw unavailable();
        }
    }

    public void requireOwner(int adminId, long tenantId, boolean allowSuspended) {
        Integer matches = jdbc.queryForObject("SELECT COUNT(*) FROM saas_member m"
                        + " JOIN saas_tenant t ON t.id = m.tenant_id"
                        + " WHERE m.admin_id = ? AND m.tenant_id = ? AND m.role_code = 'OWNER' AND m.status = 'ACTIVE'"
                        + " AND (t.status = 'ACTIVE' OR (? = 1 AND t.status = 'SUSPENDED'))",
                Integer.class, adminId, tenantId, allowSuspended ? 1 : 0);
        if (matches == null || matches != 1) {
            throw unavailable();
        }
    }

    public StoreScope requireStore(int adminId, long tenantId, long storeId, Permission permission) {
        List<StoreScope> result = jdbc.query(
                "SELECT s.timezone, s.settle_time FROM saas_store s"
                        + " JOIN saas_tenant t ON t.id = s.tenant_id"
                        + " JOIN saas_member m ON m.tenant_id = s.tenant_id"
                        + " WHERE t.id = ? AND s.id = ? AND m.admin_id = ?"
                        + " AND t.status = 'ACTIVE' AND s.status = 'ACTIVE' AND m.status = 'ACTIVE'"
                        + " AND " + permission.condition,
                (row, index) -> new StoreScope(tenantId, storeId, ZoneId.of(row.getString("timezone")),
                        row.getTime("settle_time").toLocalTime()), tenantId, storeId, adminId);
        if (result.isEmpty()) {
            throw unavailable();
        }
        return result.get(0);
    }

    public boolean hasStorePermission(int adminId, long tenantId, long storeId, Permission permission) {
        try {
            requireStore(adminId, tenantId, storeId, permission);
            return true;
        } catch (ApiException forbidden) {
            return false;
        }
    }

    private static String scopedPermission(String builtIn, String column) {
        return "(m.role_code = 'OWNER' OR (" + STORE_GRANT + " AND ((m.custom_role_id IS NULL"
                + " AND m.role_code IN (" + builtIn + ")) OR EXISTS (SELECT 1 FROM saas_custom_role r"
                + " WHERE r.tenant_id=m.tenant_id AND r.id=m.custom_role_id AND r.status='ACTIVE'"
                + " AND r.can_view=1 AND r." + column + "=1))))";
    }

    private static ApiException unavailable() {
        return new ApiException(404, "SAAS_RESOURCE_NOT_FOUND", "租户资源不可用");
    }

    public enum Permission {
        VIEW(VISIBLE_STORE),
        ANALYTICS(scopedPermission(ADVANCED_ROLES, "can_analyze")),
        IMPORT(scopedPermission(ADVANCED_ROLES, "can_import")),
        COST(scopedPermission(ADVANCED_ROLES, "can_view_cost")),
        BILLING("m.role_code = 'OWNER'"),
        EXPORT(BILLING.condition);

        private final String condition;

        Permission(String condition) {
            this.condition = condition;
        }
    }

    public static final class StoreScope {
        public final long tenantId;
        public final long storeId;
        public final ZoneId timezone;
        public final LocalTime settleTime;

        public StoreScope(long tenantId, long storeId, ZoneId timezone, LocalTime settleTime) {
            this.tenantId = tenantId;
            this.storeId = storeId;
            this.timezone = timezone;
            this.settleTime = settleTime;
        }
    }
}
