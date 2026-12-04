package com.lanf.saas;

import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/me/saas")
@ConditionalOnProperty(prefix = "opendine.saas.foundation", name = "enabled", havingValue = "true")
public class TenantFoundationController {
    private final TenantFoundationService service;

    public TenantFoundationController(TenantFoundationService service) {
        this.service = service;
    }

    @PostMapping("/tenants")
    public ResponseEntity<R> onboard(
            @RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer adminId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody OnboardRequest request) {
        if (adminId == null || adminId <= 0) {
            return ResponseEntity.status(401).body(R.error(401, "管理员未登录"));
        }
        try {
            return ResponseEntity.ok(R.ok().put("store",
                    service.onboard(adminId, key, request.tenantName, request.storeName)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(R.error(400, e.getMessage()));
        } catch (TenantFoundationService.RegistrationConflict e) {
            return ResponseEntity.status(409).body(R.error(409, "开通请求冲突或租户不可用"));
        }
    }

    @GetMapping("/stores")
    public ResponseEntity<R> stores(
            @RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer adminId,
            @RequestParam(value = "includeSuspended", defaultValue = "false") boolean includeSuspended) {
        if (adminId == null || adminId <= 0) {
            return ResponseEntity.status(401).body(R.error(401, "管理员未登录"));
        }
        return ResponseEntity.ok(R.ok().put("list", service.listStores(adminId, includeSuspended)));
    }

    public static class OnboardRequest {
        public String tenantName;
        public String storeName;
    }
}
