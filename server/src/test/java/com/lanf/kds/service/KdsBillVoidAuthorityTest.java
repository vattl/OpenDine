package com.lanf.kds.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.lanf.entity.Order;
import com.lanf.kds.KdsItemStatus;
import com.lanf.kds.KdsOrderStatus;
import com.lanf.kds.delivery.CashierKdsProjectionService;
import com.lanf.kds.entity.KdsOrder;
import com.lanf.kds.mapper.KdsFlowBatchMapper;
import com.lanf.kds.mapper.KdsOrderMapper;
import com.lanf.kds.mapper.KdsTicketMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class KdsBillVoidAuthorityTest {
    private final KdsOrderHook hook = new KdsOrderHook();
    private final KdsConfigService configuration = mock(KdsConfigService.class);
    private final KdsOrderMapper orders = mock(KdsOrderMapper.class);
    private final KdsTicketMapper tickets = mock(KdsTicketMapper.class);
    private final KdsFlowBatchMapper flows = mock(KdsFlowBatchMapper.class);
    private final KdsFlowBatchService flowService = mock(KdsFlowBatchService.class);
    private final KdsOrderStatusAggregator aggregate = mock(KdsOrderStatusAggregator.class);
    private final CashierKdsProjectionService cashier = mock(CashierKdsProjectionService.class);

    private final AtomicBoolean ticketOpen = new AtomicBoolean(true);
    private final AtomicBoolean flowOpen = new AtomicBoolean(true);
    private final Order order = new Order();
    private final KdsOrder projection = new KdsOrder();

    @BeforeEach
    void cloudFixtures() {
        order.setShop_id(1);
        order.setId(99);
        order.setOrder_no("KDS_SYNTHETIC");
        projection.setShop_id(order.getShop_id());
        projection.setOrder_id(order.getId());
        projection.setOrder_no(order.getOrder_no());
        projection.setKds_order_status(KdsOrderStatus.WAITING);
        ReflectionTestUtils.setField(hook, "configService", configuration);
        ReflectionTestUtils.setField(hook, "kdsOrderMapper", orders);
        ReflectionTestUtils.setField(hook, "ticketMapper", tickets);
        ReflectionTestUtils.setField(hook, "flowBatchMapper", flows);
        ReflectionTestUtils.setField(hook, "flowBatchService", flowService);
        ReflectionTestUtils.setField(hook, "orderStatusAggregator", aggregate);
        ReflectionTestUtils.setField(hook, "cashierKdsProjectionService", cashier);

        when(orders.selectById(order.getId())).thenReturn(projection);
        when(tickets.selectCount(any())).thenAnswer(invocation -> {
            QueryWrapper<?> query = invocation.getArgument(0);
            String sql = query.getSqlSegment();
            if (sql.contains("shop_id <>")) return 0;
            return sql.contains("item_status") ? (ticketOpen.get() ? 1 : 0) : 1;
        });
        when(flows.selectCount(any())).thenAnswer(invocation -> {
            QueryWrapper<?> query = invocation.getArgument(0);
            String sql = query.getSqlSegment();
            if (sql.contains("shop_id <>")) return 0;
            return sql.contains("queue_status") ? (flowOpen.get() ? 1 : 0) : 1;
        });
        when(tickets.update(isNull(), any())).thenAnswer(invocation -> {
            UpdateWrapper<?> update = invocation.getArgument(1);
            assertTrue(update.getSqlSegment().contains("shop_id ="));
            assertTrue(update.getSqlSet().contains("item_status="));
            assertTrue(update.getParamNameValuePairs().containsValue(KdsItemStatus.VOID));
            ticketOpen.set(false);
            return 1;
        });
        when(aggregate.aggregateAndSave(99, 1, "KDS_SYNTHETIC", true)).thenAnswer(invocation -> {
            projection.setKds_order_status(KdsOrderStatus.CLOSED);
            return KdsOrderStatus.CLOSED;
        });
    }

    @Test
    void existingCloudArtifactsRemainRequiredAfterStoreDisablesKds() {
        doAnswer(invocation -> { flowOpen.set(false); return null; })
                .when(flowService).voidByOrderId(1, 99, "order_cancelled");

        hook.cancelForBillVoid(order);
        hook.verifyCloudCancellation(order);

        verify(cashier).publishAfterCommit(99, "ORDER_CANCELLED", null, null, null);
        verify(flowService).voidByOrderId(1, 99, "order_cancelled");
    }

    @Test
    void survivingFlowStopsProjectionEvenWhenAnotherCloudWriteSucceeded() {
        assertThrows(IllegalStateException.class, () -> hook.cancelForBillVoid(order));
        verifyNoInteractions(cashier);
    }

    @Test
    void historicalProofRejectsForeignShopCloudProjection() {
        projection.setShop_id(2);
        assertThrows(IllegalStateException.class, () -> hook.verifyCloudCancellation(order));
        verifyNoInteractions(cashier, flowService, aggregate);
    }
}
