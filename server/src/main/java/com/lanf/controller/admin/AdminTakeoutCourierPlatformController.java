package com.lanf.controller.admin;

import com.lanf.audit.annotation.AuditLog;
import com.lanf.config.ZsqSystemSettings;
import com.lanf.constant.ZsqSystemConfigKeys;
import com.lanf.entity.R;
import com.lanf.integration.security.CourierCredentialCipher;
import com.lanf.integration.service.CourierPlatformCredentialRepository;
import com.lanf.integration.service.ZsqAuthService;
import com.lanf.util.AdminShopRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.*;

/**
 * 运营后台：门店外卖配送运力平台与加密账号凭据管理（含内置真省钱 ZSQ 及自定义配送平台，不与收银端混用）。
 */
@RestController
@RequestMapping("/admin/takeout/platforms")
public class AdminTakeoutCourierPlatformController {

    private final JdbcTemplate jdbcTemplate;
    private final CourierCredentialCipher credentialCipher;
    private final CourierPlatformCredentialRepository credentialRepository;
    private final ZsqAuthService zsqAuthService;
    private final ZsqSystemSettings zsqSystemSettings;

    @Autowired
    public AdminTakeoutCourierPlatformController(JdbcTemplate jdbcTemplate,
                                                 CourierCredentialCipher credentialCipher,
                                                 CourierPlatformCredentialRepository credentialRepository,
                                                 ZsqAuthService zsqAuthService,
                                                 ZsqSystemSettings zsqSystemSettings) {
        this.jdbcTemplate = jdbcTemplate;
        this.credentialCipher = credentialCipher;
        this.credentialRepository = credentialRepository;
        this.zsqAuthService = zsqAuthService;
        this.zsqSystemSettings = zsqSystemSettings;
    }

    public AdminTakeoutCourierPlatformController(JdbcTemplate jdbcTemplate) {
        CourierCredentialCipher defaultCipher = new CourierCredentialCipher("", "", "", "");
        this.jdbcTemplate = jdbcTemplate;
        this.credentialCipher = defaultCipher;
        this.credentialRepository = new CourierPlatformCredentialRepository(jdbcTemplate, defaultCipher);
        this.zsqAuthService = null;
        this.zsqSystemSettings = null;
    }

