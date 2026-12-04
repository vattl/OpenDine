package com.lanf.kds.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.Dish;
import com.lanf.entity.DishShop;
import com.lanf.entity.Order;
import com.lanf.entity.OrderDetail;
import com.lanf.kds.entity.KdsShopConfig;
import com.lanf.mapper.DishShopMapper;
import com.lanf.order.RefundStockAction;
import com.lanf.service.DishMenuPushService;
import com.lanf.service.IDishService;
import com.lanf.service.IOperationLogService;
import com.lanf.service.IOrderDetailService;
import com.lanf.service.IOrderService;
import com.lanf.service.impl.OrderDetailRefundService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class KdsDishOperationsAuditFixTest {

    private KdsLackService lackService;
    private KdsWorkflowHoldService holdService;

    private IOrderDetailService orderDetailService;
    private IOrderService orderService;
    private IDishService dishService;
    private DishShopMapper dishShopMapper;
    private KdsConfigService configService;
    private IOperationLogService operationLogService;
    private DishMenuPushService dishMenuPushService;
    private OrderDetailRefundService refundService;
    private KdsPushService pushService;

    @BeforeEach
    void setUp() {
        lackService = new KdsLackService();
        holdService = new KdsWorkflowHoldService();

        orderDetailService = mock(IOrderDetailService.class);
        orderService = mock(IOrderService.class);
        dishService = mock(IDishService.class);
        dishShopMapper = mock(DishShopMapper.class);
        configService = mock(KdsConfigService.class);
        operationLogService = mock(IOperationLogService.class);
        dishMenuPushService = mock(DishMenuPushService.class);
        refundService = mock(OrderDetailRefundService.class);
        pushService = mock(KdsPushService.class);

        ReflectionTestUtils.setField(lackService, "orderDetailService", orderDetailService);
        ReflectionTestUtils.setField(lackService, "orderService", orderService);
        ReflectionTestUtils.setField(lackService, "dishService", dishService);
        ReflectionTestUtils.setField(lackService, "dishShopMapper", dishShopMapper);
        ReflectionTestUtils.setField(lackService, "configService", configService);
        ReflectionTestUtils.setField(lackService, "operationLogService", operationLogService);
        ReflectionTestUtils.setField(lackService, "dishMenuPushService", dishMenuPushService);
        ReflectionTestUtils.setField(lackService, "refundService", refundService);

        ReflectionTestUtils.setField(holdService, "orderDetailService", orderDetailService);
        ReflectionTestUtils.setField(holdService, "orderService", orderService);
        ReflectionTestUtils.setField(holdService, "pushService", pushService);
    }

    @Test
    void reportLackRejectsCrossShopOrderDetail() {
        OrderDetail detail = new OrderDetail();
        detail.setId(101);
        detail.setMId(201);
        detail.setQuantity("2");

        Order order = new Order();
        order.setId(201);
        order.setShop_id(1);

        when(orderDetailService.getById(101)).thenReturn(detail);
        when(orderService.getById(201)).thenReturn(order);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> lackService.reportLackWithSoldOut(2, 101, 1, "GRILL", "缺货", Boolean.TRUE));
        assertTrue(ex.getMessage().contains("无权操作其他门店"));
        verifyNoInteractions(refundService, dishShopMapper, dishMenuPushService);
    }

    @Test
    void reportLackUsesDishIdAndShopScopedSoldOutWithoutMutatingGlobalDish() {
        OrderDetail detail = new OrderDetail();
        detail.setId(102);
        detail.setMId(202);
        detail.setDish_id(505);
        detail.setName("羊肉串(微辣)");
        detail.setQuantity("2");

        Order order = new Order();
        order.setId(202);
        order.setShop_id(3);

        Dish dish = new Dish();
        dish.setId(505);
        dish.setName("羊肉串");
        dish.setOnsale(true);

        when(orderDetailService.getById(102)).thenReturn(detail);
        when(orderService.getById(202)).thenReturn(order);
        when(dishService.getById(505)).thenReturn(dish);
        when(dishShopMapper.selectOne(any(QueryWrapper.class))).thenReturn(null);

        Map<String, Object> res = lackService.reportLackWithSoldOut(3, 102, 2, "GRILL", "缺货", Boolean.TRUE);

        assertEquals(505, res.get("dish_id"));
        assertEquals(true, res.get("sold_out_applied"));
        verify(refundService).refundFullLine(eq(detail), eq(order), eq(RefundStockAction.OUT_OF_STOCK), anyString(), eq("缺货"));
        verify(dishShopMapper).insert(argThat((DishShop ds) ->
                Integer.valueOf(3).equals(ds.getShop_id())
                        && Integer.valueOf(505).equals(ds.getDish_id())
                        && Integer.valueOf(0).equals(ds.getStock())
                        && Integer.valueOf(1).equals(ds.getSold_out())));
        verify(dishService, never()).updateById(any(Dish.class));
        verify(dishMenuPushService).notifyCatalogChanged("kds_lack", 505, "羊肉串", true);
    }

    @Test
    void reportLackWithoutSoldOutUsesNoRestoreInsteadOfRestore() {
        OrderDetail detail = new OrderDetail();
        detail.setId(103);
        detail.setMId(203);
        detail.setDish_id(506);
        detail.setQuantity("1");

        Order order = new Order();
        order.setId(203);
        order.setShop_id(3);

        KdsShopConfig cfg = new KdsShopConfig();
        cfg.setLack_sets_sold_out(0);

        when(orderDetailService.getById(103)).thenReturn(detail);
        when(orderService.getById(203)).thenReturn(order);
        when(configService.getOrDefault(3)).thenReturn(cfg);

        Map<String, Object> res = lackService.reportLackWithSoldOut(3, 103, 1, "GRILL", "缺货", null);

        assertEquals(false, res.get("sold_out_applied"));
        verify(refundService).refundFullLine(eq(detail), eq(order), eq(RefundStockAction.NO_RESTORE), anyString(), eq("缺货"));
        verify(dishShopMapper, never()).insert(any());
        verify(dishShopMapper, never()).update(any(), any());
    }

    @Test
    void releaseRejectsAlreadyRefundedDetail() {
        OrderDetail detail = new OrderDetail();
        detail.setId(104);
        detail.setMId(204);
        detail.setLine_status("refunded");
        detail.setOrder_rece("refunded");

        Order order = new Order();
        order.setId(204);
        order.setShop_id(1);

        when(orderDetailService.getById(104)).thenReturn(detail);
        when(orderService.getById(204)).thenReturn(order);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> holdService.release(1, 104));
        assertTrue(ex.getMessage().contains("已退菜品无法起菜"));
        verify(orderDetailService, never()).updateById(any());
        verifyNoInteractions(pushService);
    }
}
