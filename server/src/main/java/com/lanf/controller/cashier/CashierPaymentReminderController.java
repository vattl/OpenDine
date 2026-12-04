package com.lanf.controller.cashier;

import com.lanf.audit.annotation.AuditLog;
import com.lanf.entity.Admin;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.notify.service.UnpaidOrderPaymentReminderService;
import com.lanf.service.IAdminService;
import com.lanf.util.AdminShopRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;

/**
 * 收银端：小程序未付款订单手动催付提醒接口。
 */
@RestController
@RequestMapping("/api/v1/cashier/orders")
public class CashierPaymentReminderController {

    @Autowired
    private UnpaidOrderPaymentReminderService reminderService;
    @Autowired(required = false)
    private IAdminService adminService;
    @Autowired(required = false)
    private HttpServletRequest httpServletRequest;

    /**
     * 查询指定订单的未付款催付资格、顾客联系方式与历史催付状态。
     */
    @GetMapping("/{orderNo}/payment-reminder")
    public R getPaymentReminderStatus(@PathVariable("orderNo") String orderNo) {
        Integer shopId = httpServletRequest != null
                ? AdminShopRequest.getResolvedShopId(httpServletRequest)
                : null;
        return reminderService.getReminderStatus(orderNo, shopId);
    }

    /**
     * 手动向未付款小程序订单的下单顾客发送微信待支付订阅提醒。
     */
    @PostMapping("/{orderNo}/payment-reminder")
    @AuditLog(module = "order", action = "cashier_send_payment_reminder", target = "#p0")
    public R sendPaymentReminder(@PathVariable("orderNo") String orderNo) {
        Integer shopId = httpServletRequest != null
                ? AdminShopRequest.getResolvedShopId(httpServletRequest)
                : null;
        Integer operatorId = resolveOperatorId();
        String operatorName = resolveOperatorName(operatorId);
        return reminderService.sendPaymentReminder(orderNo, shopId, operatorId, operatorName);
    }

    private Integer resolveOperatorId() {
        if (httpServletRequest == null) {
            return null;
        }
        Object raw = httpServletRequest.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        if (raw instanceof Number) {
            return ((Number) raw).intValue();
        }
        return null;
    }

    private String resolveOperatorName(Integer operatorId) {
        if (operatorId != null && adminService != null) {
            try {
                Admin admin = adminService.getById(operatorId);
                if (admin != null) {
                    if (StringUtils.hasText(admin.getRealName())) {
                        return admin.getRealName().trim();
                    }
                    if (StringUtils.hasText(admin.getUserName())) {
                        return admin.getUserName().trim();
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return operatorId != null ? "收银员#" + operatorId : "收银员";
    }
}
