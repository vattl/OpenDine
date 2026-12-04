package com.lanf.saas.tenant.controller;

import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.tenant.entity.SaasStore;
import com.lanf.saas.tenant.entity.SaasTenant;
import com.lanf.saas.tenant.service.SaasTenantProvisioningService;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SaasTenantControllerTest {

    private TenantContextResolver resolver;
    private SaasTenantProvisioningService provisioningService;
    private MockHttpServletRequest servletRequest;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        resolver = mock(TenantContextResolver.class);
        provisioningService = mock(SaasTenantProvisioningService.class);
        servletRequest = new MockHttpServletRequest();
        servletRequest.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 11);

        SaasTenantController controller = new SaasTenantController();
        ReflectionTestUtils.setField(controller, "tenantContextResolver", resolver);
        ReflectionTestUtils.setField(controller, "saasTenantProvisioningService", provisioningService);
        ReflectionTestUtils.setField(controller, "request", servletRequest);

        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void meStoresReturnsServerResolvedTenantAndStores() throws Exception {
        SaasStore s = new SaasStore();
        s.setId(501L);
        s.setTenant_id(10L);
        s.setLegacy_shop_id(8);
        s.setName("旗舰店");
        s.setSource_mode("POS");
        s.setTimezone("Asia/Shanghai");
        s.setSettle_time("06:00");
        s.setStatus("ACTIVE");

        TenantContext ctx = new TenantContext(
                10L, "T_OWNER1", 99L, 11, "OWNER",
                501L, 8, "POS", "Asia/Shanghai", "06:00",
                Collections.singletonList(s));
        when(resolver.resolveForAdmin(11, null, null)).thenReturn(ctx);

        mockMvc.perform(get("/api/saas/v1/me/stores"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.tenantId").value(10))
                .andExpect(jsonPath("$.stores[0].saasStoreId").value(501))
                .andExpect(jsonPath("$.stores[0].legacyShopId").value(8));
    }

    @Test
    void meContextBlocksCrossTenantStoreSpoofing() throws Exception {
        when(resolver.resolveForAdmin(11, 9999L, null))
                .thenThrow(new TenantAccessDeniedException(4003, "目标 SaaS 门店不在当前商户或成员授权范围内"));

        mockMvc.perform(get("/api/saas/v1/me/context").param("saasStoreId", "9999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4003));
    }

    @Test
    void createStoreIgnoresClientTenantIdAndCreatesImportOnlyStore() throws Exception {
        SaasStore created = new SaasStore();
        created.setId(701L);
        created.setTenant_id(10L);
        created.setLegacy_shop_id(null);
        created.setName("纯导入门店B");
        created.setSource_mode("IMPORT_ONLY");
        created.setTimezone("Asia/Shanghai");
        created.setSettle_time("06:00");
        created.setStatus("ACTIVE");

        when(provisioningService.createStoreForAdmin(eq(11), eq("纯导入门店B"), eq("IMPORT_ONLY"), isNull(), isNull()))
                .thenReturn(created);

        mockMvc.perform(post("/api/saas/v1/stores")
                        .contentType("application/json")
                        .content("{\"tenantId\":99999,\"name\":\"纯导入门店B\",\"sourceMode\":\"IMPORT_ONLY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.store.tenantId").value(10))
                .andExpect(jsonPath("$.store.sourceMode").value("IMPORT_ONLY"))
                .andExpect(jsonPath("$.store.legacyShopId").doesNotExist());

        verify(provisioningService).createStoreForAdmin(11, "纯导入门店B", "IMPORT_ONLY", null, null);
    }

    @Test
    void initTenantProvisionsTenantAndOptionalFirstStore() throws Exception {
        SaasTenant tenant = new SaasTenant();
        tenant.setId(20L);
        tenant.setTenant_code("TNEW001");
        tenant.setName("新商户");
        tenant.setStatus("ACTIVE");

        SaasStore firstStore = new SaasStore();
        firstStore.setId(801L);
        firstStore.setTenant_id(20L);
        firstStore.setName("新首店");
        firstStore.setSource_mode("IMPORT_ONLY");
        firstStore.setStatus("ACTIVE");

        when(provisioningService.createTenantForAdmin(11, "新商户")).thenReturn(tenant);
        when(provisioningService.createStoreForAdmin(eq(11), eq("新首店"), eq("IMPORT_ONLY"), isNull(), isNull()))
                .thenReturn(firstStore);

        mockMvc.perform(post("/api/saas/v1/tenants/init")
                        .contentType("application/json")
                        .content("{\"tenantName\":\"新商户\",\"storeName\":\"新首店\",\"sourceMode\":\"IMPORT_ONLY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.tenant.tenantId").value(20))
                .andExpect(jsonPath("$.tenant.tenantCode").value("TNEW001"))
                .andExpect(jsonPath("$.store.saasStoreId").value(801))
                .andExpect(jsonPath("$.store.sourceMode").value("IMPORT_ONLY"));
    }
}
