package com.lanf.admin;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.lanf.config.ApiPermissionMapping;
import com.lanf.controller.OrderController;
import com.lanf.controller.admin.AdminOrderController;
import com.lanf.dto.OrderDTO;
import com.lanf.entity.Order;
import com.lanf.entity.OrderDetail;
import com.lanf.entity.R;
import com.lanf.entity.Shop;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.kds.service.KdsOrderHook;
import com.lanf.security.AdminShopScopeGuard;
import com.lanf.service.IDishShopStockService;
import com.lanf.service.IOrderDetailService;
import com.lanf.service.IOrderService;
import com.lanf.service.IShopService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OrderReservationWorkflowTest {

    @Test
    void v215MigrationContainsIdempotentColumnsIndexAndApiPermissions() throws Exception {
        Path migration = Paths.get("src/main/resources/db/migration/V216__order_reservation_fields.sql");
        assertTrue(Files.exists(migration), "V216__order_reservation_fields.sql must exist");
        String sql = new String(Files.readAllBytes(migration), StandardCharsets.UTF_8);
        assertTrue(sql.contains("INFORMATION_SCHEMA.COLUMNS"), "Migration must use INFORMATION_SCHEMA.COLUMNS guard");
        assertTrue(sql.contains("INFORMATION_SCHEMA.STATISTICS"), "Migration must use INFORMATION_SCHEMA.STATISTICS guard");
        for (String col : Arrays.asList(
                "is_reservation",
                "reservation_time",
                "reservation_contact_name",
                "reservation_contact_phone",
                "reservation_stock_locked",
                "reservation_accepted_at",
                "reservation_accepted_by",
                "idx_order_shop_reservation_status")) {
            assertTrue(sql.contains(col), "Migration must define " + col);
        }
        assertTrue(sql.contains("INSERT IGNORE INTO"), "Migration must idempotently insert t_api_permission");
        assertTrue(sql.contains("/admin/order/reservation/list"));
        assertTrue(sql.contains("/admin/order/reservation/accept"));

        assertEquals("order:view", ApiPermissionMapping.getRequiredPermission("GET", "/admin/order/reservation/list"));
        assertEquals("order:operate", ApiPermissionMapping.getRequiredPermission("POST", "/admin/order/reservation/accept"));
    }

    @Test
    void orderEntityHasReservationFieldsAndHelper() {
        Order order = new Order();
        assertFalse(order.isReservationOrder());

        Date now = new Date();
        order.setIs_reservation(1);
        order.setReservation_time(now);
        order.setReservation_contact_name("张先生");
        order.setReservation_contact_phone("13800138801");
        order.setReservation_stock_locked(0);
        order.setReservation_accepted_at(now);
        order.setReservation_accepted_by(1001);

        assertTrue(order.isReservationOrder());
        assertEquals(now, order.getReservation_time());
        assertEquals("张先生", order.getReservation_contact_name());
        assertEquals("13800138801", order.getReservation_contact_phone());
        assertEquals(Integer.valueOf(0), order.getReservation_stock_locked());
        assertEquals(Integer.valueOf(1001), order.getReservation_accepted_by());

        order.setIs_reservation(0);
        assertFalse(order.isReservationOrder());
    }

    @Test
    void shouldAutoAcceptForOrderReturnsFalseForReservationOrder() {
        OrderController controller = new OrderController();
        IShopService shopService = mock(IShopService.class);
        Shop openShop = new Shop();
        openShop.setId(1);
        openShop.setOrdering_open(1);
        when(shopService.getById(1)).thenReturn(openShop);
        ReflectionTestUtils.setField(controller, "shopService", shopService);

        Order normalOrder = new Order();
        normalOrder.setShop_id(1);
        normalOrder.setDineInOrTakeOut("堂食");
        normalOrder.setIs_reservation(0);
        assertTrue(controller.shouldAutoAcceptForOrder(normalOrder), "Normal dine-in order should auto-accept when shop is open");

        Order reservationOrder = new Order();
        reservationOrder.setShop_id(1);
        reservationOrder.setDineInOrTakeOut("堂食");
        reservationOrder.setIs_reservation(1);
        assertFalse(controller.shouldAutoAcceptForOrder(reservationOrder), "Reservation order MUST NEVER auto-accept");
    }

    @Test
    void reservationValidationRejectsTakeoutPastBeyond7DaysAndNon30MinSlot() throws Exception {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        Date fixedNow = sdf.parse("2026-11-29 14:10:00");

        // Valid dine-in reservation (same day 18:30)
        OrderDTO validDto = new OrderDTO();
        validDto.setDineInOrTakeOut("堂食");
        validDto.setIs_reservation(1);
        validDto.setReservation_time("2026-11-29 18:30:00");
        Date parsed = OrderController.validateAndParseReservation(validDto, fixedNow);
        assertNotNull(parsed);
        assertEquals("2026-11-29 18:30:00", sdf.format(parsed));

        // Reject takeout/pickup reservation
        OrderDTO takeoutDto = new OrderDTO();
        takeoutDto.setDineInOrTakeOut("打包");
        takeoutDto.setIs_reservation(1);
        takeoutDto.setReservation_time("2026-11-29 18:30:00");
        assertThrows(IllegalArgumentException.class,
                () -> OrderController.validateAndParseReservation(takeoutDto, fixedNow));

        // Reject past time
        OrderDTO pastDto = new OrderDTO();
        pastDto.setDineInOrTakeOut("堂食");
        pastDto.setIs_reservation(1);
        pastDto.setReservation_time("2026-11-29 14:00:00");
        assertThrows(IllegalArgumentException.class,
                () -> OrderController.validateAndParseReservation(pastDto, fixedNow));

        // Reject > 7 days
        OrderDTO tooFarDto = new OrderDTO();
        tooFarDto.setDineInOrTakeOut("堂食");
        tooFarDto.setIs_reservation(1);
        tooFarDto.setReservation_time("2026-12-07 18:00:00");
        assertThrows(IllegalArgumentException.class,
                () -> OrderController.validateAndParseReservation(tooFarDto, fixedNow));

        // Reject non-30-min slot (:15)
        OrderDTO badGranularityDto = new OrderDTO();
        badGranularityDto.setDineInOrTakeOut("堂食");
        badGranularityDto.setIs_reservation(1);
        badGranularityDto.setReservation_time("2026-11-29 18:15:00");
        assertThrows(IllegalArgumentException.class,
                () -> OrderController.validateAndParseReservation(badGranularityDto, fixedNow));
    }

    @Test
    void reservationStockLocksIdempotentlyOnPaymentAndReleasesOnCancel() {
        OrderController controller = new OrderController();
        IOrderService orderService = mock(IOrderService.class);
        IOrderDetailService orderDetailService = mock(IOrderDetailService.class);
        IDishShopStockService dishShopStockService = mock(IDishShopStockService.class);

        ReflectionTestUtils.setField(controller, "orderService", orderService);
        ReflectionTestUtils.setField(controller, "orderDetailService", orderDetailService);
        ReflectionTestUtils.setField(controller, "dishShopStockService", dishShopStockService);

        Order reservation = new Order();
        reservation.setId(901);
        reservation.setOrder_no("RES202611290001");
        reservation.setShop_id(1);
        reservation.setIs_reservation(1);
        reservation.setReservation_stock_locked(0);

        OrderDetail detail = new OrderDetail();
        detail.setId(11);
        detail.setMId(901);
        detail.setName("厚切雪花牛肉");
        detail.setQuantity("2");

        when(orderDetailService.list(any(QueryWrapper.class))).thenReturn(Collections.singletonList(detail));
        // First lock succeeds, second duplicate callback returns false (already locked)
        when(orderService.update(any(UpdateWrapper.class))).thenReturn(true, false, true, false);

        assertTrue(controller.lockReservationStockOnPaid(reservation));
        assertEquals(Integer.valueOf(1), reservation.getReservation_stock_locked());
        verify(dishShopStockService, times(1)).deductForDetails(anyList(), eq(1));

        // Duplicate payment callback MUST NOT double-deduct stock
        assertFalse(controller.lockReservationStockOnPaid(reservation));
        verify(dishShopStockService, times(1)).deductForDetails(anyList(), eq(1));

        // Release stock on cancel/refund succeeds once, second call is a no-op
        assertTrue(controller.releaseReservationStockIfLocked(reservation));
        assertEquals(Integer.valueOf(0), reservation.getReservation_stock_locked());
        verify(dishShopStockService, times(1)).restoreForDetail(eq(detail), eq(1));

        assertFalse(controller.releaseReservationStockIfLocked(reservation));
        verify(dishShopStockService, times(1)).restoreForDetail(eq(detail), eq(1));
    }

    @Test
    void adminReservationListReturnsShopScopedPaidReservationsAndCounts() throws Exception {
        AdminOrderController adminController = new AdminOrderController();
        IOrderService orderService = mock(IOrderService.class);
        IOrderDetailService orderDetailService = mock(IOrderDetailService.class);
        AdminShopScopeGuard scopeGuard = mock(AdminShopScopeGuard.class);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 1001);

        ReflectionTestUtils.setField(adminController, "orderService", orderService);
        ReflectionTestUtils.setField(adminController, "orderDetailService", orderDetailService);
        ReflectionTestUtils.setField(adminController, "adminShopScopeGuard", scopeGuard);
        ReflectionTestUtils.setField(adminController, "httpServletRequest", req);

        when(scopeGuard.resolveTargetShopId(any(), any())).thenAnswer(inv -> {
            int[] holder = inv.getArgument(1);
            holder[0] = 2;
            return null;
        });

        Order pendingOrder = new Order();
        pendingOrder.setId(901);
        pendingOrder.setOrder_no("RES202611290001");
        pendingOrder.setShop_id(2);
        pendingOrder.setIs_reservation(1);
        pendingOrder.setTransac_status("success");
        pendingOrder.setOrder_receiving("待接单");
        pendingOrder.setReservation_time(new Date(System.currentTimeMillis() + 3600_000L));
        pendingOrder.setReservation_stock_locked(1);

        Order acceptedOrder = new Order();
        acceptedOrder.setId(902);
        acceptedOrder.setOrder_no("RES202611290002");
        acceptedOrder.setShop_id(2);
        acceptedOrder.setIs_reservation(1);
        acceptedOrder.setTransac_status("success");
        acceptedOrder.setOrder_receiving("已接单");
        acceptedOrder.setReservation_time(new Date(System.currentTimeMillis() + 7200_000L));
        acceptedOrder.setReservation_stock_locked(1);

        when(orderService.list(any(QueryWrapper.class))).thenReturn(Arrays.asList(pendingOrder, acceptedOrder));
        when(orderDetailService.list(any(QueryWrapper.class))).thenReturn(Collections.emptyList());

        R resp = adminController.reservationList("pending", "all");
        assertEquals(0, resp.get("code"));
        assertEquals(1, resp.get("pendingCount"));
        assertEquals(1, resp.get("acceptedCount"));
        List<?> list = (List<?>) resp.get("list");
        assertNotNull(list);
        assertEquals(1, list.size());
    }

    @Test
    void adminReservationAcceptBindsTableTransitionsStatusAndTriggersPrintAndKds() {
        AdminOrderController adminController = new AdminOrderController();
        IOrderService orderService = mock(IOrderService.class);
        IOrderDetailService orderDetailService = mock(IOrderDetailService.class);
        AdminShopScopeGuard scopeGuard = mock(AdminShopScopeGuard.class);
        OrderController orderController = mock(OrderController.class);
        KdsOrderHook kdsOrderHook = mock(KdsOrderHook.class);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 1001);

        ReflectionTestUtils.setField(adminController, "orderService", orderService);
        ReflectionTestUtils.setField(adminController, "orderDetailService", orderDetailService);
        ReflectionTestUtils.setField(adminController, "adminShopScopeGuard", scopeGuard);
        ReflectionTestUtils.setField(adminController, "orderController", orderController);
        ReflectionTestUtils.setField(adminController, "kdsOrderHook", kdsOrderHook);
        ReflectionTestUtils.setField(adminController, "httpServletRequest", req);

        when(scopeGuard.resolveTargetShopId(any(), any())).thenAnswer(inv -> {
            int[] holder = inv.getArgument(1);
            holder[0] = 2;
            return null;
        });

        Order pendingRes = new Order();
        pendingRes.setId(901);
        pendingRes.setOrder_no("RES202611290001");
        pendingRes.setShop_id(2);
        pendingRes.setIs_reservation(1);
        pendingRes.setTransac_status("success");
        pendingRes.setOrder_receiving("待接单");
        pendingRes.setReservation_stock_locked(1);

        when(orderService.getById(901)).thenReturn(pendingRes);
        when(orderService.update(isNull(), any(UpdateWrapper.class))).thenReturn(true, false);
        when(orderDetailService.list(any(QueryWrapper.class))).thenReturn(Collections.emptyList());

        Map<String, Object> body = new HashMap<>();
        body.put("orderId", 901);
        body.put("tableNumber", "A01");

        R resp = adminController.acceptReservation(body);
        assertEquals(0, resp.get("code"));
        assertEquals("已接单", pendingRes.getOrder_receiving());
        assertEquals("A01", pendingRes.getTable_number());
        assertEquals(Integer.valueOf(1001), pendingRes.getReservation_accepted_by());
        assertNotNull(pendingRes.getReservation_accepted_at());
        verify(orderController, times(1)).paymentDoAutoAcceptAndPrint(eq(pendingRes));
        verify(kdsOrderHook, times(1)).afterOrderCommitted(eq(pendingRes), isNull(), eq(KdsOrderHook.Trigger.MANUAL));

        // Concurrent second accept must fail with 409 without duplicate print/KDS
        Order concurrentRes = new Order();
        concurrentRes.setId(904);
        concurrentRes.setOrder_no("RES202611290004");
        concurrentRes.setShop_id(2);
        concurrentRes.setIs_reservation(1);
        concurrentRes.setTransac_status("success");
        concurrentRes.setOrder_receiving("待接单");
        when(orderService.getById(904)).thenReturn(concurrentRes);
        Map<String, Object> concurrentBody = new HashMap<>();
        concurrentBody.put("orderId", 904);
        R concurrentResp = adminController.acceptReservation(concurrentBody);
        assertEquals(409, concurrentResp.get("code"));
        verify(orderController, times(1)).paymentDoAutoAcceptAndPrint(any(Order.class));
        verify(kdsOrderHook, times(1)).afterOrderCommitted(any(Order.class), isNull(), eq(KdsOrderHook.Trigger.MANUAL));

        // Reject unpaid reservation accept
        Order unpaidRes = new Order();
        unpaidRes.setId(903);
        unpaidRes.setShop_id(2);
        unpaidRes.setIs_reservation(1);
        unpaidRes.setTransac_status("unsettled");
        unpaidRes.setOrder_receiving("待接单");
        when(orderService.getById(903)).thenReturn(unpaidRes);
        Map<String, Object> unpaidBody = new HashMap<>();
        unpaidBody.put("orderId", 903);
        R unpaidResp = adminController.acceptReservation(unpaidBody);
        assertNotEquals(0, unpaidResp.get("code"));
    }

    @Test
    void openApiAndApiDocsIncludeReservationEndpoints() throws Exception {
        String openapi = new String(Files.readAllBytes(Paths.get("docs/openapi.yaml")), StandardCharsets.UTF_8);
        String apiMd = new String(Files.readAllBytes(Paths.get("docs/API.md")), StandardCharsets.UTF_8);
        assertTrue(openapi.contains("/admin/order/reservation/list"), "openapi.yaml must document /admin/order/reservation/list");
        assertTrue(openapi.contains("/admin/order/reservation/accept"), "openapi.yaml must document /admin/order/reservation/accept");
        assertTrue(openapi.contains("is_reservation"), "openapi.yaml must document is_reservation");
        assertTrue(apiMd.contains("/admin/order/reservation/list"), "API.md must document /admin/order/reservation/list");
        assertTrue(apiMd.contains("/admin/order/reservation/accept"), "API.md must document /admin/order/reservation/accept");
    }
}
