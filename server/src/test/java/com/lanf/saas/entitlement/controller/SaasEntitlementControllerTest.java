package com.lanf.saas.entitlement.controller;

import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SaasEntitlementControllerTest {

    private EntitlementService entitlementService;
    private TenantContextResolver tenantContextResolver;
    private MockHttpServletRequest servletRequest;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        entitlementService = mock(EntitlementService.class);
        tenantContextResolver = mock(TenantContextResolver.class);
        servletRequest = new MockHttpServletRequest();
        servletRequest.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 1);

        SaasEntitlementController controller = new SaasEntitlementController();
        ReflectionTestUtils.setField(controller, "entitlementService", entitlementService);
        ReflectionTestUtils.setField(controller, "tenantContextResolver", tenantContextResolver);
        ReflectionTestUtils.setField(controller, "request", servletRequest);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void listsActivePlans() throws Exception {
        Map<String, Object> freePlan = new LinkedHashMap<>();
        freePlan.put("planCode", "FREE");
        freePlan.put("monthlyPriceFen", 0);
        when(entitlementService.listActivePlans()).thenReturn(Collections.singletonList(freePlan));

        mockMvc.perform(get("/api/saas/v1/plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.plans[0].planCode").value("FREE"));
    }

    @Test
    void returnsCurrentTenantEntitlementsAndChecksFeature() throws Exception {
        TenantContext ctx = new TenantContext(
                10L, "DEFAULT_SELF", 1L, 1, "OWNER", 100L, 1, "POS", "Asia/Shanghai", "06:00", Collections.emptyList());
        when(tenantContextResolver.resolveForAdmin(1, null, null)).thenReturn(ctx);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("tenantId", 10L);
        summary.put("planCode", "FREE");
        when(entitlementService.getEntitlementSummary(10L)).thenReturn(summary);

        mockMvc.perform(get("/api/saas/v1/entitlements"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.planCode").value("FREE"));

        EntitlementDecision denied = EntitlementDecision.deny(
                "ai.diagnosis.run", "FREE", "ACTIVE", "PLAN_UPGRADE_REQUIRED", "请升级至 AI_OPS", "AI_OPS");
        when(entitlementService.checkFeature(eq(10L), eq(100L), eq("ai.diagnosis.run"))).thenReturn(denied);

        mockMvc.perform(post("/api/saas/v1/entitlements/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"featureKey\":\"ai.diagnosis.run\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.decision.allowed").value(false))
                .andExpect(jsonPath("$.decision.upgradePlanCode").value("AI_OPS"));
    }
}
