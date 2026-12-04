package com.lanf.saas.dashboard.controller;

import com.lanf.entity.R;
import com.lanf.entity.Shop;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import com.lanf.service.IAnalyticsService;
import com.lanf.service.IShopService;
import com.lanf.util.ShopBusinessWindowResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * T1-07 今日营业工作台免费接口。
 * 复用 ShopBusinessWindowResolver 与 IAnalyticsService.businessOverview，确保与同营业日原始收银对账完全一致。
 */
@RestController
@RequestMapping("/api/saas/v1/dashboard")
public class SaasDashboardController {

    @Autowired
    private TenantContextResolver tenantContextResolver;

    @Autowired
    private EntitlementService entitlementService;

    @Autowired
    private IShopService shopService;

    @Autowired
    private IAnalyticsService analyticsService;

    @Autowired
    private HttpServletRequest request;

    @GetMapping("/business-day")
    public R businessDay(
            @RequestParam(value = "saasStoreId", required = false) Long saasStoreId,
            @RequestParam(value = "shopId", required = false) Integer shopId,
            @RequestParam(value = "date", required = false) String date) {
        try {
            Object attr = request != null ? request.getAttribute(SysInterceptor.ATTR_ADMIN_ID) : null;
            if (!(attr instanceof Number)) {
                throw new TenantAccessDeniedException(401, "未登录或身份无效");
            }
            Long requestedStoreId = saasStoreId != null ? saasStoreId : parseLongHeader("X-Saas-Store-Id");
            Integer requestedShopId = shopId != null ? shopId : parseIntHeader("X-Shop-Id");
            TenantContext ctx = tenantContextResolver.resolveForAdmin(
                    ((Number) attr).intValue(), requestedStoreId, requestedShopId);

            // POS 基础工作台永远 fail-open，同时返回当前套餐权益概览供前端展示升级引导
            EntitlementDecision posDecision = entitlementService.checkFeature(
                    ctx.getTenantId(), ctx.getSaasStoreId(), "pos.order.history.basic");
            EntitlementDecision historyDecision = entitlementService.checkFeature(
                    ctx.getTenantId(), ctx.getSaasStoreId(), "analytics.history.view");

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("tenantId", ctx.getTenantId());
            data.put("saasStoreId", ctx.getSaasStoreId());
            data.put("legacyShopId", ctx.getLegacyShopId());
            data.put("sourceMode", ctx.getSourceMode());
            data.put("timezone", ctx.getTimezone());
            data.put("settleTime", ctx.getSettleTime());
            data.put("planCode", posDecision != null ? posDecision.getPlanCode() : "FREE");
            data.put("historyAnalyticsAllowed", historyDecision != null && historyDecision.isAllowed());

            if (ctx.getLegacyShopId() != null) {
                Shop shop = shopService.getById(ctx.getLegacyShopId());
                String[] window = ShopBusinessWindowResolver.resolveReportWindowText(shop, date, date);
                Map<String, Object> overview = analyticsService.businessOverview(
                        window[0], window[1], ctx.getLegacyShopId());
                data.put("windowStart", window[0]);
                data.put("windowEnd", window[1]);
                data.put("overview", overview != null ? overview : Collections.emptyMap());
            } else {
                data.put("windowStart", null);
                data.put("windowEnd", null);
                data.put("overview", Collections.emptyMap());
                data.put("emptyReason", "IMPORT_DATA_REQUIRED");
            }
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    private Long parseLongHeader(String name) {
        String val = request != null ? request.getHeader(name) : null;
        if (val == null || val.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(val.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer parseIntHeader(String name) {
        String val = request != null ? request.getHeader(name) : null;
        if (val == null || val.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(val.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
