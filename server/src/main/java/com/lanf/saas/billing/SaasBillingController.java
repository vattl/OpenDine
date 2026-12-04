package com.lanf.saas.billing;

import com.fasterxml.jackson.databind.JsonNode;
import com.lanf.common.ApiException;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.SaasEndpoint;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@SaasEndpoint
@RequestMapping("/admin/me/saas/billing")
@ConditionalOnProperty(prefix = "opendine.saas.foundation", name = "enabled", havingValue = "true")
public class SaasBillingController {
    private final SaasBillingService service;

    public SaasBillingController(SaasBillingService service) { this.service = service; }

    @GetMapping("/plans")
    public R plans(@RequestAttribute(SysInterceptor.ATTR_ADMIN_ID) int admin) {
        return R.ok().put("plans", service.plans()).put("paymentConfigured", service.paymentConfigured());
    }

    @GetMapping("/orders")
    public R orders(@RequestAttribute(SysInterceptor.ATTR_ADMIN_ID) int admin,
                    @RequestParam("tenantId") long tenant, @RequestParam("storeId") long store,
                    @RequestParam(defaultValue = "0") long beforeId, @RequestParam(defaultValue = "50") int limit) {
        return R.ok().put("orders", service.orders(admin, tenant, store, beforeId, limit));
    }

    @PostMapping("/orders")
    public R checkout(@RequestAttribute(SysInterceptor.ATTR_ADMIN_ID) int admin, @RequestBody JsonNode request,
                      @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return R.ok().put("order", service.checkout(admin, number(request, "tenantId"), number(request, "storeId"),
                request.path("planCode").textValue(), revision(request), key));
    }

    @GetMapping("/entitlement")
    public R entitlement(@RequestAttribute(SysInterceptor.ATTR_ADMIN_ID) int admin,
                         @RequestParam("tenantId") long tenant, @RequestParam("storeId") long store) {
        return R.ok().put("entitlement", service.entitlement(admin, tenant, store));
    }

    @PostMapping("/orders/reconcile")
    public R reconcile(@RequestAttribute(SysInterceptor.ATTR_ADMIN_ID) int admin, @RequestBody JsonNode request) {
        return R.ok().put("order", service.reconcile(admin, number(request, "tenantId"), number(request, "storeId"),
                request.path("orderNo").textValue()));
    }

    @PostMapping("/orders/cancel")
    public R cancel(@RequestAttribute(SysInterceptor.ATTR_ADMIN_ID) int admin, @RequestBody JsonNode request) {
        return R.ok().put("order", service.cancel(admin, number(request, "tenantId"), number(request, "storeId"),
                request.path("orderNo").textValue()));
    }

    @PostMapping("/orders/request-refund")
    public R requestRefund(@RequestAttribute(SysInterceptor.ATTR_ADMIN_ID) int admin, @RequestBody JsonNode request) {
        return R.ok().put("order", service.askRefund(admin, number(request, "tenantId"), number(request, "storeId"),
                request.path("orderNo").textValue()));
    }

    @PostMapping("/operations/plans")
    public R publish(@RequestAttribute(SysInterceptor.ATTR_ADMIN_ID) int admin, @RequestBody JsonNode request) {
        return R.ok().put("plan", service.publish(admin, request));
    }

    @PostMapping("/operations/plans/retire")
    public R retire(@RequestAttribute(SysInterceptor.ATTR_ADMIN_ID) int admin, @RequestBody JsonNode request) {
        return R.ok().put("plan", service.retire(admin, request.path("planCode").textValue(), revision(request)));
    }

    @GetMapping("/operations/refund")
    public R refundQueue(@RequestAttribute(SysInterceptor.ATTR_ADMIN_ID) int admin,
                         @RequestParam(defaultValue = "0") long beforeId, @RequestParam(defaultValue = "50") int limit) {
        return R.ok().put("orders", service.refundQueue(admin, beforeId, limit));
    }

    @PostMapping("/operations/refund")
    public R approveRefund(@RequestAttribute(SysInterceptor.ATTR_ADMIN_ID) int admin, @RequestBody JsonNode request) {
        return R.ok().put("order", service.approveRefund(admin, number(request, "tenantId"), number(request, "storeId"),
                request.path("orderNo").textValue()));
    }

    @PostMapping("/operations/refund/reject")
    public R rejectRefund(@RequestAttribute(SysInterceptor.ATTR_ADMIN_ID) int admin, @RequestBody JsonNode request) {
        return R.ok().put("order", service.rejectRefund(admin, number(request, "tenantId"), number(request, "storeId"),
                request.path("orderNo").textValue(), request.path("reason").textValue()));
    }

    private static long number(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1) throw badNumber(field);
        return value.longValue();
    }

    private static int revision(JsonNode node) {
        long value = number(node, "revision");
        if (value > 1000000) throw badNumber("revision");
        return (int) value;
    }

    private static ApiException badNumber(String field) {
        return new ApiException(400, "SAAS_BILLING_INPUT_INVALID", field + " 参数无效");
    }
}
