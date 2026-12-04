package com.lanf.saas.billing.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.billing.entity.SaasBillingOrder;
import com.lanf.saas.billing.service.SaasBillingService;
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
 * SaaS V1 平台订阅账单与支付回调接口（T1-05）。
 * 严禁信任前端传入 tenantId 或应付金额；所有账单金额与租户归属由服务端计算与校验。
 */
@RestController("v2SaasBillingController")
@RequestMapping("/api/saas/v1/billing")
public class SaasBillingController {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private SaasBillingService saasBillingService;

    @Autowired
    private TenantContextResolver tenantContextResolver;

    @Autowired
    private HttpServletRequest request;

    @PostMapping("/orders")
    public R createOrder(@RequestBody(required = false) Map<String, Object> body) {
        if (body == null) {
            return R.error(400, "请求体不能为空");
        }
        String planCode = asString(body.get("planCode"));
        String billingCycle = asString(body.get("billingCycle"));
        String clientIdempotencyKey = asString(body.get("clientIdempotencyKey"));
        Long requestedStoreId = asLong(body.get("saasStoreId"));

        try {
            TenantContext ctx = resolveCurrentContext(requestedStoreId);
            Long effectiveStoreId = requestedStoreId != null ? requestedStoreId : ctx.getSaasStoreId();
            SaasBillingOrder order = saasBillingService.createOrder(
                    ctx.getTenantId(),
                    effectiveStoreId,
                    planCode,
                    billingCycle,
                    clientIdempotencyKey);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("order", order);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return R.error(400, e.getMessage());
        }
    }

    @GetMapping("/orders")
    public R listOrders() {
        try {
            TenantContext ctx = resolveCurrentContext(null);
            List<SaasBillingOrder> orders = saasBillingService.listOrders(ctx.getTenantId());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("orders", orders);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    @GetMapping("/orders/{orderNo}")
    public R getOrder(@PathVariable("orderNo") String orderNo) {
        try {
            TenantContext ctx = resolveCurrentContext(null);
            SaasBillingOrder order = saasBillingService.getOrderByNo(ctx.getTenantId(), orderNo);
            if (order == null) {
                return R.error(404, "账单不存在");
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("order", order);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    @GetMapping("/summary")
    public R summary() {
        try {
            TenantContext ctx = resolveCurrentContext(null);
            return R.ok(saasBillingService.getTenantBillingSummary(ctx.getTenantId()));
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        }
    }

    @PostMapping("/orders/{orderNo}/pay-balance")
    public R payWithBalance(@PathVariable("orderNo") String orderNo) {
        try {
            TenantContext ctx = resolveCurrentContext(null);
            Object adminAttr = request != null ? request.getAttribute(SysInterceptor.ATTR_ADMIN_ID) : null;
            Integer adminId = adminAttr instanceof Number ? ((Number) adminAttr).intValue() : null;
            Map<String, Object> result = saasBillingService.payOrderWithPlatformBalance(
                    ctx.getTenantId(), orderNo, adminId);
            return R.ok(result);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return R.error(400, e.getMessage());
        }
    }

    @PostMapping("/orders/{orderNo}/cancel")
    public R cancelOrder(@PathVariable("orderNo") String orderNo) {
        try {
            TenantContext ctx = resolveCurrentContext(null);
            SaasBillingOrder order = saasBillingService.cancelOrder(ctx.getTenantId(), orderNo);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("order", order);
            return R.ok(data);
        } catch (TenantAccessDeniedException e) {
            return R.error(e.getCode(), e.getMessage());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return R.error(400, e.getMessage());
        }
    }

    @PostMapping("/callback/{channel}")
    @SuppressWarnings("unchecked")
    public R paymentCallback(
            @PathVariable("channel") String channel,
            @RequestHeader(value = "X-Saas-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Saas-Nonce", required = false) String nonce,
            @RequestHeader(value = "X-Saas-Signature", required = false) String signature,
            @RequestBody(required = false) String rawBody) {
        if (!saasBillingService.verifyConfiguredWebhookSignature(timestamp, nonce, rawBody, signature)) {
            return R.error(403, "回调签名校验失败");
        }
        try {
            Map<String, Object> payload = rawBody != null && !rawBody.trim().isEmpty()
                    ? MAPPER.readValue(rawBody, Map.class)
                    : java.util.Collections.emptyMap();
            String orderNo = asString(payload.get("orderNo"));
            String providerTxnId = asString(payload.get("providerTxnId"));
            String providerEventId = asString(payload.get("providerEventId"));
            Long amountFen = asLong(payload.get("amountFen"));

            Map<String, Object> result = saasBillingService.handlePaymentCallback(
                    channel, orderNo, providerTxnId, providerEventId, amountFen, rawBody);
            return R.ok(result);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return R.error(400, e.getMessage());
        } catch (Exception e) {
            return R.error(400, "回调报文解析失败");
        }
    }

    private TenantContext resolveCurrentContext(Long requestedSaasStoreId) {
        Object attr = request != null ? request.getAttribute(SysInterceptor.ATTR_ADMIN_ID) : null;
        if (!(attr instanceof Number)) {
            throw new TenantAccessDeniedException(401, "未登录或身份无效");
        }
        return tenantContextResolver.resolveForAdmin(((Number) attr).intValue(), requestedSaasStoreId, null);
    }

    private static String asString(Object val) {
        return val == null ? null : val.toString().trim();
    }

    private static Long asLong(Object val) {
        if (val instanceof Number) {
            return ((Number) val).longValue();
        }
        if (val != null) {
            try {
                return Long.parseLong(val.toString().trim());
            } catch (NumberFormatException ignore) {
                return null;
            }
        }
        return null;
    }
}
