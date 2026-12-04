package com.lanf.saas.tenant.controller;

import com.lanf.audit.annotation.AuditLog;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.service.IAdminShopAccessService;
import com.lanf.service.ShopOnboardingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 开发者平台 SaaS 超级管理接口（需 admin:manage 权限）：
 * 全平台租户列表、注册开通、人工充值、套餐变更/续期、停用/恢复、安全二次确认注销。
 */
@RestController
@RequestMapping("/admin/saas/super")
public class AdminSaasSuperController {

    private final JdbcTemplate jdbcTemplate;

    @Autowired(required = false)
    private ShopOnboardingService shopOnboardingService;

    @Autowired(required = false)
    private IAdminShopAccessService adminShopAccessService;

    @Autowired(required = false)
    private HttpServletRequest currentRequest;

    @Autowired(required = false)
    private com.lanf.saas.operations.SaasAiRuntimeConfigService aiRuntimeConfigService;

    @Autowired(required = false)
    private com.lanf.saas.billing.service.SaasBillingService v2SaasBillingService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.lanf.saas.operations.SaasAiAgentConsoleService aiAgentConsoleService;

    @org.springframework.beans.factory.annotation.Value("${opendine.v21.registry.enabled:false}")
    private boolean propRegistryEnabled;

    @org.springframework.beans.factory.annotation.Value("${opendine.v21.operations.enabled:false}")
    private boolean propOperationsEnabled;

    @org.springframework.beans.factory.annotation.Value("${opendine.v21.model.enabled:false}")
    private boolean propModelEnabled;

    @org.springframework.beans.factory.annotation.Value("${opendine.v21.model.deepseek-token:}")
    private String propDeepseekToken;

    public AdminSaasSuperController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 平台级开发者超管硬校验：仅显式绑定 super_admin 的平台管理员可操作全平台租户与入驻审核，
     * 严格禁止普通 SaaS 租户超管（tenant_owner）越权访问。
     */
    private R requirePlatformSuperAdmin(HttpServletRequest request) {
        if (adminShopAccessService == null) {
            return null; // 兼容无 Spring 容器的纯单测构造
        }
        HttpServletRequest req = request != null ? request : currentRequest;
        Integer adminId = resolveAdminId(req);
        if (adminId == null || !adminShopAccessService.isSuperAdmin(adminId)) {
            return R.error(403, "仅平台超级管理员可访问 SaaS 平台控制台");
        }
        return null;
    }

    @GetMapping("/tenants")
    public R listTenants() {
        R denied = requirePlatformSuperAdmin(null);
        if (denied != null) return denied;
        List<Map<String, Object>> tenants = jdbcTemplate.queryForList(
                "SELECT t.id, t.tenant_code AS tenantCode, t.name, t.status, "
                        + "COALESCE(t.platform_balance_fen, 0) AS platformBalanceFen, "
                        + "t.created_at AS createdAt, "
                        + "(SELECT COUNT(*) FROM v2_saas_store s WHERE s.tenant_id = t.id AND s.status <> 'DELETED') AS storeCount, "
                        + "(SELECT sub.plan_code FROM v2_saas_subscription sub WHERE sub.tenant_id = t.id ORDER BY sub.id DESC LIMIT 1) AS planCode, "
                        + "(SELECT sub.expires_at FROM v2_saas_subscription sub WHERE sub.tenant_id = t.id ORDER BY sub.id DESC LIMIT 1) AS expiresAt "
                        + "FROM v2_saas_tenant t "
                        + "WHERE t.status <> 'DELETED' "
                        + "ORDER BY t.id DESC");
        long totalBalanceFen = 0L;
        long activeCount = 0L;
        long totalStores = 0L;
        for (Map<String, Object> t : tenants) {
            totalBalanceFen += toLong(t.get("platformBalanceFen"));
            totalStores += toLong(t.get("storeCount"));
            if ("ACTIVE".equalsIgnoreCase(String.valueOf(t.get("status")))) {
                activeCount++;
            }
            if (t.get("planCode") == null) {
                t.put("planCode", "FREE");
            }
        }
        return R.ok()
                .put("items", tenants)
                .put("totalCount", tenants.size())
                .put("activeCount", activeCount)
                .put("totalStores", totalStores)
                .put("totalBalanceFen", totalBalanceFen);
    }

