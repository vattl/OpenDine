package com.lanf.controller.cashier;

import com.lanf.audit.annotation.AuditLog;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.kds.service.CashierOfflineSyncService;
import com.lanf.util.AdminShopRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;

/**
 * KDS-CA-2.0 收银端离线容灾订单云端恢复补录接口。
 */
@RestController
@RequestMapping("/cashier/offline")
public class CashierOfflineSyncController {

    @Autowired
    private CashierOfflineSyncService offlineSyncService;
    @Autowired
    private HttpServletRequest request;

    @PostMapping("/sync-orders")
    @AuditLog(module = "cashier", action = "cashier_offline_sync_orders")
    public R syncOrders(@RequestBody Map<String, Object> body) {
        Integer shopId = AdminShopRequest.getResolvedShopId(request);
        if (shopId == null || shopId <= 0) {
            return R.error(400, "缺少门店上下文 X-Shop-Id");
        }
        if (body == null || !(body.get("orders") instanceof List)) {
            return R.error(400, "orders 必须为数组");
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> orders = (List<Map<String, Object>>) body.get("orders");
        Integer adminId = (Integer) request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        try {
            Map<String, Object> result = offlineSyncService.syncOfflineOrders(shopId, orders, adminId);
            return R.ok(result);
        } catch (IllegalArgumentException e) {
            return R.error(400, e.getMessage());
        }
    }

    @GetMapping("/mappings")
    public R mappings(@RequestParam(defaultValue = "200") int limit) {
        Integer shopId = AdminShopRequest.getResolvedShopId(request);
        if (shopId == null || shopId <= 0) {
            return R.error(400, "缺少门店上下文 X-Shop-Id");
        }
        return R.ok(offlineSyncService.listLineMappings(shopId, limit));
    }
}
