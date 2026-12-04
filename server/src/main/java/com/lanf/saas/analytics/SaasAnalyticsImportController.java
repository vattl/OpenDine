package com.lanf.saas.analytics;

import com.fasterxml.jackson.databind.JsonNode;
import com.lanf.common.ApiException;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.SaasEndpoint;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;

@SaasEndpoint
@RestController
@RequestMapping("/admin/me/saas/tenants/{tenantId}/stores/{storeId}/analytics")
@ConditionalOnProperty(prefix = "opendine.saas.foundation", name = "enabled", havingValue = "true")
public class SaasAnalyticsImportController {
    private final SaasAnalyticsService analytics;
    private final SaasPosSourceService pos;

    SaasAnalyticsImportController(SaasAnalyticsService analytics, SaasPosSourceService pos) {
        this.analytics = analytics;
        this.pos = pos;
    }

    @PostMapping(value = "/imports/excel", consumes = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public ResponseEntity<R> importWorkbook(
            @RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
            @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "through", required = false) String through, HttpServletRequest request) {
        int admin = requireActor(actor);
        byte[] input;
        try {
            input = SaasAnalyticsCsv.readBounded(request.getInputStream());
        } catch (IOException e) {
            throw new ApiException(400, "SAAS_INVALID_XLSX", "无法读取 Excel 请求体");
        }
        return ok(analytics.importWorkbook(admin, tenantId, storeId, from, through, input));
    }

    @GetMapping("/pos-binding")
    public ResponseEntity<R> binding(
            @RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
            @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId) {
        return ok(pos.binding(requireActor(actor), tenantId, storeId));
    }

    @PutMapping(value = "/pos-binding", consumes = "application/json")
    public ResponseEntity<R> bind(
            @RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
            @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId,
            @RequestBody JsonNode body) {
        int admin = requireActor(actor);
        JsonNode legacyShop = body == null ? null : body.path("legacyShopId");
        if (legacyShop == null || !legacyShop.isIntegralNumber() || !legacyShop.canConvertToInt() || legacyShop.intValue() <= 0) {
            throw new ApiException(400, "SAAS_POS_INVALID_SOURCE", "请输入有效的原 POS 门店编号");
        }
        return ok(pos.bind(admin, tenantId, storeId, legacyShop.intValue()));
    }

    @DeleteMapping("/pos-binding")
    public ResponseEntity<R> revoke(
            @RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
            @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId) {
        return ok(pos.revoke(requireActor(actor), tenantId, storeId));
    }

    @PostMapping("/imports/pos")
    public ResponseEntity<R> importPos(
            @RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
            @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "through", required = false) String through) {
        return ok(pos.importClosedDays(requireActor(actor), tenantId, storeId, from, through));
    }

    private static int requireActor(Integer actor) {
        if (actor == null || actor <= 0) {
            throw new ApiException(401, "SAAS_AUTH_REQUIRED", "管理员未登录");
        }
        return actor;
    }

    private static ResponseEntity<R> ok(Map<String, Object> data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok().put("data", data));
    }
}
