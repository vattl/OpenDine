package com.lanf.realtime;

import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 同桌共享购物车内存状态管理（按 shopId + tableNumber 维度隔离）。
 * 统一扫同一张桌台码即可自动进入同桌共享购物车，配合 /ws/table-cart 实时推送。
 */
@Service
public class TableCartService {

    private static final long ROOM_TTL_MS = 4L * 60L * 60L * 1000L; // 4 小时无活动自动清理
    private static final int MAX_ITEMS_PER_TABLE = 120;

    private static final class RoomState {
        final int shopId;
        final String tableNumber;
        final AtomicLong version = new AtomicLong(0);
        volatile long updatedAt = System.currentTimeMillis();
        volatile List<Map<String, Object>> items = Collections.emptyList();
        volatile String lastActorId = "";
        volatile String lastActorName = "";
        volatile String lastAction = "INIT";

        RoomState(int shopId, String tableNumber) {
            this.shopId = shopId;
            this.tableNumber = tableNumber;
        }
    }

    private final ConcurrentHashMap<String, RoomState> rooms = new ConcurrentHashMap<>();

    public static String roomKey(int shopId, String tableNumber) {
        int normalizedShop = shopId > 0 ? shopId : 1;
        String normalizedTable = tableNumber != null ? tableNumber.trim() : "";
        return normalizedShop + ":" + normalizedTable;
    }

    public Map<String, Object> getSnapshot(int shopId, String tableNumber, int onlineCount) {
        purgeExpiredRooms();
        int sid = shopId > 0 ? shopId : 1;
        String tn = normalizeTableNumber(tableNumber);
        RoomState room = rooms.get(roomKey(sid, tn));
        if (room == null) {
            return buildSnapshotPayload(sid, tn, 0L, System.currentTimeMillis(),
                    Collections.emptyList(), "", "", "INIT", onlineCount, null);
        }
        return buildSnapshotPayload(sid, tn, room.version.get(), room.updatedAt,
                copyItems(room.items), room.lastActorId, room.lastActorName, room.lastAction, onlineCount, null);
    }

    public Map<String, Object> replaceCart(int shopId,
                                           String tableNumber,
                                           List<Map<String, Object>> rawItems,
                                           String actorId,
                                           String actorName,
                                           int onlineCount) {
        purgeExpiredRooms();
        int sid = shopId > 0 ? shopId : 1;
        String tn = normalizeTableNumber(tableNumber);
        if (!StringUtils.hasText(tn)) {
            throw new IllegalArgumentException("桌号不能为空");
        }
        List<Map<String, Object>> normalized = normalizeItems(rawItems);
        RoomState room = rooms.computeIfAbsent(roomKey(sid, tn), k -> new RoomState(sid, tn));
        long ver;
        long now = System.currentTimeMillis();
        synchronized (room) {
            room.items = normalized;
            room.updatedAt = now;
            room.lastActorId = safeStr(actorId, 64);
            room.lastActorName = safeStr(actorName, 32);
            room.lastAction = normalized.isEmpty() ? "CLEAR" : "SYNC";
            ver = room.version.incrementAndGet();
        }
        return buildSnapshotPayload(sid, tn, ver, now, copyItems(normalized),
                room.lastActorId, room.lastActorName, room.lastAction, onlineCount, null);
    }

    public Map<String, Object> clearCart(int shopId,
                                         String tableNumber,
                                         String actorId,
                                         String actorName,
                                         String submittedOrderNo,
                                         int onlineCount) {
        int sid = shopId > 0 ? shopId : 1;
        String tn = normalizeTableNumber(tableNumber);
        if (!StringUtils.hasText(tn)) {
            return buildSnapshotPayload(sid, "", 0L, System.currentTimeMillis(),
                    Collections.emptyList(), "", "", "CLEAR", onlineCount, submittedOrderNo);
        }
        RoomState room = rooms.computeIfAbsent(roomKey(sid, tn), k -> new RoomState(sid, tn));
        long ver;
        long now = System.currentTimeMillis();
        String action = StringUtils.hasText(submittedOrderNo) ? "ORDER_SUBMITTED" : "CLEAR";
        synchronized (room) {
            room.items = Collections.emptyList();
            room.updatedAt = now;
            room.lastActorId = safeStr(actorId, 64);
            room.lastActorName = safeStr(actorName, 32);
            room.lastAction = action;
            ver = room.version.incrementAndGet();
        }
        return buildSnapshotPayload(sid, tn, ver, now, Collections.emptyList(),
                room.lastActorId, room.lastActorName, action, onlineCount, submittedOrderNo);
    }

