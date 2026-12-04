package com.lanf.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.Admin;
import com.lanf.entity.AdminRole;
import com.lanf.entity.AdminShop;
import com.lanf.entity.R;
import com.lanf.entity.Role;
import com.lanf.entity.Shop;
import com.lanf.entity.Table;
import com.lanf.mapper.AdminRoleMapper;
import com.lanf.mapper.AdminShopMapper;
import com.lanf.mapper.RoleMapper;
import com.lanf.mapper.TableMapper;
import com.lanf.notify.service.ShopNotificationConfigService;
import com.lanf.util.AdminPasswordUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import javax.servlet.http.HttpServletRequest;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Date;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 首次使用收银系统引导服务：
 * 1. 查询系统初始化状态（是否已有管理员与门店）
 * 2. 自助注册管理员账号并同步创建/初始化第一家门店
 * 3. 已登录管理员在无门店或扩店时一键初始化门店（含绑定归属、KDS权威配置、超时通知配置及默认桌台）
 */
@Service
public class ShopOnboardingService {

    private static final Logger log = LoggerFactory.getLogger(ShopOnboardingService.class);
    private static final int DEFAULT_INITIAL_TABLE_COUNT = 6;
    private static final int MAX_INITIAL_TABLE_COUNT = 50;
    private static final long CAPTCHA_TTL_MS = 5 * 60 * 1000L;
    private static final int MAX_CAPTCHA_ENTRIES = 2048;
    private static final long RATE_LIMIT_WINDOW_MS = 60 * 60 * 1000L;
    private static final int MAX_PUBLIC_OPS_PER_HOUR = 8;
    private static final int TRIAL_DURATION_DAYS = 14;

    private final ConcurrentHashMap<String, CaptchaChallenge> captchaStore = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Deque<Long>> rateLimitStore = new ConcurrentHashMap<>();

    @Autowired
    private IAdminService adminService;
    @Autowired
    private IShopService shopService;
    @Autowired
    private IAdminShopAccessService adminShopAccessService;
    @Autowired
    private AdminJwtLoginService adminJwtLoginService;
    @Autowired
    private RoleMapper roleMapper;
    @Autowired
    private AdminRoleMapper adminRoleMapper;
    @Autowired
    private AdminShopMapper adminShopMapper;
    @Autowired
    private TableMapper tableMapper;

    @Autowired(required = false)
    private ShopNotificationConfigService shopNotificationConfigService;
    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    @Value("${opendine.onboarding.allow-public-register:true}")
    private boolean allowPublicRegister = true;

    public Map<String, Object> getOnboardingStatus() {
        long adminCount = adminService.count();
        long shopCount = shopService.count(new QueryWrapper<Shop>().eq("status", 1));
        boolean hasAdmin = adminCount > 0;
        boolean hasShop = shopCount > 0;

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("hasAdmin", hasAdmin);
        data.put("hasShop", hasShop);
        data.put("needsBootstrap", !hasAdmin || !hasShop);
        data.put("allowPublicRegister", !hasAdmin || allowPublicRegister);
        data.put("trialDurationDays", TRIAL_DURATION_DAYS);
        data.put("requiresCaptcha", hasAdmin);
        return data;
    }

    /**
     * 生成公开入驻/试用注册使用的轻量算术防刷验证码（5 分钟有效、一次性消费）。
     */
    public Map<String, Object> createCaptcha() {
        long now = System.currentTimeMillis();
        if (captchaStore.size() >= MAX_CAPTCHA_ENTRIES) {
            captchaStore.entrySet().removeIf(e -> e.getValue().expiresAtMs <= now);
        }
        int a = ThreadLocalRandom.current().nextInt(6, 29);
        int b = ThreadLocalRandom.current().nextInt(3, 19);
        boolean add = ThreadLocalRandom.current().nextBoolean();
        int answer = add ? (a + b) : (a - b);
        String question = add ? (a + " + " + b + " = ?") : (a + " - " + b + " = ?");
        String captchaId = UUID.randomUUID().toString().replace("-", "");
        captchaStore.put(captchaId, new CaptchaChallenge(String.valueOf(answer), now + CAPTCHA_TTL_MS));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("captchaId", captchaId);
        result.put("question", question);
        result.put("expiresInSeconds", (int) (CAPTCHA_TTL_MS / 1000L));
        return result;
    }

