package com.lanf.saas;

import com.lanf.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

@Service
public class TenantLifecycleService {
    private static final List<String> MEMBER_ROLES = Arrays.asList("MEMBER", "MANAGER", "CASHIER", "ANALYST");
    private static final List<String> BUILT_IN_COLLECTIONS =
            Arrays.asList("tenant", "stores", "members", "invitations", "audit");
    private static final long INVITATION_LIFETIME = TimeUnit.DAYS.toMillis(7);
    private static final String INVITATION_FIELDS = "SELECT i.*, t.name AS tenant_name, s.name AS store_name"
            + " FROM saas_tenant_invitation i JOIN saas_tenant t ON t.id=i.tenant_id"
            + " JOIN saas_store s ON s.tenant_id=i.tenant_id AND s.id=i.store_id";
    private static final RowMapper<Map<String, Object>> INVITATION = (row, index) ->
            fields("id", row.getLong("id"), "tenantId", row.getLong("tenant_id"), "tenantName", row.getString("tenant_name"),
                    "storeId", row.getLong("store_id"), "storeName", row.getString("store_name"),
                    "memberAdminId", row.getInt("recipient_admin_id"), "inviterAdminId", row.getInt("inviter_admin_id"),
                    "roleCode", row.getString("role_code"), "status", row.getString("status"),
                    "createdAtMs", row.getLong("created_at_ms"), "expiresAtMs", row.getLong("expires_at_ms"),
                    "resolvedAtMs", row.getObject("resolved_at_ms"));

    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final List<TenantLifecycleData> participants;
    private final Map<String, TenantLifecycleData> exportProviders = new HashMap<>();

    public TenantLifecycleService(JdbcTemplate jdbc, TenantAccess access, List<TenantLifecycleData> participants) {
        this.jdbc = jdbc;
        this.access = access;
        this.participants = new ArrayList<>(participants);
        for (TenantLifecycleData participant : participants) {
            for (String collection : participant.collections()) {
                if ("collections".equals(collection) || BUILT_IN_COLLECTIONS.contains(collection)
                        || exportProviders.putIfAbsent(collection, participant) != null) {
                    throw new IllegalStateException("Duplicate tenant export collection");
                }
            }
        }
    }

