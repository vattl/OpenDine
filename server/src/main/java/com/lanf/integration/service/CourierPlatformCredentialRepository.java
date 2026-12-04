package com.lanf.integration.service;

import com.lanf.config.EnvFileLoader;
import com.lanf.integration.config.ZsqProperties;
import com.lanf.integration.security.CourierCredentialCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;

/**
 * 按门店读写外卖运力平台（含内置真省钱 ZSQ）数据库配置与加密账号密码。
 */
@Repository
public class CourierPlatformCredentialRepository {

    private static final Logger log = LoggerFactory.getLogger(CourierPlatformCredentialRepository.class);

    public static final String BUILTIN_ZSQ_CODE = "ZSQ";
    public static final String BUILTIN_ZSQ_NAME = "真省钱聚合运力";
    public static final String DEFAULT_ZSQ_API_BASE = "https://zsq.wlhulian.com/api";

    private final JdbcTemplate jdbcTemplate;
    private final CourierCredentialCipher cipher;
    private final ZsqProperties properties;

    @Autowired
    public CourierPlatformCredentialRepository(JdbcTemplate jdbcTemplate,
                                               CourierCredentialCipher cipher,
                                               ZsqProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.cipher = cipher;
        this.properties = properties;
    }

    public CourierPlatformCredentialRepository(JdbcTemplate jdbcTemplate,
                                               CourierCredentialCipher cipher) {
        this(jdbcTemplate, cipher, new ZsqProperties());
    }

