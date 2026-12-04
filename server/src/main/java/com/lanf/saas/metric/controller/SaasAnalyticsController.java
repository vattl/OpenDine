package com.lanf.saas.metric.controller;

import com.lanf.entity.R;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.metric.service.SaasMetricService;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * SaaS V1 专业版经营趋势、渠道分析与内部 POS 规范投影接口（T2-02 / T2-03）。
 */
@RestController("v2SaasAnalyticsController")
@RequestMapping("/api/saas/v1/analytics")
public class SaasAnalyticsController {

    @Autowired
    private SaasMetricService saasMetricService;

    @Autowired
    private EntitlementService entitlementService;

    @Autowired
    private TenantContextResolver tenantContextResolver;

    @Autowired
    private HttpServletRequest request;

    @Autowired
    private IAdminShopAccessService legacyShops;

    @Autowired
    private IAdminPermissionService legacyPermissions;

    @GetMapping("/trends")
    public R getTrends(@RequestParam(value = "saasStoreId", required = false) Long requestedStoreId,
                       @RequestParam(value = "fromDate", required = false) String fromDate,
                       @RequestParam(value = "toDate", required = false) String toDate) {
        try {
            TenantContext ctx = resolveCurrentContext(requestedStoreId);
            Long effectiveStoreId = requestedStoreId != null ? requestedStoreId : ctx.getSaasStoreId();
            EntitlementDecision decision = entitlementService.requireFeature(
                    ctx.getTenantId(), effectiveStoreId, "analytics.history.view");
            if (!decision.isAllowed()) {
                return R.error(403, decision.getMessage() != null
                        ? decision.getMessage()
                        : "当前套餐不支持多日趋势与跨来源分析，请升级专业版");
            }
            return R.ok(saasMetricService.getTrendMetrics(ctx.getTenantId(), effectiveStoreId, fromDate, toDate));
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    @PostMapping("/sync-pos")
    public R syncPos(@RequestBody(required = false) Map<String, Object> body) {
        Long requestedStoreId = body != null ? asLong(body.get("saasStoreId")) : null;
        String fromDate = body != null ? asString(body.get("fromDate")) : null;
        String toDate = body != null ? asString(body.get("toDate")) : null;
        try {
            TenantContext ctx = resolveCurrentContext(requestedStoreId);
            Long effectiveStoreId = requestedStoreId != null ? requestedStoreId : ctx.getSaasStoreId();
            Integer shop = ctx.getLegacyShopId();
            if (shop == null || !legacyShops.listAccessibleShopIds(ctx.getAdminId()).contains(shop)
                    || (!legacyShops.isSuperAdmin(ctx.getAdminId())
                    && !legacyPermissions.getPermissionCodesByAdminId(ctx.getAdminId()).contains("report:export"))) {
                return R.error(403, "无权读取这家 POS 门店的关账报表");
            }
            if (!entitlementService.requireFeature(ctx.getTenantId(), effectiveStoreId, "analytics.history.view").isAllowed()) {
                return R.error(403, "当前套餐未开通历史报表");
            }
            return R.ok(saasMetricService.syncInternalPosOrders(
                    ctx.getTenantId(), effectiveStoreId, ctx.getLegacyShopId(), fromDate, toDate));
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
