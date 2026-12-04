package com.lanf.controller.cashier;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lanf.controller.admin.AdminOrderController;
import com.lanf.entity.Order;
import com.lanf.entity.PageBean;
import com.lanf.entity.R;
import com.lanf.entity.Shop;
import com.lanf.entity.TakeoutDelivery;
import com.lanf.entity.User;
import com.lanf.kds.service.KdsOrderEnrichService;
import com.lanf.service.IAdminService;
import com.lanf.service.IOrderService;
import com.lanf.service.IShopService;
import com.lanf.service.ITakeoutDeliveryService;
import com.lanf.service.IUserService;
import com.lanf.interceptor.SysInterceptor;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderBillSearchTest {

    @Test
    @SuppressWarnings("unchecked")
    void cashierSearchMatchesPhoneAndOrderNoAndEnrichesMemberPhone() {
        CashierOrderController controller = new CashierOrderController();
        IOrderService orderService = mock(IOrderService.class);
        IShopService shopService = mock(IShopService.class);
        IUserService userService = mock(IUserService.class);
        ITakeoutDeliveryService deliveryService = mock(ITakeoutDeliveryService.class);
        IAdminService adminService = mock(IAdminService.class);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 2);

        ReflectionTestUtils.setField(controller, "orderService", orderService);
        ReflectionTestUtils.setField(controller, "shopService", shopService);
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "takeoutDeliveryService", deliveryService);
        ReflectionTestUtils.setField(controller, "adminService", adminService);
        ReflectionTestUtils.setField(controller, "request", req);

        Shop shop = new Shop();
        shop.setId(2);
        shop.setSettle_time("04:00");
        when(shopService.getById(2)).thenReturn(shop);

        User matchedUser = new User();
        matchedUser.setOpenid("wx_u_138");
        matchedUser.setPhone("13800138801");
        when(userService.list(any(QueryWrapper.class))).thenReturn(Collections.singletonList(matchedUser));

        TakeoutDelivery matchedDelivery = new TakeoutDelivery();
        matchedDelivery.setOrder_id(901);
        when(deliveryService.list(any(QueryWrapper.class))).thenReturn(Collections.singletonList(matchedDelivery));

        Order order = new Order();
        order.setId(901);
        order.setOrder_no("ORD202611290001");
        order.setOpenid("wx_u_138");
        Page<Order> resultPage = new Page<>(1, 20);
        resultPage.setRecords(Collections.singletonList(order));
        resultPage.setTotal(1);
        when(orderService.page(any(IPage.class), any(QueryWrapper.class))).thenReturn(resultPage);

        R res = controller.search(null, null, null, null, 1, 20, "13800138801", null, null, "success", null);
        assertEquals(0, res.get("code"));
        assertEquals(1L, res.get("total"));
        List<Order> list = (List<Order>) res.get("list");
        assertEquals(1, list.size());
        assertEquals("13800138801", list.get(0).getMember_phone());

        ArgumentCaptor<QueryWrapper<Order>> qwCap = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(orderService).page(any(IPage.class), qwCap.capture());
        String sqlSegment = qwCap.getValue().getSqlSegment();
        assertTrue(sqlSegment.contains("order_no"));
        assertTrue(sqlSegment.contains("reservation_contact_phone"));
        assertTrue(sqlSegment.contains("openid"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminOrderListSeparatesStatusFromKeywordAndEnrichesPhone() {
        AdminOrderController controller = new AdminOrderController();
        IOrderService orderService = mock(IOrderService.class);
        IShopService shopService = mock(IShopService.class);
        IUserService userService = mock(IUserService.class);
        ITakeoutDeliveryService deliveryService = mock(ITakeoutDeliveryService.class);
        KdsOrderEnrichService kdsOrderEnrichService = mock(KdsOrderEnrichService.class);
        IAdminService adminService = mock(IAdminService.class);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 2);

        ReflectionTestUtils.setField(controller, "orderService", orderService);
        ReflectionTestUtils.setField(controller, "shopService", shopService);
        ReflectionTestUtils.setField(controller, "UserService", userService);
        ReflectionTestUtils.setField(controller, "takeoutDeliveryService", deliveryService);
        ReflectionTestUtils.setField(controller, "kdsOrderEnrichService", kdsOrderEnrichService);
        ReflectionTestUtils.setField(controller, "adminService", adminService);
        ReflectionTestUtils.setField(controller, "httpServletRequest", req);

        Shop shop = new Shop();
        shop.setId(2);
        shop.setSettle_time("04:00");
        when(shopService.getById(2)).thenReturn(shop);

        User matchedUser = new User();
        matchedUser.setOpenid("wx_u_139");
        matchedUser.setPhone("13900139901");
        when(userService.list(any(QueryWrapper.class))).thenReturn(Collections.singletonList(matchedUser));
        when(deliveryService.list(any(QueryWrapper.class))).thenReturn(Collections.emptyList());

        Order order = new Order();
        order.setId(902);
        order.setOrder_no("ORD202611290002");
        order.setOpenid("wx_u_139");
        when(orderService.list(any(Map.class))).thenReturn(Collections.singletonList(order));
        when(orderService.getTotal(any(Map.class))).thenReturn(1L);
        when(orderService.getTodayOrderCount(2)).thenReturn(5L);

        PageBean pageBean = new PageBean();
        pageBean.setPageNum(1);
        pageBean.setPageSize(20);
        pageBean.setQuery("13900139901"); // legacy caller placing search text in query

        R res = controller.list(pageBean);
        assertEquals(0, res.get("code"));

        ArgumentCaptor<Map<String, Object>> mapCap = ArgumentCaptor.forClass(Map.class);
        verify(orderService).list(mapCap.capture());
        Map<String, Object> params = mapCap.getValue();
        assertEquals("", params.get("transac_status"));
        assertEquals("13900139901", params.get("keyword"));
        Set<String> openids = (Set<String>) params.get("keywordMatchedOpenids");
        assertTrue(openids.contains("wx_u_139"));

        List<Order> rows = (List<Order>) res.get("orderList");
        assertEquals("13900139901", rows.get(0).getMember_phone());
    }
}
