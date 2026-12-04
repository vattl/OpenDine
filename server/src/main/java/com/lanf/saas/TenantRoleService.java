package com.lanf.saas;

import com.lanf.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class TenantRoleService implements TenantLifecycleData {
    private static final String ROLE_COLUMNS = "id,name,status,can_view,can_analyze,can_import,can_view_cost";
    private static final Set<String> ALLOWED = new LinkedHashSet<>(Arrays.asList("VIEW", "ANALYTICS", "IMPORT", "COST"));
    private static final int MAX_ROLES = 200;
    private static final RowMapper<Map<String, Object>> ROLE = (row, index) -> {
        Map<String, Object> role = new LinkedHashMap<>();
        role.put("id", row.getLong("id"));
        role.put("name", row.getString("name"));
        role.put("status", row.getString("status"));
        role.put("permissions", permissions(row));
        return role;
    };

    private final JdbcTemplate jdbc;
    private final TenantAccess access;

    public TenantRoleService(JdbcTemplate jdbc, TenantAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(int admin, long tenant) {
        access.requireOwner(admin, tenant, true);
        return export(tenant, "custom-roles", 0, MAX_ROLES);
    }

    public List<Map<String, Object>> tenants(int admin) {
        return jdbc.query("SELECT t.id,t.name,t.status,m.role_code,m.custom_role_id,r.can_view,r.can_analyze,"
                        + "r.can_import,r.can_view_cost FROM saas_tenant t JOIN saas_member m ON m.tenant_id=t.id"
                        + " LEFT JOIN saas_custom_role r ON r.tenant_id=t.id AND r.id=m.custom_role_id AND r.status='ACTIVE'"
                        + " WHERE m.admin_id=? AND m.status='ACTIVE'"
                        + " AND (t.status='ACTIVE' OR (t.status='SUSPENDED' AND m.role_code='OWNER')) ORDER BY t.id",
                (row, index) -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    Object roleId = row.getObject("custom_role_id");
                    String role = row.getString("role_code");
                    item.put("tenantId", row.getLong("id"));
                    item.put("name", row.getString("name"));
                    item.put("status", row.getString("status"));
                    item.put("roleCode", role);
                    item.put("customRoleId", roleId);
                    item.put("permissions", roleId == null ? defaultPermissions(role) : permissions(row));
                    return item;
                }, admin);
    }

    @Transactional
    public Map<String, Object> save(int admin, long tenant, Long roleId, String name, Set<String> permissions) {
        ownActive(admin, tenant);
        String label = name == null ? "" : name.trim();
        if (label.isEmpty() || label.length() > 80 || label.chars().anyMatch(Character::isISOControl)
                || permissions == null || !ALLOWED.containsAll(permissions) || !permissions.contains("VIEW")
                || (permissions.contains("COST") && !permissions.contains("ANALYTICS"))) {
            throw invalid("角色名称或权限组合无效");
        }
        String key = label.toLowerCase(Locale.ROOT);
        if (key.length() > 100) {
            throw invalid("角色名称过长");
        }
        int duplicate = jdbc.queryForObject("SELECT COUNT(*) FROM saas_custom_role WHERE tenant_id=? AND name_key=? AND id<>?",
                Integer.class, tenant, key, roleId == null ? 0L : roleId);
        if (duplicate != 0) {
            throw conflict("角色名称已存在");
        }
        int analyze = permissions.contains("ANALYTICS") ? 1 : 0;
        int imports = permissions.contains("IMPORT") ? 1 : 0;
        int costs = permissions.contains("COST") ? 1 : 0;
        long id;
        if (roleId == null) {
            int count = jdbc.queryForObject("SELECT COUNT(*) FROM saas_custom_role WHERE tenant_id=?", Integer.class, tenant);
            if (count >= MAX_ROLES) {
                throw conflict("已达到本租户的角色数量上限");
            }
            GeneratedKeyHolder keyHolder = new GeneratedKeyHolder();
            jdbc.update(connection -> {
                PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO saas_custom_role(tenant_id,name,name_key,can_analyze,can_import,can_view_cost)"
                                + " VALUES (?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
                insert.setLong(1, tenant);
                insert.setString(2, label);
                insert.setString(3, key);
                insert.setInt(4, analyze);
                insert.setInt(5, imports);
                insert.setInt(6, costs);
                return insert;
            }, keyHolder);
            id = keyHolder.getKey().longValue();
        } else {
            requireRole(tenant, roleId, true);
            jdbc.update("UPDATE saas_custom_role SET name=?,name_key=?,can_analyze=?,can_import=?,can_view_cost=?"
                    + " WHERE tenant_id=? AND id=?", label, key, analyze, imports, costs, tenant, roleId);
            id = roleId;
        }
        audit(tenant, admin, "CUSTOM_ROLE_SAVED", id);
        return requireRole(tenant, id, true);
    }

    @Transactional
    public void assign(int admin, long tenant, int member, Long roleId) {
        ownActive(admin, tenant);
        List<Map<String, Object>> assignments = jdbc.queryForList(
                "SELECT custom_role_id FROM saas_member WHERE tenant_id=? AND admin_id=? AND status='ACTIVE'"
                        + " AND role_code <> 'OWNER'", tenant, member);
        if (assignments.isEmpty()) {
            throw unavailable();
        }
        if (roleId != null) {
            requireRole(tenant, roleId, true);
        }
        Object previous = assignments.get(0).get("custom_role_id");
        if (java.util.Objects.equals(roleId, previous == null ? null : ((Number) previous).longValue())) {
            return;
        }
        jdbc.update("UPDATE saas_member SET custom_role_id=? WHERE tenant_id=? AND admin_id=?", roleId, tenant, member);
        audit(tenant, admin, "CUSTOM_ROLE_ASSIGNED", member);
    }

    @Transactional
    public Map<String, Object> disable(int admin, long tenant, long roleId) {
        ownActive(admin, tenant);
        Map<String, Object> role = requireRole(tenant, roleId, false);
        if ("ACTIVE".equals(role.get("status"))) {
            jdbc.update("UPDATE saas_custom_role SET status='DISABLED' WHERE tenant_id=? AND id=?", tenant, roleId);
            audit(tenant, admin, "CUSTOM_ROLE_DISABLED", roleId);
            return requireRole(tenant, roleId, false);
        }
        return role;
    }

    @Override
    public Set<String> collections() {
        return Collections.singleton("custom-roles");
    }

    @Override
    public List<Map<String, Object>> export(long tenant, String collection, long afterId, int limit) {
        if (!collections().contains(collection)) {
            throw invalid("未知角色导出集合");
        }
        return jdbc.query("SELECT " + ROLE_COLUMNS + " FROM saas_custom_role WHERE tenant_id=? AND id>?"
                + " ORDER BY id LIMIT ?", ROLE, tenant, afterId, limit);
    }

    @Override
    public void delete(long tenant) {
        jdbc.update("UPDATE saas_member SET custom_role_id=NULL WHERE tenant_id=?", tenant);
        jdbc.update("DELETE FROM saas_custom_role WHERE tenant_id=?", tenant);
    }

    private void ownActive(int admin, long tenant) {
        access.requireActiveTenant(tenant);
        access.requireOwner(admin, tenant, false);
    }

    private Map<String, Object> requireRole(long tenant, long roleId, boolean active) {
        List<Map<String, Object>> roles = jdbc.query("SELECT " + ROLE_COLUMNS
                + " FROM saas_custom_role WHERE tenant_id=? AND id=?", ROLE, tenant, roleId);
        if (roles.isEmpty() || (active && !"ACTIVE".equals(roles.get(0).get("status")))) {
            throw unavailable();
        }
        return roles.get(0);
    }

    private void audit(long tenant, int admin, String action, long subject) {
        jdbc.update("INSERT INTO saas_tenant_audit(tenant_id,actor_admin_id,action_code,subject_id,occurred_at_ms)"
                + " VALUES (?,?,?,?,?)", tenant, admin, action, subject, System.currentTimeMillis());
    }

    private static List<String> permissions(ResultSet row) throws SQLException {
        List<String> available = new ArrayList<>();
        if (row.getInt("can_view") != 0) available.add("VIEW");
        if (row.getInt("can_analyze") != 0) available.add("ANALYTICS");
        if (row.getInt("can_import") != 0) available.add("IMPORT");
        if (row.getInt("can_view_cost") != 0) available.add("COST");
        return available;
    }

    private static List<String> defaultPermissions(String role) {
        switch (role) {
            case "OWNER": return Arrays.asList("VIEW", "ANALYTICS", "IMPORT", "COST", "BILLING", "EXPORT");
            case "MANAGER":
            case "ANALYST": return Arrays.asList("VIEW", "ANALYTICS", "IMPORT", "COST");
            case "MEMBER":
            case "CASHIER": return Collections.singletonList("VIEW");
            default: return Collections.emptyList();
        }
    }

    private static ApiException invalid(String message) {
        return new ApiException(400, "SAAS_CUSTOM_ROLE_INVALID", message);
    }

    private static ApiException unavailable() {
        return new ApiException(404, "SAAS_RESOURCE_NOT_FOUND", "租户资源不可用");
    }

    private static ApiException conflict(String message) {
        return new ApiException(409, "SAAS_CUSTOM_ROLE_CONFLICT", message);
    }
}
