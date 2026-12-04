package com.lanf.saas.metric.controller;

import com.lanf.entity.R;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.metric.service.SaasMetricService;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SaasAnalyticsControllerTest {

    @Mock
    private SaasMetricService saasMetricService;
    @Mock
    private EntitlementService entitlementService;
    @Mock
    private TenantContextResolver tenantContextResolver;
    @Mock
    private HttpServletRequest request;

    @Mock
    private IAdminShopAccessService legacyShops;
    @Mock
    private IAdminPermissionService legacyPermissions;

    @InjectMocks
    private SaasAnalyticsController controller;

    @Test
    void getTrends_deniesFreePlanAndAllowsProPlan() {
        when(request.getAttribute(SysInterceptor.ATTR_ADMIN_ID)).thenReturn(7);
        TenantContext ctx = new TenantContext(
                1L, "DEFAULT_SELF", 7L, 7, "OWNER", 100L, 1, "POS", "Asia/Shanghai", "06:00", Collections.emptyList());
        when(tenantContextResolver.resolveForAdmin(7, null, null)).thenReturn(ctx);

        when(entitlementService.requireFeature(1L, 100L, "analytics.history.view"))
                .thenReturn(EntitlementDecision.deny("analytics.history.view", "FREE", "ACTIVE", "PLAN_FEATURE_LOCKED", "请升级专业版", "PRO"))
                .thenReturn(EntitlementDecision.allow("analytics.history.view", "PRO", "ACTIVE", "OK"));

        R denied = controller.getTrends(null, "2026-11-10", "2026-11-12");
        assertEquals(403, denied.get("code"));
        verify(saasMetricService, never()).getTrendMetrics(any(), any(), any(), any());

        Map<String, Object> trendPayload = new LinkedHashMap<>();
        trendPayload.put("metricVersion", "metric-v1");
        when(saasMetricService.getTrendMetrics(1L, 100L, "2026-11-10", "2026-11-12")).thenReturn(trendPayload);

        R allowed = controller.getTrends(null, "2026-11-10", "2026-11-12");
        assertEquals(0, allowed.get("code"));
    }

    @Test
    void syncPos_delegatesLegacyShopIdFromContext() {
        when(request.getAttribute(SysInterceptor.ATTR_ADMIN_ID)).thenReturn(7);
        TenantContext ctx = new TenantContext(
                1L, "DEFAULT_SELF", 7L, 7, "OWNER", 100L, 12, "POS", "Asia/Shanghai", "06:00", Collections.emptyList());
        when(tenantContextResolver.resolveForAdmin(7, null, null)).thenReturn(ctx);

        assertEquals(403, controller.syncPos(null).get("code"));
        when(legacyShops.listAccessibleShopIds(7)).thenReturn(Collections.singleton(12));
        assertEquals(403, controller.syncPos(null).get("code"));
        when(legacyPermissions.getPermissionCodesByAdminId(7)).thenReturn(Collections.singleton("report:export"));
        when(entitlementService.requireFeature(1L, 100L, "analytics.history.view"))
                .thenReturn(EntitlementDecision.deny("analytics.history.view", "FREE", "ACTIVE", "LOCKED", "未开通", "PRO"))
                .thenReturn(EntitlementDecision.allow("analytics.history.view", "PRO", "ACTIVE", "OK"));
        assertEquals(403, controller.syncPos(null).get("code"));
        verify(saasMetricService, never()).syncInternalPosOrders(any(), any(), any(), any(), any());
        Map<String, Object> syncRes = new LinkedHashMap<>();
        syncRes.put("syncedCount", 5);
        when(saasMetricService.syncInternalPosOrders(1L, 100L, 12, "2026-11-10", "2026-11-12")).thenReturn(syncRes);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fromDate", "2026-11-10");
        body.put("toDate", "2026-11-12");
        R res = controller.syncPos(body);
        assertEquals(0, res.get("code"));
    }
}