    private Map<String, Object> buildSnapshotPayload(int shopId,
                                                     String tableNumber,
                                                     long version,
                                                     long updatedAt,
                                                     List<Map<String, Object>> items,
                                                     String lastActorId,
                                                     String lastActorName,
                                                     String lastAction,
                                                     int onlineCount,
                                                     String orderNo) {
        int totalQuantity = 0;
        BigDecimal totalPrice = BigDecimal.ZERO;
        for (Map<String, Object> item : items) {
            int qty = parsePositiveInt(item.get("quantity"), 0);
            if (qty <= 0) {
                continue;
            }
            totalQuantity += qty;
            BigDecimal unitPrice = parseNonNegativeDecimal(item.get("unitprice"));
            if (unitPrice.compareTo(BigDecimal.ZERO) == 0) {
                unitPrice = parseNonNegativeDecimal(item.get("price"));
            }
            totalPrice = totalPrice.add(unitPrice.multiply(BigDecimal.valueOf(qty)));
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("shopId", shopId);
        payload.put("tableNumber", tableNumber);
        payload.put("version", version);
        payload.put("updatedAt", updatedAt);
        payload.put("onlineCount", Math.max(0, onlineCount));
        payload.put("totalQuantity", totalQuantity);
        payload.put("totalPrice", totalPrice.setScale(2, RoundingMode.HALF_UP).doubleValue());
        payload.put("lastActorId", lastActorId != null ? lastActorId : "");
        payload.put("lastActorName", lastActorName != null ? lastActorName : "");
        payload.put("lastAction", lastAction != null ? lastAction : "SYNC");
        payload.put("items", items);
        if (StringUtils.hasText(orderNo)) {
            payload.put("order_no", orderNo.trim());
        }
        return payload;
    }

    private List<Map<String, Object>> normalizeItems(List<Map<String, Object>> rawItems) {
        if (rawItems == null || rawItems.isEmpty()) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> raw : rawItems) {
            if (raw == null || out.size() >= MAX_ITEMS_PER_TABLE) {
                continue;
            }
            int qty = parsePositiveInt(raw.get("quantity"), 0);
            if (qty <= 0) {
                continue;
            }
            if (qty > 999) {
                qty = 999;
            }
            Map<String, Object> copy = new LinkedHashMap<>(raw);
            copy.put("quantity", qty);
            out.add(copy);
        }
        return out;
    }

    private static List<Map<String, Object>> copyItems(List<Map<String, Object>> source) {
        if (source == null || source.isEmpty()) {
            return new ArrayList<>();
        }
        List<Map<String, Object>> result = new ArrayList<>(source.size());
        for (Map<String, Object> item : source) {
            result.add(new LinkedHashMap<>(item));
        }
        return result;
    }

    private void purgeExpiredRooms() {
        long cutoff = System.currentTimeMillis() - ROOM_TTL_MS;
        rooms.entrySet().removeIf(e -> e.getValue().updatedAt < cutoff);
    }

    private static String normalizeTableNumber(String tableNumber) {
        return tableNumber == null ? "" : tableNumber.trim();
    }

    private static String safeStr(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        String t = s.trim();
        return t.length() <= maxLen ? t : t.substring(0, maxLen);
    }

    private static int parsePositiveInt(Object val, int fallback) {
        if (val == null) {
            return fallback;
        }
        if (val instanceof Number) {
            return ((Number) val).intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(val).trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static BigDecimal parseNonNegativeDecimal(Object val) {
        if (val == null) {
            return BigDecimal.ZERO;
        }
        try {
            BigDecimal bd = new BigDecimal(String.valueOf(val).trim());
            return bd.compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO : bd;
        } catch (Exception ignored) {
            return BigDecimal.ZERO;
        }
    }
}
