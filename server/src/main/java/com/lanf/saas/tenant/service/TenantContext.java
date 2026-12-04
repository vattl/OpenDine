package com.lanf.saas.tenant.service;

import com.lanf.saas.tenant.entity.SaasStore;

import java.util.Collections;
import java.util.List;

/**
 * 服务端解析并校验后的 SaaS 租户上下文。
 * 绝不直接信任前端传入的 tenant_id / saas_store_id / X-Shop-Id。
 */
public class TenantContext {

    private final Long tenantId;
    private final String tenantCode;
    private final Long memberId;
    private final Integer adminId;
    private final String roleCode;
    private final Long saasStoreId;
    private final Integer legacyShopId;
    private final String sourceMode;
    private final String timezone;
    private final String settleTime;
    private final List<SaasStore> accessibleStores;

    public TenantContext(Long tenantId,
                         String tenantCode,
                         Long memberId,
                         Integer adminId,
                         String roleCode,
                         Long saasStoreId,
                         Integer legacyShopId,
                         String sourceMode,
                         String timezone,
                         String settleTime,
                         List<SaasStore> accessibleStores) {
        this.tenantId = tenantId;
        this.tenantCode = tenantCode;
        this.memberId = memberId;
        this.adminId = adminId;
        this.roleCode = roleCode;
        this.saasStoreId = saasStoreId;
        this.legacyShopId = legacyShopId;
        this.sourceMode = sourceMode;
        this.timezone = timezone;
        this.settleTime = settleTime;
        this.accessibleStores = accessibleStores == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(accessibleStores);
    }

    public Long getTenantId() {
        return tenantId;
    }

    public String getTenantCode() {
        return tenantCode;
    }

    public Long getMemberId() {
        return memberId;
    }

    public Integer getAdminId() {
        return adminId;
    }

    public String getRoleCode() {
        return roleCode;
    }

    public Long getSaasStoreId() {
        return saasStoreId;
    }

    public Integer getLegacyShopId() {
        return legacyShopId;
    }

    public String getSourceMode() {
        return sourceMode;
    }

    public String getTimezone() {
        return timezone;
    }

    public String getSettleTime() {
        return settleTime;
    }

    public List<Long> authorizedStoreIds() {
        java.util.LinkedHashSet<Long> ids = new java.util.LinkedHashSet<>();
        if (saasStoreId != null) {
            ids.add(saasStoreId);
        }
        for (SaasStore store : accessibleStores) {
            if (store.getId() != null) {
                ids.add(store.getId());
            }
        }
        return new java.util.ArrayList<>(ids);
    }

    public List<SaasStore> getAccessibleStores() {
        return accessibleStores;
    }
}
