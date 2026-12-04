package com.lanf.saas.tenant.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.AdminShop;
import com.lanf.entity.Shop;
import com.lanf.mapper.AdminShopMapper;
import com.lanf.saas.tenant.entity.SaasMember;
import com.lanf.saas.tenant.entity.SaasMemberStore;
import com.lanf.saas.tenant.entity.SaasStore;
import com.lanf.saas.tenant.entity.SaasTenant;
import com.lanf.saas.tenant.mapper.SaasMemberMapper;
import com.lanf.saas.tenant.mapper.SaasMemberStoreMapper;
import com.lanf.saas.tenant.mapper.SaasStoreMapper;
import com.lanf.saas.tenant.mapper.SaasTenantMapper;
import com.lanf.service.IShopService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.Locale;
import java.util.UUID;

/**
 * SaaS 租户与门店初始化服务（T1-01）。
 * 支持纯导入门店（IMPORT_ONLY，不强制创建 t_shop）与 POS 门店（自动创建并绑定 legacy_shop_id）。
 */
@Service
public class SaasTenantProvisioningService {

    @Autowired
    private SaasTenantMapper saasTenantMapper;
    @Autowired
    private SaasStoreMapper saasStoreMapper;
    @Autowired
    private SaasMemberMapper saasMemberMapper;
    @Autowired
    private SaasMemberStoreMapper saasMemberStoreMapper;
    @Autowired
    private TenantContextResolver tenantContextResolver;
    @Autowired
    private IShopService shopService;
    @Autowired
    private AdminShopMapper adminShopMapper;
    @Autowired(required = false)
    private com.lanf.service.IAdminShopAccessService adminShopAccessService;
    @Autowired(required = false)
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @Transactional(rollbackFor = Exception.class)
    public SaasTenant createTenantForAdmin(Integer adminId, String tenantName) {
        if (adminId == null) {
            throw new TenantAccessDeniedException(401, "未登录");
        }
        SaasMember existing = tenantContextResolver.findActiveMemberByAdminId(adminId);
        if (existing != null) {
            return saasTenantMapper.selectById(existing.getTenant_id());
        }
        if (!StringUtils.hasText(tenantName)) {
            throw new IllegalArgumentException("商户名称不能为空");
        }

        Date now = new Date();
        SaasTenant tenant = new SaasTenant();
        tenant.setTenant_code("T" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT));
        tenant.setName(tenantName.trim());
        tenant.setStatus("ACTIVE");
        tenant.setCreated_at(now);
        tenant.setUpdated_at(now);
        saasTenantMapper.insert(tenant);

        SaasMember owner = new SaasMember();
        owner.setTenant_id(tenant.getId());
        owner.setPrincipal_type("ADMIN");
        owner.setPrincipal_id(adminId.longValue());
        owner.setLegacy_admin_id(adminId);
        owner.setRole_code(TenantContextResolver.ROLE_OWNER);
        owner.setStatus("ACTIVE");
        owner.setCreated_at(now);
        owner.setUpdated_at(now);
        saasMemberMapper.insert(owner);

