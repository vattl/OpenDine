package com.lanf.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.config.ZsqSystemSettings;
import com.lanf.entity.Order;
import com.lanf.entity.TakeoutDelivery;
import com.lanf.integration.remote.dto.ZsqCancelResult;
import com.lanf.integration.service.ZsqDeliveryService;
import com.lanf.service.IOrderService;
import com.lanf.service.IShopService;
import com.lanf.service.IShopTakeoutConfigService;
import com.lanf.service.ITakeoutDeliveryService;
import com.lanf.service.IUserAddressService;
import com.lanf.service.TakeoutDispatchAlertService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TakeoutZsqCancellationFlowTest {

    @Test
    void unsuccessfulResponsePreservesFulfillment() {
        ITakeoutDeliveryService deliveries = mock(ITakeoutDeliveryService.class);
        IOrderService orders = mock(IOrderService.class);
        ZsqDeliveryService remote = mock(ZsqDeliveryService.class);
        Order order = new Order();
        order.setId(1);
        order.setShop_id(7);
        order.setDineInOrTakeOut("外卖");
        TakeoutDelivery delivery = new TakeoutDelivery();
        delivery.setOrder_id(1);
        delivery.setZsq_open_order_id(42L);
        delivery.setDispatch_status("delivering");
        delivery.setZsq_dispatch_status("dispatched");
        when(orders.getById(1)).thenReturn(order);
        when(deliveries.getByOrderId(1)).thenReturn(delivery);
        ZsqCancelResult response = new ZsqCancelResult();
        response.setMessage("Unconfirmed");
        when(remote.cancelTakeawayOrderWithConfig(42L, null, true)).thenReturn(response);
        CourierCancellationRecoveryMySqlTest.Fixture db = new CourierCancellationRecoveryMySqlTest.Fixture(remote);
        db.source(delivery);
        TakeoutZsqIntegrationServiceImpl service = new TakeoutZsqIntegrationServiceImpl(
                deliveries, orders, mock(IShopTakeoutConfigService.class), mock(IShopService.class),
                mock(IUserAddressService.class), remote, new ObjectMapper(),
                mock(TakeoutDispatchAlertService.class), mock(ZsqSystemSettings.class), db.recovery);
        service.cancelZsqForOrder(1, "cancel", false);
        org.junit.jupiter.api.Assertions.assertEquals("delivering", db.jdbc.queryForObject("SELECT dispatch_status FROM t_takeout_delivery WHERE id=1", String.class),
                "uncertain cancellation must preserve fulfillment");
    }
    @Test
    void locallyCancelledStatusMustNotSkipRemoteCancellation() {
        ITakeoutDeliveryService deliveryService = mock(ITakeoutDeliveryService.class);
        IOrderService orderService = mock(IOrderService.class);
        ZsqDeliveryService zsqDeliveryService = mock(ZsqDeliveryService.class);
        Order order = new Order();
        order.setShop_id(7);
        order.setId(13573);
        order.setDineInOrTakeOut("外卖");
        TakeoutDelivery delivery = new TakeoutDelivery();
        delivery.setOrder_id(13573);
        delivery.setZsq_open_order_id(54237416L);
        delivery.setDispatch_status("cancelled");
        delivery.setZsq_dispatch_status("cancelled");
        ZsqCancelResult remoteResult = new ZsqCancelResult();
        remoteResult.setSuccess(true);
        remoteResult.setMessage("取消成功");
        when(orderService.getById(13573)).thenReturn(order);
        when(deliveryService.getByOrderId(13573)).thenReturn(delivery);
        when(zsqDeliveryService.cancelTakeawayOrderWithConfig(
                54237416L, null, false)).thenReturn(remoteResult);
        CourierCancellationRecoveryMySqlTest.Fixture db = new CourierCancellationRecoveryMySqlTest.Fixture(zsqDeliveryService);
        db.source(delivery);
        TakeoutZsqIntegrationServiceImpl service = new TakeoutZsqIntegrationServiceImpl(
                deliveryService, orderService, mock(IShopTakeoutConfigService.class),
                mock(IShopService.class), mock(IUserAddressService.class), zsqDeliveryService,
                new ObjectMapper(), mock(TakeoutDispatchAlertService.class), mock(ZsqSystemSettings.class), db.recovery);

        ZsqCancelResult result = service.cancelZsqForOrder(13573, "运营取消配送", false);

        assertTrue(result.isSuccess());
        verify(zsqDeliveryService).cancelTakeawayOrderWithConfig(54237416L, null, false);
        org.junit.jupiter.api.Assertions.assertEquals("CONFIRMED", result.getCancellationState());
    }
}
