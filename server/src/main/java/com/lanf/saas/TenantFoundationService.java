package com.lanf.saas;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;

@Service
public class TenantFoundationService {
    private static final String STORE_COLUMNS = "s.id, s.tenant_id, t.name AS tenant_name, s.name, "
            + "s.source_mode, s.timezone, s.settle_time";
    private static final RowMapper<Store> STORE_MAPPER = (row, index) ->
            new Store(row.getLong("id"), row.getLong("tenant_id"), row.getString("tenant_name"),
                    row.getString("name"), row.getString("source_mode"), row.getString("timezone"),
                    row.getTime("settle_time").toLocalTime().toString());

    private final JdbcTemplate jdbc;

    public TenantFoundationService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Store onboard(int adminId, String registrationKey, String tenantName, String storeName) {
        requireAdmin(adminId);
        if (registrationKey == null || !registrationKey.matches("[A-Za-z0-9_-]{1,96}")) {
            throw new IllegalArgumentException("无效的 Idempotency-Key");
        }
        String key = registrationKey.toLowerCase(Locale.ROOT);
        String tenant = validatedName(tenantName);
        String store = validatedName(storeName);

        // The unique registration key serializes same-admin retries until this transaction ends.
        jdbc.update("INSERT INTO saas_tenant (name, created_by_admin, registration_key) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE id = id", tenant, adminId, key);
        long tenantId = jdbc.queryForObject(
                "SELECT id FROM saas_tenant WHERE created_by_admin = ? AND registration_key = ? FOR UPDATE",
                Long.class, adminId, key);
        if (!"ACTIVE".equals(jdbc.queryForObject("SELECT status FROM saas_tenant WHERE id = ?",
                String.class, tenantId))) {
            throw new RegistrationConflict();
        }
        List<Store> existing = jdbc.query("SELECT " + STORE_COLUMNS
                + " FROM saas_store s JOIN saas_tenant t ON t.id = s.tenant_id"
                + " WHERE t.id = ? AND s.onboarding_slot = 1", STORE_MAPPER, tenantId);
        if (!existing.isEmpty()) {
            Store original = existing.get(0);
            if (!tenant.equals(original.getTenantName()) || !store.equals(original.getName())
                    || !ownsActiveStore(adminId, original.getId())) {
                throw new RegistrationConflict();
            }
            return original;
        }

        jdbc.update("INSERT INTO saas_member (tenant_id, admin_id, role_code) VALUES (?, ?, 'OWNER')",
                tenantId, adminId);
        jdbc.update("INSERT INTO saas_store (tenant_id, name, onboarding_slot) VALUES (?, ?, 1)", tenantId, store);
        return jdbc.queryForObject("SELECT " + STORE_COLUMNS
                + " FROM saas_store s JOIN saas_tenant t ON t.id = s.tenant_id"
                + " WHERE t.id = ? AND s.onboarding_slot = 1", STORE_MAPPER, tenantId);
    }

    public List<Store> listStores(int adminId) {
        return listStores(adminId, false);
    }

    public List<Store> listStores(int adminId, boolean includeSuspended) {
        requireAdmin(adminId);
        return jdbc.query("SELECT " + STORE_COLUMNS
                + " FROM saas_member m JOIN saas_tenant t ON t.id = m.tenant_id"
                + " JOIN saas_store s ON s.tenant_id = m.tenant_id"
                + " WHERE m.admin_id = ? AND m.status = 'ACTIVE' AND s.status = 'ACTIVE'"
                + " AND (t.status = 'ACTIVE' OR (? = 1 AND t.status = 'SUSPENDED' AND m.role_code = 'OWNER'))"
                + " AND " + TenantAccess.VISIBLE_STORE
                + " ORDER BY t.id, s.id", STORE_MAPPER, adminId, includeSuspended ? 1 : 0);
    }

    private boolean ownsActiveStore(int adminId, long storeId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM saas_store s"
                + " JOIN saas_tenant t ON t.id = s.tenant_id"
                + " JOIN saas_member m ON m.tenant_id = s.tenant_id"
                + " WHERE m.admin_id = ? AND s.id = ? AND m.role_code = 'OWNER'"
                + " AND m.status = 'ACTIVE' AND t.status = 'ACTIVE' AND s.status = 'ACTIVE'",
                Integer.class, adminId, storeId) == 1;
    }

    private static void requireAdmin(int adminId) {
        if (adminId <= 0) {
            throw new IllegalArgumentException("管理员身份无效");
        }
    }

    private static String validatedName(String value) {
        String name = value == null ? "" : value.trim();
        if (name.isEmpty() || name.length() > 120 || name.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("租户和门店名称须为 1 至 120 个字符");
        }
        return name;
    }

    static final class RegistrationConflict extends RuntimeException {
    }

    public static final class Store {
        private final long id;
        private final long tenantId;
        private final String tenantName;
        private final String name;
        private final String sourceMode;
        private final String timezone;
        private final String settleTime;

        private Store(long id, long tenantId, String tenantName, String name, String sourceMode,
                      String timezone, String settleTime) {
            this.id = id;
            this.tenantId = tenantId;
            this.tenantName = tenantName;
            this.name = name;
            this.sourceMode = sourceMode;
            this.timezone = timezone;
            this.settleTime = settleTime;
        }

        public long getId() { return id; }
        public long getTenantId() { return tenantId; }
        public String getTenantName() { return tenantName; }
        public String getName() { return name; }
        public String getSourceMode() { return sourceMode; }
        public String getTimezone() { return timezone; }
        public String getSettleTime() { return settleTime; }
    }
}
