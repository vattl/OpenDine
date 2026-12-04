package com.lanf.payment.settlement;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.lanf.dto.OrderDTO;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import com.lanf.payment.routing.PaymentRoutingContext;
import com.lanf.payment.service.PaymentNinefoldService;
import com.lanf.payment.service.WechatMerchantRoutingService;
import com.lanf.payment.support.OrderPaymentBridge;
import com.lanf.service.IOrderDetailService;
import com.lanf.service.IOrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentSettlementServiceTest {

    private PaymentSettlementService settlementService;
    private IOrderService mockOrderService;
    private IOrderDetailService mockDetailService;
    private PaymentNinefoldService mockNinefoldService;
    private WechatMerchantRoutingService mockRoutingService;
    private OrderPaymentBridge mockBridge;

    private PaymentNinefoldService.ResolvedNinefold activeNinefold;

    @BeforeEach
    void setUp() {
        settlementService = new PaymentSettlementService();
        mockOrderService = mock(IOrderService.class);
        mockDetailService = mock(IOrderDetailService.class);
        mockNinefoldService = mock(PaymentNinefoldService.class);
        mockRoutingService = mock(WechatMerchantRoutingService.class);
        mockBridge = mock(OrderPaymentBridge.class);

        ReflectionTestUtils.setField(settlementService, "orderService", mockOrderService);
        ReflectionTestUtils.setField(settlementService, "orderDetailService", mockDetailService);
        ReflectionTestUtils.setField(settlementService, "paymentNinefoldService", mockNinefoldService);
        ReflectionTestUtils.setField(settlementService, "merchantRoutingService", mockRoutingService);
        ReflectionTestUtils.setField(settlementService, "orderPaymentBridge", mockBridge);

        when(mockRoutingService.route(any(PaymentRoutingContext.class))).thenReturn("routed_merchant");
        when(mockOrderService.updateById(any(Order.class))).thenReturn(true);
        when(mockDetailService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());

        activeNinefold = new PaymentNinefoldService.ResolvedNinefold();
        activeNinefold.shopId = 1;
        activeNinefold.enabled = true;
        activeNinefold.payRate = 0.9;
        activeNinefold.minBaseYuan = 60.0;
        activeNinefold.windowStart = LocalTime.of(0, 30);
        activeNinefold.windowEnd = LocalTime.of(3, 0);
        activeNinefold.zone = ZoneId.of("Asia/Shanghai");
        activeNinefold.eligibleDiningTypes = Collections.singletonList("堂食");

        when(mockNinefoldService.resolve(1)).thenReturn(activeNinefold);
    }

    private Date makeNightTime(int hour, int minute) {
        Calendar cal = Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Shanghai"));
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTime();
    }

    @Test
    void settle_appliesNinefoldWhenEligible() {
        Order order = new Order();
        order.setId(101);
        order.setOrder_no("ORD-001");
        order.setShop_id(1);
        order.setSett_amount(100.0);
        order.setService_fee(0.0);
        order.setDiscount_amount(0.0);
        order.setDineInOrTakeOut("堂食");
        order.setOrder_time(makeNightTime(1, 15));

        R r = settlementService.settle(order, null, "user1", true);

        assertEquals(0, r.get("code"));
        assertEquals(90.0, r.get("paidYuan"));
        assertEquals(10.0, order.getDiscount_amount());
    }

    @Test
    void settle_balancePaymentClearsPreviousNinefold() {
        Order order = new Order();
        order.setId(102);
        order.setOrder_no("ORD-002");
        order.setShop_id(1);
        order.setSett_amount(100.0);
        order.setService_fee(0.0);
        // Previously written ninefold discount: 100 - 90 = 10.0
        order.setDiscount_amount(10.0);
        order.setDineInOrTakeOut("堂食");
        order.setOrder_time(makeNightTime(1, 15));

        // When paying by balance, allowNineFold is false
        R r = settlementService.settle(order, null, "user1", false);

        assertEquals(0, r.get("code"));
        assertEquals(100.0, r.get("paidYuan"), "余额支付不应享受九折，实付应为原价 100 元");
        assertEquals(0.0, order.getDiscount_amount(), "之前暂存的九折优惠应被清零");
    }

    @Test
    void settle_secondCallWithWechatPayRecalculatesNinefoldWithoutCircularBlock() {
        Order order = new Order();
        order.setId(103);
        order.setOrder_no("ORD-003");
        order.setShop_id(1);
        order.setSett_amount(100.0);
        order.setService_fee(0.0);
        // Persisted from previous prepay call
        order.setDiscount_amount(10.0);
        order.setDineInOrTakeOut("堂食");
        order.setOrder_time(makeNightTime(1, 15));

        // Calling settle again with allowNineFold = true
        R r = settlementService.settle(order, null, "user1", true);

        assertEquals(0, r.get("code"));
        assertEquals(90.0, r.get("paidYuan"), "再次请求微信支付仍应准确计算九折");
        assertEquals(10.0, order.getDiscount_amount());
    }

    @Test
    void settle_expiredTimeClearsPreviousNinefold() {
        Order order = new Order();
        order.setId(104);
        order.setOrder_no("ORD-004");
        order.setShop_id(1);
        order.setSett_amount(100.0);
        order.setService_fee(0.0);
        order.setDiscount_amount(10.0); // Old ninefold discount
        order.setDineInOrTakeOut("堂食");
        order.setOrder_time(makeNightTime(4, 0)); // 04:00 AM, outside window

        R r = settlementService.settle(order, null, "user1", true);

        assertEquals(0, r.get("code"));
        assertEquals(100.0, r.get("paidYuan"), "超出夜间时段后应失效并收回九折优惠");
        assertEquals(0.0, order.getDiscount_amount());
    }

    @Test
    void settle_manualCashierDiscountPreserved() {
        Order order = new Order();
        order.setId(105);
        order.setOrder_no("ORD-005");
        order.setShop_id(1);
        order.setSett_amount(100.0);
        order.setService_fee(0.0);
        // Cashier gave a 15.0 manual discount (not 10.0)
        order.setDiscount_amount(15.0);
        order.setDineInOrTakeOut("堂食");
        order.setOrder_time(makeNightTime(1, 15));

        R r = settlementService.settle(order, null, "user1", true);

        assertEquals(0, r.get("code"));
        assertEquals(85.0, r.get("paidYuan"), "收银员手动优惠应被保留");
        assertEquals(15.0, order.getDiscount_amount());
    }

    @Test
    void settle_couponDiscountTakesPrecedence() {
        Order order = new Order();
        order.setId(106);
        order.setOrder_no("ORD-006");
        order.setShop_id(1);
        order.setSett_amount(100.0);
        order.setService_fee(0.0);
        order.setDiscount_amount(0.0);
        order.setDineInOrTakeOut("堂食");
        order.setOrder_time(makeNightTime(1, 15));

        // Mock coupon validation giving 25.0 discount
        doAnswer(invocation -> {
            OrderDTO dto = invocation.getArgument(0);
            dto.setDiscount_amount(25.0);
            return null;
        }).when(mockBridge).validateCoupon(any(OrderDTO.class), any(Boolean.class));

        R r = settlementService.settle(order, 888L, "user1", true);

        assertEquals(0, r.get("code"));
        assertEquals(75.0, r.get("paidYuan"), "使用优惠券时不叠九折，按券后金额 75 元结算");
        assertEquals(25.0, order.getDiscount_amount());
    }
}
