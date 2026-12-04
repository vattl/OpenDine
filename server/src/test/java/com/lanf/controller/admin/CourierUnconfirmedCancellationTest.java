package com.lanf.controller.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import com.lanf.entity.TakeoutDelivery;
import com.lanf.integration.remote.dto.ZsqCancelResult;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.service.IOrderService;
import com.lanf.service.ITakeoutDeliveryService;
import com.lanf.service.ITakeoutZsqIntegrationService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.HashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierUnconfirmedCancellationTest {
    @Test void merchantCannotObserveSuccessBeforeProviderConfirmation() throws Exception {
        AdminTakeoutController api = new AdminTakeoutController();
        IOrderService orders = mock(IOrderService.class);
        ITakeoutDeliveryService deliveries = mock(ITakeoutDeliveryService.class);
        ITakeoutZsqIntegrationService provider = mock(ITakeoutZsqIntegrationService.class);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID,7);
        ReflectionTestUtils.setField(api,"httpServletRequest",request);
        ReflectionTestUtils.setField(api,"orderService",orders);
        ReflectionTestUtils.setField(api,"takeoutDeliveryService",deliveries);
        ReflectionTestUtils.setField(api,"takeoutZsqIntegrationService",provider);
        Order order = new Order(); order.setId(11); order.setShop_id(7); order.setDineInOrTakeOut("外卖");
        TakeoutDelivery delivery = new TakeoutDelivery();
        delivery.setId(22L); delivery.setOrder_id(11); delivery.setShop_id(7);
        delivery.setZsq_open_order_id(42L); delivery.setDispatch_status("delivering");
        when(orders.getById(11)).thenReturn(order);
        when(deliveries.getByOrderId(11)).thenReturn(delivery);
        when(deliveries.markDeliveryCancelled(11,7,"运营取消配送")).thenReturn(true);
        ZsqCancelResult unknown = new ObjectMapper().readValue(
                "{\"operationId\":\"op-22\",\"cancellationState\":\"UNKNOWN\",\"success\":false,\"message\":\"awaiting platform\"}",ZsqCancelResult.class);
        when(provider.cancelZsqForOrder(11,"运营取消配送",false)).thenReturn(unknown);
        Map<String,Object> body = new HashMap<>(); body.put("orderId",11); body.put("dispatch_status","cancelled");
        R result = api.updateStatus(body);
        assertEquals(409,result.get("code"),"uncertain cancellation must preserve fulfillment");
        assertEquals("awaiting platform",result.get("msg"));
        assertEquals("delivering",delivery.getDispatch_status());
        verify(deliveries,never()).markDeliveryCancelled(anyInt(),anyInt(),anyString());
    }
}
