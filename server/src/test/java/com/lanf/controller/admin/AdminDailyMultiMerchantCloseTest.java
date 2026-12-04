package com.lanf.controller.admin;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.payment.service.OrderLedgerConsistencyService;
import com.lanf.receivable.model.ReceivableWindowSummary;
import com.lanf.receivable.service.ReceivableService;
import com.lanf.security.JwtTokenService;
import com.lanf.service.*;
import com.lanf.service.impl.DailyCloseServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AdminDailyMultiMerchantCloseTest {

    private DailyCloseServiceImpl service;
    private DailyCloseSnapshotMapper snapshotMapper;
    private DailyAdjustmentMapper adjustmentMapper;
    private IDailyStatService dailyStatService;
    private IOrderService orderService;
    private IPaymentService paymentService;
    private IShopService shopService;
    private DrawerSessionMapper drawerSessionMapper;
    private CashMovementMapper cashMovementMapper;
    private PaymentLedgerMapper paymentLedgerMapper;
    private IAdminService adminService;
    private JwtTokenService jwtTokenService;
    private IMemberRechargeService memberRechargeService;
    private ReceivableService receivableService;
    private OrderLedgerConsistencyService orderLedgerConsistencyService;

    @BeforeEach
    void setUp() {
        service = new DailyCloseServiceImpl();

        snapshotMapper = mock(DailyCloseSnapshotMapper.class);
        adjustmentMapper = mock(DailyAdjustmentMapper.class);
        dailyStatService = mock(IDailyStatService.class);
        orderService = mock(IOrderService.class);
        paymentService = mock(IPaymentService.class);
        shopService = mock(IShopService.class);
        drawerSessionMapper = mock(DrawerSessionMapper.class);
        cashMovementMapper = mock(CashMovementMapper.class);
        paymentLedgerMapper = mock(PaymentLedgerMapper.class);
        adminService = mock(IAdminService.class);
        jwtTokenService = new JwtTokenService("0123456789abcdef0123456789abcdef", "");
        memberRechargeService = mock(IMemberRechargeService.class);
        receivableService = mock(ReceivableService.class);
        orderLedgerConsistencyService = mock(OrderLedgerConsistencyService.class);

        ReflectionTestUtils.setField(service, "snapshotMapper", snapshotMapper);
        ReflectionTestUtils.setField(service, "adjustmentMapper", adjustmentMapper);
        ReflectionTestUtils.setField(service, "dailyStatService", dailyStatService);
        ReflectionTestUtils.setField(service, "orderService", orderService);
        ReflectionTestUtils.setField(service, "paymentService", paymentService);
        ReflectionTestUtils.setField(service, "shopService", shopService);
        ReflectionTestUtils.setField(service, "drawerSessionMapper", drawerSessionMapper);
        ReflectionTestUtils.setField(service, "cashMovementMapper", cashMovementMapper);
        ReflectionTestUtils.setField(service, "paymentLedgerMapper", paymentLedgerMapper);
        ReflectionTestUtils.setField(service, "adminService", adminService);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "jwtTokenService", jwtTokenService);
        ReflectionTestUtils.setField(service, "memberRechargeService", memberRechargeService);
        ReflectionTestUtils.setField(service, "receivableService", receivableService);
        ReflectionTestUtils.setField(service, "orderLedgerConsistencyService", orderLedgerConsistencyService);

        when(memberRechargeService.summarizeSuccessfulByWindow(any(), any(), any()))
                .thenReturn(MemberRechargeSummary.empty());
        when(receivableService.summarizeWindow(any(), any(), any(), any()))
                .thenReturn(ReceivableWindowSummary.empty());
        when(orderLedgerConsistencyService.audit(any())).thenReturn(Collections.emptyList());

        Shop shop = new Shop();
        shop.setId(1);
        shop.setName("测试总店");
        shop.setSettle_time("04:00");
        when(shopService.getById(1)).thenReturn(shop);
        when(shopService.getOne(any(), anyBoolean())).thenReturn(shop);

        Admin admin = new Admin();
        admin.setId(1);
        admin.setUserName("testadmin");
        admin.setRealName("Test Admin");
        when(adminService.getById(1)).thenReturn(admin);
    }

    private String validPrecheckToken(String businessDay) {
        Map<String, Object> precheck = service.precheck(1, 1, businessDay);
        assertNotNull(precheck.get("precheck_token"), () -> "Precheck blockers: " + precheck.get("blockers"));
        return (String) precheck.get("precheck_token");
    }

    @Test
    void settle_withSubMerchant_isolatesOrdersAndPersistsMerchantKeyInSnapshot() {
        when(snapshotMapper.selectOne(any())).thenReturn(null);
        when(snapshotMapper.selectList(any())).thenReturn(Collections.emptyList());

        Order subOrder = new Order();
        subOrder.setId(101);
        subOrder.setShop_id(1);
        subOrder.setOrder_no("ORD-SUB-01");
        subOrder.setMerchant_key("small_amount");
        subOrder.setTransac_status("success");
        subOrder.setSett_amount(18.0);
        subOrder.setDiscount_amount(2.0);
        subOrder.setRefund_amount(1.0);
        subOrder.setPayment_method("微信支付");

        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(subOrder));

        PaymentLedger subLedger = PaymentLedger.builder()
                .id(501L)
                .shop_id(1)
                .order_no("ORD-SUB-01")
                .channel(PaymentLedger.CHANNEL_WECHAT)
                .merchant_key("small_amount")
                .amount_fen(1500)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT)
                .status(PaymentLedger.STATUS_SUCCEEDED)
                .occurred_at(new Date())
                .build();
        when(paymentLedgerMapper.selectList(any())).thenReturn(Collections.singletonList(subLedger));

        String validToken = validPrecheckToken("2026-10-24");

        Map<String, Object> result = service.settle(
                1, 1, "2026-10-24", validToken, null, false, "IDEM-SUB-01", "small_amount"
        );

        assertNotNull(result);
        DailyCloseSnapshot snapshot = (DailyCloseSnapshot) result.get("snapshot");
        assertNotNull(snapshot);
        assertEquals("small_amount", snapshot.getMerchant_key(), "快照必须固化商户口径 small_amount");
        assertEquals(1500L, snapshot.getNet_sales_fen(), "子商户实收净额必须准确为 1500 分");
        assertEquals(200L, snapshot.getDiscount_amount_fen(), "子商户优惠折扣必须来自真实订单，不能置0");
        assertEquals(100L, snapshot.getRefund_amount_fen(), "子商户退款必须来自真实订单，不能置0");
        assertEquals(0, snapshot.getTotal_cash_variance_fen(), "子商户关账不计物理钱箱长短款");

        ArgumentCaptor<DailyCloseSnapshot> captor = ArgumentCaptor.forClass(DailyCloseSnapshot.class);
        verify(snapshotMapper).insert(captor.capture());
        DailyCloseSnapshot inserted = captor.getValue();
        assertEquals("small_amount", inserted.getMerchant_key());
    }

    @Test
    void settle_withDefaultMerchant_persistsDefaultKeyAndIncludesPhysicalDrawer() {
        when(snapshotMapper.selectOne(any())).thenReturn(null);
        when(snapshotMapper.selectList(any())).thenReturn(Collections.emptyList());

        Order defOrder = new Order();
        defOrder.setId(201);
        defOrder.setShop_id(1);
        defOrder.setOrder_no("ORD-DEF-01");
        defOrder.setMerchant_key("default");
        defOrder.setTransac_status("success");
        defOrder.setSett_amount(105.0);
        defOrder.setDiscount_amount(5.0);
        defOrder.setRefund_amount(0.0);
        defOrder.setPayment_method("微信支付");

        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(defOrder));

        PaymentLedger defLedger = PaymentLedger.builder()
                .id(601L)
                .shop_id(1)
                .order_no("ORD-DEF-01")
                .channel(PaymentLedger.CHANNEL_WECHAT)
                .merchant_key("default")
                .amount_fen(10000)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT)
                .status(PaymentLedger.STATUS_SUCCEEDED)
                .occurred_at(new Date())
                .build();
        when(paymentLedgerMapper.selectList(any())).thenReturn(Collections.singletonList(defLedger));

        DrawerSession ds = new DrawerSession();
        ds.setId(1L);
        ds.setShop_id(1);
        ds.setBusiness_day("2026-10-24");
        ds.setState(DrawerSession.STATE_CLOSED);
        ds.setVariance_fen(50);
        when(drawerSessionMapper.selectList(any())).thenAnswer(invocation -> {
            Wrapper<?> w = invocation.getArgument(0);
            if (w != null && w.getSqlSegment() != null && (w.getSqlSegment().contains("OPEN")
                    || w.getSqlSegment().contains("state IN")
                    || w.getSqlSegment().contains("CLOSING")
                    || w.getSqlSegment().contains("approved_by"))) {
                return Collections.emptyList();
            }
            return Collections.singletonList(ds);
        });

        String validToken = validPrecheckToken("2026-10-24");

        Map<String, Object> result = service.settle(
                1, 1, "2026-10-24", validToken, null, false, "IDEM-DEF-01", "default"
        );

        assertNotNull(result);
        DailyCloseSnapshot snapshot = (DailyCloseSnapshot) result.get("snapshot");
        assertNotNull(snapshot);
        assertEquals("default", snapshot.getMerchant_key());
        assertEquals(10000L, snapshot.getNet_sales_fen());
        assertEquals(50, snapshot.getTotal_cash_variance_fen(), "主商户应核算物理钱箱差异");
    }

    @Test
    void settle_sameShopSameDayDifferentMerchants_doesNotConflict() {
        when(snapshotMapper.selectOne(any())).thenReturn(null);
        when(snapshotMapper.selectList(any())).thenReturn(Collections.emptyList());

        Order subOrder = new Order();
        subOrder.setId(301);
        subOrder.setShop_id(1);
        subOrder.setOrder_no("ORD-SUB-02");
        subOrder.setMerchant_key("small_amount");
        subOrder.setTransac_status("success");
        subOrder.setSett_amount(25.0);
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(subOrder));
        when(paymentLedgerMapper.selectList(any())).thenReturn(Collections.emptyList());

        String validToken = validPrecheckToken("2026-10-24");

        Map<String, Object> result = service.settle(
                1, 1, "2026-10-24", validToken, null, false, "IDEM-SUB-02", "small_amount"
        );

        assertNotNull(result);
        assertFalse((Boolean) result.get("idempotent"));
        DailyCloseSnapshot snap = (DailyCloseSnapshot) result.get("snapshot");
        assertEquals("small_amount", snap.getMerchant_key());
    }
}
