package com.lanf.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * 同桌共享购物车 WebSocket 处理器。
 * 小程序连接：wss://<host>/ws/table-cart?shopId=1&tableNumber=12&clientId=xxx&nickname=xxx
 */
@Component
public class TableCartWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(TableCartWebSocketHandler.class);

    private final TableCartWebSocketHub hub;
    private final ObjectMapper objectMapper;

    public TableCartWebSocketHandler(TableCartWebSocketHub hub, ObjectMapper objectMapper) {
        this.hub = hub;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        URI uri = session.getUri();
        Map<String, String> params = uri != null
                ? UriComponentsBuilder.fromUri(uri).build().getQueryParams().toSingleValueMap()
                : java.util.Collections.emptyMap();

        int shopId = parsePositiveInt(params.get("shopId"), parsePositiveInt(params.get("shop_id"), 1));
        String tableNumber = decodeParam(params.get("tableNumber"));
        if (!StringUtils.hasText(tableNumber)) {
            tableNumber = decodeParam(params.get("table_number"));
        }
        if (!StringUtils.hasText(tableNumber)) {
            session.close(CloseStatus.BAD_DATA.withReason("tableNumber is required"));
            return;
        }
        String clientId = decodeParam(params.get("clientId"));
        if (!StringUtils.hasText(clientId)) {
            clientId = session.getId();
        }
        String nickname = decodeParam(params.get("nickname"));

        hub.register(session, new TableCartWebSocketHub.SessionMeta(shopId, tableNumber, clientId, nickname));
    }

    @Override
    @SuppressWarnings("unchecked")
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        if (message == null || !StringUtils.hasText(message.getPayload())) {
            return;
        }
        String payload = message.getPayload().trim();
        if ("ping".equalsIgnoreCase(payload)) {
            hub.sendPong(session);
            return;
        }
        TableCartWebSocketHub.SessionMeta meta = hub.getMeta(session);
        if (meta == null) {
            return;
        }
        try {
            Map<String, Object> msg = objectMapper.readValue(payload, Map.class);
            String type = msg != null && msg.get("type") != null ? String.valueOf(msg.get("type")).trim().toUpperCase() : "";
            switch (type) {
                case "PING":
                    hub.sendPong(session);
                    break;
                case "SYNC_CART": {
                    Object itemsObj = msg.get("items");
                    List<Map<String, Object>> items = itemsObj instanceof List
                            ? (List<Map<String, Object>>) itemsObj
                            : java.util.Collections.emptyList();
                    String actorName = msg.get("actorName") != null
                            ? String.valueOf(msg.get("actorName"))
                            : meta.nickname;
                    hub.syncCartAndBroadcast(meta.shopId, meta.tableNumber, items, meta.clientId, actorName);
                    break;
                }
                case "CLEAR_CART": {
                    String actorName = msg.get("actorName") != null
                            ? String.valueOf(msg.get("actorName"))
                            : meta.nickname;
                    hub.clearCartAndBroadcast(meta.shopId, meta.tableNumber, meta.clientId, actorName);
                    break;
                }
                default:
                    break;
            }
        } catch (Exception e) {
            log.debug("[ws/table-cart] ignore malformed message session={}: {}", session.getId(), e.getMessage());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        hub.unregister(session);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        hub.unregister(session);
    }

    private static String decodeParam(String raw) {
        if (raw == null) {
            return "";
        }
        try {
            return URLDecoder.decode(raw, StandardCharsets.UTF_8.name()).trim();
        } catch (Exception ignored) {
            return raw.trim();
        }
    }

    private static int parsePositiveInt(String raw, int fallback) {
        if (!StringUtils.hasText(raw)) {
            return fallback;
        }
        try {
            int val = Integer.parseInt(raw.trim());
            return val > 0 ? val : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
