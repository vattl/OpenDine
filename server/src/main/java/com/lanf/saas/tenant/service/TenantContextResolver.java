package com.lanf.saas.tenant.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.saas.tenant.entity.SaasMember;
import com.lanf.saas.tenant.entity.SaasMemberStore;
import com.lanf.saas.tenant.entity.SaasStore;
import com.lanf.saas.tenant.entity.SaasTenant;
import com.lanf.saas.tenant.mapper.SaasMemberMapper;
import com.lanf.saas.tenant.mapper.SaasMemberStoreMapper;
import com.lanf.saas.tenant.mapper.SaasStoreMapper;
import com.lanf.saas.tenant.mapper.SaasTenantMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 租户上下文解析器（T1-02）：
 * 严格从服务端已认证 adminId + saas_member + saas_member_store 解析所属租户与授权门店，
 * 拦截任何跨租户伪造 X-Saas-Store-Id / X-Shop-Id 的越权访问。
 */
@Service
public class TenantContextResolver {

    public static final String ROLE_OWNER = "OWNER";
    private static final String STATUS_ACTIVE = "ACTIVE";

    @Autowired
    private SaasTenantMapper saasTenantMapper;
    @Autowired
    private SaasStoreMapper saasStoreMapper;
    @Autowired
    private SaasMemberMapper saasMemberMapper;
    @Autowired
    private SaasMemberStoreMapper saasMemberStoreMapper;
    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private SaasTenantProvisioningService provisioningService;

    /**
     * 解析当前管理员在 SaaS 中的租户与门店上下文。
     *
     * @param adminId                已验签 JWT 对应的管理员 ID
     * @param requestedSaasStoreId   可选，请求指定的 saas_store_id
     * @param requestedLegacyShopId  可选，请求指定的 legacy_shop_id (X-Shop-Id)
     */
    public TenantContext resolveForAdmin(Integer adminId,
                                         Long requestedSaasStoreId,
                                         Integer requestedLegacyShopId) {
        if (adminId == null) {
            throw new TenantAccessDeniedException(401, "未登录或管理员身份缺失");
        }

        SaasMember member = findActiveMemberByAdminId(adminId);
        if (member == null && provisioningService != null) {
            member = provisioningService.ensureLegacyAdminProvisioned(adminId);
        }
        if (member == null) {
            throw new TenantAccessDeniedException(4003, "当前账号尚未归属任何 SaaS 商户");
        }

        SaasTenant tenant = saasTenantMapper.selectById(member.getTenant_id());
        if (tenant == null || !STATUS_ACTIVE.equalsIgnoreCase(tenant.getStatus())) {
            throw new TenantAccessDeniedException(4003, "所属 SaaS 商户不存在或已停用");
        }

        List<SaasStore> accessibleStores = listAccessibleStores(member);
        SaasStore matchedStore = matchRequestedStore(accessibleStores, requestedSaasStoreId, requestedLegacyShopId);

        return new TenantContext(
                tenant.getId(),
                tenant.getTenant_code(),
                member.getId(),
                adminId,
                member.getRole_code(),
                matchedStore != null ? matchedStore.getId() : null,
                matchedStore != null ? matchedStore.getLegacy_shop_id() : null,
                matchedStore != null ? matchedStore.getSource_mode() : null,
                matchedStore != null ? matchedStore.getTimezone() : "Asia/Shanghai",
                matchedStore != null ? matchedStore.getSettle_time() : "06:00",
                accessibleStores
        );
    }

    public List<SaasStore> listAccessibleStoresForAdmin(Integer adminId) {
        if (adminId == null) {
            return Collections.emptyList();
        }
        SaasMember member = findActiveMemberByAdminId(adminId);
        if (member == null && provisioningService != null) {
            member = provisioningService.ensureLegacyAdminProvisioned(adminId);
        }
        if (member == null) {
            return Collections.emptyList();
        }
        SaasTenant tenant = saasTenantMapper.selectById(member.getTenant_id());
        if (tenant == null || !STATUS_ACTIVE.equalsIgnoreCase(tenant.getStatus())) {
            return Collections.emptyList();
        }
        return listAccessibleStores(member);
    }

    public SaasMember findActiveMemberByAdminId(Integer adminId) {
        if (adminId == null) {
            return null;
        }
        return saasMemberMapper.selectOne(new QueryWrapper<SaasMember>()
                .eq("legacy_admin_id", adminId)
                .eq("status", STATUS_ACTIVE)
                .orderByAsc("id")
                .last("LIMIT 1"));
    }

    private List<SaasStore> listAccessibleStores(SaasMember member) {
        if (ROLE_OWNER.equalsIgnoreCase(member.getRole_code())) {
            return saasStoreMapper.selectList(new QueryWrapper<SaasStore>()
                    .eq("tenant_id", member.getTenant_id())
                    .eq("status", STATUS_ACTIVE)
                    .orderByAsc("id"));
        }
        List<SaasMemberStore> grants = saasMemberStoreMapper.selectList(
                new QueryWrapper<SaasMemberStore>().eq("member_id", member.getId()));
        if (grants == null || grants.isEmpty()) {
            return Collections.emptyList();
        }
        Set<Long> storeIds = grants.stream()
                .map(SaasMemberStore::getSaas_store_id)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (storeIds.isEmpty()) {
            return Collections.emptyList();
        }
        return saasStoreMapper.selectList(new QueryWrapper<SaasStore>()
                .eq("tenant_id", member.getTenant_id())
                .in("id", storeIds)
                .eq("status", STATUS_ACTIVE)
                .orderByAsc("id"));
    }

    private SaasStore matchRequestedStore(List<SaasStore> accessibleStores,
                                          Long requestedSaasStoreId,
                                          Integer requestedLegacyShopId) {
        if (requestedSaasStoreId == null && requestedLegacyShopId == null) {
            return accessibleStores.isEmpty() ? null : accessibleStores.get(0);
        }

        SaasStore bySaasId = null;
        if (requestedSaasStoreId != null) {
            for (SaasStore s : accessibleStores) {
                if (Objects.equals(s.getId(), requestedSaasStoreId)) {
                    bySaasId = s;
                    break;
                }
            }
            if (bySaasId == null) {
                throw new TenantAccessDeniedException(4003, "目标 SaaS 门店不在当前商户或成员授权范围内");
            }
        }

        SaasStore byLegacyId = null;
        if (requestedLegacyShopId != null) {
            for (SaasStore s : accessibleStores) {
                if (Objects.equals(s.getLegacy_shop_id(), requestedLegacyShopId)) {
                    byLegacyId = s;
                    break;
                }
            }
            if (byLegacyId == null) {
                throw new TenantAccessDeniedException(4003, "目标门店不在当前租户可访问范围内");
            }
        }

        if (bySaasId != null && byLegacyId != null && !Objects.equals(bySaasId.getId(), byLegacyId.getId())) {
            throw new TenantAccessDeniedException(4001, "X-Saas-Store-Id 与 X-Shop-Id 指向不一致");
        }

        return bySaasId != null ? bySaasId : byLegacyId;
    }
}
