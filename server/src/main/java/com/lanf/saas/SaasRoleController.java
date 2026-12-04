package com.lanf.saas;

import com.fasterxml.jackson.databind.JsonNode;
import com.lanf.common.ApiException;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashSet;
import java.util.Set;

@RestController
@SaasEndpoint
@RequestMapping("/admin/me/saas")
@ConditionalOnProperty(prefix = "opendine.saas.foundation", name = "enabled", havingValue = "true")
public class SaasRoleController {
    private final TenantRoleService roles;

    public SaasRoleController(TenantRoleService roles) {
        this.roles = roles;
    }

    @GetMapping("/tenants")
    public ResponseEntity<R> tenants(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok().put("list", roles.tenants(admin(actor))));
    }

    @GetMapping("/roles")
    public ResponseEntity<R> roles(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                                   @RequestParam("tenantId") long tenantId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(R.ok().put("list", roles.list(admin(actor), tenantId)));
    }

    @PostMapping("/roles/save")
    public R save(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                  @RequestBody JsonNode body) {
        long tenant = id(body.path("tenantId"));
        if (!body.path("name").isTextual() || !body.path("permissions").isArray() || body.path("permissions").size() > 4) {
            throw invalid();
        }
        Set<String> permissions = new LinkedHashSet<>();
        for (JsonNode permission : body.path("permissions")) {
            if (!permission.isTextual() || !permissions.add(permission.textValue())) {
                throw invalid();
            }
        }
        JsonNode role = body.get("roleId");
        return R.ok().put("role", roles.save(admin(actor), tenant, role == null || role.isNull() ? null : id(role),
                body.path("name").textValue(), permissions));
    }

    @PostMapping("/roles/assign")
    public R assign(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                    @RequestBody JsonNode body) {
        JsonNode member = body.path("memberAdminId");
        if (!body.has("roleId") || !member.isIntegralNumber() || !member.canConvertToInt() || member.intValue() <= 0) {
            throw invalid();
        }
        JsonNode role = body.get("roleId");
        roles.assign(admin(actor), id(body.path("tenantId")), member.intValue(), role.isNull() ? null : id(role));
        return R.ok();
    }

    @PostMapping("/roles/disable")
    public R disable(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                     @RequestBody JsonNode body) {
        return R.ok().put("role", roles.disable(admin(actor), id(body.path("tenantId")), id(body.path("roleId"))));
    }

    private static long id(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() <= 0) {
            throw invalid();
        }
        return value.longValue();
    }

    private static int admin(Integer actor) {
        if (actor == null || actor <= 0) {
            throw new ApiException(401, "SAAS_AUTH_REQUIRED", "管理员未登录");
        }
        return actor;
    }

    private static ApiException invalid() {
        return new ApiException(400, "SAAS_CUSTOM_ROLE_INVALID", "角色请求参数无效");
    }
}
