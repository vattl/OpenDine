package com.lanf.saas.analytics;

import com.lanf.common.ApiException;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.SaasEndpoint;
import com.lanf.saas.SaasReadProjection;
import com.lanf.saas.TenantAccess;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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
public class SaasAnalyticsController {
    private final SaasAnalyticsService analytics;
    private final TenantAccess access;

    SaasAnalyticsController(SaasAnalyticsService analytics, TenantAccess access) {
        this.analytics = analytics;
        this.access = access;
    }

    @PostMapping(value = "/imports", consumes = "text/csv")
    public ResponseEntity<R> importBatch(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
            @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "through", required = false) String through, HttpServletRequest request) {
        int admin = requireActor(actor);
        byte[] input;
        try {
            input = SaasAnalyticsCsv.readBounded(request.getInputStream());
        } catch (IOException e) {
            throw new ApiException(400, "SAAS_INVALID_CSV", "无法读取 CSV 请求体");
        }
        return ok(analytics.importBatch(admin, tenantId, storeId, from, through, input));
    }

    @GetMapping("/metrics")
    public ResponseEntity<R> metrics(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
            @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "through", required = false) String through) {
        int admin = requireActor(actor);
        return ok(costProjection(admin, tenantId, storeId, analytics.metrics(admin, tenantId, storeId, from, through)));
    }

    @PostMapping("/diagnoses")
    public ResponseEntity<R> diagnose(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
            @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId, @RequestBody Period body) {
        int admin = requireActor(actor);
        if (body == null) {
            throw new ApiException(400, "SAAS_INVALID_PERIOD", "缺少营业日期间");
        }
        return ok(costProjection(admin, tenantId, storeId,
                analytics.diagnose(admin, tenantId, storeId, body.from, body.through)));
    }

    @GetMapping("/diagnoses/{reportId}")
    public ResponseEntity<R> report(@RequestAttribute(value = SysInterceptor.ATTR_ADMIN_ID, required = false) Integer actor,
            @PathVariable("tenantId") long tenantId, @PathVariable("storeId") long storeId,
            @PathVariable("reportId") long reportId) {
        int admin = requireActor(actor);
        return ok(costProjection(admin, tenantId, storeId, analytics.report(admin, tenantId, storeId, reportId)));
    }

    private Map<String, Object> costProjection(int admin, long tenantId, long storeId, Map<String, Object> evidence) {
        return access.hasStorePermission(admin, tenantId, storeId, TenantAccess.Permission.COST)
                ? evidence : SaasReadProjection.withoutCosts(evidence);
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

    public static final class Period {
        public String from;
        public String through;
    }
}
