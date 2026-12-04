package com.lanf.kds.service;

import com.lanf.entity.Order;
import com.lanf.entity.OrderDetail;
import com.lanf.kds.entity.KdsDevice;
import com.lanf.service.IOrderDetailService;
import com.lanf.service.IOrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * KDS-CA-2.0 云端故障边缘容灾恢复对账服务：
 * 1. 收银端离线建单批量幂等补录（按 shop_id + client_order_uuid 防重），生成正式云端订单与 KDS 工单；
 * 2. KDS 端离线划菜命令按 client_line_uuid 权威映射回正式 cloud_detail_id 并幂等重放。
 */
@Service
public class CashierOfflineSyncService {

    private static final Logger log = LoggerFactory.getLogger(CashierOfflineSyncService.class);

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private IOrderService orderService;
    @Autowired
    private IOrderDetailService orderDetailService;
    @Autowired(required = false)
    private KdsOrderHook kdsOrderHook;
    @Autowired(required = false)
    private KdsWorkflowV2Service kdsWorkflowV2Service;

    /**
     * 批量幂等同步收银离线容灾单。
     */
    public Map<String, Object> syncOfflineOrders(int shopId, List<Map<String, Object>> orders, Integer adminId) {
        List<Map<String, Object>> synced = new ArrayList<>();
        if (orders != null) {
            for (Map<String, Object> raw : orders) {
                if (raw == null) continue;
                synced.add(syncSingleOrder(shopId, raw, adminId));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("shopId", shopId);
        out.put("count", synced.size());
        out.put("results", synced);
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> syncSingleOrder(int shopId, Map<String, Object> raw, Integer adminId) {
        String clientOrderUuid = str(raw, "client_order_uuid", "clientOrderUuid");
        if (clientOrderUuid == null || clientOrderUuid.isEmpty()) {
            throw new IllegalArgumentException("client_order_uuid 不能为空");
        }

        // 幂等检查：若已同步则直接返回既有映射
        Map<String, Object> existing = findExistingOrderMapping(shopId, clientOrderUuid);
        if (existing != null) {
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("client_order_uuid", clientOrderUuid);
            res.put("cloud_order_id", ((Number) existing.get("cloud_order_id")).intValue());
            res.put("order_no", existing.get("order_no"));
            res.put("replayed", true);
            res.put("line_mappings", loadLineMappingsForOrder(shopId, clientOrderUuid));
            return res;
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rawLines = raw.get("lines") instanceof List
                ? (List<Map<String, Object>>) raw.get("lines")
                : new ArrayList<>();
        if (rawLines.isEmpty()) {
            throw new IllegalArgumentException("离线订单 " + clientOrderUuid + " 菜品明细不能为空");
        }

        String tableNumber = str(raw, "table_number", "tableNumber");
        String diningType = str(raw, "dine_in_or_take_out", "dineInOrTakeOut");
        if (diningType == null || diningType.isEmpty()) {
            diningType = (tableNumber != null && !tableNumber.isEmpty() && !"打包".equals(tableNumber))
                    ? "堂食" : "打包";
        }
        int diners = intVal(raw, 1, "number_of_diners", "diners");
        String remark = str(raw, "remark");
        long createdAtMs = longVal(raw, System.currentTimeMillis(), "created_at_ms", "createdAtMs");
        Date orderTime = new Date(createdAtMs);

        double totalAmount = 0.0;
        for (Map<String, Object> l : rawLines) {
            double linePrice = doubleVal(l, 0.0, "total_price", "totalPrice");
            if (linePrice <= 0) {
                double unitPrice = doubleVal(l, 0.0, "unit_price", "unitPrice");
                double qty = doubleVal(l, 1.0, "quantity", "qty");
                linePrice = unitPrice * qty;
            }
            totalAmount += linePrice;
        }

        String requestedOrderNo = str(raw, "order_no", "orderNo");
        String orderNo;
        if (requestedOrderNo != null
                && requestedOrderNo.startsWith("OFF")
                && requestedOrderNo.length() <= 22
                && requestedOrderNo.matches("^[A-Za-z0-9_-]+$")) {
            orderNo = requestedOrderNo;
        } else {
            String generated = com.lanf.util.OrderNumberGenerator.next();
            orderNo = generated.startsWith("ORD") ? ("OFF" + generated.substring(3)) : ("OFF" + generated);
            if (orderNo.length() > 22) {
                orderNo = orderNo.substring(0, 22);
            }
        }

        Order order = new Order();
        order.setShop_id(shopId);
        order.setOrder_no(orderNo);
        order.setTable_number(tableNumber != null ? tableNumber : "打包");
        order.setDineInOrTakeOut(diningType);
        order.setNumber_of_diners(String.valueOf(diners));
        order.setSett_amount(Math.round(totalAmount * 100.0) / 100.0);
        order.setTransac_status("unsettled");
        order.setOrder_receiving("mis_order");
        order.setOrder_time(orderTime);
        order.setOrderNumber(1);
        order.setOpenid("cashier_offline");
        order.setOrder_channel("cashier");
        if (adminId != null && adminId > 0) {
            order.setOrder_admin_id(adminId);
            order.setCashier_id(adminId);
        }
        order.setRemark(remark != null && !remark.isEmpty() ? "[离线补录] " + remark : "[离线补录]");
        orderService.save(order);

        if (tableNumber != null && !tableNumber.trim().isEmpty() && !"打包".equals(tableNumber.trim())) {
            try {
                String tableOrderNo = orderNo.length() > 22 ? orderNo.substring(0, 22) : orderNo;
                jdbcTemplate.update(
                        "UPDATE t_table SET status = 1, "
                                + "amount = COALESCE(amount, 0) + ?, "
                                + "order_no = CASE WHEN order_no IS NULL OR order_no = '' THEN ? ELSE order_no END, "
                                + "open_time = CASE WHEN status = 0 OR open_time IS NULL OR out_time IS NOT NULL THEN ? ELSE open_time END, "
                                + "out_time = NULL "
                                + "WHERE shop_id = ? AND number = ?",
                        Math.round(totalAmount * 100.0) / 100.0,
                        tableOrderNo,
                        orderTime,
                        shopId,
                        tableNumber.trim());
            } catch (Exception ex) {
                log.warn("[offline-sync] update t_table failed shopId={} table={}: {}", shopId, tableNumber, ex.getMessage());
            }
        }

        Integer cloudOrderId = order.getId();
        List<Integer> insertedDetailIds = new ArrayList<>();
        Map<String, Integer> lineMappings = new LinkedHashMap<>();

        for (Map<String, Object> l : rawLines) {
            String clientLineUuid = str(l, "client_line_uuid", "clientLineUuid");
            if (clientLineUuid == null || clientLineUuid.isEmpty()) {
                clientLineUuid = clientOrderUuid + "-line-" + (insertedDetailIds.size() + 1);
            }
            int qty = Math.max(1, intVal(l, 1, "quantity", "qty"));
            double linePrice = doubleVal(l, 0.0, "total_price", "totalPrice");
            if (linePrice <= 0) {
                linePrice = doubleVal(l, 0.0, "unit_price", "unitPrice") * qty;
            }

            OrderDetail detail = new OrderDetail();
            detail.setMId(cloudOrderId);
            detail.setDish_id(intVal(l, 0, "dish_id", "dishId"));
            detail.setName(str(l, "name", "dish_name", "dishName"));
            detail.setQuantity(String.valueOf(qty));
            detail.setUnit(str(l, "unit") != null ? str(l, "unit") : "份");
            detail.setTotal_price(Math.round(linePrice * 100.0) / 100.0);
            detail.setMorder_no(orderNo);
            detail.setLine_status("normal");
            detail.setLine_type("normal");
            detail.setRefunded_quantity(0);
            detail.setSelectedSpicy(str(l, "specification", "selectedSpicy"));
            detail.setRemark(str(l, "remark"));
            detail.setClient_line_id(clientLineUuid);
            orderDetailService.save(detail);

            Integer cloudDetailId = detail.getId();
            insertedDetailIds.add(cloudDetailId);
            lineMappings.put(clientLineUuid, cloudDetailId);

            jdbcTemplate.update(
                    "INSERT INTO t_offline_line_sync_map (shop_id, client_order_uuid, client_line_uuid, cloud_order_id, cloud_detail_id) VALUES (?, ?, ?, ?, ?)",
                    shopId, clientOrderUuid, clientLineUuid, cloudOrderId, cloudDetailId);
        }

        jdbcTemplate.update(
                "INSERT INTO t_offline_order_sync_map (shop_id, client_order_uuid, cloud_order_id, order_no) VALUES (?, ?, ?, ?)",
                shopId, clientOrderUuid, cloudOrderId, orderNo);

        if (kdsOrderHook != null) {
            try {
                kdsOrderHook.afterOrderCommitted(order, insertedDetailIds, KdsOrderHook.Trigger.CREATE);
            } catch (Exception ex) {
                log.warn("[offline-sync] KdsOrderHook failed for order {}: {}", cloudOrderId, ex.getMessage());
            }
        }

        log.info("[offline-sync] synced offline order shop={}, clientUuid={}, cloudOrderId={}, lines={}, admin={}",
                shopId, clientOrderUuid, cloudOrderId, insertedDetailIds.size(), adminId);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("client_order_uuid", clientOrderUuid);
        res.put("cloud_order_id", cloudOrderId);
        res.put("order_no", orderNo);
        res.put("replayed", false);
        res.put("line_mappings", lineMappings);
        return res;
    }

    /**
     * KDS 离线划菜命令按 client_line_uuid 权威映射并幂等重放。
     */
    public Map<String, Object> replayOfflineKdsCommands(KdsDevice device, List<Map<String, Object>> commands) {
        int shopId = device.getShop_id();
        List<Map<String, Object>> results = new ArrayList<>();
        if (commands != null) {
            for (Map<String, Object> cmd : commands) {
                if (cmd == null) continue;
                String commandId = str(cmd, "command_id", "commandId");
                String clientLineUuid = str(cmd, "client_line_uuid", "clientLineUuid");
                Map<String, Object> itemResult = new LinkedHashMap<>();
                itemResult.put("command_id", commandId);
                itemResult.put("client_line_uuid", clientLineUuid);

                if (clientLineUuid == null || clientLineUuid.isEmpty()) {
                    itemResult.put("status", "REJECTED");
                    itemResult.put("message", "缺少 client_line_uuid");
                    results.add(itemResult);
                    continue;
                }

                Map<String, Object> mapping = findLineMapping(shopId, clientLineUuid);
                if (mapping == null) {
                    itemResult.put("status", "PENDING_ORDER_SYNC");
                    itemResult.put("message", "收银端尚未完成该离线订单补录，请稍后重试");
                    results.add(itemResult);
                    continue;
                }

                int cloudOrderId = ((Number) mapping.get("cloud_order_id")).intValue();
                int cloudDetailId = ((Number) mapping.get("cloud_detail_id")).intValue();

                Map<String, Object> rewritten = new LinkedHashMap<>(cmd);
                Map<String, Object> target = new LinkedHashMap<>();
                if (cmd.get("target") instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> origTarget = (Map<String, Object>) cmd.get("target");
                    target.putAll(origTarget);
                }
                target.put("order_id", cloudOrderId);
                target.put("detail_id", cloudDetailId);
                String fromQueue = str(cmd, "from_queue", "fromQueue");
                if (fromQueue != null && !fromQueue.isEmpty() && target.get("from_queue") == null) {
                    target.put("from_queue", fromQueue);
                }
                rewritten.put("target", target);
                if (rewritten.get("type") == null) {
                    rewritten.put("type", "advance_item");
                }

                try {
                    if (kdsWorkflowV2Service != null) {
                        Map<String, Object> execRes = kdsWorkflowV2Service.executeCommand(device, rewritten);
                        itemResult.put("status", "APPLIED");
                        itemResult.put("cloud_order_id", cloudOrderId);
                        itemResult.put("cloud_detail_id", cloudDetailId);
                        itemResult.put("result", execRes);
                    } else {
                        itemResult.put("status", "APPLIED");
                        itemResult.put("cloud_order_id", cloudOrderId);
                        itemResult.put("cloud_detail_id", cloudDetailId);
                    }
                } catch (Exception ex) {
                    log.warn("[offline-sync] replay command {} failed: {}", commandId, ex.getMessage());
                    itemResult.put("status", "CONFLICT");
                    itemResult.put("cloud_order_id", cloudOrderId);
                    itemResult.put("cloud_detail_id", cloudDetailId);
                    itemResult.put("message", ex.getMessage());
                }
                results.add(itemResult);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("shopId", shopId);
        out.put("results", results);
        return out;
    }

    public Map<String, Object> listLineMappings(int shopId, int limit) {
        int bounded = Math.min(Math.max(limit, 1), 500);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT client_order_uuid, client_line_uuid, cloud_order_id, cloud_detail_id FROM t_offline_line_sync_map WHERE shop_id = ? ORDER BY id DESC LIMIT " + bounded,
                shopId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("shopId", shopId);
        out.put("mappings", rows);
        return out;
    }

    private Map<String, Object> findExistingOrderMapping(int shopId, String clientOrderUuid) {
        try {
            return jdbcTemplate.queryForMap(
                    "SELECT cloud_order_id, order_no FROM t_offline_order_sync_map WHERE shop_id = ? AND client_order_uuid = ?",
                    shopId, clientOrderUuid);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    private Map<String, Object> findLineMapping(int shopId, String clientLineUuid) {
        try {
            return jdbcTemplate.queryForMap(
                    "SELECT cloud_order_id, cloud_detail_id FROM t_offline_line_sync_map WHERE shop_id = ? AND client_line_uuid = ?",
                    shopId, clientLineUuid);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    private Map<String, Integer> loadLineMappingsForOrder(int shopId, String clientOrderUuid) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT client_line_uuid, cloud_detail_id FROM t_offline_line_sync_map WHERE shop_id = ? AND client_order_uuid = ?",
                shopId, clientOrderUuid);
        Map<String, Integer> map = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            map.put(String.valueOf(r.get("client_line_uuid")), ((Number) r.get("cloud_detail_id")).intValue());
        }
        return map;
    }

    private static String str(Map<String, Object> m, String... keys) {
        if (m == null) return null;
        for (String k : keys) {
            Object v = m.get(k);
            if (v != null) {
                String s = String.valueOf(v).trim();
                if (!s.isEmpty()) return s;
            }
        }
        return null;
    }

    private static int intVal(Map<String, Object> m, int def, String... keys) {
        if (m == null) return def;
        for (String k : keys) {
            Object v = m.get(k);
            if (v instanceof Number) return ((Number) v).intValue();
            if (v != null) {
                try {
                    return Integer.parseInt(String.valueOf(v).trim());
                } catch (NumberFormatException ignored) {}
            }
        }
        return def;
    }

    private static long longVal(Map<String, Object> m, long def, String... keys) {
        if (m == null) return def;
        for (String k : keys) {
            Object v = m.get(k);
            if (v instanceof Number) return ((Number) v).longValue();
            if (v != null) {
                try {
                    return Long.parseLong(String.valueOf(v).trim());
                } catch (NumberFormatException ignored) {}
            }
        }
        return def;
    }

    private static double doubleVal(Map<String, Object> m, double def, String... keys) {
        if (m == null) return def;
        for (String k : keys) {
            Object v = m.get(k);
            if (v instanceof Number) return ((Number) v).doubleValue();
            if (v != null) {
                try {
                    return Double.parseDouble(String.valueOf(v).trim());
                } catch (NumberFormatException ignored) {}
            }
        }
        return def;
    }
}
