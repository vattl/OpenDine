package com.lanf.saas.entitlement.controller;

import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SaaS V1 套餐与权益查询接口（T1-04）。
 * 所有租户作用域均由服务端依据已验签 JWT + TenantContextResolver 解析，绝不信任客户端传入 tenant_id。
 */
@RestController
@RequestMapping("/api/saas/v1")
public class SaasEntitlementController {

    @Autowired
    private EntitlementService entitlementService;

    @Autowired
    private TenantContextResolver tenantContextResolver;

    @Autowired
    private HttpServletRequest request;

    @GetMapping("/plans")
    public R listPlans() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("plans", entitlementService.listActivePlans());
        return R.ok(data);
    }

    @GetMapping("/entitlements")
    public R currentEntitlements() {
        try {
            TenantContext ctx = resolveCurrentContext(null, null);
            return R.ok(entitlementService.getEntitlementSummary(ctx.getTenantId()));
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    @PostMapping("/entitlements/check")
    public R checkEntitlement(@RequestBody(required = false) Map<String, Object> body) {
        String featureKey = body != null && body.get("featureKey") != null
                ? body.get("featureKey").toString().trim()
                : "";
        if (featureKey.isEmpty()) {
            return R.error(400, "featureKey 不能为空");
        }
        Long requestedStoreId = parseLong(body != null ? body.get("saasStoreId") : null);
        try {
            TenantContext ctx = resolveCurrentContext(requestedStoreId, null);
            Long effectiveStoreId = requestedStoreId != null ? requestedStoreId : ctx.getSaasStoreId();
            EntitlementDecision decision = entitlementService.checkFeature(ctx.getTenantId(), effectiveStoreId, featureKey);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("decision", decision);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    private TenantContext resolveCurrentContext(Long requestedSaasStoreId, Integer requestedShopId) {
        Object attr = request != null ? request.getAttribute(SysInterceptor.ATTR_ADMIN_ID) : null;
        if (!(attr instanceof Number)) {
            throw new TenantAccessDeniedException(401, "未登录或身份无效");
        }
        return tenantContextResolver.resolveForAdmin(
                ((Number) attr).intValue(),
                requestedSaasStoreId,
                requestedShopId);
    }

    private static Long parseLong(Object val) {
        if (val instanceof Number) {
            return ((Number) val).longValue();
        }
        if (val != null) {
            try {
                return Long.parseLong(val.toString().trim());
            } catch (NumberFormatException ignore) {
                return null;
            }
        }
        return null;
    }
}
