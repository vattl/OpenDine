package com.lanf.saas.billing.controller;

import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.billing.entity.SaasTenantNotice;
import com.lanf.saas.billing.service.SaasSubscriptionLifecycleService;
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
 * SaaS V1 租户站内订阅到期/降级提醒接口（T1-06）。
 */
@RestController
@RequestMapping("/api/saas/v1/notices")
public class SaasNoticeController {

    @Autowired
    private SaasSubscriptionLifecycleService lifecycleService;

    @Autowired
    private TenantContextResolver tenantContextResolver;

    @Autowired
    private HttpServletRequest request;

    @GetMapping
    public R listNotices(@RequestParam(value = "unreadOnly", required = false, defaultValue = "false") boolean unreadOnly) {
        try {
            TenantContext ctx = resolveCurrentContext();
            List<SaasTenantNotice> notices = lifecycleService.listNotices(ctx.getTenantId(), unreadOnly);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("notices", notices);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    @PostMapping("/{id}/read")
    public R markRead(@PathVariable("id") Long id) {
        try {
            TenantContext ctx = resolveCurrentContext();
            SaasTenantNotice updated = lifecycleService.markNoticeRead(ctx.getTenantId(), id);
            if (updated == null) {
                return R.error(404, "消息不存在");
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("notice", updated);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    private TenantContext resolveCurrentContext() {
        Object attr = request != null ? request.getAttribute(SysInterceptor.ATTR_ADMIN_ID) : null;
        if (!(attr instanceof Number)) {
            throw new TenantAccessDeniedException(401, "未登录或身份无效");
        }
        return tenantContextResolver.resolveForAdmin(((Number) attr).intValue(), null, null);
    }
}
