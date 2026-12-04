package com.lanf.saas;

import com.fasterxml.jackson.databind.JsonNode;
import com.lanf.common.ApiException;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@SaasEndpoint
@RequestMapping("/admin/me/saas/lifecycle")
@ConditionalOnProperty(prefix = "opendine.saas.foundation", name = "enabled", havingValue = "true")
public class TenantLifecycleController {
    private final TenantLifecycleService service;

    public TenantLifecycleController(TenantLifecycleService service) {
        this.service = service;
    }

    @GetMapping("/members")
    public R members(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                     @RequestParam("tenantId") Long tenantId,
                     @RequestParam(value = "afterId", defaultValue = "0") long afterId,
                     @RequestParam(value = "limit", defaultValue = "100") int limit) {
        return R.ok().put("page", service.members(admin(actor), required(tenantId), afterId, limit));
    }

    @GetMapping("/invitations")
    public R invitations(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                         @RequestParam(value = "tenantId", required = false) Long tenantId,
                         @RequestParam(value = "afterId", defaultValue = "0") long afterId,
                         @RequestParam(value = "limit", defaultValue = "100") int limit) {
        if (tenantId != null) {
            required(tenantId);
        }
        return R.ok().put("page", service.invitations(admin(actor), tenantId, afterId, limit));
    }

    @PostMapping("/invite")
    public R invite(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                    @RequestBody InviteRequest request) {
        return R.ok().put("invitation", service.invite(admin(actor), required(request.tenantId),
                member(request.memberAdminId), required(request.storeId), request.roleCode));
    }

    @PostMapping("/accept")
    public R accept(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                    @RequestBody InvitationRequest request) {
        return R.ok().put("invitation", service.accept(admin(actor), required(request.tenantId),
                required(request.invitationId)));
    }

    @PostMapping("/decline")
    public R decline(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                     @RequestBody InvitationRequest request) {
        return R.ok().put("invitation", service.decline(admin(actor), required(request.tenantId),
                required(request.invitationId)));
    }

    @PostMapping("/revoke-invite")
    public R revokeInvite(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                          @RequestBody InvitationRequest request) {
        return R.ok().put("invitation", service.revokeInvite(admin(actor), required(request.tenantId),
                required(request.invitationId)));
    }

    @PostMapping("/grant")
    public R grant(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                   @RequestBody StoreMemberRequest request) {
        service.grant(admin(actor), required(request.tenantId), member(request.memberAdminId), required(request.storeId));
        return R.ok();
    }

    @PostMapping("/revoke")
    public R revoke(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                    @RequestBody StoreMemberRequest request) {
        service.revoke(admin(actor), required(request.tenantId), member(request.memberAdminId), required(request.storeId));
        return R.ok();
    }

    @PostMapping("/remove")
    public R remove(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                    @RequestBody MemberRequest request) {
        service.remove(admin(actor), required(request.tenantId), member(request.memberAdminId));
        return R.ok();
    }

    @PostMapping("/leave")
    public R leave(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                   @RequestBody TenantRequest request) {
        service.leave(admin(actor), required(request.tenantId));
        return R.ok();
    }

    @PostMapping("/suspend")
    public R suspend(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                     @RequestBody TenantRequest request) {
        return R.ok().put("status", service.suspend(admin(actor), required(request.tenantId)));
    }

    @PostMapping("/resume")
    public R resume(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                    @RequestBody TenantRequest request) {
        return R.ok().put("status", service.resume(admin(actor), required(request.tenantId)));
    }

    @GetMapping(value = "/export", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<TenantLifecycleService.Page> export(
            @RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
            @RequestParam("tenantId") Long tenantId,
            @RequestParam(value = "collection", defaultValue = "tenant") String collection,
            @RequestParam(value = "afterId", defaultValue = "0") long afterId,
            @RequestParam(value = "limit", defaultValue = "100") int limit) {
        TenantLifecycleService.Page page = service.export(admin(actor), required(tenantId), collection, afterId, limit);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"tenant-" + tenantId + "-export.json\"")
                .body(page);
    }

    @PostMapping("/delete")
    public R delete(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                    @RequestBody DeleteRequest request) {
        return R.ok().put("status", service.delete(admin(actor), required(request.tenantId), request.confirmation));
    }

    private static int admin(Integer actor) {
        if (actor == null || actor <= 0) {
            throw new ApiException(401, "SAAS_AUTH_REQUIRED", "管理员未登录");
        }
        return actor;
    }

    private static long required(Long id) {
        if (id == null || id <= 0) {
            throw new ApiException(400, "SAAS_LIFECYCLE_INVALID", "租户、邀请或门店编号无效");
        }
        return id;
    }

    private static long required(JsonNode id) {
        if (id == null || !id.isIntegralNumber() || !id.canConvertToLong()) {
            throw new ApiException(400, "SAAS_LIFECYCLE_INVALID", "租户、邀请或门店编号无效");
        }
        return required(id.longValue());
    }

    private static int member(JsonNode id) {
        if (id == null || !id.isIntegralNumber() || !id.canConvertToInt() || id.intValue() <= 0) {
            throw new ApiException(400, "SAAS_LIFECYCLE_INVALID", "成员编号无效");
        }
        return id.intValue();
    }

    public static class TenantRequest {
        public JsonNode tenantId;
    }

    public static class MemberRequest extends TenantRequest {
        public JsonNode memberAdminId;
    }

    public static class StoreMemberRequest extends MemberRequest {
        public JsonNode storeId;
    }

    public static class InviteRequest extends StoreMemberRequest {
        public String roleCode;
    }

    public static class InvitationRequest extends TenantRequest {
        public JsonNode invitationId;
    }

    public static class DeleteRequest extends TenantRequest {
        public String confirmation;
    }
}
