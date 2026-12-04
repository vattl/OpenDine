package com.lanf.saas.tenant.controller;

import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.tenant.entity.SaasStore;
import com.lanf.saas.tenant.entity.SaasTenant;
import com.lanf.saas.tenant.service.SaasTenantProvisioningService;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SaaS V1 租户与门店上下文接口（T1-02）。
 * 所有租户与门店作用域均由服务端依据已验签 JWT + saas_member 解析，绝不信任客户端传入 tenant_id。
 */
@RestController
@RequestMapping("/api/saas/v1")
public class SaasTenantController {

    @Autowired
    private TenantContextResolver tenantContextResolver;
    @Autowired
    private SaasTenantProvisioningService saasTenantProvisioningService;
    @Autowired
    private HttpServletRequest request;

    @GetMapping("/me/stores")
    public R listMyStores() {
        Integer adminId = currentAdminId();
        try {
            TenantContext ctx = tenantContextResolver.resolveForAdmin(adminId, null, null);
            List<Map<String, Object>> stores = new ArrayList<>();
            for (SaasStore s : ctx.getAccessibleStores()) {
                stores.add(toStoreMap(s));
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("tenantId", ctx.getTenantId());
            data.put("tenantCode", ctx.getTenantCode());
            data.put("roleCode", ctx.getRoleCode());
            data.put("stores", stores);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    @GetMapping("/me/context")
    public R currentContext(@RequestParam(required = false) Long saasStoreId,
                            @RequestParam(required = false) Integer shopId) {
        Integer adminId = currentAdminId();
        Long requestedSaasStoreId = saasStoreId != null ? saasStoreId : parseLongHeader("X-Saas-Store-Id");
        Integer requestedShopId = shopId != null ? shopId : parseIntHeader("X-Shop-Id");
        try {
            TenantContext ctx = tenantContextResolver.resolveForAdmin(
                    adminId, requestedSaasStoreId, requestedShopId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("tenantId", ctx.getTenantId());
            data.put("tenantCode", ctx.getTenantCode());
            data.put("memberId", ctx.getMemberId());
            data.put("roleCode", ctx.getRoleCode());
            data.put("saasStoreId", ctx.getSaasStoreId());
            data.put("legacyShopId", ctx.getLegacyShopId());
            data.put("sourceMode", ctx.getSourceMode());
            data.put("timezone", ctx.getTimezone());
            data.put("settleTime", ctx.getSettleTime());
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    @PostMapping("/tenants/init")
    public R initTenant(@RequestBody(required = false) Map<String, Object> body) {
        Integer adminId = currentAdminId();
        if (adminId == null) {
            return R.error(401, "未登录或登录已过期");
        }
        String tenantName = body != null ? str(body.get("tenantName")) : null;
        String storeName = body != null ? str(body.get("storeName")) : null;
        if ((tenantName == null || tenantName.isEmpty()) && storeName != null && !storeName.isEmpty()) {
            tenantName = storeName;
        }
        String sourceMode = body != null ? str(body.get("sourceMode")) : null;
        String timezone = body != null ? str(body.get("timezone")) : null;
        String settleTime = body != null ? str(body.get("settleTime")) : null;
        try {
            SaasTenant tenant = saasTenantProvisioningService.createTenantForAdmin(adminId, tenantName);
            R res = R.ok("SaaS 服务开通成功");
            Map<String, Object> tenantMap = new LinkedHashMap<>();
            tenantMap.put("tenantId", tenant.getId());
            tenantMap.put("tenantCode", tenant.getTenant_code());
            tenantMap.put("name", tenant.getName());
            tenantMap.put("status", tenant.getStatus());
            res.put("tenant", tenantMap);
            if (storeName != null && !storeName.isEmpty()) {
                SaasStore createdStore = saasTenantProvisioningService.createStoreForAdmin(
                        adminId, storeName, sourceMode, timezone, settleTime);
                res.put("store", toStoreMap(createdStore));
            }
            return res;
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        } catch (IllegalArgumentException e) {
            return R.error(400, e.getMessage());
        }
    }

    @PostMapping("/stores")
    public R createStore(@RequestBody Map<String, Object> body) {
        Integer adminId = currentAdminId();
        if (adminId == null) {
            return R.error(401, "未登录或登录已过期");
        }
        if (body == null) {
            return R.error(400, "请求体不能为空");
        }
        String name = str(body.get("name"));
        String sourceMode = str(body.get("sourceMode"));
        String timezone = str(body.get("timezone"));
        String settleTime = str(body.get("settleTime"));
        try {
            SaasStore created = saasTenantProvisioningService.createStoreForAdmin(
                    adminId, name, sourceMode, timezone, settleTime);
            R res = R.ok("门店创建成功");
            res.put("store", toStoreMap(created));
            return res;
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        } catch (IllegalArgumentException e) {
            return R.error(400, e.getMessage());
        }
    }

    private Integer currentAdminId() {
        Object attr = request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        return attr instanceof Number ? ((Number) attr).intValue() : null;
    }

    private Long parseLongHeader(String headerName) {
        String raw = request.getHeader(headerName);
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer parseIntHeader(String headerName) {
        String raw = request.getHeader(headerName);
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String str(Object v) {
        return v == null ? null : v.toString().trim();
    }

    private static Map<String, Object> toStoreMap(SaasStore s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("saasStoreId", s.getId());
        m.put("tenantId", s.getTenant_id());
        m.put("legacyShopId", s.getLegacy_shop_id());
        m.put("name", s.getName());
        m.put("sourceMode", s.getSource_mode());
        m.put("timezone", s.getTimezone());
        m.put("settleTime", s.getSettle_time());
        m.put("status", s.getStatus());
        return m;
    }
}