    /**
     * 校验并消费一次性验证码。
     */
    boolean verifyAndConsumeCaptcha(String captchaId, String captchaAnswer) {
        if (!StringUtils.hasText(captchaId) || !StringUtils.hasText(captchaAnswer)) {
            return false;
        }
        CaptchaChallenge challenge = captchaStore.remove(captchaId.trim());
        if (challenge == null || challenge.expiresAtMs < System.currentTimeMillis()) {
            return false;
        }
        return challenge.answer.equals(captchaAnswer.trim());
    }

    private boolean checkRateLimit(String clientIp, String bucket) {
        String key = bucket + ":" + (StringUtils.hasText(clientIp) ? clientIp : "unknown");
        long now = System.currentTimeMillis();
        Deque<Long> deque = rateLimitStore.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (deque) {
            while (!deque.isEmpty() && now - deque.peekFirst() > RATE_LIMIT_WINDOW_MS) {
                deque.pollFirst();
            }
            if (deque.size() >= MAX_PUBLIC_OPS_PER_HOUR) {
                return false;
            }
            deque.addLast(now);
            return true;
        }
    }

    private static String extractClientIp(HttpServletRequest request) {
        if (request == null) return "local";
        String xff = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(xff)) {
            int comma = xff.indexOf(',');
            return (comma > 0 ? xff.substring(0, comma) : xff).trim();
        }
        return StringUtils.hasText(request.getRemoteAddr()) ? request.getRemoteAddr() : "unknown";
    }

    /**
     * 公开提交企业入驻/定制演示申请（写入 v2_saas_onboarding_application，供超管审核开通）。
     */
    @Transactional(rollbackFor = Exception.class)
    public R submitApplication(Map<String, Object> body, HttpServletRequest request) {
        if (body == null) {
            return R.error(400, "请求参数不能为空");
        }
        String clientIp = extractClientIp(request);
        if (!checkRateLimit(clientIp, "apply")) {
            return R.error(429, "提交过于频繁，请稍后再试");
        }

        String captchaId = firstNonBlank(body.get("captchaId"), body.get("captcha_id"));
        String captchaAnswer = firstNonBlank(body.get("captchaAnswer"), body.get("captcha_answer"));
        if (!verifyAndConsumeCaptcha(captchaId, captchaAnswer)) {
            return R.error(400, "人机验证码错误或已过期，请刷新后重试");
        }

        String brandName = firstNonBlank(body.get("brandName"), body.get("brand_name"), body.get("name"));
        String contactName = firstNonBlank(body.get("contactName"), body.get("contact_name"));
        String contactPhone = firstNonBlank(body.get("contactPhone"), body.get("contact_phone"), body.get("phone"));
        String storeCountRange = firstNonBlank(body.get("storeCountRange"), body.get("store_count_range"));
        String businessType = firstNonBlank(body.get("businessType"), body.get("business_type"));
        String city = firstNonBlank(body.get("city"));
        String remark = firstNonBlank(body.get("remark"));

        if (!StringUtils.hasText(brandName) || brandName.length() > 128) {
            return R.error(400, "品牌/商户名称不能为空且不超过 128 个字符");
        }
        if (!StringUtils.hasText(contactName) || contactName.length() > 64) {
            return R.error(400, "联系人姓名不能为空且不超过 64 个字符");
        }
        if (!StringUtils.hasText(contactPhone) || !contactPhone.matches("[0-9+\\- ]{7,24}")) {
            return R.error(400, "请输入有效的联系电话");
        }
        if (!StringUtils.hasText(storeCountRange)) storeCountRange = "1-3家";
        if (!StringUtils.hasText(businessType)) businessType = "正餐/烧烤";
        if (city == null) city = "";
        if (remark == null) remark = "";
        if (remark.length() > 512) {
            remark = remark.substring(0, 512);
        }

        String appNo = "APP-"
                + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + "-"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase(Locale.ROOT);

        if (jdbcTemplate != null) {
            jdbcTemplate.update(
                    "INSERT INTO v2_saas_onboarding_application "
                            + "(application_no, brand_name, contact_name, contact_phone, store_count_range, business_type, city, remark, status, source_ip) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?)",
                    appNo, brandName, contactName, contactPhone, storeCountRange, businessType, city, remark, clientIp);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applicationNo", appNo);
        data.put("status", "PENDING");
        data.put("brandName", brandName);
        data.put("message", "入驻申请已提交，平台顾问将在 1 个工作日内审核并为您开通正式租户");
        return R.ok(data);
    }

    /**
     * 首次使用注册管理员账号并初始化门店，完成后直接签发登录 JWT 与会话上下文。
     */
    @Transactional(rollbackFor = Exception.class)
    public R registerAndInitShop(Map<String, Object> body, HttpServletRequest request) {
        if (body == null) {
            return R.error(400, "请求参数不能为空");
        }
        long existingAdminCount = adminService.count();
        if (existingAdminCount > 0 && !allowPublicRegister) {
            return R.error(403, "系统已完成初始化且未开放自助注册，请联系超级管理员创建账号");
        }
        if (existingAdminCount > 0) {
            String clientIp = extractClientIp(request);
            if (!checkRateLimit(clientIp, "register")) {
                return R.error(429, "注册过于频繁，请稍后再试");
            }
            String captchaId = firstNonBlank(body.get("captchaId"), body.get("captcha_id"));
            String captchaAnswer = firstNonBlank(body.get("captchaAnswer"), body.get("captcha_answer"));
            if (!verifyAndConsumeCaptcha(captchaId, captchaAnswer)) {
                return R.error(400, "人机验证码错误或已过期，请刷新后重试");
            }
        }

        String phone = firstNonBlank(body.get("phone"), body.get("mobile"), body.get("contactPhone"), body.get("contact_phone"));
        String username = firstNonBlank(body.get("username"), body.get("userName"), body.get("workNo"), body.get("work_no"), phone);
        String password = body.get("password") != null ? body.get("password").toString() : null;
        String realName = firstNonBlank(body.get("realName"), body.get("real_name"));
        String shopName = firstNonBlank(body.get("shopName"), body.get("shop_name"), body.get("name"));

        boolean phonePrimary = existingAdminCount > 0 && StringUtils.hasText(phone)
                && (phone.equals(username) || !StringUtils.hasText(firstNonBlank(body.get("username"), body.get("userName"), body.get("workNo"), body.get("work_no"))));
        if (phonePrimary) {
            String normalizedPhone = phone.replaceAll("[\\s\\-]", "");
            if (!normalizedPhone.matches("1[3-9]\\d{9}")) {
                return R.error(400, "请输入有效的 11 位中国大陆手机号");
            }
            username = normalizedPhone;
            phone = normalizedPhone;
        } else {
            if (!StringUtils.hasText(username)) {
                return R.error(400, "请输入登录手机号或账号");
            }
            if (!username.matches("[A-Za-z0-9_.-]{3,32}")) {
                return R.error(400, "账号/工号仅支持 3~32 位字母、数字、下划线、点或中划线");
            }
        }
        if (!StringUtils.hasText(password) || !password.equals(password.trim())
                || password.length() < 6 || password.length() > 72) {
            return R.error(400, "密码长度需为 6~72 位且首尾不能包含空格");
        }
        if (!StringUtils.hasText(shopName) || shopName.length() > 64) {
            return R.error(400, "门店名称不能为空且不超过 64 个字符");
        }

        long duplicateCount = adminService.count(new QueryWrapper<Admin>()
                .eq("userName", username)
                .or()
                .eq("work_no", username));
        if (duplicateCount > 0) {
            return R.error(400, phonePrimary
                    ? "该手机号已注册，请直接返回「账号登录」"
                    : "账号或工号已存在，请直接登录或更换账号");
        }

        boolean isFirstAdmin = existingAdminCount == 0;
        Date now = new Date();
        Admin admin = new Admin();
        admin.setUserName(username);
        admin.setWorkNo(username);
        admin.setRealName(StringUtils.hasText(realName) ? realName : username);
        admin.setJobTitle(isFirstAdmin ? "创始人" : "店长");
        admin.setPassword(AdminPasswordUtil.encode(password));
        admin.setAccountStatus(Admin.STATUS_ACTIVE);
        admin.setPermissionVersion(1L);
        admin.setTokenVersion(0);
        admin.setFailedLoginCount(0);
        admin.setPasswordChangedAt(now);
        admin.setLastLoginAt(now);
        if (request != null) {
            String ip = request.getHeader("X-Forwarded-For");
            if (!StringUtils.hasText(ip)) {
                ip = request.getRemoteAddr();
            }
            admin.setLastLoginIp(ip);
        }
        adminService.save(admin);

        // 首位管理员授予 super_admin（平台超管），后续自助注册 SaaS 商户授予 tenant_owner（租户超管，拥有本租户全量业务权限且隔离在自有门店）
        assignInitialRole(admin.getId(), isFirstAdmin);

        ShopInitResult shopResult = initializeShopInternal(admin.getId(), body, shopName);
        Map<String, Object> trialTenant = null;
        if (!isFirstAdmin) {
            trialTenant = provisionTrialSaasTenant(shopName, admin.getId(), shopResult.shop.getId(), username);
        }
        Map<String, Object> loginPayload = adminJwtLoginService.buildLoginPayload(admin);
        loginPayload.put("initializedShop", toShopSummaryMap(shopResult.shop));
        loginPayload.put("initializedTables", shopResult.initializedTables);
        if (trialTenant != null) {
            loginPayload.put("trialTenant", trialTenant);
        }
        return R.ok(loginPayload);
    }

    /**
     * 为公开自助注册的商户自动建档 14 天 SaaS 试用租户（v2_saas_tenant / v2_saas_store / v2_saas_subscription / ledger）。
     */
    private Map<String, Object> provisionTrialSaasTenant(
            String brandName, Integer adminId, Integer legacyShopId, String username) {
        if (jdbcTemplate == null) {
            return null;
        }
        try {
            List<Map<String, Object>> planRows = jdbcTemplate.queryForList(
                    "SELECT p.plan_code AS planCode, v.id AS planVersionId "
                            + "FROM v2_saas_plan_version v "
                            + "JOIN v2_saas_plan p ON p.id = v.plan_id "
                            + "WHERE p.plan_code IN ('TRIAL', 'FREE') AND v.is_active = 1 "
                            + "ORDER BY CASE WHEN p.plan_code = 'TRIAL' THEN 0 ELSE 1 END, v.version_no DESC LIMIT 1");
            if (planRows.isEmpty()) {
                return null;
            }
            String planCode = String.valueOf(planRows.get(0).get("planCode"));
            long planVersionId = ((Number) planRows.get(0).get("planVersionId")).longValue();
            String tenantCode = "TRIAL-"
                    + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
            KeyHolder tenantKey = new GeneratedKeyHolder();
            jdbcTemplate.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO v2_saas_tenant (tenant_code, name, status, platform_balance_fen) VALUES (?, ?, 'ACTIVE', 0)",
                        Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, tenantCode);
                ps.setString(2, brandName);
                return ps;
            }, tenantKey);
            long tenantId = extractGeneratedId(tenantKey);
            if (tenantId <= 0) {
                return null;
            }
            KeyHolder storeKey = new GeneratedKeyHolder();
            jdbcTemplate.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO v2_saas_store (tenant_id, legacy_shop_id, name, source_mode, timezone, settle_time, status) "
                                + "VALUES (?, ?, ?, 'POS', 'Asia/Shanghai', '04:00', 'ACTIVE')",
                        Statement.RETURN_GENERATED_KEYS);
                ps.setLong(1, tenantId);
                if (legacyShopId != null) {
                    ps.setInt(2, legacyShopId);
                } else {
                    ps.setNull(2, java.sql.Types.INTEGER);
                }
                ps.setString(3, brandName);
                return ps;
            }, storeKey);
            long saasStoreId = extractGeneratedId(storeKey);

            if (adminId != null) {
                KeyHolder memberKey = new GeneratedKeyHolder();
                jdbcTemplate.update(con -> {
                    PreparedStatement ps = con.prepareStatement(
                            "INSERT INTO v2_saas_member (tenant_id, principal_type, principal_id, legacy_admin_id, role_code, status) "
                                    + "VALUES (?, 'ADMIN', ?, ?, 'OWNER', 'ACTIVE')",
                            Statement.RETURN_GENERATED_KEYS);
                    ps.setLong(1, tenantId);
                    ps.setLong(2, adminId.longValue());
                    ps.setInt(3, adminId);
                    return ps;
                }, memberKey);
                long memberId = extractGeneratedId(memberKey);
                if (memberId > 0 && saasStoreId > 0) {
                    jdbcTemplate.update(
                            "INSERT INTO v2_saas_member_store (member_id, saas_store_id) VALUES (?, ?)",
                            memberId, saasStoreId);
                }
            }

            Timestamp expiresAt = Timestamp.valueOf(LocalDateTime.now().plusDays(TRIAL_DURATION_DAYS));
            jdbcTemplate.update(
                    "INSERT INTO v2_saas_subscription (tenant_id, plan_version_id, plan_code, status, billing_cycle, expires_at, auto_renew) "
                            + "VALUES (?, ?, ?, 'TRIAL', 'MONTHLY', ?, 0)",
                    tenantId, planVersionId, planCode, expiresAt);
            jdbcTemplate.update(
                    "INSERT INTO v2_saas_platform_ledger (tenant_id, entry_type, amount_fen, balance_after_fen, operator_admin_id, remark) "
                            + "VALUES (?, 'TRIAL_REGISTER', 0, 0, ?, ?)",
                    tenantId, adminId, "公开自助注册 14 天试用（账号 " + username + "）");

            Map<String, Object> info = new LinkedHashMap<>();
            info.put("tenantId", tenantId);
            info.put("tenantCode", tenantCode);
            info.put("saasStoreId", saasStoreId);
            info.put("planCode", planCode);
            info.put("trialDays", TRIAL_DURATION_DAYS);
            info.put("expiresAt", expiresAt.toString());
            return info;
        } catch (Exception e) {
            log.warn("自助试用注册写入 SaaS 租户表跳过: brand={}, err={}", brandName, e.getMessage());
            return null;
        }
    }

    /**
     * 供超管审核企业入驻申请时复用：创建初始店长账号并初始化门店。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> provisionInitialMerchantAdmin(
            String username, String password, String realName, String shopName, String contactPhone) {
        long duplicateCount = adminService.count(new QueryWrapper<Admin>()
                .eq("userName", username)
                .or()
                .eq("work_no", username));
        if (duplicateCount > 0) {
            throw new IllegalArgumentException("初始管理员账号「" + username + "」已存在，请更换");
        }
        Date now = new Date();
        Admin admin = new Admin();
        admin.setUserName(username);
        admin.setWorkNo(username);
        admin.setRealName(StringUtils.hasText(realName) ? realName : username);
        admin.setJobTitle("店长");
        admin.setPassword(AdminPasswordUtil.encode(password));
        admin.setAccountStatus(Admin.STATUS_ACTIVE);
        admin.setPermissionVersion(1L);
        admin.setTokenVersion(0);
        admin.setFailedLoginCount(0);
        admin.setPasswordChangedAt(now);
        adminService.save(admin);

        assignInitialRole(admin.getId(), false);
        Map<String, Object> shopBody = new LinkedHashMap<>();
        shopBody.put("contactPhone", contactPhone);
        ShopInitResult shopResult = initializeShopInternal(admin.getId(), shopBody, shopName);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("adminId", admin.getId());
        out.put("username", username);
        out.put("shopId", shopResult.shop.getId());
        out.put("shopCode", shopResult.shop.getCode());
        return out;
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

    /**
     * 已登录管理员初始化门店（用于首次登录后名下无门店，或新增初始化新门店）。
     */
    @Transactional(rollbackFor = Exception.class)
    public R initShopForAdmin(Integer adminId, Map<String, Object> body) {
        if (adminId == null) {
            return R.error(401, "未登录或登录已过期");
        }
        if (body == null) {
            return R.error(400, "请求参数不能为空");
        }
        String shopName = firstNonBlank(body.get("shopName"), body.get("shop_name"), body.get("name"));
        if (!StringUtils.hasText(shopName) || shopName.length() > 64) {
            return R.error(400, "门店名称不能为空且不超过 64 个字符");
        }

        ShopInitResult shopResult = initializeShopInternal(adminId, body, shopName);
        bindNewShopToExistingSaasTenant(adminId, shopResult.shop);
        List<Shop> accessible = adminShopAccessService.listAccessibleShops(adminId);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("shop", toShopSummaryMap(shopResult.shop));
        data.put("shops", adminShopAccessService.toShopSummaries(accessible));
        data.put("initializedTables", shopResult.initializedTables);
        R res = R.ok("门店初始化成功");
        res.putAll(data);
        return res;
    }

    private void assignInitialRole(Integer adminId, boolean isFirstAdmin) {
        String targetCode = isFirstAdmin ? "super_admin" : "tenant_owner";
        Role role = roleMapper.selectOne(new QueryWrapper<Role>().eq("role_code", targetCode));
        if (role == null && !isFirstAdmin) {
            role = new Role();
            role.setRole_code("tenant_owner");
            role.setRole_name("租户超级管理员");
            role.setRemark("SaaS 租户创始人/老板：拥有本租户全量业务权限，严格隔离于本租户名下门店");
            role.setSort_order(1);
            role.setVersion(1);
            roleMapper.insert(role);
            if (jdbcTemplate != null && role.getId() != null) {
                try {
                    jdbcTemplate.update(
                            "INSERT IGNORE INTO t_role_permission(role_id, permission_id) "
                                    + "SELECT ?, p.id FROM t_permission p WHERE p.permission_code NOT IN ('platform:super')",
                            role.getId());
                } catch (Exception e) {
                    log.warn("初始化 tenant_owner 权限集跳过: err={}", e.getMessage());
                }
            }
        }
        if (role == null) {
            role = new Role();
            role.setRole_code(targetCode);
            role.setRole_name("超级管理员");
            role.setRemark("系统首位管理员");
            role.setSort_order(0);
            role.setVersion(1);
            roleMapper.insert(role);
        }

        AdminRole adminRole = new AdminRole();
        adminRole.setAdmin_id(adminId);
        adminRole.setRole_id(role.getId());
        adminRoleMapper.insert(adminRole);
    }

    /**
     * 租户超管在控制台通过 /admin/shop/init 扩店时，同步将该门店绑定到其所属 v2_saas_tenant 与 v2_saas_member_store。
     */
    private void bindNewShopToExistingSaasTenant(Integer adminId, Shop shop) {
        if (jdbcTemplate == null || adminId == null || shop == null || shop.getId() == null) {
            return;
        }
        try {
            List<Map<String, Object>> members = jdbcTemplate.queryForList(
                    "SELECT id, tenant_id FROM v2_saas_member WHERE legacy_admin_id = ? AND status = 'ACTIVE' ORDER BY id ASC LIMIT 1",
                    adminId);
            if (members.isEmpty()) {
                return;
            }
            long memberId = ((Number) members.get(0).get("id")).longValue();
            long tenantId = ((Number) members.get(0).get("tenant_id")).longValue();
            KeyHolder storeKey = new GeneratedKeyHolder();
            jdbcTemplate.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO v2_saas_store (tenant_id, legacy_shop_id, name, source_mode, timezone, settle_time, status) "
                                + "VALUES (?, ?, ?, 'POS', 'Asia/Shanghai', ?, 'ACTIVE')",
                        Statement.RETURN_GENERATED_KEYS);
                ps.setLong(1, tenantId);
                ps.setInt(2, shop.getId());
                ps.setString(3, shop.getName());
                ps.setString(4, StringUtils.hasText(shop.getSettle_time()) ? shop.getSettle_time() : "04:00");
                return ps;
            }, storeKey);
            long saasStoreId = extractGeneratedId(storeKey);
            if (saasStoreId > 0) {
                jdbcTemplate.update(
                        "INSERT IGNORE INTO v2_saas_member_store (member_id, saas_store_id) VALUES (?, ?)",
                        memberId, saasStoreId);
            }
        } catch (Exception e) {
            log.debug("扩店绑定 SaaS 租户跳过: adminId={}, shopId={}, err={}", adminId, shop.getId(), e.getMessage());
        }
    }

    private ShopInitResult initializeShopInternal(Integer adminId, Map<String, Object> body, String shopName) {
        String shopCode = firstNonBlank(body.get("shopCode"), body.get("shop_code"), body.get("code"));
        if (!StringUtils.hasText(shopCode)) {
            shopCode = generateUniqueShopCode();
        } else {
            shopCode = shopCode.trim().toUpperCase(Locale.ROOT);
            long exists = shopService.count(new QueryWrapper<Shop>().eq("code", shopCode));
            if (exists > 0) {
                throw new IllegalArgumentException("门店编码「" + shopCode + "」已存在，请更换");
            }
        }

        String address = firstNonBlank(body.get("address"), body.get("shopAddress"), body.get("shop_address"));
        String phone = firstNonBlank(body.get("contactPhone"), body.get("contact_phone"), body.get("phone"));
        String openTime = firstNonBlank(body.get("openTime"), body.get("open_time"));
        String closeTime = firstNonBlank(body.get("closeTime"), body.get("close_time"));
        if (!StringUtils.hasText(openTime)) openTime = "09:00";
        if (!StringUtils.hasText(closeTime)) closeTime = "22:00";

        int defaultTableCount = parseTableCount(firstNonNull(
                body.get("defaultTableCount"), body.get("default_table_count"), body.get("tableCount")));

        Date now = new Date();
        Shop shop = new Shop();
        shop.setName(shopName);
        shop.setCode(shopCode);
        shop.setAddress(address);
        shop.setContact_phone(phone);
        shop.setOpen_time(openTime);
        shop.setClose_time(closeTime);
        shop.setSettle_time("04:00");
        shop.setStatus(1);
        shop.setOrdering_open(1);
        shop.setOrdering_review(1);
        shop.setShift_required(1);
        shop.setSettle_required(1);
        shop.setSort_order(0);
        shop.setCreated_at(now);
        shop.setUpdated_at(now);
        shopService.save(shop);

        Integer shopId = shop.getId();

        AdminShop adminShop = new AdminShop();
        adminShop.setAdmin_id(adminId);
        adminShop.setShop_id(shopId);
        adminShopMapper.insert(adminShop);

        initKdsAuthority(shopId);
        initShopNotificationConfig(shopId, adminId);
        int initializedTables = initDefaultTables(shopId, defaultTableCount, now);

        return new ShopInitResult(shop, initializedTables);
    }

    private String generateUniqueShopCode() {
        long count = shopService.count();
        if (count == 0) {
            return "FIRST";
        }
        for (int i = 0; i < 8; i++) {
            String candidate = "SHOP" + UUID.randomUUID().toString().replace("-", "")
                    .substring(0, 6).toUpperCase(Locale.ROOT);
            if (shopService.count(new QueryWrapper<Shop>().eq("code", candidate)) == 0) {
                return candidate;
            }
        }
        return "SHOP" + System.currentTimeMillis();
    }

    private void initKdsAuthority(Integer shopId) {
        if (jdbcTemplate == null || shopId == null) {
            return;
        }
        try {
            jdbcTemplate.update(
                    "INSERT IGNORE INTO t_kds_shop_authority(shop_id, authority_mode, protocol_version) VALUES (?, 'cloud', 2)",
                    shopId);
        } catch (Exception e) {
            log.debug("初始化 t_kds_shop_authority 跳过（可能尚未建表）: shopId={}, err={}", shopId, e.getMessage());
        }
    }

    private void initShopNotificationConfig(Integer shopId, Integer adminId) {
        if (shopNotificationConfigService == null || shopId == null) {
            return;
        }
        try {
            shopNotificationConfigService.saveConfig(shopId, true, 15, 60, adminId);
        } catch (Exception e) {
            log.debug("初始化门店通知超时配置跳过: shopId={}, err={}", shopId, e.getMessage());
        }
    }

    private int initDefaultTables(Integer shopId, int count, Date now) {
        if (shopId == null || count <= 0) {
            return 0;
        }
        int created = 0;
        for (int i = 1; i <= count; i++) {
            Table table = new Table();
            table.setShop_id(shopId);
            table.setNumber(String.format("A%02d", i));
            table.setArea_code("hall");
            table.setArea_name("大厅散座");
            table.setStatus(0);
            table.setAmount(0.0);
            table.setOpen_time(now);
            tableMapper.insert(table);
            created++;
        }
        return created;
    }

    private static int parseTableCount(Object raw) {
        if (raw == null) {
            return DEFAULT_INITIAL_TABLE_COUNT;
        }
        int parsed;
        if (raw instanceof Number) {
            parsed = ((Number) raw).intValue();
        } else {
            try {
                parsed = Integer.parseInt(raw.toString().trim());
            } catch (NumberFormatException e) {
                return DEFAULT_INITIAL_TABLE_COUNT;
            }
        }
        return Math.max(0, Math.min(parsed, MAX_INITIAL_TABLE_COUNT));
    }

    private static Map<String, Object> toShopSummaryMap(Shop shop) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", shop.getId());
        map.put("name", shop.getName());
        map.put("code", shop.getCode());
        map.put("status", shop.getStatus());
        return map;
    }

    private static String firstNonBlank(Object... values) {
        for (Object value : values) {
            if (value != null) {
                String trimmed = value.toString().trim();
                if (!trimmed.isEmpty()) {
                    return trimmed;
                }
            }
        }
        return null;
    }

    private static Object firstNonNull(Object... values) {
        for (Object value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static final class CaptchaChallenge {
        final String answer;
        final long expiresAtMs;

        CaptchaChallenge(String answer, long expiresAtMs) {
            this.answer = answer;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private static final class ShopInitResult {
        final Shop shop;
        final int initializedTables;

        ShopInitResult(Shop shop, int initializedTables) {
            this.shop = shop;
            this.initializedTables = initializedTables;
        }
    }
}
