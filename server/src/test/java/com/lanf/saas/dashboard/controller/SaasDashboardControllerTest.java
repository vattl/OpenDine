package com.lanf.saas.dashboard.controller;

import com.lanf.entity.Shop;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import com.lanf.service.IAnalyticsService;
import com.lanf.service.IShopService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SaasDashboardControllerTest {

    private TenantContextResolver tenantContextResolver;
    private EntitlementService entitlementService;
    private IShopService shopService;
    private IAnalyticsService analyticsService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        tenantContextResolver = mock(TenantContextResolver.class);
        entitlementService = mock(EntitlementService.class);
        shopService = mock(IShopService.class);
        analyticsService = mock(IAnalyticsService.class);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 1);

        SaasDashboardController controller = new SaasDashboardController();
        ReflectionTestUtils.setField(controller, "tenantContextResolver", tenantContextResolver);
        ReflectionTestUtils.setField(controller, "entitlementService", entitlementService);
        ReflectionTestUtils.setField(controller, "shopService", shopService);
        ReflectionTestUtils.setField(controller, "analyticsService", analyticsService);
        ReflectionTestUtils.setField(controller, "request", request);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void returnsReconciledBusinessDayOverviewForPosStoreAndRejectsCrossTenant() throws Exception {
        TenantContext ctx = new TenantContext(
                10L, "DEFAULT_SELF", 1L, 1, "OWNER", 100L, 1, "POS", "Asia/Shanghai", "06:00", Collections.emptyList());
        when(tenantContextResolver.resolveForAdmin(1, null, null)).thenReturn(ctx);
        when(entitlementService.checkFeature(10L, 100L, "pos.order.history.basic"))
                .thenReturn(EntitlementDecision.allow("pos.order.history.basic", "FREE", "ACTIVE", "POS_CORE_ALWAYS_OPEN"));
        when(entitlementService.checkFeature(10L, 100L, "analytics.history.view"))
                .thenReturn(EntitlementDecision.deny("analytics.history.view", "FREE", "ACTIVE", "PLAN_UPGRADE_REQUIRED", "升级至 PRO", "PRO"));

        Shop shop = new Shop();
        shop.setId(1);
        shop.setSettle_time("06:00");
        when(shopService.getById(1)).thenReturn(shop);

        Map<String, Object> overview = new LinkedHashMap<>();
        overview.put("netAmount", 1280.50);
        overview.put("orderCount", 32);
        when(analyticsService.businessOverview(anyString(), anyString(), eq(1))).thenReturn(overview);

        mockMvc.perform(get("/api/saas/v1/dashboard/business-day").param("date", "2026-11-15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.planCode").value("FREE"))
                .andExpect(jsonPath("$.historyAnalyticsAllowed").value(false))
                .andExpect(jsonPath("$.overview.netAmount").value(1280.50))
                .andExpect(jsonPath("$.overview.orderCount").value(32));

        when(tenantContextResolver.resolveForAdmin(1, 999L, null))
                .thenThrow(new TenantAccessDeniedException(403, "跨租户访问被拒绝"));
        mockMvc.perform(get("/api/saas/v1/dashboard/business-day").param("saasStoreId", "999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
    }
}
