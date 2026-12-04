package com.lanf.saas.advisor.controller;

import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.advisor.entity.SaasAiDiagnosisReport;
import com.lanf.saas.advisor.service.SaasAiAdvisorService;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementDeniedException;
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
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SaasAiAdvisorControllerTest {

    @Mock
    private SaasAiAdvisorService saasAiAdvisorService;
    @Mock
    private TenantContextResolver tenantContextResolver;
    @Mock
    private HttpServletRequest request;

    @InjectMocks
    private SaasAiAdvisorController controller;

    @Test
    void diagnose_returns403WhenEntitlementDeniedAnd200WhenAllowed() {
        when(request.getAttribute(SysInterceptor.ATTR_ADMIN_ID)).thenReturn(7);
        TenantContext ctx = new TenantContext(
                1L, "DEFAULT_SELF", 7L, 7, "OWNER", 100L, 1, "POS", "Asia/Shanghai", "06:00", Collections.emptyList());
        when(tenantContextResolver.resolveForAdmin(7, null, null)).thenReturn(ctx);

        when(saasAiAdvisorService.runDiagnosis(1L, 100L, 7L, "ON_DEMAND", "2026-11-10", "2026-11-15"))
                .thenThrow(new EntitlementDeniedException(
                        EntitlementDecision.deny("ai.diagnosis.run", "PRO", "ACTIVE", "QUOTA_EXCEEDED", "请升级 AI 版", "AI_OPS")))
                .thenReturn(Collections.singletonMap("cached", false));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("reportType", "ON_DEMAND");
        body.put("fromDate", "2026-11-10");
        body.put("toDate", "2026-11-15");

        R denied = controller.diagnose(body);
        assertEquals(403, denied.get("code"));

        R allowed = controller.diagnose(body);
        assertEquals(0, allowed.get("code"));
    }

    @Test
    void submitFeedback_updatesReportFeedback() {
        when(request.getAttribute(SysInterceptor.ATTR_ADMIN_ID)).thenReturn(7);
        TenantContext ctx = new TenantContext(
                1L, "DEFAULT_SELF", 7L, 7, "OWNER", 100L, 1, "POS", "Asia/Shanghai", "06:00", Collections.emptyList());
        when(tenantContextResolver.resolveForAdmin(7, null, null)).thenReturn(ctx);

        SaasAiDiagnosisReport report = new SaasAiDiagnosisReport();
        report.setId(12L);
        report.setFeedbackStatus("HELPFUL");
        when(saasAiAdvisorService.submitFeedback(1L, java.util.Collections.singletonList(100L), 12L, "HELPFUL", "建议有效")).thenReturn(report);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("feedbackStatus", "HELPFUL");
        body.put("feedbackNote", "建议有效");
        R res = controller.submitFeedback(12L, body);
        assertEquals(0, res.get("code"));
    }
}