        return tenant;
    }

    @Transactional(rollbackFor = Exception.class)
    public SaasStore createStoreForAdmin(Integer adminId,
                                         String storeName,
                                         String sourceMode,
                                         String timezone,
                                         String settleTime) {
        if (!StringUtils.hasText(storeName) || storeName.trim().length() > 128) {
            throw new IllegalArgumentException("门店名称不能为空且不超过 128 个字符");
        }
        SaasMember member = tenantContextResolver.findActiveMemberByAdminId(adminId);
        if (member == null) {
            throw new TenantAccessDeniedException(4003, "当前账号尚未归属 SaaS 商户");
        }
        if (!TenantContextResolver.ROLE_OWNER.equalsIgnoreCase(member.getRole_code())
                && !"MANAGER".equalsIgnoreCase(member.getRole_code())) {
            throw new TenantAccessDeniedException(4003, "仅商户所有者或店长可创建门店");
        }

        String normalizedMode = normalizeSourceMode(sourceMode);
        String normalizedTz = StringUtils.hasText(timezone) ? timezone.trim() : "Asia/Shanghai";
        String normalizedSettle = StringUtils.hasText(settleTime) ? settleTime.trim() : "06:00";

        Date now = new Date();
        Integer legacyShopId = null;
        if (!"IMPORT_ONLY".equals(normalizedMode)) {
            Shop shop = new Shop();
            shop.setName(storeName.trim());
            shop.setCode("S" + UUID.randomUUID().toString().replace("-", "").substring(0, 7).toUpperCase(Locale.ROOT));
            shop.setOpen_time("09:00");
            shop.setClose_time("22:00");
            shop.setSettle_time(normalizedSettle);
            shop.setStatus(1);
            shop.setOrdering_open(1);
            shop.setOrdering_review(1);
            shop.setShift_required(1);
            shop.setSettle_required(1);
            shop.setSort_order(0);
            shop.setCreated_at(now);
            shop.setUpdated_at(now);
            shopService.save(shop);
            legacyShopId = shop.getId();

            AdminShop adminShop = new AdminShop();
            adminShop.setAdmin_id(adminId);
            adminShop.setShop_id(legacyShopId);
            adminShopMapper.insert(adminShop);
        }

        SaasStore store = new SaasStore();
        store.setTenant_id(member.getTenant_id());
        store.setLegacy_shop_id(legacyShopId);
        store.setName(storeName.trim());
        store.setSource_mode(normalizedMode);
        store.setTimezone(normalizedTz);
        store.setSettle_time(normalizedSettle);
        store.setStatus("ACTIVE");
        store.setCreated_at(now);
        store.setUpdated_at(now);
        saasStoreMapper.insert(store);

        if (!TenantContextResolver.ROLE_OWNER.equalsIgnoreCase(member.getRole_code())) {
            SaasMemberStore grant = new SaasMemberStore();
            grant.setMember_id(member.getId());
            grant.setSaas_store_id(store.getId());
            grant.setCreated_at(now);
            saasMemberStoreMapper.insert(grant);
        }
        return store;
    }

    /**
     * 当旧 POS 流程新建 t_shop 后，确保同步映射到 saas_store（幂等）。
     */
    @Transactional(rollbackFor = Exception.class)
    public SaasStore ensureStoreMappedForLegacyShop(Integer adminId, Shop shop) {
        if (shop == null || shop.getId() == null) {
            return null;
        }
        SaasStore existing = saasStoreMapper.selectOne(
                new QueryWrapper<SaasStore>().eq("legacy_shop_id", shop.getId()).last("LIMIT 1"));
        if (existing != null) {
            return existing;
        }
        SaasMember member = tenantContextResolver.findActiveMemberByAdminId(adminId);
        if (member == null) {
            return null;
        }
        Date now = new Date();
        SaasStore store = new SaasStore();
        store.setTenant_id(member.getTenant_id());
        store.setLegacy_shop_id(shop.getId());
        store.setName(shop.getName());
        store.setSource_mode("POS");
        store.setTimezone("Asia/Shanghai");
        store.setSettle_time(StringUtils.hasText(shop.getSettle_time()) ? shop.getSettle_time() : "06:00");
        store.setStatus(Integer.valueOf(1).equals(shop.getStatus()) ? "ACTIVE" : "INACTIVE");
        store.setCreated_at(now);
        store.setUpdated_at(now);
        saasStoreMapper.insert(store);
        return store;
    }

    /**
     * 历史原始 POS 管理员账号平滑迁移桥接（幂等）：
     * 若已认证的旧 t_admin 账号拥有合法的 POS 门店授权（t_admin_shop 或平台超管），
     * 但尚未在 v2_saas_member 中建立 SaaS 归属，则自动复用或初始化对应门店的 SaaS 租户、门店映射与成员记录，
     * 杜绝旧原始账号打开 SaaS 工作台 / AI 经营助手时出现「当前账号尚未归属任何 SaaS 商户」。
     */
    @Transactional(rollbackFor = Exception.class)
    public SaasMember ensureLegacyAdminProvisioned(Integer adminId) {
        if (adminId == null || adminShopAccessService == null) {
            return null;
        }
        SaasMember existing = tenantContextResolver.findActiveMemberByAdminId(adminId);
        if (existing != null) {
            return existing;
        }
        boolean isSuper = adminShopAccessService.isSuperAdmin(adminId);
        java.util.Set<Integer> accessibleShopIds = adminShopAccessService.listAccessibleShopIds(adminId);
        java.util.List<Shop> shops = new java.util.ArrayList<>();
        if (accessibleShopIds != null && !accessibleShopIds.isEmpty()) {
            for (Integer sid : accessibleShopIds) {
                Shop s = shopService.getById(sid);
                if (s != null) {
                    shops.add(s);
                }
            }
        }
        if (shops.isEmpty() && isSuper) {
            java.util.List<Shop> allShops = shopService.list(
                    new QueryWrapper<Shop>().eq("status", 1).orderByAsc("id").last("LIMIT 20"));
            if (allShops != null) {
                shops.addAll(allShops);
            }
        }
        if (shops.isEmpty()) {
            return null;
        }

        // 优先复用已有映射的活跃 SaaS 租户
        Long tenantId = null;
        for (Shop s : shops) {
            SaasStore mapped = saasStoreMapper.selectOne(
                    new QueryWrapper<SaasStore>()
                            .eq("legacy_shop_id", s.getId())
                            .eq("status", "ACTIVE")
                            .orderByAsc("id")
                            .last("LIMIT 1"));
            if (mapped != null && mapped.getTenant_id() != null) {
                SaasTenant t = saasTenantMapper.selectById(mapped.getTenant_id());
                if (t != null && "ACTIVE".equalsIgnoreCase(t.getStatus())) {
                    tenantId = t.getId();
                    break;
                }
            }
        }

        Date now = new Date();
        if (tenantId == null) {
            Shop primary = shops.get(0);
            SaasTenant tenant = new SaasTenant();
            tenant.setTenant_code("LEGACY-S" + primary.getId());
            tenant.setName(StringUtils.hasText(primary.getName()) ? primary.getName().trim() : ("商户#" + primary.getId()));
            tenant.setStatus("ACTIVE");
            tenant.setCreated_at(now);
            tenant.setUpdated_at(now);
            saasTenantMapper.insert(tenant);
            tenantId = tenant.getId();
        }

        // 确保名下所有 POS 门店均已映射到 v2_saas_store
        java.util.List<Long> mappedStoreIds = new java.util.ArrayList<>();
        for (Shop s : shops) {
            SaasStore store = saasStoreMapper.selectOne(
                    new QueryWrapper<SaasStore>()
                            .eq("legacy_shop_id", s.getId())
                            .eq("tenant_id", tenantId)
                            .last("LIMIT 1"));
            if (store == null) {
                store = new SaasStore();
                store.setTenant_id(tenantId);
                store.setLegacy_shop_id(s.getId());
                store.setName(StringUtils.hasText(s.getName()) ? s.getName().trim() : ("门店#" + s.getId()));
                store.setSource_mode("POS");
                store.setTimezone("Asia/Shanghai");
                store.setSettle_time(StringUtils.hasText(s.getSettle_time()) ? s.getSettle_time() : "04:00");
                store.setStatus("ACTIVE");
                store.setCreated_at(now);
                store.setUpdated_at(now);
                saasStoreMapper.insert(store);
            }
            if (store.getId() != null) {
                mappedStoreIds.add(store.getId());
            }
        }

        // 确保该租户具备有效订阅（若缺省则默认绑定 PRO 套餐 365 天，避免 AI/SaaS 权益误拦）
        if (jdbcTemplate != null) {
            try {
                Integer subCnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM v2_saas_subscription WHERE tenant_id = ? AND status = 'ACTIVE'",
                        Integer.class, tenantId);
                if (subCnt == null || subCnt == 0) {
                    java.util.List<Long> proIds = jdbcTemplate.queryForList(
                            "SELECT v.id FROM v2_saas_plan_version v JOIN v2_saas_plan p ON p.id = v.plan_id "
                                    + "WHERE p.plan_code = 'PRO' AND v.is_active = 1 ORDER BY v.version_no DESC LIMIT 1",
                            Long.class);
                    if (!proIds.isEmpty()) {
                        jdbcTemplate.update(
                                "INSERT INTO v2_saas_subscription (tenant_id, plan_version_id, plan_code, status, billing_cycle, expires_at, auto_renew) "
                                        + "VALUES (?, ?, 'PRO', 'ACTIVE', 'YEARLY', ?, 0)",
                                tenantId, proIds.get(0),
                                java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().plusDays(365)));
                    }
                }
            } catch (Exception ignored) {
                // 兼容精简测试库
            }
        }

        SaasMember member = new SaasMember();
        member.setTenant_id(tenantId);
        member.setPrincipal_type("ADMIN");
        member.setPrincipal_id(adminId.longValue());
        member.setLegacy_admin_id(adminId);
        member.setRole_code(isSuper ? TenantContextResolver.ROLE_OWNER : "MANAGER");
        member.setStatus("ACTIVE");
        member.setCreated_at(now);
        member.setUpdated_at(now);
        saasMemberMapper.insert(member);

        if (!isSuper && member.getId() != null) {
            for (Long sid : mappedStoreIds) {
                SaasMemberStore grant = new SaasMemberStore();
                grant.setMember_id(member.getId());
                grant.setSaas_store_id(sid);
                grant.setCreated_at(now);
                saasMemberStoreMapper.insert(grant);
            }
        }
        return member;
    }

    private String normalizeSourceMode(String sourceMode) {
        if (!StringUtils.hasText(sourceMode)) {
            return "POS";
        }
        String upper = sourceMode.trim().toUpperCase(Locale.ROOT);
        if ("POS".equals(upper) || "IMPORT_ONLY".equals(upper) || "HYBRID".equals(upper)) {
            return upper;
        }
        throw new IllegalArgumentException("不支持的 sourceMode: " + sourceMode + "（仅支持 POS / IMPORT_ONLY / HYBRID）");
    }
}