    @Transactional
    public Map<String, Object> invite(int owner, long tenantId, int recipient, long storeId, String roleCode) {
        lockOwner(owner, tenantId, false);
        String role = roleCode == null ? "" : roleCode.trim().toUpperCase(Locale.ROOT);
        if (!MEMBER_ROLES.contains(role) || recipient <= 0) {
            throw invalid("成员角色或账号参数无效");
        }
        access.requireStore(owner, tenantId, storeId, TenantAccess.Permission.VIEW);
        requireEligibleAccount(recipient);
        if ("ACTIVE".equals(memberStatus(tenantId, recipient))) {
            throw conflict("该账号已是租户成员");
        }
        long now = System.currentTimeMillis();
        List<Map<String, Object>> pending = jdbc.query(INVITATION_FIELDS + " WHERE i.tenant_id=?"
                        + " AND i.recipient_admin_id=? AND i.status='PENDING' ORDER BY i.id DESC LIMIT 1",
                INVITATION, tenantId, recipient);
        if (!pending.isEmpty()) {
            Map<String, Object> previous = pending.get(0);
            if (number(previous, "expiresAtMs") > now && number(previous, "storeId") == storeId
                    && role.equals(previous.get("roleCode"))) {
                return previous;
            }
            resolve(tenantId, number(previous, "id"), "REVOKED", now);
            audit(tenantId, owner, "INVITE_REVOKED", number(previous, "id"), number(previous, "storeId"));
        }
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("INSERT INTO saas_tenant_invitation "
                    + "(tenant_id, store_id, recipient_admin_id, inviter_admin_id, role_code, created_at_ms, expires_at_ms)"
                    + " VALUES (?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, tenantId);
            statement.setLong(2, storeId);
            statement.setInt(3, recipient);
            statement.setInt(4, owner);
            statement.setString(5, role);
            statement.setLong(6, now);
            statement.setLong(7, now + INVITATION_LIFETIME);
            return statement;
        }, key);
        Number generated = key.getKey();
        if (generated == null) {
            throw new IllegalStateException("Missing tenant invitation identifier");
        }
        long invitationId = generated.longValue();
        audit(tenantId, owner, "INVITED", invitationId, storeId);
        return invitation(tenantId, invitationId);
    }

    @Transactional
    public Map<String, Object> accept(int adminId, long tenantId, long invitationId) {
        access.requireActiveTenant(tenantId);
        Map<String, Object> pending = recipientInvitation(adminId, tenantId, invitationId);
        String status = (String) pending.get("status");
        String membership = memberStatus(tenantId, adminId);
        if ("ACCEPTED".equals(status) && "ACTIVE".equals(membership)) {
            return pending;
        }
        long now = System.currentTimeMillis();
        requirePending(pending, now);
        if ("ACTIVE".equals(membership)) {
            throw conflict("该账号已是租户成员");
        }
        requireEligibleAccount(adminId);
        long storeId = number(pending, "storeId");
        requireTenantStore(tenantId, storeId, true);
        String role = (String) pending.get("roleCode");
        if (!MEMBER_ROLES.contains(role)) {
            throw conflict("邀请角色不可用");
        }
        if (membership == null) {
            jdbc.update("INSERT INTO saas_member (tenant_id,admin_id,role_code) VALUES (?,?,?)", tenantId, adminId, role);
        } else {
            jdbc.update("UPDATE saas_member SET role_code=?,status='ACTIVE',custom_role_id=NULL WHERE tenant_id=? AND admin_id=?",
                    role, tenantId, adminId);
        }
        insertGrant(tenantId, storeId, adminId);
        resolve(tenantId, invitationId, "ACCEPTED", now);
        audit(tenantId, adminId, "INVITE_ACCEPTED", invitationId, storeId);
        return invitation(tenantId, invitationId);
    }

    @Transactional
    public Map<String, Object> decline(int adminId, long tenantId, long invitationId) {
        requireLiveTenant(access.lockTenant(tenantId));
        Map<String, Object> pending = recipientInvitation(adminId, tenantId, invitationId);
        return closeInvitation(tenantId, invitationId, adminId, pending, "DECLINED");
    }

    @Transactional
    public Map<String, Object> revokeInvite(int owner, long tenantId, long invitationId) {
        lockOwner(owner, tenantId, true);
        return closeInvitation(tenantId, invitationId, owner, invitation(tenantId, invitationId), "REVOKED");
    }

    @Transactional
    public void grant(int owner, long tenantId, int memberAdminId, long storeId) {
        lockOwner(owner, tenantId, false);
        requireTenantStore(tenantId, storeId, true);
        requireManagedMember(tenantId, memberAdminId, true);
        if (insertGrant(tenantId, storeId, memberAdminId)) {
            audit(tenantId, owner, "STORE_GRANTED", (long) memberAdminId, storeId);
        }
    }

    @Transactional
    public void revoke(int owner, long tenantId, int memberAdminId, long storeId) {
        lockOwner(owner, tenantId, true);
        requireTenantStore(tenantId, storeId, false);
        requireManagedMember(tenantId, memberAdminId, false);
        if (jdbc.update("DELETE FROM saas_store_grant WHERE tenant_id=? AND store_id=? AND admin_id=?",
                tenantId, storeId, memberAdminId) > 0) {
            audit(tenantId, owner, "STORE_REVOKED", (long) memberAdminId, storeId);
        }
    }

    @Transactional
    public void remove(int owner, long tenantId, int memberAdminId) {
        lockOwner(owner, tenantId, true);
        endMembership(tenantId, owner, memberAdminId, "REMOVED", "MEMBER_REMOVED");
    }

    @Transactional
    public void leave(int adminId, long tenantId) {
        requireLiveTenant(access.lockTenant(tenantId));
        endMembership(tenantId, adminId, adminId, "LEFT", "MEMBER_LEFT");
    }

    @Transactional
    public String suspend(int owner, long tenantId) {
        return changeTenantStatus(owner, tenantId, "SUSPENDED");
    }

    @Transactional
    public String resume(int owner, long tenantId) {
        return changeTenantStatus(owner, tenantId, "ACTIVE");
    }

    @Transactional
    public String delete(int owner, long tenantId, String confirmation) {
        String status = lockOwner(owner, tenantId, true);
        if (!("DELETE " + tenantId).equals(confirmation)) {
            throw invalid("请输入与租户编号匹配的删除确认");
        }
        if (!"SUSPENDED".equals(status)) {
            throw conflict("请先停用租户再删除");
        }
        for (TenantLifecycleData participant : participants) {
            participant.beforeDelete(tenantId);
        }
        for (TenantLifecycleData participant : participants) {
            participant.delete(tenantId);
        }
        jdbc.update("DELETE FROM saas_tenant_invitation WHERE tenant_id=?", tenantId);
        jdbc.update("DELETE FROM saas_store_grant WHERE tenant_id=?", tenantId);
        jdbc.update("DELETE FROM saas_member WHERE tenant_id=?", tenantId);
        jdbc.update("DELETE FROM saas_tenant_audit WHERE tenant_id=?", tenantId);
        // Retained identifiers support billing reconciliation and prevent replaying initial registration.
        jdbc.update("UPDATE saas_store SET name='Deleted store',status='DELETED' WHERE tenant_id=?", tenantId);
        jdbc.update("UPDATE saas_tenant SET name='Deleted tenant',status='DELETED' WHERE id=?", tenantId);
        audit(tenantId, owner, "TENANT_DELETED", null, null);
        return "DELETED";
    }

    @Transactional
    public Page members(int owner, long tenantId, long afterId, int limit) {
        validatePage(afterId, limit);
        lockOwner(owner, tenantId, true);
        return page(tenantId, "members", memberRows(tenantId, afterId, limit + 1), limit);
    }

    @Transactional
    public Page invitations(int adminId, Long tenantId, long afterId, int limit) {
        validatePage(afterId, limit);
        List<Map<String, Object>> rows;
        if (tenantId == null) {
            rows = jdbc.query(INVITATION_FIELDS + " WHERE i.recipient_admin_id=? AND i.id>? AND i.status='PENDING'"
                            + " AND i.expires_at_ms>? AND t.status='ACTIVE' AND s.status='ACTIVE' ORDER BY i.id LIMIT ?",
                    INVITATION, adminId, afterId, System.currentTimeMillis(), limit + 1);
        } else {
            lockOwner(adminId, tenantId, true);
            rows = invitationRows(tenantId, afterId, limit + 1);
        }
        return page(tenantId, "invitations", rows, limit);
    }

    @Transactional
    public Page export(int owner, long tenantId, String collection, long afterId, int limit) {
        validatePage(afterId, limit);
        lockOwner(owner, tenantId, true);
        List<Map<String, Object>> rows = exportRows(tenantId, collection, afterId, limit + 1);
        if (afterId == 0) {
            audit(tenantId, owner, "DATA_EXPORTED", null, null);
        }
        return page(tenantId, collection, rows, limit);
    }

    private List<Map<String, Object>> exportRows(long tenantId, String collection, long afterId, int limit) {
        switch (collection) {
            case "collections":
                Set<String> collections = new TreeSet<>(BUILT_IN_COLLECTIONS);
                collections.addAll(exportProviders.keySet());
                List<Map<String, Object>> names = new ArrayList<>();
                long id = 0;
                for (String name : collections) {
                    if (++id > afterId && names.size() < limit) {
                        names.add(fields("id", id, "collection", name));
                    }
                }
                return names;
            case "tenant":
                return jdbc.query("SELECT id,name,status FROM saas_tenant WHERE id=? AND id>?",
                        (row, index) -> fields("id", row.getLong("id"), "name", row.getString("name"),
                                "status", row.getString("status")), tenantId, afterId);
            case "stores":
                return jdbc.query("SELECT id,name,source_mode,timezone,settle_time,status FROM saas_store"
                                + " WHERE tenant_id=? AND id>? ORDER BY id LIMIT ?",
                        (row, index) -> fields("id", row.getLong("id"), "name", row.getString("name"),
                                "sourceMode", row.getString("source_mode"), "timezone", row.getString("timezone"),
                                "settleTime", row.getTime("settle_time").toLocalTime().toString(),
                                "status", row.getString("status")), tenantId, afterId, limit);
            case "members":
                return memberRows(tenantId, afterId, limit);
            case "invitations":
                return invitationRows(tenantId, afterId, limit);
            case "audit":
                return jdbc.query("SELECT id,actor_admin_id,action_code,subject_id,store_id,occurred_at_ms"
                                + " FROM saas_tenant_audit WHERE tenant_id=? AND id>? ORDER BY id LIMIT ?",
                        (row, index) -> fields("id", row.getLong("id"), "actorAdminId", row.getInt("actor_admin_id"),
                                "action", row.getString("action_code"), "subjectId", row.getObject("subject_id"),
                                "storeId", row.getObject("store_id"), "occurredAtMs", row.getLong("occurred_at_ms")),
                        tenantId, afterId, limit);
            default:
                TenantLifecycleData provider = exportProviders.get(collection);
                if (provider == null) {
                    throw invalid("未知导出数据类别");
                }
                return provider.export(tenantId, collection, afterId, limit);
        }
    }

    private List<Map<String, Object>> invitationRows(long tenantId, long afterId, int limit) {
        List<Map<String, Object>> rows = jdbc.query(INVITATION_FIELDS
                + " WHERE i.tenant_id=? AND i.id>? ORDER BY i.id LIMIT ?", INVITATION, tenantId, afterId, limit);
        long now = System.currentTimeMillis();
        for (Map<String, Object> invite : rows) {
            if ("PENDING".equals(invite.get("status")) && number(invite, "expiresAtMs") <= now) {
                invite.put("status", "EXPIRED");
            }
        }
        return rows;
    }

    private List<Map<String, Object>> memberRows(long tenantId, long afterId, int limit) {
        List<Map<String, Object>> rows = jdbc.query("SELECT admin_id,role_code,status,custom_role_id FROM saas_member"
                        + " WHERE tenant_id=? AND admin_id>? ORDER BY admin_id LIMIT ?",
                (row, index) -> fields("id", row.getInt("admin_id"), "roleCode", row.getString("role_code"),
                        "status", row.getString("status"), "customRoleId", row.getObject("custom_role_id")),
                tenantId, afterId, limit);
        if (rows.isEmpty()) {
            return rows;
        }
        Map<Integer, List<Long>> grants = new HashMap<>();
        jdbc.query("SELECT admin_id,store_id FROM saas_store_grant WHERE tenant_id=? AND admin_id>? AND admin_id<=?"
                        + " ORDER BY admin_id,store_id",
                row -> {
                    grants.computeIfAbsent(row.getInt("admin_id"), key -> new ArrayList<>()).add(row.getLong("store_id"));
                }, tenantId, afterId, number(rows.get(rows.size() - 1), "id"));
        for (Map<String, Object> row : rows) {
            row.put("storeIds", grants.getOrDefault(((Number) row.get("id")).intValue(), Collections.emptyList()));
        }
        return rows;
    }

    private Map<String, Object> closeInvitation(long tenantId, long invitationId, int actor,
                                               Map<String, Object> pending, String status) {
        if (status.equals(pending.get("status"))) {
            return pending;
        }
        long now = System.currentTimeMillis();
        requirePending(pending, now);
        resolve(tenantId, invitationId, status, now);
        audit(tenantId, actor, "INVITE_" + status, invitationId, number(pending, "storeId"));
        return invitation(tenantId, invitationId);
    }

    private void endMembership(long tenantId, int actor, int member, String status, String action) {
        requireManagedMember(tenantId, member, false);
        int changed = jdbc.update("UPDATE saas_member SET status=?,custom_role_id=NULL"
                        + " WHERE tenant_id=? AND admin_id=? AND status='ACTIVE'",
                status, tenantId, member);
        jdbc.update("DELETE FROM saas_store_grant WHERE tenant_id=? AND admin_id=?", tenantId, member);
        if (changed > 0) {
            audit(tenantId, actor, action, (long) member, null);
        }
    }

    private String changeTenantStatus(int owner, long tenantId, String status) {
        if (!status.equals(lockOwner(owner, tenantId, true))) {
            jdbc.update("UPDATE saas_tenant SET status=? WHERE id=?", status, tenantId);
            audit(tenantId, owner, "ACTIVE".equals(status) ? "TENANT_RESUMED" : "TENANT_SUSPENDED", null, null);
        }
        return status;
    }

    private Map<String, Object> recipientInvitation(int adminId, long tenantId, long invitationId) {
        Map<String, Object> invitation = invitation(tenantId, invitationId);
        if (number(invitation, "memberAdminId") != adminId) {
            throw unavailable();
        }
        return invitation;
    }

    private Map<String, Object> invitation(long tenantId, long invitationId) {
        List<Map<String, Object>> rows = jdbc.query(INVITATION_FIELDS + " WHERE i.tenant_id=? AND i.id=?",
                INVITATION, tenantId, invitationId);
        if (rows.isEmpty()) {
            throw unavailable();
        }
        return rows.get(0);
    }

    private void resolve(long tenantId, long invitationId, String status, long now) {
        jdbc.update("UPDATE saas_tenant_invitation SET status=?,resolved_at_ms=? WHERE tenant_id=? AND id=? AND status='PENDING'",
                status, now, tenantId, invitationId);
    }

    private boolean insertGrant(long tenantId, long storeId, int member) {
        Integer existing = jdbc.queryForObject("SELECT COUNT(*) FROM saas_store_grant"
                + " WHERE tenant_id=? AND store_id=? AND admin_id=?", Integer.class, tenantId, storeId, member);
        if (Integer.valueOf(0).equals(existing)) {
            jdbc.update("INSERT INTO saas_store_grant (tenant_id,store_id,admin_id) VALUES (?,?,?)", tenantId, storeId, member);
            return true;
        }
        return false;
    }

    private String memberStatus(long tenantId, int member) {
        List<String> rows = jdbc.queryForList("SELECT status FROM saas_member WHERE tenant_id=? AND admin_id=?",
                String.class, tenantId, member);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void requireManagedMember(long tenantId, int member, boolean activeOnly) {
        List<Map<String, Object>> rows = jdbc.query("SELECT role_code,status FROM saas_member WHERE tenant_id=? AND admin_id=?",
                (row, index) -> fields("role", row.getString("role_code"), "status", row.getString("status")), tenantId, member);
        if (rows.isEmpty() || (activeOnly && !"ACTIVE".equals(rows.get(0).get("status")))) {
            throw unavailable();
        }
        if ("OWNER".equals(rows.get(0).get("role"))) {
            throw conflict("不能移除所有者或改变其门店权限");
        }
    }

    private void requireTenantStore(long tenantId, long storeId, boolean activeOnly) {
        Integer matched = jdbc.queryForObject("SELECT COUNT(*) FROM saas_store WHERE tenant_id=? AND id=?"
                + (activeOnly ? " AND status='ACTIVE'" : ""), Integer.class, tenantId, storeId);
        if (!Integer.valueOf(1).equals(matched)) {
            throw unavailable();
        }
    }

    private void requireEligibleAccount(int adminId) {
        Integer matched = jdbc.queryForObject("SELECT COUNT(*) FROM t_admin"
                + " WHERE id=? AND COALESCE(account_status,'ACTIVE')='ACTIVE'", Integer.class, adminId);
        if (!Integer.valueOf(1).equals(matched)) {
            throw unavailable();
        }
    }

    private String lockOwner(int adminId, long tenantId, boolean allowSuspended) {
        String status = access.lockTenant(tenantId);
        access.requireOwner(adminId, tenantId, allowSuspended);
        return status;
    }

    private void audit(long tenantId, int actor, String action, Long subjectId, Long storeId) {
        jdbc.update("INSERT INTO saas_tenant_audit (tenant_id,actor_admin_id,action_code,subject_id,store_id,occurred_at_ms)"
                + " VALUES (?,?,?,?,?,?)", tenantId, actor, action, subjectId, storeId, System.currentTimeMillis());
    }

    private static void requireLiveTenant(String status) {
        if (!"ACTIVE".equals(status) && !"SUSPENDED".equals(status)) {
            throw unavailable();
        }
    }

    private static void requirePending(Map<String, Object> invite, long now) {
        if (!"PENDING".equals(invite.get("status")) || number(invite, "expiresAtMs") <= now) {
            throw conflict("邀请已结束或已过期");
        }
    }

    private static void validatePage(long afterId, int limit) {
        if (afterId < 0 || limit < 1 || limit > 200) {
            throw invalid("导出或列表分页范围有误");
        }
    }

    private static long number(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).longValue();
    }

    private static Map<String, Object> fields(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int position = 0; position < pairs.length; position += 2) {
            result.put((String) pairs[position], pairs[position + 1]);
        }
        return result;
    }

    private static Page page(Long tenantId, String collection, List<Map<String, Object>> rows, int limit) {
        if (rows.size() <= limit) {
            return new Page(tenantId, collection, rows, null);
        }
        return new Page(tenantId, collection, new ArrayList<>(rows.subList(0, limit)), number(rows.get(limit - 1), "id"));
    }

    private static ApiException unavailable() {
        return new ApiException(404, "SAAS_RESOURCE_NOT_FOUND", "租户资源不可用");
    }

    private static ApiException invalid(String message) {
        return new ApiException(400, "SAAS_LIFECYCLE_INVALID", message);
    }

    private static ApiException conflict(String message) {
        return new ApiException(409, "SAAS_LIFECYCLE_CONFLICT", message);
    }

    public static final class Page {
        public final Long tenantId;
        public final String collection;
        public final List<Map<String, Object>> rows;
        public final Long nextAfterId;

        private Page(Long tenantId, String collection, List<Map<String, Object>> rows, Long nextAfterId) {
            this.tenantId = tenantId;
            this.collection = collection;
            this.rows = rows;
            this.nextAfterId = nextAfterId;
        }
    }
}
