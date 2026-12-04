package com.lanf.saas.analytics;

import com.fasterxml.jackson.databind.JsonNode;
import com.lanf.common.ApiException;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.SaasEndpoint;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@SaasEndpoint
@RestController
@RequestMapping("/admin/me/saas/tenants/{tenantId}/stores/{storeId}/scheduled-reports")
@ConditionalOnProperty(prefix = "opendine.saas.foundation", name = "enabled", havingValue = "true")
public class SaasScheduledReportController {
    private final SaasScheduledReportService reports;

    SaasScheduledReportController(SaasScheduledReportService reports) {
        this.reports = reports;
    }

    @GetMapping("/settings")
    public ResponseEntity<R> settings(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                                      @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId) {
        return response(reports.settings(requireActor(actor), tenantId, storeId));
    }

    @PutMapping("/settings")
    public ResponseEntity<R> save(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                                  @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId,
                                  @RequestBody JsonNode body) {
        int admin = requireActor(actor);
        if (body == null || !body.isObject()) {
            throw invalidSettings();
        }
        return response(reports.saveSettings(admin, tenantId, storeId, readFlag(body, "dailyEnabled"),
                readFlag(body, "weeklyEnabled"), readInt(body, "weekStartsOn"), readInt(body, "delayMinutes")));
    }

    @GetMapping
    public ResponseEntity<R> list(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                                  @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId,
                                  @RequestParam(value = "afterId", defaultValue = "0") long afterId,
                                  @RequestParam(value = "limit", defaultValue = "25") int limit,
                                  @RequestParam(value = "kind", required = false) String kind) {
        return response(reports.list(requireActor(actor), tenantId, storeId, afterId, limit, kind));
    }

    @GetMapping("/{reportId}")
    public ResponseEntity<R> report(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
                                    @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId,
                                    @PathVariable("reportId") long reportId) {
        return response(reports.report(requireActor(actor), tenantId, storeId, reportId));
    }

    private static boolean readFlag(JsonNode body, String key) {
        JsonNode value = body.path(key);
        if (!value.isBoolean()) {
            throw invalidSettings();
        }
        return value.booleanValue();
    }

    private static int readInt(JsonNode body, String key) {
        JsonNode value = body.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw invalidSettings();
        }
        return value.intValue();
    }

    private static int requireActor(Integer actor) {
        if (actor == null || actor <= 0) {
            throw new ApiException(401, "SAAS_AUTH_REQUIRED", "管理员未登录");
        }
        return actor;
    }

    private static ApiException invalidSettings() {
        return new ApiException(400, "SAAS_SCHEDULED_REPORT_INVALID", "自动报告计划参数无效");
    }

    private static ResponseEntity<R> response(Map<String, Object> data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok().put("data", data));
    }
}
