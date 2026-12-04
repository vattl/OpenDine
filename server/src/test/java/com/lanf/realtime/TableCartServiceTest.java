package com.lanf.realtime;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TableCartServiceTest {

    @Test
    void syncAndClearSharedTableCartMaintainsMonotonicVersionAndIsolation() {
        TableCartService service = new TableCartService();

        Map<String, Object> init = service.getSnapshot(1, "12", 1);
        assertEquals(0L, init.get("version"));
        assertEquals(0, init.get("totalQuantity"));

        Map<String, Object> dish1 = new LinkedHashMap<>();
        dish1.put("id", 101);
        dish1.put("name", "招牌烤鱼");
        dish1.put("unitprice", 68.0);
        dish1.put("quantity", 2);

        Map<String, Object> dish2 = new LinkedHashMap<>();
        dish2.put("id", 102);
        dish2.put("name", "冰镇酸梅汤");
        dish2.put("unitprice", 12.5);
        dish2.put("quantity", 1);

        Map<String, Object> synced = service.replaceCart(1, "12", Arrays.asList(dish1, dish2), "clientA", "张三", 2);
        assertEquals(1L, synced.get("version"));
        assertEquals(3, synced.get("totalQuantity"));
        assertEquals(148.5, synced.get("totalPrice"));
        assertEquals(2, synced.get("onlineCount"));
        assertEquals("SYNC", synced.get("lastAction"));

        // 其他桌台完全隔离
        Map<String, Object> otherTable = service.getSnapshot(1, "15", 1);
        assertEquals(0, otherTable.get("totalQuantity"));

        // 下单提交后清空并携带 order_no
        Map<String, Object> submitted = service.clearCart(1, "12", "clientA", "张三", "ORD202612030001", 2);
        assertEquals(2L, submitted.get("version"));
        assertEquals(0, submitted.get("totalQuantity"));
        assertEquals("ORDER_SUBMITTED", submitted.get("lastAction"));
        assertEquals("ORD202612030001", submitted.get("order_no"));
        assertTrue(((List<?>) submitted.get("items")).isEmpty());

        // 空购物车或 0 数量项被过滤
        Map<String, Object> zeroItem = new LinkedHashMap<>();
        zeroItem.put("id", 103);
        zeroItem.put("quantity", 0);
        Map<String, Object> filtered = service.replaceCart(1, "12", Collections.singletonList(zeroItem), "clientB", "李四", 2);
        assertEquals(3L, filtered.get("version"));
        assertEquals(0, filtered.get("totalQuantity"));
        assertEquals("CLEAR", filtered.get("lastAction"));
    }
}
