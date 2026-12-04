package com.lanf.controller;

import com.lanf.entity.R;
import com.lanf.realtime.TableCartService;
import com.lanf.realtime.TableCartWebSocketHub;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 同桌共享购物车 HTTP 兜底接口（与 /ws/table-cart 共用同一份内存状态，用于首屏拉取与弱网同步兜底）。
 */
@RestController
@RequestMapping("/table-cart")
public class TableCartController {

    @Autowired
    private TableCartService tableCartService;

    @Autowired
    private TableCartWebSocketHub tableCartWebSocketHub;

    @GetMapping("/snapshot")
    public R snapshot(@RequestParam("table_number") String tableNumber,
                      @RequestParam(value = "shop_id", required = false) Integer shopId,
                      HttpServletRequest request) {
        if (!StringUtils.hasText(tableNumber)) {
            return R.error(400, "缺少桌号参数");
        }
        int sid = resolveShopId(shopId, request);
        int online = tableCartWebSocketHub.onlineCount(sid, tableNumber);
        return R.ok(tableCartService.getSnapshot(sid, tableNumber, online));
    }

    @PostMapping("/sync")
    @SuppressWarnings("unchecked")
    public R sync(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        if (body == null) {
            return R.error(400, "请求体不能为空");
        }
        String tableNumber = str(body.get("table_number"), str(body.get("tableNumber"), ""));
        if (!StringUtils.hasText(tableNumber)) {
            return R.error(400, "缺少桌号参数");
        }
        int sid = resolveShopId(parseInt(body.get("shop_id"), parseInt(body.get("shopId"), null)), request);
        String actorId = str(body.get("clientId"), str(body.get("actorId"), ""));
        String actorName = str(body.get("actorName"), "");
        Object itemsObj = body.get("items");
        List<Map<String, Object>> items = itemsObj instanceof List
                ? (List<Map<String, Object>>) itemsObj
                : Collections.emptyList();
        return R.ok(tableCartWebSocketHub.syncCartAndBroadcast(sid, tableNumber, items, actorId, actorName));
    }

    @PostMapping("/clear")
    public R clear(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        if (body == null) {
            return R.error(400, "请求体不能为空");
        }
        String tableNumber = str(body.get("table_number"), str(body.get("tableNumber"), ""));
        if (!StringUtils.hasText(tableNumber)) {
            return R.error(400, "缺少桌号参数");
        }
        int sid = resolveShopId(parseInt(body.get("shop_id"), parseInt(body.get("shopId"), null)), request);
        String actorId = str(body.get("clientId"), str(body.get("actorId"), ""));
        String actorName = str(body.get("actorName"), "");
        return R.ok(tableCartWebSocketHub.clearCartAndBroadcast(sid, tableNumber, actorId, actorName));
    }

    private static int resolveShopId(Integer explicitShopId, HttpServletRequest request) {
        if (explicitShopId != null && explicitShopId > 0) {
            return explicitShopId;
        }
        if (request != null) {
            String h = request.getHeader("X-Shop-Id");
            if (StringUtils.hasText(h)) {
                try {
                    int v = Integer.parseInt(h.trim());
                    if (v > 0) return v;
                } catch (NumberFormatException ignored) {}
            }
        }
        return 1;
    }

    private static String str(Object v, String fallback) {
        if (v == null) return fallback;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? fallback : s;
    }

    private static Integer parseInt(Object v, Integer fallback) {
        if (v == null) return fallback;
        if (v instanceof Number) return ((Number) v).intValue();
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
