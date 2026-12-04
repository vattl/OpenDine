package com.lanf.controller.admin;

import com.lanf.controller.OrderController;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import com.lanf.entity.TakeoutDelivery;
import com.lanf.integration.remote.dto.ZsqCancelResult;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.interceptor.UserIdentityInterceptor;
import com.lanf.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.HashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierCancellationAuthorityTest {
    @Test void merchantCannotCancelAnotherShopsCourierAndUnconfirmedResponseReturnsConflict() {
        AdminTakeoutController controller = new AdminTakeoutController();
        IOrderService orders = mock(IOrderService.class);
        ITakeoutDeliveryService deliveries = mock(ITakeoutDeliveryService.class);
        ITakeoutZsqIntegrationService remote = mock(ITakeoutZsqIntegrationService.class);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID,8);
        ReflectionTestUtils.setField(controller,"httpServletRequest",request);
        ReflectionTestUtils.setField(controller,"orderService",orders);
        ReflectionTestUtils.setField(controller,"takeoutDeliveryService",deliveries);
        ReflectionTestUtils.setField(controller,"takeoutZsqIntegrationService",remote);
        Map<String,Object> body = new HashMap<>();body.put("orderId",1);body.put("dispatch_status","cancelled");
        Order order = new Order();order.setId(1);order.setShop_id(7);order.setDineInOrTakeOut("外卖");
        when(orders.getById(1)).thenReturn(order);
        assertNotEquals(0,controller.updateStatus(body).get("code"));
        verifyNoInteractions(deliveries,remote);

        request.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID,7);
        TakeoutDelivery d = new TakeoutDelivery();d.setZsq_open_order_id(42L);d.setDispatch_status("delivering");
        when(deliveries.getByOrderId(1)).thenReturn(d);
        ZsqCancelResult waiting = new ZsqCancelResult();waiting.setOperationId("original");waiting.setCancellationState("UNKNOWN");
        when(remote.cancelZsqForOrder(1,"运营取消配送",false)).thenReturn(waiting);
        R result = controller.updateStatus(body);
        assertEquals(409,result.get("code"));assertSame(waiting,result.get("cancellation"));
        assertEquals("delivering",d.getDispatch_status());
        verify(deliveries,never()).markDeliveryCancelled(anyInt(),anyInt(),anyString());
    }

    @Test void paidCustomerOrderCannotStartCourierCancellation() {
        OrderController controller = new OrderController();
        IOrderService orders = mock(IOrderService.class);
        ITakeoutZsqIntegrationService courier = mock(ITakeoutZsqIntegrationService.class);
        ReflectionTestUtils.setField(controller,"orderService",orders);
        ReflectionTestUtils.setField(controller,"shopService",mock(IShopService.class));
        ReflectionTestUtils.setField(controller,"takeoutZsqIntegrationService",courier);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(UserIdentityInterceptor.ATTR_USER_OPENID,"customer");
        Order paid = new Order();paid.setShop_id(1);paid.setTransac_status("success");
        when(orders.getOne(any())).thenReturn(paid);
        R result = controller.cancelOrder(java.util.Collections.singletonMap("order_no","paid"),request);
        assertEquals("已支付订单不可取消",result.get("msg"));
        verifyNoInteractions(courier);
    }
}
