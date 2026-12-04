package com.lanf.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.access.model.AccessDecision;
import com.lanf.access.service.HighRiskActionAuthorizationService;
import com.lanf.audit.annotation.AuditLog;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.service.IOrderService;
import com.lanf.service.payment.BillVoidService;
import com.lanf.service.payment.model.BillVoidDetailResponse;
import com.lanf.service.payment.model.BillVoidPreviewResponse;
import com.lanf.service.payment.model.BillVoidSubmitRequest;
import com.lanf.service.payment.model.BillVoidSubmitResponse;
import com.lanf.util.AdminShopRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 账单作废/全单退单控制器 (WI-091 / WI-156)
 * 支持管理端、收银 POS 与移动管理端契约统一。
 * 遵循资金守恒、店长高风险审批（order:operate:refund）与全业务逆操作闭环。
 */
@RestController
@RequestMapping({"/admin/orders", "/admin/order", "/cashier/orders", "/cashier/order", "/api/pos/orders"})
public class AdminOrderVoidController {

    private static final String FULL_ORDER_VOID_PERMISSION = "order:operate:refund";

    @Autowired
    private BillVoidService billVoidService;

    @Autowired(required = false)
    private HighRiskActionAuthorizationService highRiskActionAuthorizationService;

    @Autowired(required = false)
    private IOrderService orderService;

    @Autowired
    private HttpServletRequest request;

    /**
     * 作废预检查与预览
     */
    @GetMapping(value = {"/{orderNo}/void/preview", "/void/preview"})
    public R preview(@PathVariable(value = "orderNo", required = false) String pathOrderNo,
                     @RequestParam(value = "orderNo", required = false) String paramOrderNo) {
        String orderNo = StringUtils.hasText(pathOrderNo) ? pathOrderNo : paramOrderNo;
        Integer shopId = AdminShopRequest.getResolvedShopId(request);
        Integer adminId = resolveAdminId(request);
        BillVoidPreviewResponse response = billVoidService.preview(shopId, adminId, orderNo);
        return R.ok().put("data", response);
    }

    /**
     * 兼容 POST 方式预览
     */
    @PostMapping(value = {"/{orderNo}/void/preview", "/void/preview"})
    public R previewPost(@PathVariable(value = "orderNo", required = false) String pathOrderNo,
                         @RequestBody(required = false) BillVoidSubmitRequest reqBody,
                         @RequestParam(value = "orderNo", required = false) String paramOrderNo) {
        String orderNo = StringUtils.hasText(pathOrderNo) ? pathOrderNo :
                (reqBody != null && StringUtils.hasText(reqBody.getOrderNo()) ? reqBody.getOrderNo() : paramOrderNo);
        Integer shopId = AdminShopRequest.getResolvedShopId(request);
        Integer adminId = resolveAdminId(request);
        BillVoidPreviewResponse response = billVoidService.preview(shopId, adminId, orderNo);
        return R.ok().put("data", response);
    }

