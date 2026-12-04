package com.lanf.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.audit.annotation.AuditLog;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.payment.PaymentErrorCodes;
import com.lanf.payment.support.PaymentAdminShopScope;
import com.lanf.saas.miniprogram.service.TenantMiniProgramConfigService;
import com.lanf.saas.miniprogram.service.WechatMiniProgramCredentialResolver;
import com.lanf.saas.tenant.entity.SaasStore;
import com.lanf.saas.tenant.mapper.SaasStoreMapper;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextHolder;
import com.lanf.saas.tenant.service.TenantContextResolver;
import com.lanf.util.AdminShopRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * 管理端：
 * 1. 自动识别 SaaS 租户已开通的小程序，支持一键同步/认领与加密凭据配置；
 * 2. 实时连通性校验与租户级小程序总开关；
 * 3. 门店级小程序点餐控制（自助点餐/堂食/打包/外卖/总营业）与线上/全渠道支付开关。
 */
@RestController
@RequestMapping("/admin/miniprogram")
public class AdminMiniProgramController {

    @Autowired
    private TenantMiniProgramConfigService miniProgramConfigService;

    @Autowired(required = false)
    private TenantContextResolver tenantContextResolver;

    @Autowired(required = false)
    private SaasStoreMapper saasStoreMapper;

    @Autowired(required = false)
    private PaymentAdminShopScope paymentAdminShopScope;

    @Autowired
    private HttpServletRequest request;

    @GetMapping("/config")
    public R getConfig(@RequestParam(required = false) Integer shopId) {
        Integer resolvedShopId = resolveShopId(shopId);
        long tenantId = resolveCurrentTenantId(resolvedShopId);
        return R.ok(miniProgramConfigService.getConfigView(tenantId, resolvedShopId, buildRequestHost()));
    }

    @PutMapping("/config")
    @AuditLog(module = "miniprogram", action = "update_config", target = "tenant_miniprogram")
    public R saveConfig(@RequestParam(required = false) Integer shopId,
                        @RequestBody(required = false) Map<String, Object> body) {
        Integer resolvedShopId = resolveShopId(shopId);
        long tenantId = resolveCurrentTenantId(resolvedShopId);
        Integer adminId = currentAdminId();
        try {
            Map<String, Object> saved = miniProgramConfigService.saveConfig(
                    tenantId, adminId, resolvedShopId, body, buildRequestHost());
            return R.ok("小程序配置已保存").put("data", saved);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return R.error(400, e.getMessage());
        }
    }

    @PostMapping("/adopt-detected")
    @AuditLog(module = "miniprogram", action = "adopt_detected", target = "tenant_miniprogram")
    public R adoptDetected(@RequestParam(required = false) Integer shopId,
                           @RequestBody(required = false) Map<String, Object> body) {
        Integer resolvedShopId = resolveShopId(shopId);
        long tenantId = resolveCurrentTenantId(resolvedShopId);
        Integer adminId = currentAdminId();
        try {
            Map<String, Object> result = miniProgramConfigService.adoptDetected(
                    tenantId, adminId, resolvedShopId, body, buildRequestHost());
            return R.ok(String.valueOf(result.getOrDefault("message", "已同步小程序配置"))).put("data", result);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return R.error(400, e.getMessage());
        }
    }

    @PutMapping("/operations")
    @AuditLog(module = "miniprogram", action = "update_operations", target = "shop_miniprogram_ops")
    public R saveOperations(@RequestParam(required = false) Integer shopId,
                            @RequestBody(required = false) Map<String, Object> body) {
        Integer targetShopId = resolveShopId(shopId);
        if ((targetShopId == null || targetShopId <= 0) && body != null && body.get("shopId") instanceof Number) {
            targetShopId = ((Number) body.get("shopId")).intValue();
        }
        if (targetShopId != null && targetShopId > 0 && paymentAdminShopScope != null
                && body != null && body.get("paymentCapabilities") instanceof Map) {
            R writeErr = paymentAdminShopScope.assertWritableShopId(targetShopId);
            if (writeErr != null) {
                return writeErr;
            }
        }
        long tenantId = resolveCurrentTenantId(targetShopId);
        Integer adminId = currentAdminId();
        try {
            Map<String, Object> updated = miniProgramConfigService.saveOperations(
                    tenantId, targetShopId, adminId, body, buildRequestHost());
            return R.ok("小程序点餐与支付设置已保存并即时生效").put("data", updated);
        } catch (IllegalArgumentException e) {
            return R.error(PaymentErrorCodes.MERCHANT_NOT_CONFIGURED, e.getMessage());
        } catch (IllegalStateException e) {
            return R.error(400, e.getMessage());
        }
    }

