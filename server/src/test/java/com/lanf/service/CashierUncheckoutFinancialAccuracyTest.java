package com.lanf.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.*;
import com.lanf.mapper.CashMovementMapper;
import com.lanf.mapper.DailyCloseSnapshotMapper;
import com.lanf.mapper.DrawerSessionMapper;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.payment.support.PaymentChannelCatalog;
import com.lanf.service.impl.DrawerSessionServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public class CashierUncheckoutFinancialAccuracyTest {

    private CashierCheckoutService cashierCheckoutService;
    private IOrderService orderService;
    private ITableService tableService;
    private IUserService userService;
    private UserCouponMapper userCouponMapper;
    private PaymentLedgerService paymentLedgerService;
    private DrawerSessionService drawerSessionService;
    private DailyCloseSnapshotMapper dailyCloseSnapshotMapper;
    private IShopService shopService;

    @BeforeEach
    void setUp() {
        cashierCheckoutService = new CashierCheckoutService();
        orderService = mock(IOrderService.class);
        tableService = mock(ITableService.class);
        userService = mock(IUserService.class);
        userCouponMapper = mock(UserCouponMapper.class);
        paymentLedgerService = mock(PaymentLedgerService.class);
        drawerSessionService = mock(DrawerSessionService.class);
        dailyCloseSnapshotMapper = mock(DailyCloseSnapshotMapper.class);
        shopService = mock(IShopService.class);

        ReflectionTestUtils.setField(cashierCheckoutService, "orderService", orderService);
        ReflectionTestUtils.setField(cashierCheckoutService, "tableService", tableService);
        ReflectionTestUtils.setField(cashierCheckoutService, "userService", userService);
        ReflectionTestUtils.setField(cashierCheckoutService, "userCouponMapper", userCouponMapper);
        ReflectionTestUtils.setField(cashierCheckoutService, "paymentLedgerService", paymentLedgerService);
        ReflectionTestUtils.setField(cashierCheckoutService, "drawerSessionService", drawerSessionService);
        ReflectionTestUtils.setField(cashierCheckoutService, "dailyCloseSnapshotMapper", dailyCloseSnapshotMapper);
        ReflectionTestUtils.setField(cashierCheckoutService, "shopService", shopService);

        Shop shop = new Shop();
        shop.setId(1);
        when(shopService.getById(1)).thenReturn(shop);

        Table table = new Table();
        table.setId(10);
        table.setStatus(2);
        when(tableService.getOne(any())).thenReturn(table);
        when(tableService.updateById(any(Table.class))).thenReturn(true);
    }

    @Test
    void unCheckout_clearsDiscountAmountAndReleasesCoupons() {
        Order order = new Order();
        order.setId(100);
        order.setOrder_no("ORD-DISC-1");
        order.setShop_id(1);
        order.setTable_number("T01");
        order.setDineInOrTakeOut("堂食");
        order.setTransac_status("success");
        order.setPay_time(new Date());
        order.setSett_amount(100.0);
        order.setDiscount_amount(20.0);
        order.setRefund_amount(5.0);
        order.setPay_amount_cash(75.0);

        when(orderService.getOne(any())).thenReturn(order);
        when(orderService.updateById(any(Order.class))).thenReturn(true);

        UserCoupon coupon = new UserCoupon();
        coupon.setId(88L);
        coupon.setOrder_no("ORD-DISC-1");
        coupon.setStatus(1);
        coupon.setUse_time(new Date());

        when(userCouponMapper.selectList(any())).thenReturn(Collections.singletonList(coupon));
        UncheckoutUnitEvidence.install(cashierCheckoutService,order,paymentLedgerService,drawerSessionService,userCouponMapper);
        when(userCouponMapper.update(isNull(),any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenAnswer(i->{coupon.setStatus(0);coupon.setOrder_no(null);coupon.setUse_time(null);return 1;});
        when(userCouponMapper.selectById(88L)).thenReturn(coupon);


        PaymentLedger rev = PaymentLedger.builder().id(400L).shop_id(1).order_id(100L).order_no("ORD-DISC-1")
                .channel(PaymentLedger.CHANNEL_CASH)
                .amount_fen(-7500)
                .build();
        when(paymentLedgerService.recordReversal(any(), any(), any(), any(), any()))
                .thenReturn(Collections.singletonList(rev));

        R res = cashierCheckoutService.unCheckout(1, "ORD-DISC-1", true, "收银重结");
        assertEquals(0, res.get("code"));

        // 验证订单状态恢复且优惠与退款被彻底清零
        assertEquals("unsettled", order.getTransac_status());
        assertNull(order.getPay_time());
        assertEquals(0.0, order.getDiscount_amount());
        assertEquals(0.0, order.getRefund_amount());

        // 验证优惠券被释放回未核销状态
        assertEquals(0, coupon.getStatus());
        assertNull(coupon.getOrder_no());
        assertNull(coupon.getUse_time());
        verify(userCouponMapper).update(isNull(),any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        verify(userCouponMapper).selectById(88L);
    }

    @Test
    void drawerShiftReport_reversalDoesNotIncrementRefund_andExcludesUnsettledOrders() {
        DrawerSessionServiceImpl drawerService = new DrawerSessionServiceImpl();
        DrawerSessionMapper drawerMapper = mock(DrawerSessionMapper.class);
        CashMovementMapper cashMovementMapper = mock(CashMovementMapper.class);
        PaymentLedgerService pls = mock(PaymentLedgerService.class);
        IOrderService ordService = mock(IOrderService.class);
        IMemberRechargeService mrs = mock(IMemberRechargeService.class);

        ReflectionTestUtils.setField(drawerService, "baseMapper", drawerMapper);
        ReflectionTestUtils.setField(drawerService, "cashMovementMapper", cashMovementMapper);
        ReflectionTestUtils.setField(drawerService, "paymentLedgerService", pls);
        ReflectionTestUtils.setField(drawerService, "orderService", ordService);
        ReflectionTestUtils.setField(drawerService, "memberRechargeService", mrs);

        DrawerSession session = DrawerSession.builder()
                .id(201L)
                .session_no("DS_201")
                .shop_id(1)
                .state(DrawerSession.STATE_CLOSED)
                .opening_float_fen(10000)
                .expected_cash_fen(10000)
                .counted_cash_fen(10000)
                .variance_fen(0)
                .build();
        when(drawerMapper.selectById(201L)).thenReturn(session);

        // 现金结账 50 元，然后反结账全额冲正 50 元
        CashMovement mSale = CashMovement.builder()
                .movement_type(CashMovement.TYPE_CASH_SALE)
                .amount_fen(5000)
                .build();
        CashMovement mRev = CashMovement.builder()
                .movement_type(CashMovement.TYPE_CASH_REFUND)
                .reason_code("UNCHECKOUT_REVERSAL")
                .remark("反结账现金冲正")
                .amount_fen(-5000)
                .build();
        when(cashMovementMapper.selectList(any())).thenReturn(Arrays.asList(mSale, mRev));

        // 支付账本：1 笔销售，1 笔冲正
        PaymentLedger plSale = PaymentLedger.builder()
                .id(1L)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT)
                .channel(PaymentLedger.CHANNEL_CASH)
                .amount_fen(5000)
                .order_no("ORD-1")
                .build();
        PaymentLedger plRev = PaymentLedger.builder()
                .id(2L)
                .entry_type(PaymentLedger.ENTRY_TYPE_REVERSAL)
                .channel(PaymentLedger.CHANNEL_CASH)
                .amount_fen(-5000)
                .order_no("ORD-1")
                .build();
        when(pls.list(any())).thenReturn(Arrays.asList(plSale, plRev));

        // ORD-1 在反结账后已恢复为 unsettled，不属于已结订单
        when(ordService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());

        Map<String, Object> report = drawerService.getShiftSummaryReport(201L);

        // 1. 现金汇总：冲正抵消销售，绝不虚增现金退款
        @SuppressWarnings("unchecked")
        Map<String, Object> cashSummary = (Map<String, Object>) report.get("cash_summary");
        assertEquals(0.0, cashSummary.get("cash_sale_yuan"));
        assertEquals(0.0, cashSummary.get("cash_refund_yuan"));

        // 2. 渠道明细：冲正抵消笔数与实收，退款笔数与金额均为 0
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> channels = (List<Map<String, Object>>) report.get("channels");
        assertEquals(1, channels.size());
        Map<String, Object> cashChannel = channels.get(0);
        assertEquals(0, cashChannel.get("transaction_count"));
        assertEquals(0, cashChannel.get("refund_count"));
        assertEquals(0L, cashChannel.get("refund_amount_fen"));
        assertEquals(0L, cashChannel.get("net_amount_fen"));

        // 3. 渠道汇总订单数：净额为 0 的冲正订单不计入
        @SuppressWarnings("unchecked")
        Map<String, Object> channelSummary = (Map<String, Object>) report.get("channel_summary");
        assertEquals(0, channelSummary.get("distinct_orders_count"));
        assertEquals(0.0, channelSummary.get("total_net_yuan"));

        // 4. 订单销售汇总：unsettled 订单不计入交班已结订单
        @SuppressWarnings("unchecked")
        Map<String, Object> orderSalesSummary = (Map<String, Object>) report.get("order_sales_summary");
        assertNull(orderSalesSummary.get("paid_order_count"));
    }

    @Test
    void dailyClose_reversalDoesNotIncrementRefund_andOffsetsSuccessCount() {
        com.lanf.service.impl.DailyCloseServiceImpl dailyCloseService = new com.lanf.service.impl.DailyCloseServiceImpl();
        com.lanf.mapper.PaymentLedgerMapper paymentLedgerMapper = mock(com.lanf.mapper.PaymentLedgerMapper.class);
        IOrderService ordService = mock(IOrderService.class);
        IPaymentService payService = mock(IPaymentService.class);
        DrawerSessionMapper drawerMapper = mock(DrawerSessionMapper.class);
        IMemberRechargeService memberRechargeService = mock(IMemberRechargeService.class);

        ReflectionTestUtils.setField(dailyCloseService, "paymentLedgerMapper", paymentLedgerMapper);
        ReflectionTestUtils.setField(dailyCloseService, "orderService", ordService);
        ReflectionTestUtils.setField(dailyCloseService, "paymentService", payService);
        ReflectionTestUtils.setField(dailyCloseService, "drawerSessionMapper", drawerMapper);
        ReflectionTestUtils.setField(dailyCloseService, "memberRechargeService", memberRechargeService);

        when(memberRechargeService.summarizeSuccessfulByWindow(any(), any(), any()))
                .thenReturn(MemberRechargeSummary.empty());

        Shop shop = new Shop();
        shop.setId(1);
        Date now = new Date();
        Date[] win = new Date[]{new Date(now.getTime() - 3600000), new Date(now.getTime() + 3600000)};

        when(ordService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());
        when(payService.list(any())).thenReturn(Collections.emptyList());
        when(drawerMapper.selectList(any())).thenReturn(Collections.emptyList());

        // 模拟 1 笔线上微信支付，随后 1 笔反结账全额冲正
        PaymentLedger plPay = PaymentLedger.builder()
                .id(1L)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT)
                .channel(PaymentLedger.CHANNEL_WECHAT)
                .amount_fen(6800)
                .order_no("ORD-WX-1")
                .build();
        PaymentLedger plRev = PaymentLedger.builder()
                .id(2L)
                .entry_type(PaymentLedger.ENTRY_TYPE_REVERSAL)
                .channel(PaymentLedger.CHANNEL_WECHAT)
                .amount_fen(-6800)
                .order_no("ORD-WX-1")
                .build();
        when(paymentLedgerMapper.selectList(any())).thenReturn(Arrays.asList(plPay, plRev));

        // 调用 calculateWindowSummary 私有方法进行验证
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = ReflectionTestUtils.invokeMethod(
                dailyCloseService, "calculateWindowSummary", shop, win, "2026-11-04");

        assertNotNull(summary);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> channelRows = (List<Map<String, Object>>) summary.get("channels");
        assertNotNull(channelRows);
        assertEquals(1, channelRows.size());
        Map<String, Object> wxChannel = channelRows.get(0);

        // 验证冲正抵消成功笔数，且绝不计入退款笔数
        assertEquals(0, wxChannel.get("success_count"));
        assertEquals(0, wxChannel.get("refund_count"));
        assertEquals(0L, wxChannel.get("net_amount_fen"));
    }
}
