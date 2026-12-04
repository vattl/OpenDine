package com.lanf.saas.ingestion.controller;

import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.ingestion.entity.SaasImportBatch;
import com.lanf.saas.ingestion.service.SaasImportService;
import com.lanf.saas.ingestion.service.SaasOrderWorkbook;
import java.io.IOException;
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
 * SaaS V1 数据接入与 CSV 历史订单导入接口（T2-01/T2-02）。
 */
@RestController
@RequestMapping("/api/saas/v1/imports")
public class SaasImportController {

    @Autowired
    private SaasImportService saasImportService;

    @Autowired
    private EntitlementService entitlementService;

    @Autowired
    private TenantContextResolver tenantContextResolver;

    @Autowired
    private HttpServletRequest request;

    @PostMapping("/csv")
    public R importCsv(@RequestBody(required = false) Map<String, Object> body) {
        if (body == null) {
            return R.error(400, "请求体不能为空");
        }
        String fileName = asString(body.get("fileName"));
        String externalProvider = asString(body.get("externalProvider"));
        String csvContent = asString(body.get("csvContent"));
        Long requestedStoreId = asLong(body.get("saasStoreId"));
        @SuppressWarnings("unchecked")
        Map<String, String> columnMapping = body.get("columnMapping") instanceof Map
                ? (Map<String, String>) body.get("columnMapping")
                : null;

        try {
            TenantContext ctx = resolveCurrentContext(requestedStoreId);
            Long effectiveStoreId = requestedStoreId != null ? requestedStoreId : ctx.getSaasStoreId();
            EntitlementDecision decision = entitlementService.requireFeature(
                    ctx.getTenantId(), effectiveStoreId, "data.import.csv");
            if (!decision.isAllowed()) {
                return R.error(403, decision.getMessage() != null
                        ? decision.getMessage()
                        : "当前套餐不支持 CSV 数据导入，请升级套餐");
            }
            Map<String, Object> data = saasImportService.importCsvOrders(
                    ctx.getTenantId(),
                    effectiveStoreId,
                    ctx.getMemberId(),
                    fileName,
                    externalProvider,
                    csvContent,
                    columnMapping);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return R.error(400, e.getMessage());
        }
    }

    @PostMapping(value = "/xlsx", consumes = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public R importXlsx(@RequestParam(value = "saasStoreId", required = false) Long requestedStoreId,
                        @RequestParam(value = "fileName", defaultValue = "import.xlsx") String fileName,
                        @RequestParam(value = "externalProvider", required = false) String provider) {
        try {
            TenantContext ctx = resolveCurrentContext(requestedStoreId);
            Long storeId = requestedStoreId != null ? requestedStoreId : ctx.getSaasStoreId();
            EntitlementDecision decision = entitlementService.requireFeature(ctx.getTenantId(), storeId, "data.import.csv");
            if (!decision.isAllowed()) {
                return R.error(403, decision.getMessage());
            }
            byte[] contents = SaasOrderWorkbook.read(request.getInputStream());
            return R.ok(saasImportService.importXlsxOrders(ctx.getTenantId(), storeId, ctx.getMemberId(),
                    fileName, provider, contents));
        } catch (TenantAccessDeniedException ex) {
            return R.error(ex.getCode(), ex.getMessage());
        } catch (IOException | IllegalArgumentException | IllegalStateException ex) {
            return R.error(400, ex.getMessage());
        }
    }

    @GetMapping("/batches")
    public R listBatches(@RequestParam(value = "saasStoreId", required = false) Long requestedStoreId) {
        try {
            TenantContext ctx = resolveCurrentContext(requestedStoreId);
            Long effectiveStoreId = requestedStoreId != null ? requestedStoreId : ctx.getSaasStoreId();
            List<SaasImportBatch> batches = saasImportService.listBatches(ctx.getTenantId(), effectiveStoreId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("batches", batches);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    @GetMapping("/batches/{batchId}")
    public R getBatchDetail(@PathVariable("batchId") Long batchId) {
        try {
            TenantContext ctx = resolveCurrentContext(null);
            return R.ok(saasImportService.getBatchDetail(ctx.getTenantId(), ctx.authorizedStoreIds(), batchId));
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        } catch (IllegalArgumentException e) {
            return R.error(404, e.getMessage());
        }
    }

    @PostMapping("/batches/{batchId}/rollback")
    public R rollbackBatch(@PathVariable("batchId") Long batchId) {
        try {
            TenantContext ctx = resolveCurrentContext(null);
            SaasImportBatch batch = saasImportService.rollbackBatch(ctx.getTenantId(), ctx.authorizedStoreIds(), batchId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("batch", batch);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        } catch (IllegalArgumentException e) {
            return R.error(404, e.getMessage());
        }
    }

    @GetMapping("/health")
    public R getHealth(@RequestParam(value = "saasStoreId", required = false) Long requestedStoreId) {
        try {
            TenantContext ctx = resolveCurrentContext(requestedStoreId);
            Long effectiveStoreId = requestedStoreId != null ? requestedStoreId : ctx.getSaasStoreId();
            return R.ok(saasImportService.getIngestionHealth(ctx.getTenantId(), effectiveStoreId));
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    private TenantContext resolveCurrentContext(Long requestedStoreId) {
        Object attr = request != null ? request.getAttribute(SysInterceptor.ATTR_ADMIN_ID) : null;
        if (!(attr instanceof Number)) {
            throw new TenantAccessDeniedException(401, "未登录或身份无效");
        }
        TenantContext ctx = tenantContextResolver.resolveForAdmin(((Number) attr).intValue(), requestedStoreId, null);
        if (ctx.getSaasStoreId() == null) {
            throw new TenantAccessDeniedException(403, "账号没有可访问门店");
        }
        return ctx;
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Long asLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        return Long.parseLong(text);
    }
}
