package com.lanf.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 同桌共享购物车 WebSocket 房间广播中心（按 shopId + tableNumber 分桶）。
 */
@Component
public class TableCartWebSocketHub {

    private static final Logger log = LoggerFactory.getLogger(TableCartWebSocketHub.class);

    public static final class SessionMeta {
        public final int shopId;
        public final String tableNumber;
        public final String roomKey;
        public final String clientId;
        public final String nickname;

        public SessionMeta(int shopId, String tableNumber, String clientId, String nickname) {
            this.shopId = shopId > 0 ? shopId : 1;
            this.tableNumber = tableNumber != null ? tableNumber.trim() : "";
            this.roomKey = TableCartService.roomKey(this.shopId, this.tableNumber);
            this.clientId = clientId != null ? clientId : "";
            this.nickname = nickname != null ? nickname : "";
        }
    }

    private final ConcurrentHashMap<String, Set<WebSocketSession>> roomSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, SessionMeta> sessionMetaById = new ConcurrentHashMap<>();
    private final TableCartService tableCartService;
    private final WebSocketOutboundDispatcher outbound;
    private final ObjectMapper objectMapper;

    public TableCartWebSocketHub(TableCartService tableCartService,
                                 WebSocketOutboundDispatcher outbound,
                                 ObjectMapper objectMapper) {
        this.tableCartService = tableCartService;
        this.outbound = outbound;
        this.objectMapper = objectMapper;
    }

    public void register(WebSocketSession session, SessionMeta meta) {
        outbound.register(session);
        sessionMetaById.put(session.getId(), meta);
        roomSessions.computeIfAbsent(meta.roomKey, k -> ConcurrentHashMap.newKeySet()).add(session);
        int online = onlineCount(meta.shopId, meta.tableNumber);
        log.info("[ws/table-cart] connected id={} room={} clientId={} online={}",
                session.getId(), meta.roomKey, meta.clientId, online);

        // 立即向新加入成员推送当前桌台最新购物车快照
        Map<String, Object> snapshot = tableCartService.getSnapshot(meta.shopId, meta.tableNumber, online);
        sendEnvelope(session, "CART_SNAPSHOT", snapshot, meta.clientId);

        // 通知同桌其他成员在线人数变化
        broadcastPresence(meta.shopId, meta.tableNumber, session.getId());
    }

    public void unregister(WebSocketSession session) {
        if (session == null) {
            return;
        }
        outbound.unregister(session);
        SessionMeta meta = sessionMetaById.remove(session.getId());
        if (meta == null) {
            return;
        }
        Set<WebSocketSession> bucket = roomSessions.get(meta.roomKey);
        if (bucket != null) {
            bucket.remove(session);
            if (bucket.isEmpty()) {
                roomSessions.remove(meta.roomKey, bucket);
            }
        }
        int online = onlineCount(meta.shopId, meta.tableNumber);
        log.info("[ws/table-cart] closed id={} room={} online={}", session.getId(), meta.roomKey, online);
        if (online > 0) {
            broadcastPresence(meta.shopId, meta.tableNumber, null);
        }
    }

    public SessionMeta getMeta(WebSocketSession session) {
        return session != null ? sessionMetaById.get(session.getId()) : null;
    }

