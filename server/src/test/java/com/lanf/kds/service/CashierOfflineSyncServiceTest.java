package com.lanf.kds.service;

import com.lanf.entity.Order;
import com.lanf.entity.OrderDetail;
import com.lanf.kds.entity.KdsDevice;
import com.lanf.service.IOrderDetailService;
import com.lanf.service.IOrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CashierOfflineSyncServiceTest {

    private JdbcTemplate jdbcTemplate;
    private IOrderService orderService;
    private IOrderDetailService orderDetailService;
    private KdsOrderHook kdsOrderHook;
    private KdsWorkflowV2Service kdsWorkflowV2Service;
    private CashierOfflineSyncService service;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:offline_sync_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1",
                "sa",
                "");
        jdbcTemplate = new JdbcTemplate(ds);
        jdbcTemplate.execute("CREATE TABLE t_offline_order_sync_map (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, shop_id INT NOT NULL, client_order_uuid VARCHAR(80) NOT NULL, " +
                "cloud_order_id INT NOT NULL, order_no VARCHAR(64) NOT NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "UNIQUE(shop_id, client_order_uuid))");
        jdbcTemplate.execute("CREATE TABLE t_offline_line_sync_map (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, shop_id INT NOT NULL, client_order_uuid VARCHAR(80) NOT NULL, " +
                "client_line_uuid VARCHAR(80) NOT NULL, cloud_order_id INT NOT NULL, cloud_detail_id INT NOT NULL, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, UNIQUE(shop_id, client_line_uuid))");

        orderService = mock(IOrderService.class);
        orderDetailService = mock(IOrderDetailService.class);
        kdsOrderHook = mock(KdsOrderHook.class);
        kdsWorkflowV2Service = mock(KdsWorkflowV2Service.class);

        AtomicInteger orderSeq = new AtomicInteger(1000);
        AtomicInteger detailSeq = new AtomicInteger(5000);
        when(orderService.save(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            o.setId(orderSeq.incrementAndGet());
            return true;
        });
        when(orderDetailService.save(any(OrderDetail.class))).thenAnswer(inv -> {
            OrderDetail d = inv.getArgument(0);
            d.setId(detailSeq.incrementAndGet());
            return true;
        });
        when(kdsWorkflowV2Service.executeCommand(any(), any())).thenReturn(Collections.singletonMap("ok", true));

        service = new CashierOfflineSyncService();
        ReflectionTestUtils.setField(service, "jdbcTemplate", jdbcTemplate);
        ReflectionTestUtils.setField(service, "orderService", orderService);
        ReflectionTestUtils.setField(service, "orderDetailService", orderDetailService);
        ReflectionTestUtils.setField(service, "kdsOrderHook", kdsOrderHook);
        ReflectionTestUtils.setField(service, "kdsWorkflowV2Service", kdsWorkflowV2Service);
    }

    @Test
    void syncOfflineOrdersIsIdempotentAndReplaysKdsCommandsAfterMapping() {
        KdsDevice device = new KdsDevice();
        device.setShop_id(1);
        device.setDevice_code("KDS-TEST");

        // 1. Before cashier syncs order, KDS replay returns PENDING_ORDER_SYNC
        Map<String, Object> cmd = new HashMap<>();
        cmd.put("command_id", "cmd-off-1");
        cmd.put("client_line_uuid", "line-uuid-1");
        cmd.put("type", "advance_item");
        cmd.put("quantity", 1);

        Map<String, Object> beforeRes = service.replayOfflineKdsCommands(device, Collections.singletonList(cmd));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> beforeList = (List<Map<String, Object>>) beforeRes.get("results");
        assertEquals("PENDING_ORDER_SYNC", beforeList.get(0).get("status"));

        // 2. Cashier syncs offline order
        Map<String, Object> line = new HashMap<>();
        line.put("client_line_uuid", "line-uuid-1");
        line.put("dish_id", 17);
        line.put("name", "油边王");
        line.put("quantity", 2);
        line.put("unit_price", 15.0);
        line.put("unit", "串");

        Map<String, Object> order = new HashMap<>();
        order.put("client_order_uuid", "ord-uuid-1");
        order.put("table_number", "20");
        order.put("dine_in_or_take_out", "堂食");
        order.put("lines", Collections.singletonList(line));

        Map<String, Object> firstSync = service.syncOfflineOrders(1, Collections.singletonList(order), 2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> firstResults = (List<Map<String, Object>>) firstSync.get("results");
        assertFalse((Boolean) firstResults.get(0).get("replayed"));
        assertEquals(1001, firstResults.get(0).get("cloud_order_id"));

        // 3. Duplicate sync replays existing mapping without creating duplicate order
        Map<String, Object> secondSync = service.syncOfflineOrders(1, Collections.singletonList(order), 2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> secondResults = (List<Map<String, Object>>) secondSync.get("results");
        assertTrue((Boolean) secondResults.get(0).get("replayed"));
        assertEquals(1001, secondResults.get(0).get("cloud_order_id"));
        verify(orderService, times(1)).save(any(Order.class));

        // 4. Now KDS replay resolves client_line_uuid -> 5001 and executes command
        Map<String, Object> afterRes = service.replayOfflineKdsCommands(device, Collections.singletonList(cmd));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> afterList = (List<Map<String, Object>>) afterRes.get("results");
        assertEquals("APPLIED", afterList.get(0).get("status"));
        assertEquals(1001, afterList.get(0).get("cloud_order_id"));
        assertEquals(5001, afterList.get(0).get("cloud_detail_id"));
        verify(kdsWorkflowV2Service, times(1)).executeCommand(eq(device), any());
    }
}
