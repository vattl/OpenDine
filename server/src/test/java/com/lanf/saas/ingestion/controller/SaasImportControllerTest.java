package com.lanf.saas.ingestion.controller;

import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.ingestion.entity.SaasImportBatch;
import com.lanf.saas.ingestion.service.SaasImportService;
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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SaasImportControllerTest {

    @Mock
    private SaasImportService saasImportService;
    @Mock
    private EntitlementService entitlementService;
    @Mock
    private TenantContextResolver tenantContextResolver;
    @Mock
    private HttpServletRequest request;

    @InjectMocks
    private SaasImportController controller;

    @Test
    void importCsv_returns403WhenEntitlementDenied() {
        when(request.getAttribute(SysInterceptor.ATTR_ADMIN_ID)).thenReturn(7);
        TenantContext ctx = new TenantContext(
                1L, "DEFAULT_SELF", 7L, 7, "OWNER", 100L, 1, "POS", "Asia/Shanghai", "06:00", Collections.emptyList());
        when(tenantContextResolver.resolveForAdmin(7, null, null)).thenReturn(ctx);
        when(entitlementService.requireFeature(1L, 100L, "data.import.csv"))
                .thenReturn(EntitlementDecision.deny("data.import.csv", "FREE", "ACTIVE", "PLAN_FEATURE_LOCKED", "请升级专业版", "PRO"));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fileName", "orders.csv");
        body.put("csvContent", "order_no,ordered_at,gross_amount\nA1,2026-11-10,10.00\n");
        R res = controller.importCsv(body);
        assertEquals(403, res.get("code"));
        verify(saasImportService, never()).importCsvOrders(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void importCsv_andRollback_succeedWhenAllowed() {
        when(request.getAttribute(SysInterceptor.ATTR_ADMIN_ID)).thenReturn(7);
        TenantContext ctx = new TenantContext(
                1L, "DEFAULT_SELF", 7L, 7, "OWNER", 100L, 1, "POS", "Asia/Shanghai", "06:00", Collections.emptyList());
        when(tenantContextResolver.resolveForAdmin(7, null, null)).thenReturn(ctx);
        when(entitlementService.requireFeature(1L, 100L, "data.import.csv"))
                .thenReturn(EntitlementDecision.allow("data.import.csv", "PRO", "ACTIVE", "OK"));

        SaasImportBatch batch = new SaasImportBatch();
        batch.setId(55L);
        batch.setStatus("COMMITTED");
        Map<String, Object> serviceRes = new LinkedHashMap<>();
        serviceRes.put("idempotentReplay", false);
        serviceRes.put("batch", batch);
        serviceRes.put("rowErrors", Collections.emptyList());
        when(saasImportService.importCsvOrders(1L, 100L, 7L, "orders.csv", "MEITUAN", "csv", null))
                .thenReturn(serviceRes);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fileName", "orders.csv");
        body.put("externalProvider", "MEITUAN");
        body.put("csvContent", "csv");
        R res = controller.importCsv(body);
        assertEquals(0, res.get("code"));

        SaasImportBatch rolled = new SaasImportBatch();
        rolled.setId(55L);
        rolled.setStatus("ROLLED_BACK");
        when(saasImportService.rollbackBatch(1L, Collections.singletonList(100L), 55L)).thenReturn(rolled);
        R rb = controller.rollbackBatch(55L);
        assertEquals(0, rb.get("code"));
    }
}