    public int onlineCount(int shopId, String tableNumber) {
        Set<WebSocketSession> bucket = roomSessions.get(TableCartService.roomKey(shopId, tableNumber));
        if (bucket == null || bucket.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (WebSocketSession s : bucket) {
            if (s != null && s.isOpen()) {
                count++;
            }
        }
        return count;
    }

    public Map<String, Object> syncCartAndBroadcast(int shopId,
                                                    String tableNumber,
                                                    List<Map<String, Object>> items,
                                                    String actorId,
                                                    String actorName) {
        int online = onlineCount(shopId, tableNumber);
        Map<String, Object> snapshot = tableCartService.replaceCart(shopId, tableNumber, items, actorId, actorName, online);
        broadcastRoom(shopId, tableNumber, "CART_UPDATED", snapshot, actorId);
        return snapshot;
    }

    public Map<String, Object> clearCartAndBroadcast(int shopId,
                                                     String tableNumber,
                                                     String actorId,
                                                     String actorName) {
        int online = onlineCount(shopId, tableNumber);
        Map<String, Object> snapshot = tableCartService.clearCart(shopId, tableNumber, actorId, actorName, null, online);
        broadcastRoom(shopId, tableNumber, "CART_UPDATED", snapshot, actorId);
        return snapshot;
    }

    /**
     * 当同桌任意一位顾客成功提交堂食订单后，立即清空共享购物车并向同桌全部在线成员广播 ORDER_SUBMITTED。
     */
    public void notifyOrderSubmitted(Integer shopId, String tableNumber, String orderNo) {
        if (!StringUtils.hasText(tableNumber) || !StringUtils.hasText(orderNo)) {
            return;
        }
        int sid = shopId != null && shopId > 0 ? shopId : 1;
        int online = onlineCount(sid, tableNumber);
        Map<String, Object> snapshot = tableCartService.clearCart(sid, tableNumber, "", "", orderNo, online);
        broadcastRoom(sid, tableNumber, "ORDER_SUBMITTED", snapshot, "");
    }

    public void sendPong(WebSocketSession session) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "PONG");
        body.put("ts", System.currentTimeMillis());
        sendRaw(session, body);
    }

    private void broadcastPresence(int shopId, String tableNumber, String excludeSessionId) {
        int online = onlineCount(shopId, tableNumber);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("shopId", shopId);
        payload.put("tableNumber", tableNumber);
        payload.put("onlineCount", online);
        payload.put("ts", System.currentTimeMillis());

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("type", "PRESENCE");
        envelope.put("data", payload);
        broadcastRaw(TableCartService.roomKey(shopId, tableNumber), envelope, excludeSessionId);
    }

    private void broadcastRoom(int shopId, String tableNumber, String type, Map<String, Object> data, String senderClientId) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("type", type);
        envelope.put("senderClientId", senderClientId != null ? senderClientId : "");
        envelope.put("data", data);
        broadcastRaw(TableCartService.roomKey(shopId, tableNumber), envelope, null);
    }

    private void sendEnvelope(WebSocketSession session, String type, Map<String, Object> data, String senderClientId) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("type", type);
        envelope.put("senderClientId", senderClientId != null ? senderClientId : "");
        envelope.put("data", data);
        sendRaw(session, envelope);
    }

    private void broadcastRaw(String roomKey, Map<String, Object> envelope, String excludeSessionId) {
        Set<WebSocketSession> bucket = roomSessions.get(roomKey);
        if (bucket == null || bucket.isEmpty()) {
            return;
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(envelope);
        } catch (Exception e) {
            log.warn("[ws/table-cart] serialize failed: {}", e.getMessage());
            return;
        }
        TextMessage msg = new TextMessage(json);
        for (WebSocketSession s : bucket.toArray(new WebSocketSession[0])) {
            if (s == null || (excludeSessionId != null && excludeSessionId.equals(s.getId()))) {
                continue;
            }
            if (!s.isOpen()) {
                bucket.remove(s);
                continue;
            }
            try {
                outbound.dispatch(s, msg);
            } catch (RuntimeException e) {
                log.warn("[ws/table-cart] dispatch failed session={}: {}", s.getId(), e.getMessage());
                bucket.remove(s);
            }
        }
    }

    private void sendRaw(WebSocketSession session, Map<String, Object> envelope) {
        if (session == null || !session.isOpen()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(envelope);
            outbound.dispatch(session, new TextMessage(json));
        } catch (Exception e) {
            log.warn("[ws/table-cart] send failed session={}: {}", session.getId(), e.getMessage());
        }
    }
}