    @GetMapping
    public R list(HttpServletRequest request) {
        Integer shopId = resolveShopId(request);
        if (shopId == null) {
            return R.error(400, "缺少有效的门店上下文");
        }
        if (credentialRepository != null) {
            credentialRepository.ensureBuiltinZsqRow(shopId);
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, shop_id AS shopId, platform_code AS platformCode, platform_name AS platformName, "
                        + "integration_type AS integrationType, api_base_url AS apiBaseUrl, merchant_code AS merchantCode, "
                        + "base_fee_fen AS baseFeeFen, auto_dispatch AS autoDispatch, enabled, "
                        + "is_builtin AS isBuiltin, account_username AS accountUsername, "
                        + "account_password_cipher AS cipherCol, account_role AS accountRole, "
                        + "login_mode AS loginMode, created_at AS createdAt "
                        + "FROM t_takeout_courier_platform WHERE shop_id = ? "
                        + "ORDER BY is_builtin DESC, id ASC",
                shopId);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            items.add(toSafePlatformMap(row, shopId));
        }
        return R.ok().put("items", items).put("shopId", shopId);
    }

    @PostMapping
    @AuditLog(module = "takeout", action = "admin_courier_platform_create")
    public R create(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        Integer shopId = resolveShopId(request);
        if (shopId == null) {
            return R.error(400, "缺少有效的门店上下文");
        }
        String name = trim(body.get("platformName"));
        if (!StringUtils.hasText(name) || name.length() > 100) {
            return R.error("配送平台名称不能为空且不超过 100 字");
        }
        String code = trim(body.get("platformCode"));
        if (!StringUtils.hasText(code)) {
            code = "CUSTOM_" + Long.toHexString(System.currentTimeMillis()).toUpperCase(Locale.ROOT);
        }
        if (code.length() > 64) {
            return R.error("平台编码不能超过 64 字符");
        }
        if (CourierPlatformCredentialRepository.BUILTIN_ZSQ_CODE.equalsIgnoreCase(code)) {
            return R.error(409, "系统内置真省钱运力已存在，请直接编辑现有平台配置");
        }
        String integrationType = trim(body.get("integrationType"));
        if (!StringUtils.hasText(integrationType)) {
            integrationType = "DIRECT_API";
        }
        String apiBaseUrl = trim(body.get("apiBaseUrl"));
        String merchantCode = trim(body.get("merchantCode"));
        int baseFeeFen = toInt(body.get("baseFeeFen"), 500);
        if (baseFeeFen < 0 || baseFeeFen > 100000) {
            return R.error("基础配送费（分）范围须在 0~100000 之间");
        }
        boolean autoDispatch = toBool(body.get("autoDispatch"));
        boolean enabled = !body.containsKey("enabled") || toBool(body.get("enabled"));

        String accountUsername = trim(body.get("accountUsername"));
        if (accountUsername.length() > 128) {
            return R.error("运力平台账号长度不能超过 128 字符");
        }
        String accountRole = normalizeRole(trim(body.get("accountRole")));
        String loginMode = normalizeLoginMode(trim(body.get("loginMode")));
        String rawPassword = trim(body.get("accountPassword"));
        String passwordCipher = null;
        if (StringUtils.hasText(rawPassword) && !CourierCredentialCipher.isMaskPlaceholder(rawPassword)) {
            if (credentialCipher == null || !credentialCipher.isConfigured()) {
                return R.error(503, "服务端未配置运力凭据加密主密钥，无法保存密码");
            }
            passwordCipher = credentialCipher.encrypt(shopId, code, rawPassword);
        }

        final String finalCode = code;
        final String finalType = integrationType;
        final String finalUsername = StringUtils.hasText(accountUsername) ? accountUsername : null;
        final String finalCipher = passwordCipher;
        KeyHolder keyHolder = new GeneratedKeyHolder();
        try {
            jdbcTemplate.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO t_takeout_courier_platform "
                                + "(shop_id, platform_code, platform_name, integration_type, api_base_url, "
                                + "merchant_code, base_fee_fen, auto_dispatch, enabled, is_builtin, "
                                + "account_username, account_password_cipher, account_role, login_mode) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?)",
                        Statement.RETURN_GENERATED_KEYS);
                ps.setInt(1, shopId);
                ps.setString(2, finalCode);
                ps.setString(3, name);
                ps.setString(4, finalType);
                ps.setString(5, apiBaseUrl);
                ps.setString(6, merchantCode);
                ps.setInt(7, baseFeeFen);
                ps.setInt(8, autoDispatch ? 1 : 0);
                ps.setInt(9, enabled ? 1 : 0);
                ps.setString(10, finalUsername);
                ps.setString(11, finalCipher);
                ps.setString(12, accountRole);
                ps.setString(13, loginMode);
                return ps;
            }, keyHolder);
        } catch (DuplicateKeyException dup) {
            return R.error(409, "配送平台编码已存在：" + finalCode);
        }

        long id = extractGeneratedId(keyHolder);
        Map<String, Object> created = buildResponseItem(
                id, shopId, finalCode, name, finalType, apiBaseUrl, merchantCode,
                baseFeeFen, autoDispatch, enabled, false,
                finalUsername, StringUtils.hasText(finalCipher), accountRole, loginMode, null);
        return R.ok().put("platform", created);
    }

    @PutMapping("/{id}")
    @AuditLog(module = "takeout", action = "admin_courier_platform_update")
    public R update(@PathVariable Long id, @RequestBody Map<String, Object> body, HttpServletRequest request) {
        Integer shopId = resolveShopId(request);
        if (shopId == null) {
            return R.error(400, "缺少有效的门店上下文");
        }
        if (body == null) {
            body = Collections.emptyMap();
        }
        List<Map<String, Object>> existingRows = jdbcTemplate.queryForList(
                "SELECT id, shop_id AS shopId, platform_code AS platformCode, platform_name AS platformName, "
                        + "integration_type AS integrationType, api_base_url AS apiBaseUrl, merchant_code AS merchantCode, "
                        + "base_fee_fen AS baseFeeFen, auto_dispatch AS autoDispatch, enabled, "
                        + "is_builtin AS isBuiltin, account_username AS accountUsername, "
                        + "account_password_cipher AS cipherCol, account_role AS accountRole, "
                        + "login_mode AS loginMode, created_at AS createdAt "
                        + "FROM t_takeout_courier_platform WHERE id = ? AND shop_id = ?",
                id, shopId);
        if (existingRows.isEmpty()) {
            return R.error(404, "配送运力平台不存在或无权操作");
        }
        Map<String, Object> cur = existingRows.get(0);
        String existingCode = trim(cur.get("platformCode"));
        boolean builtin = toBool(cur.get("isBuiltin"))
                || CourierPlatformCredentialRepository.BUILTIN_ZSQ_CODE.equalsIgnoreCase(existingCode);

        String platformCode = builtin ? existingCode
                : (body.containsKey("platformCode") && StringUtils.hasText(trim(body.get("platformCode")))
                ? trim(body.get("platformCode")) : existingCode);
        if (platformCode.length() > 64) {
            return R.error("平台编码不能超过 64 字符");
        }

        String platformName = body.containsKey("platformName") ? trim(body.get("platformName")) : trim(cur.get("platformName"));
        if (!StringUtils.hasText(platformName) || platformName.length() > 100) {
            return R.error("配送平台名称不能为空且不超过 100 字");
        }

        String integrationType = builtin
                ? (StringUtils.hasText(trim(cur.get("integrationType"))) ? trim(cur.get("integrationType")) : "AGGREGATOR")
                : (body.containsKey("integrationType") && StringUtils.hasText(trim(body.get("integrationType")))
                ? trim(body.get("integrationType")) : trim(cur.get("integrationType")));

        String apiBaseUrl = body.containsKey("apiBaseUrl") ? trim(body.get("apiBaseUrl")) : trim(cur.get("apiBaseUrl"));
        if (builtin && !StringUtils.hasText(apiBaseUrl)) {
            apiBaseUrl = CourierPlatformCredentialRepository.DEFAULT_ZSQ_API_BASE;
        }
        String merchantCode = body.containsKey("merchantCode") ? trim(body.get("merchantCode")) : trim(cur.get("merchantCode"));
        int baseFeeFen = body.containsKey("baseFeeFen")
                ? toInt(body.get("baseFeeFen"), toInt(cur.get("baseFeeFen"), 500))
                : toInt(cur.get("baseFeeFen"), 500);
        if (baseFeeFen < 0 || baseFeeFen > 100000) {
            return R.error("基础配送费（分）范围须在 0~100000 之间");
        }
        boolean autoDispatch = body.containsKey("autoDispatch")
                ? toBool(body.get("autoDispatch")) : toBool(cur.get("autoDispatch"));
        boolean enabled = body.containsKey("enabled")
                ? toBool(body.get("enabled")) : toBool(cur.get("enabled"));

        String accountUsername = body.containsKey("accountUsername")
                ? trim(body.get("accountUsername")) : trim(cur.get("accountUsername"));
        if (accountUsername.length() > 128) {
            return R.error("运力平台账号长度不能超过 128 字符");
        }
        String accountRole = body.containsKey("accountRole")
                ? normalizeRole(trim(body.get("accountRole")))
                : normalizeRole(trim(cur.get("accountRole")));
        String loginMode = body.containsKey("loginMode")
                ? normalizeLoginMode(trim(body.get("loginMode")))
                : normalizeLoginMode(trim(cur.get("loginMode")));

        String nextCipher = trim(cur.get("cipherCol"));
        boolean replacedPassword = false;
        if (body.containsKey("accountPassword")) {
            String rawPassword = trim(body.get("accountPassword"));
            if (StringUtils.hasText(rawPassword) && !CourierCredentialCipher.isMaskPlaceholder(rawPassword)) {
                if (credentialCipher == null || !credentialCipher.isConfigured()) {
                    return R.error(503, "服务端未配置运力凭据加密主密钥，无法保存密码");
                }
                nextCipher = credentialCipher.encrypt(shopId, platformCode, rawPassword);
                replacedPassword = true;
            }
        }
        if (!replacedPassword && !platformCode.equalsIgnoreCase(existingCode) && StringUtils.hasText(nextCipher)) {
            // Re-bind AAD when custom platformCode changes and existing cipher is preserved
            if (credentialCipher == null || !credentialCipher.isConfigured()) {
                return R.error(503, "服务端未配置运力凭据加密主密钥，无法变更平台编码并重签密文");
            }
            String plain = credentialCipher.decrypt(shopId, existingCode, nextCipher);
            nextCipher = credentialCipher.encrypt(shopId, platformCode, plain);
        }
        if (!StringUtils.hasText(nextCipher)) {
            nextCipher = null;
        }

        try {
            jdbcTemplate.update(
                    "UPDATE t_takeout_courier_platform SET platform_code = ?, platform_name = ?, "
                            + "integration_type = ?, api_base_url = ?, merchant_code = ?, base_fee_fen = ?, "
                            + "auto_dispatch = ?, enabled = ?, account_username = ?, "
                            + "account_password_cipher = ?, account_role = ?, login_mode = ? "
                            + "WHERE id = ? AND shop_id = ?",
                    platformCode, platformName, integrationType, apiBaseUrl, merchantCode, baseFeeFen,
                    autoDispatch ? 1 : 0, enabled ? 1 : 0,
                    StringUtils.hasText(accountUsername) ? accountUsername : null,
                    nextCipher, accountRole, loginMode, id, shopId);
        } catch (DuplicateKeyException dup) {
            return R.error(409, "配送平台编码已存在：" + platformCode);
        }

        if (CourierPlatformCredentialRepository.BUILTIN_ZSQ_CODE.equalsIgnoreCase(platformCode)) {
            if (zsqAuthService != null) {
                zsqAuthService.invalidateShopAuthorization(shopId);
            }
            syncZsqAutoDispatchSetting(shopId, autoDispatch);
        }

        Map<String, Object> updated = buildResponseItem(
                id, shopId, platformCode, platformName, integrationType, apiBaseUrl, merchantCode,
                baseFeeFen, autoDispatch, enabled, builtin,
                StringUtils.hasText(accountUsername) ? accountUsername : null,
                StringUtils.hasText(nextCipher), accountRole, loginMode, cur.get("createdAt"));
        return R.ok().put("platform", updated);
    }

    @PutMapping("/{id}/toggle")
    @AuditLog(module = "takeout", action = "admin_courier_platform_toggle")
    public R toggle(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> body,
                    HttpServletRequest request) {
        Integer shopId = resolveShopId(request);
        if (shopId == null) {
            return R.error(400, "缺少有效的门店上下文");
        }
        List<Map<String, Object>> existing = jdbcTemplate.queryForList(
                "SELECT id, platform_code AS platformCode, enabled FROM t_takeout_courier_platform WHERE id = ? AND shop_id = ?",
                id, shopId);
        if (existing.isEmpty()) {
            return R.error(404, "配送运力平台不存在或无权操作");
        }
        String code = trim(existing.get(0).get("platformCode"));
        boolean current = toBool(existing.get(0).get("enabled"));
        boolean next = (body != null && body.containsKey("enabled")) ? toBool(body.get("enabled")) : !current;
        jdbcTemplate.update(
                "UPDATE t_takeout_courier_platform SET enabled = ? WHERE id = ? AND shop_id = ?",
                next ? 1 : 0, id, shopId);
        if (CourierPlatformCredentialRepository.BUILTIN_ZSQ_CODE.equalsIgnoreCase(code) && zsqAuthService != null) {
            zsqAuthService.invalidateShopAuthorization(shopId);
        }
        return R.ok().put("id", id).put("enabled", next);
    }

    @DeleteMapping("/{id}")
    @AuditLog(module = "takeout", action = "admin_courier_platform_delete")
    public R delete(@PathVariable Long id, HttpServletRequest request) {
        Integer shopId = resolveShopId(request);
        if (shopId == null) {
            return R.error(400, "缺少有效的门店上下文");
        }
        List<Map<String, Object>> existing = jdbcTemplate.queryForList(
                "SELECT id, platform_code AS platformCode, is_builtin AS isBuiltin "
                        + "FROM t_takeout_courier_platform WHERE id = ? AND shop_id = ?",
                id, shopId);
        if (existing.isEmpty()) {
            return R.error(404, "自定义配送平台不存在或无权删除");
        }
        Map<String, Object> row = existing.get(0);
        boolean builtin = toBool(row.get("isBuiltin"))
                || CourierPlatformCredentialRepository.BUILTIN_ZSQ_CODE.equalsIgnoreCase(trim(row.get("platformCode")));
        if (builtin) {
            return R.error(400, "系统内置运力平台不可删除，如需停用请切换启用开关");
        }
        int affected = jdbcTemplate.update(
                "DELETE FROM t_takeout_courier_platform WHERE id = ? AND shop_id = ? AND is_builtin = 0",
                id, shopId);
        if (affected == 0) {
            return R.error(404, "自定义配送平台不存在或无权删除");
        }
        return R.ok().put("deletedId", id);
    }

    private void syncZsqAutoDispatchSetting(int shopId, boolean autoDispatch) {
        if (zsqSystemSettings != null) {
            zsqSystemSettings.setAutoDispatchEnabled(shopId, autoDispatch);
        }
        try {
            int updated = jdbcTemplate.update(
                    "UPDATE t_system_config SET config_value = ? WHERE shop_id = ? AND config_key = ?",
                    autoDispatch ? "1" : "0", shopId, ZsqSystemConfigKeys.AUTO_API_ENABLED);
            if (updated == 0) {
                jdbcTemplate.update(
                        "INSERT INTO t_system_config (shop_id, config_key, config_value, remark) VALUES (?, ?, ?, ?)",
                        shopId, ZsqSystemConfigKeys.AUTO_API_ENABLED, autoDispatch ? "1" : "0",
                        "接单后自动发真省钱配送");
            }
        } catch (Exception ignored) {
            // t_system_config may not exist in lightweight unit test schemas
        }
    }

    private static Map<String, Object> toSafePlatformMap(Map<String, Object> row, int shopId) {
        long id = row.get("id") instanceof Number ? ((Number) row.get("id")).longValue() : 0L;
        String code = trim(row.get("platformCode"));
        String name = trim(row.get("platformName"));
        String type = trim(row.get("integrationType"));
        String apiBaseUrl = trim(row.get("apiBaseUrl"));
        String merchantCode = trim(row.get("merchantCode"));
        int baseFeeFen = toInt(row.get("baseFeeFen"), 500);
        boolean autoDispatch = toBool(row.get("autoDispatch"));
        boolean enabled = toBool(row.get("enabled"));
        boolean builtin = toBool(row.get("isBuiltin"))
                || CourierPlatformCredentialRepository.BUILTIN_ZSQ_CODE.equalsIgnoreCase(code);
        String username = trim(row.get("accountUsername"));
        boolean hasPassword = StringUtils.hasText(trim(row.get("cipherCol")));
        String role = normalizeRole(trim(row.get("accountRole")));
        String mode = normalizeLoginMode(trim(row.get("loginMode")));
        return buildResponseItem(id, shopId, code, name, type, apiBaseUrl, merchantCode,
                baseFeeFen, autoDispatch, enabled, builtin,
                StringUtils.hasText(username) ? username : null,
                hasPassword, role, mode, row.get("createdAt"));
    }

    private static Map<String, Object> buildResponseItem(long id, int shopId, String code, String name,
                                                         String integrationType, String apiBaseUrl, String merchantCode,
                                                         int baseFeeFen, boolean autoDispatch, boolean enabled,
                                                         boolean builtin, String accountUsername, boolean hasPassword,
                                                         String accountRole, String loginMode, Object createdAt) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", id);
        item.put("shopId", shopId);
        item.put("platformCode", code);
        item.put("platformName", name);
        item.put("integrationType", integrationType);
        item.put("apiBaseUrl", StringUtils.hasText(apiBaseUrl) ? apiBaseUrl : null);
        item.put("merchantCode", StringUtils.hasText(merchantCode) ? merchantCode : null);
        item.put("baseFeeFen", baseFeeFen);
        item.put("autoDispatch", autoDispatch);
        item.put("enabled", enabled);
        item.put("builtin", builtin);
        item.put("accountUsername", accountUsername);
        item.put("accountUsernameMasked", CourierCredentialCipher.maskAccount(accountUsername));
        item.put("hasPassword", hasPassword);
        item.put("accountRole", accountRole);
        item.put("loginMode", loginMode);
        if (createdAt != null) {
            item.put("createdAt", createdAt);
        }
        return item;
    }

    private Integer resolveShopId(HttpServletRequest request) {
        Integer sid = AdminShopRequest.getResolvedShopId(request);
        return (sid != null && sid > 0) ? sid : null;
    }

    private static String normalizeRole(String raw) {
        return "partner".equalsIgnoreCase(raw) ? "partner" : "merchant";
    }

    private static String normalizeLoginMode(String raw) {
        return "sms".equalsIgnoreCase(raw) ? "sms" : "password";
    }

    private static long extractGeneratedId(KeyHolder keyHolder) {
        if (keyHolder == null) return 0L;
        Map<String, Object> keys = keyHolder.getKeys();
        if (keys != null && !keys.isEmpty()) {
            for (String k : Arrays.asList("id", "ID", "GENERATED_KEY")) {
                Object v = keys.get(k);
                if (v instanceof Number) return ((Number) v).longValue();
            }
            for (Object v : keys.values()) {
                if (v instanceof Number) return ((Number) v).longValue();
            }
        }
        return keyHolder.getKey() != null ? keyHolder.getKey().longValue() : 0L;
    }

    private static String trim(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static int toInt(Object v, int fallback) {
        if (v instanceof Number) return ((Number) v).intValue();
        try { return v == null ? fallback : Integer.parseInt(String.valueOf(v).trim()); }
        catch (Exception ignored) { return fallback; }
    }

    private static boolean toBool(Object v) {
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        return "true".equalsIgnoreCase(String.valueOf(v)) || "1".equals(String.valueOf(v));
    }
}