    /**
     * 提交账单作废/全单退单（统一走 order:operate:refund 高风险审批授权）
     */
    @PostMapping(value = {"/{orderNo}/void", "/void"})
    @AuditLog(module = "order", action = "bill_void", target = "#pathOrderNo ?: #submitRequest?.orderNo")
    public R submitVoid(@PathVariable(value = "orderNo", required = false) String pathOrderNo,
                        @RequestBody(required = false) BillVoidSubmitRequest submitRequest) {
        if (submitRequest == null) {
            submitRequest = new BillVoidSubmitRequest();
        }
        if (StringUtils.hasText(pathOrderNo)) {
            submitRequest.setOrderNo(pathOrderNo);
        }
        Integer shopId = AdminShopRequest.getResolvedShopId(request);
        Integer adminId = resolveAdminId(request);
        Integer effectiveAdminId = adminId;
        if (highRiskActionAuthorizationService != null && StringUtils.hasText(submitRequest.getOrderNo())) {
            Order targetOrder = orderService == null ? null : orderService.getOne(new QueryWrapper<Order>()
                    .eq(shopId != null, "shop_id", shopId)
                    .eq("order_no", submitRequest.getOrderNo().trim())
                    .last("LIMIT 1"));
            BigDecimal amount = targetOrder != null && targetOrder.getSett_amount() != null
                    ? BigDecimal.valueOf(targetOrder.getSett_amount())
                    : null;
            String orderStatus = targetOrder != null ? targetOrder.getTransac_status() : null;
            Map<String, Object> authBody = buildApprovalBody(submitRequest);
            HighRiskActionAuthorizationService.Result authResult = highRiskActionAuthorizationService.authorize(
                    HighRiskActionAuthorizationService.Request.builder()
                            .body(authBody)
                            .operatorId(adminId)
                            .shopId(shopId)
                            .permissionCode(FULL_ORDER_VOID_PERMISSION)
                            .resourceType("ORDER")
                            .resourceId(submitRequest.getOrderNo().trim())
                            .amount(amount)
                            .orderStatus(orderStatus)
                            .terminalId(request != null ? request.getHeader("X-Terminal-Id") : null)
                            .requestId(request != null ? request.getHeader("X-Client-Request-Id") : null)
                            .build());
            if (!authResult.isAllowed()) {
                AccessDecision decision = authResult.getDecision();
                R error = R.error(authResult.getCode(), decision != null
                        ? decision.getExplanation() : "全单退单需要店长或具备退款权限的管理员现场授权");
                if (decision != null) {
                    error.put("outcome", decision.getOutcome() != null ? decision.getOutcome().name() : "DENY")
                            .put("reasonCode", decision.getReasonCode());
                    if (decision.getApproval() != null) {
                        error.put("approval", decision.getApproval());
                    }
                }
                return error;
            }
            if (authResult.getAuthorizedAdminId() != null) {
                effectiveAdminId = authResult.getAuthorizedAdminId();
            }
        }
        BillVoidSubmitResponse response = billVoidService.submitVoid(shopId, effectiveAdminId, submitRequest);
        if (!response.isSuccess()) {
            return R.error(response.getMessage()).put("data", response);
        }
        return R.ok().put("data", response);
    }

    private static Map<String, Object> buildApprovalBody(BillVoidSubmitRequest submitRequest) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (submitRequest == null) return body;
        if (StringUtils.hasText(submitRequest.getApprovalToken())) {
            body.put("approvalToken", submitRequest.getApprovalToken().trim());
            body.put("approval_token", submitRequest.getApprovalToken().trim());
        }
        if (StringUtils.hasText(submitRequest.getAuthUsername())) {
            body.put("authUsername", submitRequest.getAuthUsername().trim());
            body.put("auth_username", submitRequest.getAuthUsername().trim());
        }
        if (StringUtils.hasText(submitRequest.getAuthPassword())) {
            body.put("authPassword", submitRequest.getAuthPassword());
            body.put("auth_password", submitRequest.getAuthPassword());
        }
        if (StringUtils.hasText(submitRequest.getAuthPin())) {
            body.put("authPin", submitRequest.getAuthPin().trim());
            body.put("auth_pin", submitRequest.getAuthPin().trim());
        }
        return body;
    }

    /**
     * 查询作废工单详情与执行时间线
     */
    @GetMapping(value = {"/void/{voidNo}"})
    public R getVoidDetail(@PathVariable("voidNo") String voidNo) {
        Integer shopId = AdminShopRequest.getResolvedShopId(request);
        BillVoidDetailResponse response = billVoidService.getVoidDetail(shopId, voidNo);
        return R.ok().put("data", response);
    }

    private Integer resolveAdminId(HttpServletRequest req) {
        if (req == null) return null;
        Object attr = req.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        if (attr instanceof Number) {
            return ((Number) attr).intValue();
        }
        if (attr != null) {
            try {
                return Integer.parseInt(attr.toString().trim());
            } catch (NumberFormatException ignored) {}
        }
        return null;
    }
}