    public void ensureBuiltinZsqRow(int shopId) {
        if (jdbcTemplate == null || shopId <= 0) {
            return;
        }
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM t_takeout_courier_platform WHERE shop_id = ? AND platform_code = ?",
                    Integer.class, shopId, BUILTIN_ZSQ_CODE);
            if (count != null && count > 0) {
                return;
            }
            String apiBase = (properties != null && StringUtils.hasText(properties.getApiBase()))
                    ? properties.getApiBase().trim()
                    : DEFAULT_ZSQ_API_BASE;
            String role = (properties != null && StringUtils.hasText(properties.getRole()))
                    ? properties.getRole().trim()
                    : "merchant";
            String loginMode = (properties != null && StringUtils.hasText(properties.getLoginMode()))
                    ? properties.getLoginMode().trim()
                    : "password";
            jdbcTemplate.update(
                    "INSERT INTO t_takeout_courier_platform "
                            + "(shop_id, platform_code, platform_name, integration_type, api_base_url, "
                            + "base_fee_fen, auto_dispatch, enabled, is_builtin, account_role, login_mode) "
                            + "VALUES (?, ?, ?, 'AGGREGATOR', ?, 500, 0, 1, 1, ?, ?)",
                    shopId, BUILTIN_ZSQ_CODE, BUILTIN_ZSQ_NAME, apiBase, role, loginMode);
        } catch (DuplicateKeyException ignored) {
            // Concurrent initialization of built-in ZSQ row for same shop is safe.
        } catch (Exception e) {
            log.debug("初始化门店内置真省钱运力行失败 shopId={}: {}", shopId, e.getMessage());
        }
    }

    public ShopZsqCredentials resolveShopZsqCredentials(Integer shopId) {
        int sid = (shopId == null || shopId <= 0) ? 1 : shopId;
        if (jdbcTemplate == null) {
            return null;
        }
        ensureBuiltinZsqRow(sid);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT enabled, account_username, account_password_cipher, account_role, login_mode, "
                        + "api_base_url, auto_dispatch "
                        + "FROM t_takeout_courier_platform WHERE shop_id = ? AND platform_code = ? LIMIT 1",
                sid, BUILTIN_ZSQ_CODE);
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        boolean enabled = toBool(row.get("enabled"), true);
        boolean autoDispatch = toBool(row.get("auto_dispatch"), false);
        String username = trim(row.get("account_username"));
        String cipherText = trim(row.get("account_password_cipher"));
        String password = "";
        if (StringUtils.hasText(cipherText) && cipher != null) {
            password = cipher.decrypt(sid, BUILTIN_ZSQ_CODE, cipherText);
        }
        // 门店 1（总店）兼容历史 .env 凭据：若数据库尚未写入，则回退读取 ZSQ_USERNAME/ZSQ_PASSWORD 并加密回填到 t_takeout_courier_platform
        if (sid == 1 && (!StringUtils.hasText(username) || !StringUtils.hasText(password))) {
            String legacyUser = resolveLegacyEnv("ZSQ_USERNAME");
            String legacyPass = resolveLegacyEnv("ZSQ_PASSWORD");
            if (StringUtils.hasText(legacyUser) && StringUtils.hasText(legacyPass)) {
                username = legacyUser;
                password = legacyPass;
                backfillShop1EncryptedCredentials(legacyUser, legacyPass);
            }
        }
        String defaultRole = (properties != null && StringUtils.hasText(properties.getRole()))
                ? properties.getRole().trim() : "merchant";
        String defaultMode = (properties != null && StringUtils.hasText(properties.getLoginMode()))
                ? properties.getLoginMode().trim() : "password";
        String defaultApiBase = (properties != null && StringUtils.hasText(properties.getApiBase()))
                ? properties.getApiBase().trim() : DEFAULT_ZSQ_API_BASE;

        String role = StringUtils.hasText(trim(row.get("account_role"))) ? trim(row.get("account_role")) : defaultRole;
        String loginMode = StringUtils.hasText(trim(row.get("login_mode"))) ? trim(row.get("login_mode")) : defaultMode;
        String apiBaseUrl = StringUtils.hasText(trim(row.get("api_base_url"))) ? trim(row.get("api_base_url")) : defaultApiBase;

        return new ShopZsqCredentials(sid, enabled, username, password, role, loginMode, apiBaseUrl, autoDispatch);
    }

    private void backfillShop1EncryptedCredentials(String legacyUser, String legacyPass) {
        if (jdbcTemplate == null || cipher == null || !cipher.isConfigured()) {
            return;
        }
        try {
            String encrypted = cipher.encrypt(1, BUILTIN_ZSQ_CODE, legacyPass);
            jdbcTemplate.update(
                    "UPDATE t_takeout_courier_platform "
                            + "SET account_username = ?, account_password_cipher = ?, updated_at = NOW() "
                            + "WHERE shop_id = 1 AND platform_code = ? "
                            + "AND (account_username IS NULL OR account_username = '' "
                            + "OR account_password_cipher IS NULL OR account_password_cipher = '')",
                    legacyUser, encrypted, BUILTIN_ZSQ_CODE);
            log.info("已将门店1历史环境变量真省钱账号自动加密回填至 t_takeout_courier_platform");
        } catch (Exception e) {
            log.warn("门店1历史真省钱账号自动回填失败（不影响本次内存回退使用）: {}", e.getMessage());
        }
    }

    private static String resolveLegacyEnv(String key) {
        try {
            String v = EnvFileLoader.get(key);
            if (StringUtils.hasText(v)) {
                return v.trim();
            }
        } catch (Throwable ignored) {
        }
        String env = System.getenv(key);
        return StringUtils.hasText(env) ? env.trim() : "";
    }

    private static String trim(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static boolean toBool(Object v, boolean fallback) {
        if (v == null) return fallback;
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return fallback;
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }

    public static final class ShopZsqCredentials {
        private final int shopId;
        private final boolean enabled;
        private final String username;
        private final String password;
        private final String role;
        private final String loginMode;
        private final String apiBaseUrl;
        private final boolean autoDispatch;

        public ShopZsqCredentials(int shopId, boolean enabled, String username, String password,
                                  String role, String loginMode, String apiBaseUrl, boolean autoDispatch) {
            this.shopId = shopId;
            this.enabled = enabled;
            this.username = username;
            this.password = password;
            this.role = role;
            this.loginMode = loginMode;
            this.apiBaseUrl = apiBaseUrl;
            this.autoDispatch = autoDispatch;
        }

        public int getShopId() { return shopId; }
        public boolean isEnabled() { return enabled; }
        public String getUsername() { return username; }
        public String getPassword() { return password; }
        public String getRole() { return role; }
        public String getLoginMode() { return loginMode; }
        public String getApiBaseUrl() { return apiBaseUrl; }
        public boolean isAutoDispatch() { return autoDispatch; }

        public boolean hasAccount() {
            return StringUtils.hasText(username) && StringUtils.hasText(password);
        }
    }
}