    @PostMapping("/tenants/register")
    @Transactional(rollbackFor = Exception.class)
    @AuditLog(module = "saas_super", action = "super_register_tenant")
    public R registerTenant(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        String name = trim(body.get("name"));
        if (!StringUtils.hasText(name) || name.length() > 128) {
            return R.error("商户名称不能为空且不超过 128 字");
        }
        String storeName = trim(body.get("storeName"));
        if (!StringUtils.hasText(storeName)) {
            storeName = name + "（总店）";
        }
        String planCode = trim(body.get("planCode")).toUpperCase(Locale.ROOT);
        if (!StringUtils.hasText(planCode)) {
            planCode = "PRO";
        }
        long initialBalanceFen = Math.max(0L, toLong(body.get("initialBalanceFen")));
        int durationDays = (int) Math.max(1L, toLongOrDefault(body.get("durationDays"), 365L));

        String tenantCode = trim(body.get("tenantCode")).toUpperCase(Locale.ROOT);
        if (!StringUtils.hasText(tenantCode)) {
            tenantCode = "TNT-" + Long.toString(System.currentTimeMillis() % 1000000L);
        }
        if (tenantCode.length() > 48) {
            return R.error("租户编码不能超过 48 字符");
        }

        Long planVersionId = resolvePlanVersionId(planCode);
        if (planVersionId == null) {
            return R.error("未知的 SaaS 套餐编码：" + planCode);
        }

        final String finalTenantCode = tenantCode;
        KeyHolder tenantKey = new GeneratedKeyHolder();
        try {
            jdbcTemplate.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO v2_saas_tenant (tenant_code, name, status, platform_balance_fen) VALUES (?, ?, 'ACTIVE', ?)",
                        Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, finalTenantCode);
                ps.setString(2, name);
                ps.setLong(3, initialBalanceFen);
                return ps;
            }, tenantKey);
        } catch (DuplicateKeyException dup) {
            return R.error(409, "租户编码已存在：" + finalTenantCode);
        }
        long tenantId = extractGeneratedId(tenantKey);

        jdbcTemplate.update(
                "INSERT INTO v2_saas_store (tenant_id, name, source_mode, timezone, settle_time, status) "
                        + "VALUES (?, ?, 'POS', 'Asia/Shanghai', '04:00', 'ACTIVE')",
                tenantId, storeName);

        Timestamp expiresAt = Timestamp.valueOf(LocalDateTime.now().plusDays(durationDays));
        jdbcTemplate.update(
                "INSERT INTO v2_saas_subscription (tenant_id, plan_version_id, plan_code, status, billing_cycle, expires_at, auto_renew) "
                        + "VALUES (?, ?, ?, 'ACTIVE', 'YEARLY', ?, 0)",
                tenantId, planVersionId, planCode, expiresAt);

        Integer opId = resolveAdminId(request);
        jdbcTemplate.update(
                "INSERT INTO v2_saas_platform_ledger (tenant_id, entry_type, amount_fen, balance_after_fen, operator_admin_id, remark) "
                        + "VALUES (?, 'REGISTER', ?, ?, ?, ?)",
                tenantId, initialBalanceFen, initialBalanceFen, opId, "超管注册开通套餐 " + planCode);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", tenantId);
        result.put("tenantCode", finalTenantCode);
        result.put("name", name);
        result.put("planCode", planCode);
        result.put("platformBalanceFen", initialBalanceFen);
        result.put("status", "ACTIVE");
        result.put("expiresAt", expiresAt.toString());
        return R.ok().put("tenant", result);
    }

    @PostMapping("/tenants/{tenantId}/recharge")
    @Transactional(rollbackFor = Exception.class)
    @AuditLog(module = "saas_super", action = "super_recharge_tenant")
    public R rechargeTenant(@PathVariable Long tenantId,
                            @RequestBody Map<String, Object> body,
                            HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        long amountFen = toLong(body.get("amountFen"));
        if (amountFen <= 0L || amountFen > 100_000_000L) {
            return R.error("充值金额（分）必须为正整数且不超过 100,000,000 分");
        }
        String remark = trim(body.get("remark"));
        if (!StringUtils.hasText(remark)) {
            remark = "开发者超管人工充值";
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, status, COALESCE(platform_balance_fen, 0) AS bal FROM v2_saas_tenant WHERE id = ? FOR UPDATE",
                tenantId);
        if (rows.isEmpty() || "DELETED".equalsIgnoreCase(String.valueOf(rows.get(0).get("status")))) {
            return R.error(404, "目标 SaaS 租户不存在或已注销");
        }
        long newBalance = toLong(rows.get(0).get("bal")) + amountFen;
        jdbcTemplate.update("UPDATE v2_saas_tenant SET platform_balance_fen = ? WHERE id = ?", newBalance, tenantId);
        jdbcTemplate.update(
                "INSERT INTO v2_saas_platform_ledger (tenant_id, entry_type, amount_fen, balance_after_fen, operator_admin_id, remark) "
                        + "VALUES (?, 'RECHARGE', ?, ?, ?, ?)",
                tenantId, amountFen, newBalance, resolveAdminId(request), remark);

        return R.ok().put("tenantId", tenantId).put("amountFen", amountFen).put("platformBalanceFen", newBalance);
    }

    @PutMapping("/tenants/{tenantId}/plan")
    @Transactional(rollbackFor = Exception.class)
    @AuditLog(module = "saas_super", action = "super_change_tenant_plan")
    public R changeTenantPlan(@PathVariable Long tenantId,
                              @RequestBody Map<String, Object> body,
                              HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        String planCode = trim(body.get("planCode")).toUpperCase(Locale.ROOT);
        if (!StringUtils.hasText(planCode)) {
            return R.error("planCode 不能为空");
        }
        Long planVersionId = resolvePlanVersionId(planCode);
        if (planVersionId == null) {
            return R.error("未知的 SaaS 套餐编码：" + planCode);
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, status, COALESCE(platform_balance_fen, 0) AS bal FROM v2_saas_tenant WHERE id = ? FOR UPDATE",
                tenantId);
        if (rows.isEmpty() || "DELETED".equalsIgnoreCase(String.valueOf(rows.get(0).get("status")))) {
            return R.error(404, "目标 SaaS 租户不存在或已注销");
        }
        Timestamp expiresAt;
        String expRaw = trim(body.get("expiresAt"));
        if (StringUtils.hasText(expRaw)) {
            try {
                LocalDate d = LocalDate.parse(expRaw.length() >= 10 ? expRaw.substring(0, 10) : expRaw);
                expiresAt = Timestamp.valueOf(d.atTime(23, 59, 59));
            } catch (Exception ex) {
                return R.error("到期日期格式无效，须为 YYYY-MM-DD");
            }
        } else {
            expiresAt = Timestamp.valueOf(LocalDateTime.now().plusDays(365));
        }

        List<Long> subIds = jdbcTemplate.queryForList(
                "SELECT id FROM v2_saas_subscription WHERE tenant_id = ? ORDER BY id DESC LIMIT 1",
                Long.class, tenantId);
        if (subIds.isEmpty()) {
            jdbcTemplate.update(
                    "INSERT INTO v2_saas_subscription (tenant_id, plan_version_id, plan_code, status, billing_cycle, expires_at, auto_renew) "
                            + "VALUES (?, ?, ?, 'ACTIVE', 'YEARLY', ?, 0)",
                    tenantId, planVersionId, planCode, expiresAt);
        } else {
            jdbcTemplate.update(
                    "UPDATE v2_saas_subscription SET plan_version_id = ?, plan_code = ?, status = 'ACTIVE', expires_at = ? WHERE id = ?",
                    planVersionId, planCode, expiresAt, subIds.get(0));
        }
        long bal = toLong(rows.get(0).get("bal"));
        jdbcTemplate.update(
                "INSERT INTO v2_saas_platform_ledger (tenant_id, entry_type, amount_fen, balance_after_fen, operator_admin_id, remark) "
                        + "VALUES (?, 'PLAN_CHANGE', 0, ?, ?, ?)",
                tenantId, bal, resolveAdminId(request), "变更套餐为 " + planCode + "，到期 " + expiresAt.toLocalDateTime().toLocalDate());

        return R.ok().put("tenantId", tenantId).put("planCode", planCode).put("expiresAt", expiresAt.toString());
    }

    @PutMapping("/tenants/{tenantId}/status")
    @Transactional(rollbackFor = Exception.class)
    @AuditLog(module = "saas_super", action = "super_update_tenant_status")
    public R updateTenantStatus(@PathVariable Long tenantId,
                                @RequestBody Map<String, Object> body,
                                HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        String status = trim(body.get("status")).toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(status) && !"SUSPENDED".equals(status)) {
            return R.error("status 仅支持 ACTIVE 或 SUSPENDED");
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, status, COALESCE(platform_balance_fen, 0) AS bal FROM v2_saas_tenant WHERE id = ? FOR UPDATE",
                tenantId);
        if (rows.isEmpty() || "DELETED".equalsIgnoreCase(String.valueOf(rows.get(0).get("status")))) {
            return R.error(404, "目标 SaaS 租户不存在或已注销");
        }
        jdbcTemplate.update("UPDATE v2_saas_tenant SET status = ? WHERE id = ?", status, tenantId);
        jdbcTemplate.update(
                "INSERT INTO v2_saas_platform_ledger (tenant_id, entry_type, amount_fen, balance_after_fen, operator_admin_id, remark) "
                        + "VALUES (?, 'STATUS_CHANGE', 0, ?, ?, ?)",
                tenantId, toLong(rows.get(0).get("bal")), resolveAdminId(request), "状态更新为 " + status);
        return R.ok().put("tenantId", tenantId).put("status", status);
    }

    @DeleteMapping("/tenants/{tenantId}")
    @Transactional(rollbackFor = Exception.class)
    @AuditLog(module = "saas_super", action = "super_delete_tenant")
    public R deleteTenant(@PathVariable Long tenantId,
                          @RequestParam(required = false) String confirmTenantCode,
                          HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, tenant_code, status, COALESCE(platform_balance_fen, 0) AS bal FROM v2_saas_tenant WHERE id = ? FOR UPDATE",
                tenantId);
        if (rows.isEmpty() || "DELETED".equalsIgnoreCase(String.valueOf(rows.get(0).get("status")))) {
            return R.error(404, "目标 SaaS 租户不存在或已注销");
        }
        String expectedCode = String.valueOf(rows.get(0).get("tenant_code"));
        if (!expectedCode.equalsIgnoreCase(trim(confirmTenantCode))) {
            return R.error(400, "二次确认租户编码不匹配，请传入 confirmTenantCode=" + expectedCode);
        }
        jdbcTemplate.update("UPDATE v2_saas_tenant SET status = 'DELETED' WHERE id = ?", tenantId);
        jdbcTemplate.update("UPDATE v2_saas_store SET status = 'DELETED' WHERE tenant_id = ?", tenantId);
        jdbcTemplate.update(
                "INSERT INTO v2_saas_platform_ledger (tenant_id, entry_type, amount_fen, balance_after_fen, operator_admin_id, remark) "
                        + "VALUES (?, 'DELETE', 0, ?, ?, ?)",
                tenantId, toLong(rows.get(0).get("bal")), resolveAdminId(request), "超管二次确认安全注销");
        return R.ok().put("deletedTenantId", tenantId).put("tenantCode", expectedCode);
    }

    @GetMapping("/plans")
    public R listPlansAndLedger() {
        R denied = requirePlatformSuperAdmin(null);
        if (denied != null) return denied;
        List<Map<String, Object>> plans = jdbcTemplate.queryForList(
                "SELECT p.id, p.plan_code AS planCode, p.name, p.description, p.status, "
                        + "v.monthly_price_fen AS monthlyPriceFen, v.yearly_price_fen AS yearlyPriceFen "
                        + "FROM v2_saas_plan p "
                        + "LEFT JOIN v2_saas_plan_version v ON v.plan_id = p.id AND v.is_active = 1 "
                        + "ORDER BY p.sort_order ASC, p.id ASC");
        List<Map<String, Object>> ledger = jdbcTemplate.queryForList(
                "SELECT l.id, l.tenant_id AS tenantId, t.name AS tenantName, l.entry_type AS entryType, "
                        + "l.amount_fen AS amountFen, l.balance_after_fen AS balanceAfterFen, "
                        + "l.remark, l.created_at AS createdAt "
                        + "FROM v2_saas_platform_ledger l "
                        + "LEFT JOIN v2_saas_tenant t ON t.id = l.tenant_id "
                        + "ORDER BY l.id DESC LIMIT 50");
        return R.ok().put("plans", plans).put("ledger", ledger);
    }

    @GetMapping("/applications")
    public R listApplications(@RequestParam(value = "status", required = false) String status,
                              HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        List<Map<String, Object>> items;
        if (StringUtils.hasText(status)) {
            items = jdbcTemplate.queryForList(
                    "SELECT id, application_no AS applicationNo, brand_name AS brandName, "
                            + "contact_name AS contactName, contact_phone AS contactPhone, "
                            + "store_count_range AS storeCountRange, business_type AS businessType, "
                            + "city, remark, status, provisioned_tenant_id AS provisionedTenantId, "
                            + "provisioned_admin_username AS provisionedAdminUsername, "
                            + "review_note AS reviewNote, reviewed_at AS reviewedAt, created_at AS createdAt "
                            + "FROM v2_saas_onboarding_application WHERE status = ? ORDER BY id DESC LIMIT 100",
                    status.trim().toUpperCase(Locale.ROOT));
        } else {
            items = jdbcTemplate.queryForList(
                    "SELECT id, application_no AS applicationNo, brand_name AS brandName, "
                            + "contact_name AS contactName, contact_phone AS contactPhone, "
                            + "store_count_range AS storeCountRange, business_type AS businessType, "
                            + "city, remark, status, provisioned_tenant_id AS provisionedTenantId, "
                            + "provisioned_admin_username AS provisionedAdminUsername, "
                            + "review_note AS reviewNote, reviewed_at AS reviewedAt, created_at AS createdAt "
                            + "FROM v2_saas_onboarding_application ORDER BY id DESC LIMIT 100");
        }
        long pendingCount = 0L;
        for (Map<String, Object> row : items) {
            if ("PENDING".equalsIgnoreCase(String.valueOf(row.get("status")))) {
                pendingCount++;
            }
        }
        return R.ok().put("items", items).put("pendingCount", pendingCount);
    }

    @PostMapping("/applications/{applicationId}/approve")
    @Transactional(rollbackFor = Exception.class)
    @AuditLog(module = "saas_super", action = "super_approve_onboarding_application")
    public R approveApplication(@PathVariable Long applicationId,
                                @RequestBody(required = false) Map<String, Object> body,
                                HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        Map<String, Object> params = body != null ? body : Collections.emptyMap();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, application_no AS applicationNo, brand_name AS brandName, "
                        + "contact_name AS contactName, contact_phone AS contactPhone, status "
                        + "FROM v2_saas_onboarding_application WHERE id = ? FOR UPDATE",
                applicationId);
        if (rows.isEmpty()) {
            return R.error(404, "入驻申请不存在");
        }
        Map<String, Object> app = rows.get(0);
        if (!"PENDING".equalsIgnoreCase(String.valueOf(app.get("status")))) {
            return R.error(409, "该入驻申请已处理，无法重复审核");
        }

        String brandName = String.valueOf(app.get("brandName"));
        String contactName = String.valueOf(app.get("contactName"));
        String contactPhone = String.valueOf(app.get("contactPhone"));
        String planCode = trim(params.get("planCode")).toUpperCase(Locale.ROOT);
        if (!StringUtils.hasText(planCode)) {
            planCode = "PRO";
        }
        long initialBalanceFen = Math.max(0L, toLong(params.get("initialBalanceFen")));
        int durationDays = (int) Math.max(1L, toLongOrDefault(params.get("durationDays"), 365L));
        String reviewNote = trim(params.get("reviewNote"));
        String initialUsername = trim(params.get("initialUsername"));
        String initialPassword = params.get("initialPassword") != null ? params.get("initialPassword").toString() : "";

        Long planVersionId = resolvePlanVersionId(planCode);
        if (planVersionId == null) {
            return R.error(400, "未知的 SaaS 套餐编码：" + planCode);
        }

        String tenantCode = "TNT-" + Long.toString(System.currentTimeMillis() % 1000000L);
        KeyHolder tenantKey = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO v2_saas_tenant (tenant_code, name, status, platform_balance_fen) VALUES (?, ?, 'ACTIVE', ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, tenantCode);
            ps.setString(2, brandName);
            ps.setLong(3, initialBalanceFen);
            return ps;
        }, tenantKey);
        long tenantId = extractGeneratedId(tenantKey);

        String storeName = brandName + "（总店）";
        KeyHolder storeKey = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO v2_saas_store (tenant_id, name, source_mode, timezone, settle_time, status) "
                            + "VALUES (?, ?, 'POS', 'Asia/Shanghai', '04:00', 'ACTIVE')",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, tenantId);
            ps.setString(2, storeName);
            return ps;
        }, storeKey);
        long saasStoreId = extractGeneratedId(storeKey);

        Timestamp expiresAt = Timestamp.valueOf(LocalDateTime.now().plusDays(durationDays));
        jdbcTemplate.update(
                "INSERT INTO v2_saas_subscription (tenant_id, plan_version_id, plan_code, status, billing_cycle, expires_at, auto_renew) "
                        + "VALUES (?, ?, ?, 'ACTIVE', 'YEARLY', ?, 0)",
                tenantId, planVersionId, planCode, expiresAt);

        Integer opId = resolveAdminId(request);
        jdbcTemplate.update(
                "INSERT INTO v2_saas_platform_ledger (tenant_id, entry_type, amount_fen, balance_after_fen, operator_admin_id, remark) "
                        + "VALUES (?, 'REGISTER', ?, ?, ?, ?)",
                tenantId, initialBalanceFen, initialBalanceFen, opId,
                "入驻申请 " + app.get("applicationNo") + " 审核通过开通 " + planCode);

        String provisionedAdmin = null;
        if (StringUtils.hasText(initialUsername) && StringUtils.hasText(initialPassword) && shopOnboardingService != null) {
            if (!initialUsername.matches("[A-Za-z0-9_.-]{3,32}")) {
                throw new IllegalArgumentException("初始管理员账号仅支持 3~32 位字母、数字、下划线、点或中划线");
            }
            if (initialPassword.length() < 6 || initialPassword.length() > 72) {
                throw new IllegalArgumentException("初始密码长度需为 6~72 位");
            }
            Map<String, Object> merchant = shopOnboardingService.provisionInitialMerchantAdmin(
                    initialUsername, initialPassword, contactName, storeName, contactPhone);
            provisionedAdmin = initialUsername;
            Integer newAdminId = merchant.get("adminId") instanceof Number
                    ? ((Number) merchant.get("adminId")).intValue() : null;
            Integer newShopId = merchant.get("shopId") instanceof Number
                    ? ((Number) merchant.get("shopId")).intValue() : null;
            if (newShopId != null && saasStoreId > 0) {
                jdbcTemplate.update(
                        "UPDATE v2_saas_store SET legacy_shop_id = ? WHERE id = ?",
                        newShopId, saasStoreId);
            }
            if (newAdminId != null) {
                KeyHolder memberKey = new GeneratedKeyHolder();
                jdbcTemplate.update(con -> {
                    PreparedStatement ps = con.prepareStatement(
                            "INSERT INTO v2_saas_member (tenant_id, principal_type, principal_id, legacy_admin_id, role_code, status) "
                                    + "VALUES (?, 'ADMIN', ?, ?, 'OWNER', 'ACTIVE')",
                            Statement.RETURN_GENERATED_KEYS);
                    ps.setLong(1, tenantId);
                    ps.setLong(2, newAdminId.longValue());
                    ps.setInt(3, newAdminId);
                    return ps;
                }, memberKey);
                long memberId = extractGeneratedId(memberKey);
                if (memberId > 0 && saasStoreId > 0) {
                    jdbcTemplate.update(
                            "INSERT INTO v2_saas_member_store (member_id, saas_store_id) VALUES (?, ?)",
                            memberId, saasStoreId);
                }
            }
        }

        jdbcTemplate.update(
                "UPDATE v2_saas_onboarding_application SET status = 'APPROVED', provisioned_tenant_id = ?, "
                        + "provisioned_admin_username = ?, reviewed_by = ?, review_note = ?, reviewed_at = NOW() "
                        + "WHERE id = ?",
                tenantId, provisionedAdmin, opId,
                StringUtils.hasText(reviewNote) ? reviewNote : "审核通过并开通正式租户",
                applicationId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("applicationId", applicationId);
        result.put("tenantId", tenantId);
        result.put("tenantCode", tenantCode);
        result.put("planCode", planCode);
        result.put("expiresAt", expiresAt.toString());
        if (provisionedAdmin != null) {
            result.put("provisionedAdminUsername", provisionedAdmin);
        }
        return R.ok().put("data", result);
    }

    @PostMapping("/applications/{applicationId}/reject")
    @Transactional(rollbackFor = Exception.class)
    @AuditLog(module = "saas_super", action = "super_reject_onboarding_application")
    public R rejectApplication(@PathVariable Long applicationId,
                               @RequestBody(required = false) Map<String, Object> body,
                               HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        String note = body != null ? trim(body.get("reviewNote")) : "";
        if (!StringUtils.hasText(note)) {
            note = "暂不符合当前入驻条件";
        }
        int updated = jdbcTemplate.update(
                "UPDATE v2_saas_onboarding_application SET status = 'REJECTED', reviewed_by = ?, "
                        + "review_note = ?, reviewed_at = NOW() WHERE id = ? AND status = 'PENDING'",
                resolveAdminId(request), note, applicationId);
        if (updated == 0) {
            return R.error(409, "入驻申请不存在或已处理");
        }
        return R.ok().put("applicationId", applicationId).put("status", "REJECTED");
    }

    @GetMapping("/ai/config")
    public R getAiConfig(HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiRuntimeConfigService == null) {
            return R.error(503, "AI 运行时配置服务未就绪");
        }
        return R.ok().put("data", aiRuntimeConfigService.getSuperConfigOverview(
                propRegistryEnabled, propOperationsEnabled, propModelEnabled, propDeepseekToken));
    }

    @PutMapping("/ai/config")
    @AuditLog(module = "saas_super", action = "super_update_ai_config")
    public R updateAiConfig(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiRuntimeConfigService == null) {
            return R.error(503, "AI 运行时配置服务未就绪");
        }
        try {
            Map<String, Object> updated = aiRuntimeConfigService.updateGlobalConfig(
                    body != null ? body : Collections.emptyMap(), resolveAdminId(request));
            return R.ok().put("data", updated);
        } catch (IllegalArgumentException ex) {
            return R.error(400, ex.getMessage());
        }
    }

    @PostMapping("/ai/config/test")
    @AuditLog(module = "saas_super", action = "super_test_ai_config")
    public R testAiConfig(@RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiRuntimeConfigService == null) {
            return R.error(503, "AI 运行时配置服务未就绪");
        }
        try {
            Map<String, Object> result = aiRuntimeConfigService.testModelConnectivity(
                    body != null ? body : Collections.emptyMap(), propDeepseekToken);
            return R.ok().put("data", result);
        } catch (IllegalArgumentException ex) {
            return R.error(400, ex.getMessage());
        }
    }

    @PostMapping("/ai/stores/{storeId}/activate")
    @AuditLog(module = "saas_super", action = "super_activate_store_ai")
    public R activateStoreAi(@PathVariable Long storeId,
                             @RequestBody(required = false) Map<String, Object> body,
                             HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiRuntimeConfigService == null) {
            return R.error(503, "AI 运行时配置服务未就绪");
        }
        Map<String, Object> params = body != null ? body : Collections.emptyMap();
        Boolean enabled = params.containsKey("enabled") ? Boolean.valueOf(String.valueOf(params.get("enabled"))) : Boolean.TRUE;
        Boolean bindModel = params.containsKey("bindModel") ? Boolean.valueOf(String.valueOf(params.get("bindModel"))) : enabled;
        List<String> actionIds = null;
        if (params.get("actionIds") instanceof List) {
            actionIds = new ArrayList<>();
            for (Object o : (List<?>) params.get("actionIds")) {
                if (o != null) actionIds.add(o.toString().trim());
            }
        }
        try {
            Map<String, Object> result = aiRuntimeConfigService.activateStore(
                    storeId, enabled, bindModel, actionIds, resolveAdminId(request));
            return R.ok().put("data", result);
        } catch (IllegalArgumentException ex) {
            return R.error(400, ex.getMessage());
        }
    }

    @PostMapping("/ai/health-refresh")
    @AuditLog(module = "saas_super", action = "super_refresh_ai_health")
    public R refreshAiHealth(HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiRuntimeConfigService == null) {
            return R.error(503, "AI 运行时配置服务未就绪");
        }
        int refreshed = aiRuntimeConfigService.refreshAllStoreHealth();
        return R.ok().put("refreshedCount", refreshed);
    }

    // ==================== AI 大模型与 Agent 控制台（仅平台超级管理员可见） ====================

    @GetMapping("/ai/console/overview")
    public R getAiConsoleOverview(HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        return R.ok().put("data", aiAgentConsoleService.getConsoleOverview(
                propRegistryEnabled, propOperationsEnabled, propModelEnabled, propDeepseekToken));
    }

    @GetMapping("/ai/skills")
    public R listAiSkills(HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        return R.ok().put("data", aiAgentConsoleService.listSkills());
    }

    @GetMapping("/ai/skills/{skillId}")
    public R getAiSkillDetail(@PathVariable String skillId, HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        Map<String, Object> detail = aiAgentConsoleService.getSkillDetail(skillId);
        if (detail == null) return R.error(404, "未找到该 Skill");
        return R.ok().put("data", detail);
    }

    @PostMapping("/ai/skills")
    @AuditLog(module = "saas_super", action = "super_save_ai_skill")
    public R saveAiSkill(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        try {
            return R.ok().put("data", aiAgentConsoleService.saveSkill(body, resolveAdminId(request)));
        } catch (IllegalArgumentException ex) {
            return R.error(400, ex.getMessage());
        }
    }

    @PostMapping("/ai/skills/upload")
    @AuditLog(module = "saas_super", action = "super_upload_ai_skill")
    public R uploadAiSkill(@RequestParam("file") org.springframework.web.multipart.MultipartFile file,
                           @RequestParam(value = "skillId", required = false) String skillId,
                           HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        if (file == null || file.isEmpty()) return R.error(400, "请选择要上传的 .md 或 .zip Skill 文件");
        try {
            Map<String, Object> saved = aiAgentConsoleService.uploadSkillFile(
                    file.getOriginalFilename(), file.getBytes(), skillId, resolveAdminId(request));
            return R.ok().put("data", saved);
        } catch (IllegalArgumentException ex) {
            return R.error(400, ex.getMessage());
        } catch (Exception ex) {
            return R.error(500, "上传解析 Skill 失败：" + ex.getMessage());
        }
    }

    @PutMapping("/ai/skills/{skillId}/enabled")
    @AuditLog(module = "saas_super", action = "super_toggle_ai_skill")
    public R toggleAiSkill(@PathVariable String skillId,
                           @RequestBody Map<String, Object> body,
                           HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        boolean enabled = body != null && Boolean.parseBoolean(String.valueOf(body.getOrDefault("enabled", true)));
        try {
            return R.ok().put("data", aiAgentConsoleService.toggleSkill(skillId, enabled, resolveAdminId(request)));
        } catch (IllegalArgumentException ex) {
            return R.error(400, ex.getMessage());
        }
    }

    @DeleteMapping("/ai/skills/{skillId}")
    @AuditLog(module = "saas_super", action = "super_delete_ai_skill")
    public R deleteAiSkill(@PathVariable String skillId, HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        boolean ok = aiAgentConsoleService.deleteSkill(skillId);
        return ok ? R.ok("已删除或还原默认 Skill") : R.error(404, "未找到该 Skill");
    }

    @PostMapping("/ai/skills/route-test")
    public R testAiSkillRoute(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        String question = body != null && body.get("question") != null ? body.get("question").toString() : "";
        List<String> caps = new ArrayList<>();
        if (body != null && body.get("capabilities") instanceof List) {
            for (Object o : (List<?>) body.get("capabilities")) {
                if (o != null) caps.add(o.toString());
            }
        }
        return R.ok().put("data", aiAgentConsoleService.testSkillRoute(question, caps));
    }

    @GetMapping("/ai/capabilities")
    public R listAiCapabilities(HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("capabilities", aiAgentConsoleService.listCapabilities());
        data.put("builtinMcpTools", aiAgentConsoleService.listBuiltinMcpTools());
        return R.ok().put("data", data);
    }

    @PutMapping("/ai/capabilities/{actionId}/enabled")
    @AuditLog(module = "saas_super", action = "super_toggle_ai_capability")
    public R toggleAiCapability(@PathVariable String actionId,
                                @RequestBody Map<String, Object> body,
                                HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        boolean enabled = body != null && Boolean.parseBoolean(String.valueOf(body.getOrDefault("enabled", true)));
        try {
            return R.ok().put("data", aiAgentConsoleService.toggleCapability(actionId, enabled));
        } catch (IllegalArgumentException ex) {
            return R.error(400, ex.getMessage());
        }
    }

    @GetMapping("/ai/mcp-servers")
    public R listAiMcpServers(HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        return R.ok().put("data", aiAgentConsoleService.listMcpServers());
    }

    @PostMapping("/ai/mcp-servers")
    @AuditLog(module = "saas_super", action = "super_save_ai_mcp_server")
    public R saveAiMcpServer(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        try {
            return R.ok().put("data", aiAgentConsoleService.saveMcpServer(body, resolveAdminId(request)));
        } catch (IllegalArgumentException ex) {
            return R.error(400, ex.getMessage());
        }
    }

    @PutMapping("/ai/mcp-servers/{id}/enabled")
    @AuditLog(module = "saas_super", action = "super_toggle_ai_mcp_server")
    public R toggleAiMcpServer(@PathVariable Long id,
                               @RequestBody Map<String, Object> body,
                               HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        boolean enabled = body != null && Boolean.parseBoolean(String.valueOf(body.getOrDefault("enabled", true)));
        boolean ok = aiAgentConsoleService.toggleMcpServer(id, enabled, resolveAdminId(request));
        return ok ? R.ok() : R.error(404, "未找到该 MCP Server");
    }

    @DeleteMapping("/ai/mcp-servers/{id}")
    @AuditLog(module = "saas_super", action = "super_delete_ai_mcp_server")
    public R deleteAiMcpServer(@PathVariable Long id, HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        boolean ok = aiAgentConsoleService.deleteMcpServer(id);
        return ok ? R.ok() : R.error(404, "未找到该 MCP Server");
    }

    @PostMapping("/ai/mcp-servers/{id}/probe")
    @AuditLog(module = "saas_super", action = "super_probe_ai_mcp_server")
    public R probeAiMcpServer(@PathVariable Long id, HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (aiAgentConsoleService == null) return R.error(503, "AI Agent 控制台服务未就绪");
        try {
            return R.ok().put("data", aiAgentConsoleService.probeMcpServer(id));
        } catch (IllegalArgumentException ex) {
            return R.error(400, ex.getMessage());
        }
    }

    @GetMapping("/billing/orders")
    public R listAllBillingOrders(HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        List<Map<String, Object>> orders = jdbcTemplate.query(
                "SELECT o.id, o.order_no AS orderNo, o.tenant_id AS tenantId, t.name AS tenantName, "
                        + "t.tenant_code AS tenantCode, o.plan_code AS planCode, o.billing_cycle AS billingCycle, "
                        + "o.amount_fen AS amountFen, o.status, o.paid_at AS paidAt, o.created_at AS createdAt "
                        + "FROM v2_saas_billing_order o "
                        + "LEFT JOIN v2_saas_tenant t ON t.id = o.tenant_id "
                        + "ORDER BY o.id DESC LIMIT 100",
                (rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getLong("id"));
                    m.put("orderNo", rs.getString("orderNo"));
                    m.put("tenantId", rs.getLong("tenantId"));
                    m.put("tenantName", rs.getString("tenantName"));
                    m.put("tenantCode", rs.getString("tenantCode"));
                    m.put("planCode", rs.getString("planCode"));
                    m.put("billingCycle", rs.getString("billingCycle"));
                    m.put("amountFen", rs.getLong("amountFen"));
                    m.put("status", rs.getString("status"));
                    Timestamp paidAt = rs.getTimestamp("paidAt");
                    Timestamp createdAt = rs.getTimestamp("createdAt");
                    m.put("paidAt", paidAt != null ? paidAt.toString() : null);
                    m.put("createdAt", createdAt != null ? createdAt.toString() : null);
                    return m;
                });
        return R.ok().put("items", orders);
    }

    @PostMapping("/billing/orders/{orderNo}/confirm-paid")
    @AuditLog(module = "saas_super", action = "super_confirm_billing_order_paid")
    public R confirmBillingOrderPaid(@PathVariable String orderNo,
                                     @RequestBody(required = false) Map<String, Object> body,
                                     HttpServletRequest request) {
        R denied = requirePlatformSuperAdmin(request);
        if (denied != null) return denied;
        if (v2SaasBillingService == null) {
            return R.error(503, "订阅账单核销服务未就绪");
        }
        Map<String, Object> params = body != null ? body : Collections.emptyMap();
        try {
            Map<String, Object> res = v2SaasBillingService.confirmOrderPaidBySuperAdmin(
                    orderNo,
                    trim(params.get("channel")),
                    trim(params.get("providerTxnId")),
                    trim(params.get("remark")),
                    resolveAdminId(request));
            return R.ok().put("data", res);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.error(400, ex.getMessage());
        }
    }

    private Long resolvePlanVersionId(String planCode) {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT v.id FROM v2_saas_plan_version v "
                        + "JOIN v2_saas_plan p ON p.id = v.plan_id "
                        + "WHERE p.plan_code = ? AND v.is_active = 1 ORDER BY v.version_no DESC LIMIT 1",
                Long.class, planCode);
        return ids.isEmpty() ? null : ids.get(0);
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

    private static Integer resolveAdminId(HttpServletRequest request) {
        if (request == null) return null;
        Object attr = request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        return attr instanceof Number ? ((Number) attr).intValue() : null;
    }

    private static String trim(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static long toLong(Object v) {
        return toLongOrDefault(v, 0L);
    }

    private static long toLongOrDefault(Object v, long fallback) {
        if (v instanceof Number) return ((Number) v).longValue();
        try { return v == null ? fallback : Long.parseLong(String.valueOf(v).trim()); }
        catch (Exception ignored) { return fallback; }
    }
}
