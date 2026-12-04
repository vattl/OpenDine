package com.lanf.wi085;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.*;
import com.lanf.service.*;
import com.lanf.service.impl.DrawerSessionServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class Wi085DrawerSqlTest {
    @Test void actualGeneratedSqlRetainsFenRefundGiftComboAndLegacyNull() throws Exception {
        OwnedMySql db = new OwnedMySql();
        db.jdbc.execute("CREATE TABLE t_order_detail(id INT PRIMARY KEY,mId INT,line_type VARCHAR(32),line_status VARCHAR(32),quantity VARCHAR(12),total_price DOUBLE,refunded_quantity INT)");
        db.jdbc.execute("INSERT INTO t_order_detail VALUES (1,71,'normal','refunded','2',30,1),(2,71,'normal','normal','3',0,0),(3,71,'combo_header','normal','1',25,0),(4,71,'combo_component','normal','99',0,0),(5,71,NULL,'normal','2',0,0),(6,72,'normal','normal','88',0,0)");
        DrawerSessionServiceImpl service = new DrawerSessionServiceImpl();
        IOrderService orders = mock(IOrderService.class);
        IOrderDetailService details = mock(IOrderDetailService.class);
        ReflectionTestUtils.setField(service, "orderService", orders);
        ReflectionTestUtils.setField(service, "orderDetailService", details);
        Order order = new Order(); order.setId(71); order.setOrder_no("SYNTH-71");
        order.setSett_amount(55D); order.setService_fee(2D); order.setDiscount_amount(3D);
        order.setRefund_amount(15D); order.setPay_amount_gift(4D); order.setCheckout_change_amount(1D);
        when(orders.list(org.mockito.ArgumentMatchers.<com.baomidou.mybatisplus.core.conditions.Wrapper<Order>>any())).thenReturn(Collections.singletonList(order));
        List<String> actualSql = new ArrayList<>();
        when(details.list(any())).thenAnswer(invocation -> {
            QueryWrapper<OrderDetail> wrapper = invocation.getArgument(0);
            OwnedMySql.BoundSql bound = OwnedMySql.bind(wrapper, wrapper.getSqlSegment());
            actualSql.add(bound.sql);
            return db.jdbc.query("SELECT * FROM t_order_detail WHERE " + bound.sql, (rs, n) -> {
                OrderDetail d = new OrderDetail(); d.setId(rs.getInt("id")); d.setMId(rs.getInt("mId"));
                d.setLine_type(rs.getString("line_type")); d.setLine_status(rs.getString("line_status"));
                d.setQuantity(rs.getString("quantity")); d.setTotal_price(rs.getDouble("total_price"));
                d.setRefunded_quantity(rs.getInt("refunded_quantity")); return d;
            }, bound.args);
        });
        PaymentLedger ledger = new PaymentLedger(); ledger.setOrder_no("SYNTH-71");
        DrawerSession session = new DrawerSession(); session.setShop_id(1);
        Map<String,Object> report = new LinkedHashMap<>();
        ReflectionTestUtils.invokeMethod(service, "appendTransactionDetails", report, Collections.singletonList(ledger), session, 9L);
        Map<?,?> dish = (Map<?,?>) report.get("dish_operations");
        Map<?,?> sales = (Map<?,?>) report.get("order_sales_summary");
        assertAll("WI085_DRAWER_REAL_SQL",
                () -> assertEquals(1L, dish.get("refund_dish_count")),
                () -> assertEquals(1500L, dish.get("refund_dish_amount_fen")),
                () -> assertEquals(5L, dish.get("give_dish_count"), "NULL历史类型是合法普通行，套餐子行不得计赠菜"),
                () -> assertEquals(5700L, sales.get("gross_sales_fen")),
                () -> assertEquals(3500L, sales.get("net_sales_fen")),
                () -> assertEquals(100L, ((Map<?,?>)report.get("change_summary")).get("total_change_fen")),
                () -> assertFalse(actualSql.isEmpty()));
    }
}
