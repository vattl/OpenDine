package com.lanf.saas.advisor.controller;

import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.advisor.entity.SaasAiDiagnosisReport;
import com.lanf.saas.advisor.service.SaasAiAdvisorService;
import com.lanf.saas.entitlement.service.EntitlementDeniedException;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SaaS V1 AI 经营参谋诊断、报告列表与商家反馈接口（T3-01 ~ T3-05）。
 */
@RestController
@RequestMapping("/api/saas/v1/advisor")
public class SaasAiAdvisorController {

    @Autowired
    private SaasAiAdvisorService saasAiAdvisorService;

    @Autowired
    private TenantContextResolver tenantContextResolver;

    @Autowired
    private HttpServletRequest request;

    @PostMapping("/diagnose")
    public R diagnose(@RequestBody(required = false) Map<String, Object> body) {
        Long requestedStoreId = body != null ? asLong(body.get("saasStoreId")) : null;
        String reportType = body != null ? asString(body.get("reportType")) : null;
        String fromDate = body != null ? asString(body.get("fromDate")) : null;
        String toDate = body != null ? asString(body.get("toDate")) : null;
        try {
            TenantContext ctx = resolveCurrentContext(requestedStoreId);
            Long effectiveStoreId = requestedStoreId != null ? requestedStoreId : ctx.getSaasStoreId();
            return R.ok(saasAiAdvisorService.runDiagnosis(
                    ctx.getTenantId(), effectiveStoreId, ctx.getMemberId(), reportType, fromDate, toDate));
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        } catch (EntitlementDeniedException e) {
            return R.error(403, e.getMessage());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return R.error(400, e.getMessage());
        }
    }

    @GetMapping("/reports")
    public R listReports(@RequestParam(value = "saasStoreId", required = false) Long requestedStoreId) {
        try {
            TenantContext ctx = resolveCurrentContext(requestedStoreId);
            Long effectiveStoreId = requestedStoreId != null ? requestedStoreId : ctx.getSaasStoreId();
            List<SaasAiDiagnosisReport> reports = saasAiAdvisorService.listReports(ctx.getTenantId(), effectiveStoreId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("reports", reports);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    @PostMapping("/reports/{reportId}/feedback")
    public R submitFeedback(@PathVariable("reportId") Long reportId,
                            @RequestBody(required = false) Map<String, Object> body) {
        String feedbackStatus = body != null ? asString(body.get("feedbackStatus")) : null;
        String feedbackNote = body != null ? asString(body.get("feedbackNote")) : null;
        try {
            TenantContext ctx = resolveCurrentContext(null);
            SaasAiDiagnosisReport report = saasAiAdvisorService.submitFeedback(
                    ctx.getTenantId(), ctx.authorizedStoreIds(), reportId, feedbackStatus, feedbackNote);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("report", report);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        } catch (IllegalArgumentException e) {
            return R.error(400, e.getMessage());
        }
    }

    private TenantContext resolveCurrentContext(Long requestedStoreId) {
        Object attr = request != null ? request.getAttribute(SysInterceptor.ATTR_ADMIN_ID) : null;
        if (!(attr instanceof Number)) {
            throw new TenantAccessDeniedException(401, "未登录或身份无效");
        }
        TenantContext ctx = tenantContextResolver.resolveForAdmin(((Number) attr).intValue(), requestedStoreId, null);
        if (ctx.getSaasStoreId() == null) {
            throw new TenantAccessDeniedException(403, "账号没有可访问门店");
        }
        return ctx;
    }

    private static String asString(Object val) {
        return val == null ? null : val.toString().trim();
    }

    private static Long asLong(Object val) {
        if (val instanceof Number) {
            return ((Number) val).longValue();
        }
        if (val != null && !val.toString().trim().isEmpty()) {
            return Long.parseLong(val.toString().trim());
        }
        return null;
    }
}
