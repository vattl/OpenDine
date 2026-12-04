package com.lanf.controller.admin;

import com.lanf.access.model.AccessDecision;
import com.lanf.access.service.HighRiskActionAuthorizationService;
import com.lanf.config.ApiPermissionMapping;
import com.lanf.config.GlobalApiExceptionHandler;
import com.lanf.entity.Order;
import com.lanf.entity.OrderDetail;
import com.lanf.entity.OrderVoid;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.kds.service.KdsOrderHook;
import com.lanf.mapper.OrderVoidMapper;
import com.lanf.mapper.OrderVoidStepMapper;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.marketing.mapper.FirstOrderRedemptionMapper;
import com.lanf.order.OrderDetailLineStatus;
import com.lanf.order.RefundStockAction;
import com.lanf.payment.service.CashierCollectionIntentService;
import com.lanf.service.IDishShopStockService;
import com.lanf.service.IOrderDetailService;
import com.lanf.service.IOrderService;
import com.lanf.service.ITakeoutDeliveryService;
import com.lanf.service.PaymentLedgerService;
import com.lanf.service.payment.BillVoidService;
import com.lanf.service.payment.impl.BillVoidServiceImpl;
import com.lanf.service.payment.model.BillVoidSubmitRequest;
import com.lanf.service.payment.model.BillVoidSubmitResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminOrderVoidApprovalAndStockTest {

    private BillVoidService billVoidService;
    private HighRiskActionAuthorizationService highRiskAuth;
    private IOrderService orderService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        billVoidService = mock(BillVoidService.class);
        highRiskAuth = mock(HighRiskActionAuthorizationService.class);
        orderService = mock(IOrderService.class);

        AdminOrderVoidController controller = new AdminOrderVoidController();
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 1);
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 7);
        ReflectionTestUtils.setField(controller, "request", req);
        ReflectionTestUtils.setField(controller, "billVoidService", billVoidService);
        ReflectionTestUtils.setField(controller, "highRiskActionAuthorizationService", highRiskAuth);
        ReflectionTestUtils.setField(controller, "orderService", orderService);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalApiExceptionHandler())
                .build();
    }

    @Test
    void apiPermissionMappingAllowsCashierVoidEndpoints() {
        assertEquals("cashier:operate|order:operate",
                ApiPermissionMapping.getRequiredPermission("/cashier/orders/ORD1001/void/preview"));
        assertEquals("cashier:operate|order:operate",
                ApiPermissionMapping.getRequiredPermission("/cashier/orders/ORD1001/void"));
        assertEquals("cashier:operate|order:view",
                ApiPermissionMapping.getRequiredPermission("/cashier/orders/void/VOID_1_ORD1001"));
    }

    @Test
    void submitVoidBlocksWhenManagerApprovalRequired() throws Exception {
        Order order = new Order();
        order.setOrder_no("ORD1001");
        order.setSett_amount(88.5);
        order.setTransac_status("unsettled");
        when(orderService.getOne(any())).thenReturn(order);

        AccessDecision decision = AccessDecision.builder()
                .outcome(AccessDecision.Outcome.REQUIRE_APPROVAL)
                .reasonCode("APPROVAL_REQUIRED")
                .explanation("需要店长现场授权")
                .build();
        HighRiskActionAuthorizationService.Result deniedResult = mock(HighRiskActionAuthorizationService.Result.class);
        when(deniedResult.isAllowed()).thenReturn(false);
        when(deniedResult.getCode()).thenReturn(40322);
        when(deniedResult.getDecision()).thenReturn(decision);
        when(highRiskAuth.authorize(any())).thenReturn(deniedResult);

        mockMvc.perform(post("/cashier/orders/ORD1001/void")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"顾客取消\",\"stockAction\":\"RESTORE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(40322))
                .andExpect(jsonPath("$.outcome").value("REQUIRE_APPROVAL"))
                .andExpect(jsonPath("$.reasonCode").value("APPROVAL_REQUIRED"));

        verifyNoInteractions(billVoidService);
    }

    @Test
    void submitVoidForwardsAuthorizedAdminIdAndStockAction() throws Exception {
        Order order = new Order();
        order.setOrder_no("ORD1002");
        order.setSett_amount(120.0);
        order.setTransac_status("unsettled");
        when(orderService.getOne(any())).thenReturn(order);

        AccessDecision allowedDecision = AccessDecision.builder()
                .outcome(AccessDecision.Outcome.ALLOW)
                .build();
        HighRiskActionAuthorizationService.Result allowedResult = mock(HighRiskActionAuthorizationService.Result.class);
        when(allowedResult.isAllowed()).thenReturn(true);
        when(allowedResult.getAuthorizedAdminId()).thenReturn(99);
        when(allowedResult.getDecision()).thenReturn(allowedDecision);
        when(highRiskAuth.authorize(any())).thenReturn(allowedResult);
        when(billVoidService.submitVoid(eq(1), eq(99), any())).thenReturn(
                BillVoidSubmitResponse.builder()
                        .voidNo("VOID_1_ORD1002")
                        .orderNo("ORD1002")
                        .status(OrderVoid.STATUS_COMPLETED)
                        .message("ok")
                        .build());

        mockMvc.perform(post("/cashier/orders/ORD1002/void")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"顾客取消\",\"stockAction\":\"OUT_OF_STOCK\",\"approvalToken\":\"tok-99\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));

        verify(billVoidService).submitVoid(eq(1), eq(99), argThat(req ->
                "ORD1002".equals(req.getOrderNo())
                        && "OUT_OF_STOCK".equals(req.getStockAction())
                        && "tok-99".equals(req.getApprovalToken())));
    }

    @Test
    void fullOrderVoidWithStockActionRestoresActiveLinesAndSkipsRefundedLines() {
        BillVoidServiceImpl service = new BillVoidServiceImpl();
        IOrderService orders = mock(IOrderService.class);
        OrderVoidMapper voidMapper = mock(OrderVoidMapper.class);
        OrderVoidStepMapper stepMapper = mock(OrderVoidStepMapper.class);
        PaymentLedgerService ledgerService = mock(PaymentLedgerService.class);
        UserCouponMapper couponMapper = mock(UserCouponMapper.class);
        ITakeoutDeliveryService deliveryService = mock(ITakeoutDeliveryService.class);
        CashierCollectionIntentService intentService = mock(CashierCollectionIntentService.class);
        KdsOrderHook kdsHook = mock(KdsOrderHook.class);
        IOrderDetailService detailService = mock(IOrderDetailService.class);
        IDishShopStockService stockService = mock(IDishShopStockService.class);
        FirstOrderRedemptionMapper firstOrderMapper = mock(FirstOrderRedemptionMapper.class);

        ReflectionTestUtils.setField(service, "orderService", orders);
        ReflectionTestUtils.setField(service, "orderVoidMapper", voidMapper);
        ReflectionTestUtils.setField(service, "orderVoidStepMapper", stepMapper);
        ReflectionTestUtils.setField(service, "paymentLedgerService", ledgerService);
        ReflectionTestUtils.setField(service, "userCouponMapper", couponMapper);
        ReflectionTestUtils.setField(service, "takeoutDeliveryService", deliveryService);
        ReflectionTestUtils.setField(service, "collectionIntentService", intentService);
        ReflectionTestUtils.setField(service, "kdsOrderHook", kdsHook);
        ReflectionTestUtils.setField(service, "orderDetailService", detailService);
        ReflectionTestUtils.setField(service, "dishShopStockService", stockService);
        ReflectionTestUtils.setField(service, "firstOrderRedemptionMapper", firstOrderMapper);

        Order order = new Order();
        order.setId(501);
        order.setShop_id(1);
        order.setOrder_no("ORD-UNSETTLED-1");
        order.setTransac_status("unsettled");
        order.setOrder_receiving("accepted");
        order.setSett_amount(58.0);
        order.setRevision(2);

        when(orders.getOne(any())).thenReturn(order);
        when(orders.updateById(any())).thenReturn(true);
        when(voidMapper.selectOne(any())).thenReturn(null);
        when(voidMapper.insert(any())).thenReturn(1);
        when(voidMapper.updateById(any())).thenReturn(1);
        when(stepMapper.insert(any())).thenReturn(1);
        when(stepMapper.updateById(any())).thenReturn(1);
        when(ledgerService.list(any())).thenReturn(Collections.emptyList());
        when(couponMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(couponMapper.selectCount(any())).thenReturn(0);
        when(intentService.hasCollectionBlockingVoid(eq(1), eq("ORD-UNSETTLED-1"), anyBoolean())).thenReturn(false);

        OrderDetail activeLine = new OrderDetail();
        activeLine.setId(11);
        activeLine.setMId(501);
        activeLine.setQuantity("2");
        activeLine.setLine_status(OrderDetailLineStatus.NORMAL);
        activeLine.setRefunded_quantity(0);

        OrderDetail alreadyRefundedLine = new OrderDetail();
        alreadyRefundedLine.setId(12);
        alreadyRefundedLine.setMId(501);
        alreadyRefundedLine.setQuantity("1");
        alreadyRefundedLine.setLine_status(OrderDetailLineStatus.REFUNDED);
        alreadyRefundedLine.setRefunded_quantity(1);

        when(detailService.list(any())).thenReturn(Arrays.asList(activeLine, alreadyRefundedLine));

        BillVoidSubmitRequest req = BillVoidSubmitRequest.builder()
                .orderNo("ORD-UNSETTLED-1")
                .reason("顾客临时取消")
                .stockAction("RESTORE")
                .build();

        BillVoidSubmitResponse resp = service.submitVoid(1, 99, req);
        assertEquals(OrderVoid.STATUS_COMPLETED, resp.getStatus());
        assertEquals("cancelled", order.getTransac_status());

        verify(stockService, times(1)).handleRefundStock(
                same(activeLine), eq(1), eq(2), eq(RefundStockAction.RESTORE), eq("bill_void_admin:99"), eq("顾客临时取消"));
        assertEquals(OrderDetailLineStatus.REFUNDED, activeLine.getLine_status());
        assertEquals(2, activeLine.getRefunded_quantity());
        verify(detailService, times(1)).updateById(same(activeLine));
        verify(detailService, never()).updateById(same(alreadyRefundedLine));
        verify(firstOrderMapper, times(1)).update(isNull(), any());
    }
}
