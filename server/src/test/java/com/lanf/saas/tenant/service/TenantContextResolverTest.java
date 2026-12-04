package com.lanf.saas.tenant.service;

import com.lanf.saas.tenant.entity.SaasMember;
import com.lanf.saas.tenant.entity.SaasMemberStore;
import com.lanf.saas.tenant.entity.SaasStore;
import com.lanf.saas.tenant.entity.SaasTenant;
import com.lanf.saas.tenant.mapper.SaasMemberMapper;
import com.lanf.saas.tenant.mapper.SaasMemberStoreMapper;
import com.lanf.saas.tenant.mapper.SaasStoreMapper;
import com.lanf.saas.tenant.mapper.SaasTenantMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TenantContextResolverTest {

    @Test
    void ownerCanAccessOwnTenantStoresAndIsBlockedFromCrossTenantSpoofing() {
        TenantContextResolver resolver = new TenantContextResolver();
        SaasTenantMapper tenantMapper = mock(SaasTenantMapper.class);
        SaasStoreMapper storeMapper = mock(SaasStoreMapper.class);
        SaasMemberMapper memberMapper = mock(SaasMemberMapper.class);
        SaasMemberStoreMapper memberStoreMapper = mock(SaasMemberStoreMapper.class);

        ReflectionTestUtils.setField(resolver, "saasTenantMapper", tenantMapper);
        ReflectionTestUtils.setField(resolver, "saasStoreMapper", storeMapper);
        ReflectionTestUtils.setField(resolver, "saasMemberMapper", memberMapper);
        ReflectionTestUtils.setField(resolver, "saasMemberStoreMapper", memberStoreMapper);

        SaasMember owner = new SaasMember();
        owner.setId(10L);
        owner.setTenant_id(100L);
        owner.setLegacy_admin_id(1);
        owner.setRole_code("OWNER");
        owner.setStatus("ACTIVE");
        when(memberMapper.selectOne(any())).thenReturn(owner);

        SaasTenant tenant = new SaasTenant();
        tenant.setId(100L);
        tenant.setTenant_code("T_ALPHA");
        tenant.setStatus("ACTIVE");
        when(tenantMapper.selectById(100L)).thenReturn(tenant);

        SaasStore storeA1 = new SaasStore();
        storeA1.setId(1001L);
        storeA1.setTenant_id(100L);
        storeA1.setLegacy_shop_id(1);
        storeA1.setSource_mode("POS");
        storeA1.setTimezone("Asia/Shanghai");
        storeA1.setSettle_time("06:00");
        storeA1.setStatus("ACTIVE");

        SaasStore storeA2 = new SaasStore();
        storeA2.setId(1002L);
        storeA2.setTenant_id(100L);
        storeA2.setLegacy_shop_id(null);
        storeA2.setSource_mode("IMPORT_ONLY");
        storeA2.setTimezone("Asia/Shanghai");
        storeA2.setSettle_time("06:00");
        storeA2.setStatus("ACTIVE");

        when(storeMapper.selectList(any())).thenReturn(Arrays.asList(storeA1, storeA2));

        TenantContext ctx = resolver.resolveForAdmin(1, 1002L, null);
        assertEquals(100L, ctx.getTenantId());
        assertEquals(1002L, ctx.getSaasStoreId());
        assertNull(ctx.getLegacyShopId());
        assertEquals(2, ctx.getAccessibleStores().size());

        // 跨租户伪造 X-Shop-Id=999 必须被拦截
        TenantAccessDeniedException ex = assertThrows(TenantAccessDeniedException.class,
                () -> resolver.resolveForAdmin(1, null, 999));
        assertEquals(4003, ex.getCode());

        // X-Saas-Store-Id 与 X-Shop-Id 指向不一致必须被拦截
        TenantAccessDeniedException mismatch = assertThrows(TenantAccessDeniedException.class,
                () -> resolver.resolveForAdmin(1, 1002L, 1));
        assertEquals(4001, mismatch.getCode());
    }

    @Test
    void staffCanOnlyAccessExplicitlyGrantedStoresInSameTenant() {
        TenantContextResolver resolver = new TenantContextResolver();
        SaasTenantMapper tenantMapper = mock(SaasTenantMapper.class);
        SaasStoreMapper storeMapper = mock(SaasStoreMapper.class);
        SaasMemberMapper memberMapper = mock(SaasMemberMapper.class);
        SaasMemberStoreMapper memberStoreMapper = mock(SaasMemberStoreMapper.class);

        ReflectionTestUtils.setField(resolver, "saasTenantMapper", tenantMapper);
        ReflectionTestUtils.setField(resolver, "saasStoreMapper", storeMapper);
        ReflectionTestUtils.setField(resolver, "saasMemberMapper", memberMapper);
        ReflectionTestUtils.setField(resolver, "saasMemberStoreMapper", memberStoreMapper);

        SaasMember staff = new SaasMember();
        staff.setId(20L);
        staff.setTenant_id(100L);
        staff.setLegacy_admin_id(2);
        staff.setRole_code("STAFF");
        staff.setStatus("ACTIVE");
        when(memberMapper.selectOne(any())).thenReturn(staff);

        SaasTenant tenant = new SaasTenant();
        tenant.setId(100L);
        tenant.setTenant_code("T_ALPHA");
        tenant.setStatus("ACTIVE");
        when(tenantMapper.selectById(100L)).thenReturn(tenant);

        SaasMemberStore grant = new SaasMemberStore();
        grant.setMember_id(20L);
        grant.setSaas_store_id(1001L);
        when(memberStoreMapper.selectList(any())).thenReturn(Collections.singletonList(grant));

        SaasStore storeA1 = new SaasStore();
        storeA1.setId(1001L);
        storeA1.setTenant_id(100L);
        storeA1.setLegacy_shop_id(1);
        storeA1.setSource_mode("POS");
        storeA1.setStatus("ACTIVE");
        when(storeMapper.selectList(any())).thenReturn(Collections.singletonList(storeA1));

        TenantContext ctx = resolver.resolveForAdmin(2, null, 1);
        assertEquals(1001L, ctx.getSaasStoreId());

        // 同租户未授权门店 1002 必须被拒绝
        TenantAccessDeniedException ex = assertThrows(TenantAccessDeniedException.class,
                () -> resolver.resolveForAdmin(2, 1002L, null));
        assertEquals(4003, ex.getCode());
    }
}