    @PostMapping("/verify")
    @AuditLog(module = "miniprogram", action = "verify_connectivity", target = "tenant_miniprogram")
    public R verify(@RequestParam(required = false) Integer shopId,
                    @RequestBody(required = false) Map<String, Object> body) {
        Integer resolvedShopId = resolveShopId(shopId);
        long tenantId = resolveCurrentTenantId(resolvedShopId);
        try {
            Map<String, Object> result = miniProgramConfigService.verifyConnectivity(tenantId, body);
            boolean ok = Boolean.TRUE.equals(result.get("ok"));
            R resp = ok ? R.ok(String.valueOf(result.get("message"))) : R.error(400, String.valueOf(result.get("message")));
            resp.put("data", result);
            return resp;
        } catch (IllegalArgumentException | IllegalStateException e) {
            return R.error(400, e.getMessage());
        }
    }

    @PostMapping("/status")
    @AuditLog(module = "miniprogram", action = "toggle_status", target = "tenant_miniprogram")
    public R toggleStatus(@RequestParam(required = false) Integer shopId,
                          @RequestBody(required = false) Map<String, Object> body) {
        Integer resolvedShopId = resolveShopId(shopId);
        long tenantId = resolveCurrentTenantId(resolvedShopId);
        Integer adminId = currentAdminId();
        boolean enabled = body != null && (Boolean.TRUE.equals(body.get("enabled"))
                || "true".equalsIgnoreCase(String.valueOf(body.get("enabled")))
                || "1".equals(String.valueOf(body.get("enabled"))));
        try {
            Map<String, Object> updated = miniProgramConfigService.toggleEnabled(
                    tenantId, adminId, resolvedShopId, enabled, buildRequestHost());
            return R.ok(enabled ? "已启用微信小程序服务" : "已停用微信小程序服务").put("data", updated);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return R.error(400, e.getMessage());
        }
    }

    private Integer resolveShopId(Integer explicitShopId) {
        if (explicitShopId != null && explicitShopId > 0) {
            return explicitShopId;
        }
        return request != null ? AdminShopRequest.getResolvedShopId(request) : null;
    }

    private long resolveCurrentTenantId(Integer resolvedShopId) {
        TenantContext ctx = TenantContextHolder.get();
        if (ctx != null && ctx.getTenantId() != null) {
            return ctx.getTenantId();
        }
        if (resolvedShopId != null && resolvedShopId > 0 && saasStoreMapper != null) {
            try {
                SaasStore store = saasStoreMapper.selectOne(
                        new QueryWrapper<SaasStore>()
                                .eq("legacy_shop_id", resolvedShopId)
                                .last("LIMIT 1"));
                if (store != null && store.getTenant_id() != null) {
                    return store.getTenant_id();
                }
            } catch (Exception ignored) {
                // fallback below
            }
        }
        Integer adminId = currentAdminId();
        if (adminId != null && tenantContextResolver != null) {
            try {
                TenantContext resolved = tenantContextResolver.resolveForAdmin(adminId, null, null);
                if (resolved != null && resolved.getTenantId() != null) {
                    return resolved.getTenantId();
                }
            } catch (Exception ignored) {
                // 单租户或尚未开通 SaaS 租户上下文时，回退至默认租户 0
            }
        }
        return WechatMiniProgramCredentialResolver.DEFAULT_TENANT_ID;
    }

    private Integer currentAdminId() {
        if (request == null) {
            return null;
        }
        Object attr = request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        if (attr instanceof Number) {
            return ((Number) attr).intValue();
        }
        return null;
    }

    private String buildRequestHost() {
        if (request == null) {
            return "";
        }
        String scheme = request.getHeader("X-Forwarded-Proto");
        if (!StringUtils.hasText(scheme)) {
            scheme = request.getScheme();
        }
        String host = request.getHeader("X-Forwarded-Host");
        if (!StringUtils.hasText(host)) {
            host = request.getServerName();
            int port = request.getServerPort();
            if (port > 0 && port != 80 && port != 443) {
                host = host + ":" + port;
            }
        }
        return scheme + "://" + host;
    }
}
