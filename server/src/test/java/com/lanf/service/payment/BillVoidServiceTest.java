package com.lanf.service.payment;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.receivable.mapper.ReceivableClaimMapper;
import com.lanf.service.*;
import com.lanf.service.payment.impl.BillVoidServiceImpl;
import com.lanf.service.payment.model.BillVoidDetailResponse;
import com.lanf.service.payment.model.BillVoidPreviewResponse;
import com.lanf.service.payment.model.BillVoidSubmitRequest;
import com.lanf.service.payment.model.BillVoidSubmitResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BillVoidServiceTest {

    @Mock
    private IOrderService orderService;
    @Mock
    private ITableService tableService;
    @Mock
    private IUserService userService;
    @Mock
    private OrderVoidMapper orderVoidMapper;
    @Mock
    private OrderVoidStepMapper orderVoidStepMapper;
    @Mock
    private FinancialAdjustmentMapper financialAdjustmentMapper;
    @Mock
    private PaymentLedgerService paymentLedgerService;
    @Mock
    private UserCouponMapper userCouponMapper;
    @Mock
    private DailyCloseSnapshotMapper dailyCloseSnapshotMapper;
    @Mock
    private DrawerSessionService drawerSessionService;
    @Mock
    private ReceivableClaimMapper receivableClaimMapper;
    @Mock
    private IAdminService adminService;
    @Mock
    private DailyAdjustmentMapper dailyAdjustmentMapper;
    @Mock
    private com.lanf.payment.channel.wechat.WechatJsapiChannel wechatJsapiChannel;

    private BillVoidServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new BillVoidServiceImpl();
        ReflectionTestUtils.setField(service, "orderService", orderService);
        ReflectionTestUtils.setField(service, "tableService", tableService);
        ReflectionTestUtils.setField(service, "userService", userService);
        ReflectionTestUtils.setField(service, "orderVoidMapper", orderVoidMapper);
        ReflectionTestUtils.setField(service, "orderVoidStepMapper", orderVoidStepMapper);
        ReflectionTestUtils.setField(service, "financialAdjustmentMapper", financialAdjustmentMapper);
        ReflectionTestUtils.setField(service, "paymentLedgerService", paymentLedgerService);
        ReflectionTestUtils.setField(service, "userCouponMapper", userCouponMapper);
        ReflectionTestUtils.setField(service, "dailyCloseSnapshotMapper", dailyCloseSnapshotMapper);
        ReflectionTestUtils.setField(service, "drawerSessionService", drawerSessionService);
        ReflectionTestUtils.setField(service, "receivableClaimMapper", receivableClaimMapper);
        ReflectionTestUtils.setField(service, "adminService", adminService);
        ReflectionTestUtils.setField(service, "dailyAdjustmentMapper", dailyAdjustmentMapper);
        ReflectionTestUtils.setField(service, "wechatJsapiChannel", wechatJsapiChannel);
        lenient().when(orderVoidMapper.insert(any())).thenAnswer(i -> { ((OrderVoid)i.getArgument(0)).setId(1L); return 1; });
        lenient().when(orderVoidStepMapper.insert(any())).thenAnswer(i -> { ((OrderVoidStep)i.getArgument(0)).setId(2L); return 1; });
        lenient().when(orderVoidMapper.updateById(any())).thenReturn(1);
        lenient().when(orderVoidStepMapper.updateById(any())).thenReturn(1);
        lenient().when(orderService.updateById(any())).thenReturn(true);
        lenient().when(financialAdjustmentMapper.insert(any())).thenReturn(1);
        lenient().when(dailyAdjustmentMapper.insert(any())).thenReturn(1);
        lenient().when(paymentLedgerService.recordRefund(any(), any(), anyInt(), any(), any(), any(), any(), any())).thenAnswer(i ->
                PaymentLedger.builder().id(3L).shop_id(((Order)i.getArgument(0)).getShop_id())
                        .order_no(((Order)i.getArgument(0)).getOrder_no()).channel(i.getArgument(1))
                        .entry_type(PaymentLedger.ENTRY_TYPE_REFUND).status(PaymentLedger.STATUS_SUCCEEDED)
                        .amount_fen(-(Integer)i.getArgument(2)).build());
        lenient().when(drawerSessionService.recordCashRefund(any(), any(), any(), any(), any(), anyInt(), any(), any()))
                .thenReturn(CashMovement.builder().id(4L).build());
    }

    private void nativeFact(PaymentLedger ledger, Order order) {
        ledger.setOrder_id(order.getId().longValue());ledger.setSource(PaymentLedger.SOURCE_NATIVE);ledger.setTrust_level(PaymentLedger.TRUST_HIGH);
        if(PaymentLedger.CHANNEL_WECHAT.equals(ledger.getChannel())) {
            ledger.setProvider_transaction_id("UNIT-WX-ORIGINAL");
            com.lanf.payment.service.PaymentRefundLedger authority=mock(com.lanf.payment.service.PaymentRefundLedger.class);
            lenient().when(authority.verifiedRemainingForUncheckout(anyInt(),anyString(),anyString())).thenReturn(ledger.getAmount_fen());
            ReflectionTestUtils.setField(service,"paymentRefundLedger",authority);
        }
    }

    @Test
    void previewThrowsWhenOrderNotFound() {
        when(orderService.getOne(any())).thenReturn(null);

        ApiException ex = assertThrows(ApiException.class, () ->
                service.preview(1, 10, "NOT_FOUND"));
        assertEquals("ORDER_NOT_FOUND", ex.getErrorCode());
    }

    @Test
    void previewUnpaidOrderCanVoidWithZeroRefund() {
        Order order = new Order();
        order.setId(100);
        order.setOrder_no("ORD_UNPAID");
        order.setShop_id(1);
        order.setTable_number("5");
        order.setTransac_status("unsettled");
        order.setSett_amount(88.0);
        order.setRevision(1);

        when(orderService.getOne(any())).thenReturn(order);
        lenient().when(paymentLedgerService.list(any())).thenReturn(Collections.<PaymentLedger>emptyList());

        BillVoidPreviewResponse res = service.preview(1, 10, "ORD_UNPAID");
        assertNotNull(res);
        assertTrue(res.getCanVoid());
        assertEquals(0.0, res.getRemainingRefundAmount(), 0.001);
        assertFalse(Boolean.TRUE.equals(res.getRequireOfflineConfirm()));
    }

    @Test
    void submitVoidUnpaidOrderSuccessfullyCancelsAndReleasesTable() {
        Table table = new Table();
        table.setId(5);
        table.setNumber("5");

        Order order = new Order();
        order.setId(100);
        order.setOrder_no("ORD_UNPAID");
        order.setShop_id(1);
        order.setTable_number("5");
        order.setTransac_status("unsettled");
        order.setSett_amount(88.0);
        order.setRevision(2);

        when(orderService.getOne(any())).thenReturn(order);
        lenient().when(paymentLedgerService.list(any())).thenReturn(Collections.<PaymentLedger>emptyList());
        Table releasedTable = new Table();
        releasedTable.setId(table.getId());
        releasedTable.setNumber(table.getNumber());
        table.setOrder_no(order.getOrder_no());
        when(tableService.getOne(any())).thenReturn(table, releasedTable);
        when(tableService.update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(true);

        BillVoidSubmitRequest req = new BillVoidSubmitRequest();
        req.setOrderNo("ORD_UNPAID");
        req.setReason("顾客临时有急事离开");
        req.setOrderVersion(2);

        BillVoidSubmitResponse submitRes = service.submitVoid(1, 10, req);
        assertNotNull(submitRes);
        assertTrue(submitRes.isSuccess());
        assertEquals("cancelled", order.getTransac_status());
        assertEquals(3, order.getRevision().intValue());
        verify(orderService).updateById(order);
        verify(tableService).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        verify(orderVoidMapper).insert(any(OrderVoid.class));
    }

    @Test
    void submitVoidPaidCashRequiresOfflineConfirmation() {
        Order order = new Order();
        order.setId(101);
        order.setOrder_no("ORD_CASH");
        order.setShop_id(1);
        order.setTransac_status("settled");
        order.setPay_amount_cash(100.0);
        order.setSett_amount(100.0);
        order.setRevision(1);

        PaymentLedger ledger = new PaymentLedger();
        ledger.setId(1L);
        ledger.setShop_id(1);
        ledger.setOrder_no("ORD_CASH");
        ledger.setChannel(PaymentLedger.CHANNEL_CASH);
        ledger.setEntry_type(PaymentLedger.ENTRY_TYPE_PAYMENT);
        ledger.setStatus(PaymentLedger.STATUS_SUCCEEDED);
        ledger.setAmount_fen(10000);

        when(orderService.getOne(any())).thenReturn(order);
        nativeFact(ledger, order);
        lenient().when(paymentLedgerService.list(any())).thenReturn(Collections.singletonList(ledger));

        BillVoidSubmitRequest req = new BillVoidSubmitRequest();
        req.setOrderNo("ORD_CASH");
        req.setReason("误开单作废退款");
        req.setOrderVersion(1);
        req.setOfflineConfirmed(false); // 未确认

        ApiException ex = assertThrows(ApiException.class, () ->
                service.submitVoid(1, 10, req));
        assertEquals("OFFLINE_CONFIRMATION_REQUIRED", ex.getErrorCode());
    }

    private void simulatePersistedCashRefund(Order order, PaymentLedger payment, PaymentLedger refund) {
        nativeFact(refund, order);
        refund.setOriginal_ledger_id(payment.getId());
        doReturn(refund).when(paymentLedgerService).recordRefund(any(), eq(PaymentLedger.CHANNEL_CASH),
                eq(payment.getAmount_fen()), any(), any(), any(), any(), any());
        when(paymentLedgerService.list(any())).thenReturn(Collections.singletonList(payment), java.util.Arrays.asList(payment, refund));
        CashMovement proof = CashMovement.builder().id(4L).payment_ledger_id(refund.getId())
                .shop_id(order.getShop_id()).order_id(order.getId().longValue()).order_no(order.getOrder_no())
                .amount_fen(refund.getAmount_fen()).movement_type(CashMovement.TYPE_CASH_REFUND).build();
        when(drawerSessionService.listOrderRefundProof(eq(order), anyList()))
                .thenAnswer(invocation -> invocation.<java.util.List<Long>>getArgument(1).contains(refund.getId())
                        ? Collections.singletonList(proof) : Collections.emptyList());
    }

    @Test
    void submitVoidPaidCashSucceedsWhenConfirmed() {
        Order order = new Order();
        order.setId(101);
        order.setOrder_no("ORD_CASH");
        order.setShop_id(1);
        order.setTransac_status("settled");
        order.setPay_amount_cash(100.0);
        order.setSett_amount(100.0);
        order.setRevision(1);

        PaymentLedger ledger = new PaymentLedger();
        ledger.setId(1L);
        ledger.setShop_id(1);
        ledger.setOrder_no("ORD_CASH");
        ledger.setChannel(PaymentLedger.CHANNEL_CASH);
        ledger.setEntry_type(PaymentLedger.ENTRY_TYPE_PAYMENT);
        ledger.setStatus(PaymentLedger.STATUS_SUCCEEDED);
        ledger.setAmount_fen(10000);

        when(orderService.getOne(any())).thenReturn(order);
        nativeFact(ledger, order);
        lenient().when(paymentLedgerService.list(any())).thenReturn(Collections.singletonList(ledger));

        PaymentLedger refundLedger = new PaymentLedger();
        refundLedger.setId(2L);
        refundLedger.setShop_id(1); refundLedger.setOrder_no("ORD_CASH");
        refundLedger.setChannel(PaymentLedger.CHANNEL_CASH); refundLedger.setEntry_type(PaymentLedger.ENTRY_TYPE_REFUND);
        refundLedger.setStatus(PaymentLedger.STATUS_SUCCEEDED); refundLedger.setAmount_fen(-10000);
        simulatePersistedCashRefund(order, ledger, refundLedger);

        BillVoidSubmitRequest req = new BillVoidSubmitRequest();
        req.setOrderNo("ORD_CASH");
        req.setReason("误开单作废退款");
        req.setOrderVersion(1);
        req.setOfflineConfirmed(true);

        BillVoidSubmitResponse submitRes = service.submitVoid(1, 10, req);
        assertNotNull(submitRes);
        assertTrue(submitRes.isSuccess());
        assertEquals("cancelled", order.getTransac_status());
        verify(paymentLedgerService).recordRefund(any(), eq(PaymentLedger.CHANNEL_CASH), eq(10000), any(), any(), any(), any(), any());
        verify(drawerSessionService).recordCashRefund(any(), any(), any(), any(), eq(refundLedger), eq(10000), eq(10), any());
    }

    @Test
    void submitVoidVersionConflictBlocked() {
        Order order = new Order();
        order.setId(102);
        order.setOrder_no("ORD_CONFLICT");
        order.setShop_id(1);
        order.setRevision(5);

        when(orderService.getOne(any())).thenReturn(order);

        BillVoidSubmitRequest req = new BillVoidSubmitRequest();
        req.setOrderNo("ORD_CONFLICT");
        req.setReason("并发测试");
        req.setOrderVersion(4); // 期望版本落后

        ApiException ex = assertThrows(ApiException.class, () ->
                service.submitVoid(1, 10, req));
        assertEquals("ORDER_VERSION_CONFLICT", ex.getErrorCode());
    }

    @Test
    void submitVoidCreatesAdjustmentWhenDailyClosed() {
        Order order = new Order();
        order.setId(103);
        order.setOrder_no("ORD_CLOSED_DAY");
        order.setShop_id(1);
        order.setTransac_status("settled");
        order.setPay_amount_cash(50.0);
        order.setSett_amount(50.0);
        order.setRevision(1);
        order.setOrder_time(new Date(System.currentTimeMillis() - 86400000L * 3)); // 3天前

        PaymentLedger ledger = new PaymentLedger();
        ledger.setId(3L);
        ledger.setShop_id(1);
        ledger.setOrder_no("ORD_CLOSED_DAY");
        ledger.setChannel(PaymentLedger.CHANNEL_CASH);
        ledger.setEntry_type(PaymentLedger.ENTRY_TYPE_PAYMENT);
        ledger.setStatus(PaymentLedger.STATUS_SUCCEEDED);
        ledger.setAmount_fen(5000);

        DailyCloseSnapshot closedSnapshot = new DailyCloseSnapshot();
        closedSnapshot.setId(1L);
        closedSnapshot.setShop_id(1);
        closedSnapshot.setState(DailyCloseSnapshot.STATE_CLOSED);

        when(orderService.getOne(any())).thenReturn(order);
        nativeFact(ledger, order);
        lenient().when(paymentLedgerService.list(any())).thenReturn(Collections.singletonList(ledger));
        when(dailyCloseSnapshotMapper.selectOne(any())).thenReturn(closedSnapshot);
        PaymentLedger refund = PaymentLedger.builder().id(4L).shop_id(order.getShop_id()).order_no(order.getOrder_no())
                .entry_type(PaymentLedger.ENTRY_TYPE_REFUND).channel(PaymentLedger.CHANNEL_CASH)
                .status(PaymentLedger.STATUS_SUCCEEDED).amount_fen(-5000).build();
        simulatePersistedCashRefund(order, ledger, refund);

        BillVoidSubmitRequest req = new BillVoidSubmitRequest();
        req.setOrderNo("ORD_CLOSED_DAY");
        req.setReason("跨期作废历史账单");
        req.setOrderVersion(1);
        req.setOfflineConfirmed(true);

        BillVoidSubmitResponse res = service.submitVoid(1, 10, req);
        assertNotNull(res);
        assertTrue(res.isSuccess());

        // 验证生成了跨期负向调整单
        verify(financialAdjustmentMapper).insert(argThat(adj ->
                adj != null
                        && adj.getAmount_fen() == -5000L
                        && FinancialAdjustment.TYPE_REFUND_ADJUSTMENT.equals(adj.getAdjustment_type())
                        && "void".equals(adj.getChannel())));
    }

    @Test
    void getVoidDetailReturnsSummaryAndSteps() {
        OrderVoid voidRecord = OrderVoid.builder()
                .id(1L)
                .void_no("VOID_1001")
                .order_no("ORD_1001")
                .shop_id(1)
                .status(OrderVoid.STATUS_COMPLETED)
                .reason("测试作废")
                .operator_name("收银员小张")
                .original_amount_fen(10000L)
                .refund_amount_fen(10000L)
                .created_at(new Date())
                .completed_at(new Date())
                .build();

        OrderVoidStep step = OrderVoidStep.builder()
                .id(1L)
                .void_id(1L)
                .void_no("VOID_1001")
                .step_no(1)
                .step_type(OrderVoidStep.STEP_CASH_REFUND)
                .status(OrderVoidStep.STATUS_SUCCESS)
                .amount_fen(10000L)
                .build();

        when(orderVoidMapper.selectOne(any())).thenReturn(voidRecord);
        when(orderVoidStepMapper.selectList(any())).thenReturn(Collections.singletonList(step));

        BillVoidDetailResponse detail = service.getVoidDetail(1, "VOID_1001");
        assertNotNull(detail);
        assertEquals("VOID_1001", detail.getVoidNo());
        assertEquals("COMPLETED", detail.getStatus());
        assertEquals(1, detail.getSteps().size());
        assertEquals(OrderVoidStep.STEP_CASH_REFUND, detail.getSteps().get(0).getStep_type());
    }

    @Test
    void getVoidDetailHidesLookupFailures() {
        when(orderVoidMapper.selectOne(any()))
                .thenThrow(new IllegalStateException("synthetic database failure"));

        ApiException error = assertThrows(ApiException.class, () -> service.getVoidDetail(1, "VOID_1001"));

        assertEquals(503, error.getHttpStatus());
        assertEquals("VOID_DETAIL_UNAVAILABLE", error.getErrorCode());
        assertFalse(error.getMessage().contains("synthetic database failure"));
    }

    @Test
    void getVoidDetailKeepsHistoricalStatusWhenCompletionCannotBeVerified() {
        OrderVoid record = OrderVoid.builder()
                .id(1L)
                .void_no("VOID_1001")
                .shop_id(1)
                .order_no("ORD_1001")
                .status(OrderVoid.STATUS_COMPLETED)
                .build();
        when(orderVoidMapper.selectOne(any())).thenReturn(record);
        when(orderService.getOne(any()))
                .thenThrow(new IllegalStateException("synthetic database failure"));
        when(orderVoidStepMapper.selectList(any())).thenReturn(Collections.emptyList());

        BillVoidDetailResponse detail = service.getVoidDetail(1, "VOID_1001");

        assertEquals(OrderVoid.STATUS_COMPLETED, detail.getStatus());
        assertTrue(detail.getFailureReason().startsWith("LEGACY_COMPLETION_INCONSISTENT"));
        assertFalse(detail.getFailureReason().contains("synthetic database failure"));
        assertTrue(detail.getSteps().isEmpty());
        verify(orderVoidMapper, never()).updateById(any());
        verify(orderVoidStepMapper, never()).updateById(any());
    }

    @Test
    void submitVoidWechatRefundStaysProcessingUntilSettled() {
        Order order = new Order();
        order.setId(105);
        order.setOrder_no("ORD_WX");
        order.setShop_id(1);
        order.setTransac_status("settled");
        order.setPay_amount_wechat(100.0);
        order.setSett_amount(100.0);
        order.setRevision(1);

        PaymentLedger ledger = new PaymentLedger();
        ledger.setId(5L);
        ledger.setShop_id(1);
        ledger.setOrder_no("ORD_WX");
        ledger.setChannel(PaymentLedger.CHANNEL_WECHAT);
        ledger.setEntry_type(PaymentLedger.ENTRY_TYPE_PAYMENT);
        ledger.setStatus(PaymentLedger.STATUS_SUCCEEDED);
        ledger.setAmount_fen(10000);

        when(orderService.getOne(any())).thenReturn(order);
        nativeFact(ledger, order);
        lenient().when(paymentLedgerService.list(any())).thenReturn(Collections.singletonList(ledger));
        when(wechatJsapiChannel.domesticRefund(any(), eq(10000), eq(10000), any(), any()))
                .thenReturn(R.ok());

        BillVoidSubmitRequest req = new BillVoidSubmitRequest();
        req.setOrderNo("ORD_WX");
        req.setReason("微信订单作废原路退款");
        req.setOrderVersion(1);

        BillVoidSubmitResponse res = service.submitVoid(1, 10, req);
        assertNotNull(res);
        // 关键断言：由于微信退款为异步，此时不能显示 COMPLETED，必须保持 PROCESSING
        assertEquals("PROCESSING", res.getStatus());
        assertNotEquals("cancelled", order.getTransac_status());

        // A different bill may have reused the table while the provider result was pending.
        order.setTable_number("7");
        Table reusedTable = new Table();
        reusedTable.setId(7);
        reusedTable.setOrder_no("NEW_ORD");
        reusedTable.setStatus(1);
        reusedTable.setAmount(88.0);
        when(tableService.getOne(any())).thenReturn(reusedTable);

        // 模拟异步退款到账回调
        OrderVoid voidRecord = OrderVoid.builder()
                .id(99L)
                .void_no(res.getVoidNo()).shop_id(1).order_id(105)
                .order_no("ORD_WX")
                .status(OrderVoid.STATUS_PROCESSING)
                .build();
        OrderVoidStep step = OrderVoidStep.builder()
                .id(199L)
                .void_id(99L).target_channel("wechat").amount_fen(10000L)
                .step_type(OrderVoidStep.STEP_WECHAT_REFUND)
                .status(OrderVoidStep.STATUS_PROCESSING)
                .build();

        when(orderVoidMapper.selectOne(any())).thenReturn(voidRecord);
        when(orderVoidStepMapper.selectList(any())).thenReturn(Collections.singletonList(step));
        when(orderVoidStepMapper.selectCount(argThat(qw -> qw != null))).thenReturn(0);

        PaymentLedger confirmedRefund = PaymentLedger.builder().id(6L).shop_id(1).order_no("ORD_WX")
                .channel(PaymentLedger.CHANNEL_WECHAT).entry_type(PaymentLedger.ENTRY_TYPE_REFUND)
                .status(PaymentLedger.STATUS_SUCCEEDED).amount_fen(-10000).build();
        confirmedRefund.setOrder_id(order.getId().longValue());
        confirmedRefund.setSource(PaymentLedger.SOURCE_NATIVE);
        confirmedRefund.setTrust_level(PaymentLedger.TRUST_HIGH);
        ReflectionTestUtils.setField(service, "paymentRefundLedger",
                com.lanf.payment.service.ProviderVoidTestProofs.successful(order, step, confirmedRefund, ledger.getId()));
        when(paymentLedgerService.list(any())).thenReturn(java.util.Arrays.asList(ledger, confirmedRefund));
        service.onPaymentRefundSettled("ORD_WX", "WECHAT", 10000L);

        // 异步到账后，状态流转为已完成，且订单标记为 cancel
        assertEquals(OrderVoid.STATUS_COMPLETED, voidRecord.getStatus());
        assertEquals("cancelled", order.getTransac_status());
        verify(orderService).updateById(order);
        verify(tableService, never()).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        assertEquals("NEW_ORD", reusedTable.getOrder_no());
    }

    @Test
    void unscopedFailureCannotChangeAnotherRequestStep() {
        OrderVoid voidRecord = OrderVoid.builder()
                .id(98L)
                .void_no("VOID_FAIL")
                .order_no("ORD_FAIL")
                .status(OrderVoid.STATUS_PROCESSING)
                .build();
        OrderVoidStep step = OrderVoidStep.builder()
                .id(198L)
                .void_id(98L)
                .step_type(OrderVoidStep.STEP_WECHAT_REFUND)
                .status(OrderVoidStep.STATUS_PROCESSING)
                .build();

        service.onPaymentRefundFailed("ORD_FAIL", "WECHAT", "商户号可用余额不足");

        assertEquals(OrderVoid.STATUS_PROCESSING, voidRecord.getStatus());
        assertEquals(OrderVoidStep.STATUS_PROCESSING, step.getStatus());
        verify(orderVoidMapper,never()).updateById(any());
        verify(orderVoidStepMapper,never()).updateById(any());
    }
}
