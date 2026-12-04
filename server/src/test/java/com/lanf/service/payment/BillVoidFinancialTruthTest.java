package com.lanf.service.payment;

import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.payment.channel.wechat.WechatJsapiChannel;
import com.lanf.receivable.entity.ReceivableClaim;
import com.lanf.receivable.mapper.ReceivableClaimMapper;
import com.lanf.receivable.service.ReceivableService;
import com.lanf.service.*;
import com.lanf.service.payment.impl.BillVoidServiceImpl;
import com.lanf.service.payment.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class BillVoidFinancialTruthTest {
    BillVoidServiceImpl service;
    IOrderService orders; IUserService users; PaymentLedgerService ledger;
    OrderVoidMapper voids; OrderVoidStepMapper steps; FinancialAdjustmentMapper adjustments;
    DailyCloseSnapshotMapper closes; DailyAdjustmentMapper daily; DrawerSessionService drawer;
    ReceivableClaimMapper claims; ReceivableService receivables; WechatJsapiChannel wechat;
    Order order; BillVoidSubmitRequest request; List<PaymentLedger> facts; List<CashMovement> cashReceipts;
    @BeforeEach void setup() {
        service=new BillVoidServiceImpl(); orders=mock(IOrderService.class); users=mock(IUserService.class);
        ledger=mock(PaymentLedgerService.class); voids=mock(OrderVoidMapper.class); steps=mock(OrderVoidStepMapper.class);
        adjustments=mock(FinancialAdjustmentMapper.class); closes=mock(DailyCloseSnapshotMapper.class);
        daily=mock(DailyAdjustmentMapper.class); drawer=mock(DrawerSessionService.class);
        claims=mock(ReceivableClaimMapper.class); receivables=mock(ReceivableService.class); wechat=mock(WechatJsapiChannel.class);
        inject("orderService",orders); inject("userService",users); inject("paymentLedgerService",ledger);
        inject("orderVoidMapper",voids); inject("orderVoidStepMapper",steps); inject("financialAdjustmentMapper",adjustments);
        inject("dailyCloseSnapshotMapper",closes); inject("dailyAdjustmentMapper",daily); inject("drawerSessionService",drawer);
        inject("receivableClaimMapper",claims); inject("receivableService",receivables); inject("wechatJsapiChannel",wechat);
        inject("tableService",mock(ITableService.class));
        order=new Order(); order.setId(123); order.setOrder_no("WI123_SYNTHETIC"); order.setShop_id(1);
        order.setTransac_status("success"); order.setRevision(1); order.setOpenid("synthetic-wallet");
        request=new BillVoidSubmitRequest(); request.setOrderNo(order.getOrder_no()); request.setReason("synthetic financial truth");
        request.setOfflineConfirmed(true); request.setOrderVersion(1);
        facts=new ArrayList<>(); cashReceipts=new ArrayList<>(); when(orders.getOne(any())).thenReturn(order);
        com.lanf.payment.service.PaymentRefundLedger provider=mock(com.lanf.payment.service.PaymentRefundLedger.class);
        when(provider.verifiedRemainingForUncheckout(anyInt(),anyString(),anyString())).thenAnswer(i->facts.stream().filter(x->"WECHAT".equals(x.getChannel())).mapToInt(PaymentLedger::getAmount_fen).sum());inject("paymentRefundLedger",provider);
        when(drawer.listOrderRefundProof(any(),anyList())).thenAnswer(i->new ArrayList<>(cashReceipts));
        when(ledger.list(any())).thenAnswer(i->new ArrayList<>(facts));
        when(voids.insert(any())).thenAnswer(i->{((OrderVoid)i.getArgument(0)).setId(123L);return 1;});
        when(steps.insert(any())).thenAnswer(i->{((OrderVoidStep)i.getArgument(0)).setId(124L);return 1;});
        when(voids.updateById(any())).thenReturn(1); when(steps.updateById(any())).thenReturn(1);
        when(orders.updateById(any())).thenReturn(true);
        when(adjustments.insert(any())).thenReturn(1); when(daily.insert(any())).thenReturn(1);
        when(wechat.domesticRefund(any(),anyInt(),anyInt(),anyString(),anyString())).thenReturn(R.ok());
        when(ledger.recordRefund(any(),anyString(),anyInt(),any(),anyString(),anyString(),any(),any())).thenAnswer(i->{
            PaymentLedger row=fact(i.getArgument(1),PaymentLedger.ENTRY_TYPE_REFUND,-(Integer)i.getArgument(2));
            row.setId(200L); row.setOriginal_ledger_id(i.getArgument(6)); facts.add(row); return row;});
        when(drawer.recordCashRefund(any(),any(),any(),any(),any(),anyInt(),any(),anyString()))
                .thenAnswer(i->{PaymentLedger row=i.getArgument(4);CashMovement receipt=CashMovement.builder().id(300L).shop_id(order.getShop_id()).order_id(order.getId().longValue()).order_no(order.getOrder_no()).drawer_session_id(99L).payment_ledger_id(row.getId()).amount_fen(row.getAmount_fen()).movement_type(CashMovement.TYPE_CASH_REFUND).build();cashReceipts.add(receipt);return receipt;});
    }
    void inject(String name,Object value){ReflectionTestUtils.setField(service,name,value);}
    PaymentLedger fact(String channel,String type,int amount){return PaymentLedger.builder().provider_transaction_id("WECHAT".equals(channel)?("REFUND".equals(type)?"RF_BOUND_TEST":"UNIT-WX-ORIGINAL"):null).original_ledger_id(1L).id((long)facts.size()+1)
        .shop_id(1).order_id(123L).order_no(order.getOrder_no()).channel(channel).entry_type(type)
        .status(PaymentLedger.STATUS_SUCCEEDED).source(PaymentLedger.SOURCE_NATIVE).trust_level(PaymentLedger.TRUST_HIGH).amount_fen(amount).build();}
    void pay(String channel,int amount){facts.add(fact(channel,PaymentLedger.ENTRY_TYPE_PAYMENT,amount));}
    BillVoidSubmitResponse submit(){return service.submitVoid(1,10,request);}
    void assertBlockedBeforeMoney(){assertThrows(ApiException.class,this::submit); verify(wechat,never()).domesticRefund(any(),anyInt(),anyInt(),any(),any());verify(users,never()).addBalanceAndGift(anyInt(),any(),any());verify(ledger,never()).recordRefund(any(),any(),anyInt(),any(),any(),any(),any(),any());}
    void closedDay(){order.setPay_time(new Date(1700000000000L));when(closes.selectOne(any())).thenReturn(DailyCloseSnapshot.builder().id(90L).build());}
    OrderVoid pending(){OrderVoid v=OrderVoid.builder().id(123L).order_id(123).order_no(order.getOrder_no()).shop_id(1).status(OrderVoid.STATUS_PROCESSING).build();when(voids.selectOne(any())).thenReturn(v);return v;}
    OrderVoidStep onlineStep(long amount){OrderVoidStep s=OrderVoidStep.builder().id(124L).void_id(123L).step_type(OrderVoidStep.STEP_WECHAT_REFUND).target_channel("wechat").amount_fen(amount).status(OrderVoidStep.STATUS_PROCESSING).build();when(steps.selectList(any())).thenReturn(Collections.singletonList(s));s.setIdempotency_key("BOUND_TEST_KEY");s.setOut_refund_no("RF_BOUND_TEST");com.lanf.payment.service.PaymentRefundLedger explicit=mock(com.lanf.payment.service.PaymentRefundLedger.class);when(explicit.verifiedRemainingForUncheckout(anyInt(),anyString(),anyString())).thenAnswer(i->facts.stream().filter(x->"WECHAT".equals(x.getChannel())).mapToInt(PaymentLedger::getAmount_fen).sum());when(explicit.findByOutRefundNo("RF_BOUND_TEST")).thenReturn(com.lanf.payment.service.ProviderVoidHookProofs.successful(order.getOrder_no(),order.getShop_id(),s.getIdempotency_key(),s.getOut_refund_no(),Math.toIntExact(amount),1L));inject("paymentRefundLedger",explicit);for(PaymentLedger fact:facts){if("WECHAT".equals(fact.getChannel())&&"REFUND".equals(fact.getEntry_type())&&fact.getAmount_fen()==-amount)inject("paymentRefundLedger",com.lanf.payment.service.ProviderVoidTestProofs.successful(order,s,fact,1L));}return s;}
    @Test
    void pendingOnlineRefundDoesNotFinalizeAssets() {
        pay("WECHAT", 1000);
        com.lanf.kds.service.KdsOrderHook kitchen = mock(com.lanf.kds.service.KdsOrderHook.class);
        com.lanf.payment.service.CashierCollectionIntentService collections =
                mock(com.lanf.payment.service.CashierCollectionIntentService.class);
        inject("kdsOrderHook", kitchen);
        inject("collectionIntentService", collections);

        assertEquals("PROCESSING", submit().getStatus());

        verifyNoInteractions(kitchen);
        verify(collections, never()).cancelAllForOrder(anyInt(), anyString());
        verify(orders, never()).updateById(any());
    }

    @Test
    void cloudCancellationFailureCannotCompleteTheBill() {
        pay("CASH", 1000);
        com.lanf.kds.service.KdsOrderHook kitchen = new com.lanf.kds.service.KdsOrderHook();
        com.lanf.kds.service.KdsConfigService config = mock(com.lanf.kds.service.KdsConfigService.class);
        when(config.isKdsEnabled(1)).thenThrow(new IllegalStateException("synthetic cloud KDS unavailable"));
        ReflectionTestUtils.setField(kitchen, "configService", config);
        ReflectionTestUtils.setField(kitchen, "cashierKdsProjectionService",
                mock(com.lanf.kds.delivery.CashierKdsProjectionService.class));
        inject("kdsOrderHook", kitchen);

        ApiException failure = assertThrows(ApiException.class, this::submit);
        assertEquals("BILL_VOID_FAILED", failure.getErrorCode());
        assertFalse(failure.getMessage().contains("synthetic cloud KDS unavailable"));
        verify(orders, never()).updateById(any());
    }

    @Test
    void projectedOtherChannelWithoutItsOriginalBlocksBeforeProvider() {
        pay("WECHAT", 1000);
        order.setPay_amount_wechat(10.0);
        order.setPay_amount_cash(4.0);

        assertBlockedBeforeMoney();
    }

    @Test
    void providerDeliveryInFlightBlocksPreviewAndSubmissionBeforeMoney() {
        pay("WECHAT", 1000);
        order.setDineInOrTakeOut("外卖");
        ITakeoutDeliveryService deliveryService = mock(ITakeoutDeliveryService.class);
        TakeoutDelivery delivery = new TakeoutDelivery();
        delivery.setOrder_id(order.getId());
        delivery.setOrder_no(order.getOrder_no());
        delivery.setShop_id(order.getShop_id());
        delivery.setDispatch_status("delivering");
        delivery.setZsq_open_order_id(88L);
        delivery.setCancellation(new CourierCancellationView("synthetic-operation", "UNKNOWN", null, null, null, false));
        when(deliveryService.getByOrderId(order.getId())).thenReturn(delivery);
        inject("takeoutDeliveryService", deliveryService);

        assertFalse(service.preview(1, 10, order.getOrder_no()).getCanVoid());
        assertEquals("VOID_DELIVERY_REQUIRES_REVIEW", assertThrows(ApiException.class, this::submit).getErrorCode());
        verify(wechat, never()).domesticRefund(any(), anyInt(), anyInt(), any(), any());
        verify(deliveryService, never()).markCancelledIfPresent(any());
    }

    @Test
    void completedDeliveryRemainsCompletedWhenRefundHasAlreadyCleared() {
        pay("CASH", 1000);
        order.setDineInOrTakeOut("外卖");
        ITakeoutDeliveryService deliveryService = mock(ITakeoutDeliveryService.class);
        TakeoutDelivery delivery = new TakeoutDelivery();
        delivery.setOrder_id(order.getId());
        delivery.setOrder_no(order.getOrder_no());
        delivery.setShop_id(order.getShop_id());
        delivery.setDispatch_status("completed");
        delivery.setZsq_open_order_id(88L);
        when(deliveryService.getByOrderId(order.getId())).thenReturn(delivery);
        inject("takeoutDeliveryService", deliveryService);

        assertEquals("COMPLETED", submit().getStatus());
        verify(deliveryService, never()).markCancelledIfPresent(any());
        assertEquals("completed", delivery.getDispatch_status());
    }

    @Test
    void historicalCompletedWithAttachedCouponRequiresReview() {
        order.setTransac_status("cancelled");
        order.setOrder_receiving("cancelled");
        OrderVoid historical = OrderVoid.builder().id(42L).order_id(order.getId()).order_no(order.getOrder_no())
                .shop_id(order.getShop_id()).void_no("VOID_HISTORICAL").status("COMPLETED").refund_amount_fen(0L).build();
        when(voids.selectOne(any())).thenReturn(historical);
        UserCouponMapper coupons = mock(UserCouponMapper.class);
        when(coupons.selectCount(any())).thenReturn(1);
        inject("userCouponMapper", coupons);

        assertEquals("VOID_REQUIRES_REVIEW", assertThrows(ApiException.class, this::submit).getErrorCode());
        BillVoidDetailResponse detail = service.getVoidDetail(1, historical.getVoid_no());
        assertEquals("COMPLETED", detail.getStatus());
        assertTrue(detail.getFailureReason().startsWith("LEGACY_COMPLETION_INCONSISTENT"));
        verify(coupons, never()).update(any(), any());
    }

    @Test void missingWechatCannotComplete(){pay("WECHAT",1000);inject("wechatJsapiChannel",null);assertBlockedBeforeMoney();}
    @Test void mixedMissingWechatBlocksBeforeCash(){pay("CASH",200);pay("WECHAT",1000);inject("wechatJsapiChannel",null);assertBlockedBeforeMoney();}
    @Test void unsupportedAlipayCannotComplete(){pay("ALIPAY",1000);assertBlockedBeforeMoney();}
    @Test void unsupportedWechatQrCannotComplete(){pay("WECHAT_QR",1000);assertBlockedBeforeMoney();}
    @Test void ambiguousLegacyWalletCannotComplete(){pay("balance",1000);assertBlockedBeforeMoney();}
    @Test void settledWithoutLedgerCannotComplete(){order.setPay_amount_cash(10.0);assertBlockedBeforeMoney();}
    @Test void missingDrawerCannotSkipCashMovement(){pay("CASH",1000);inject("drawerSessionService",null);assertBlockedBeforeMoney();}
    @Test void nullCashLedgerCannotComplete(){pay("CASH",1000);when(ledger.recordRefund(any(),any(),anyInt(),any(),any(),any(),any(),any())).thenReturn(null);assertThrows(ApiException.class,this::submit);}
    @Test void nullCashMovementCannotComplete(){pay("CASH",1000);when(drawer.recordCashRefund(any(),any(),any(),any(),any(),anyInt(),any(),any())).thenReturn(null);assertThrows(ApiException.class,this::submit);}
    @Test void noOpStepInsertCannotRefund(){pay("CASH",1000);doReturn(0).when(steps).insert(any());assertThrows(ApiException.class,this::submit);verify(ledger,never()).recordRefund(any(),any(),anyInt(),any(),any(),any(),any(),any());}
    @Test void noOpVoidInsertCannotRefund(){pay("CASH",1000);doReturn(0).when(voids).insert(any());assertThrows(ApiException.class,this::submit);verify(ledger,never()).recordRefund(any(),any(),anyInt(),any(),any(),any(),any(),any());}
    @Test void noOpStepUpdateCannotComplete(){pay("CASH",1000);when(steps.updateById(any())).thenReturn(0);assertThrows(ApiException.class,this::submit);}
    @Test void noOpOrderUpdateCannotComplete(){pay("CASH",1000);when(orders.updateById(any())).thenReturn(false);assertThrows(ApiException.class,this::submit);}
    @Test void unresolvedVoidBlocksRetry(){pay("WECHAT",1000);when(voids.selectOne(any())).thenReturn(OrderVoid.builder().status(OrderVoid.STATUS_MANUAL_INTERVENTION).build());assertBlockedBeforeMoney();}
    @Test void walletRefundRequiresSourceWalletClearingAuthority(){pay("BALANCE_PRINCIPAL",700);pay("GIFT",300);facts.add(fact("BALANCE_PRINCIPAL","REFUND",-200));facts.add(fact("GIFT","REFUND",-100));assertBlockedBeforeMoney();}
    @Test void excessRefundCannotBeClampedToCompleted(){pay("WECHAT",1000);facts.add(fact("WECHAT","REFUND",-1001));assertBlockedBeforeMoney();}
    @Test void unknownLedgerStateCannotBeIgnored(){pay("WECHAT",1000);PaymentLedger f=fact("WECHAT","REFUND",-100);f.setStatus("UNKNOWN");facts.add(f);assertBlockedBeforeMoney();}
    @Test void oversizedChannelCannotOverflowIntoRefund(){pay("CASH",Integer.MAX_VALUE);pay("CASH",1);assertBlockedBeforeMoney();}
    @Test void foreignLedgerCannotProveRefund(){pay("WECHAT",1000);PaymentLedger f=fact("WECHAT","REFUND",-1000);f.setShop_id(2);facts.add(f);assertBlockedBeforeMoney();}
    @Test void mixedWechatUsesOnlyWechatOriginalTotal(){pay("CASH",500);pay("WECHAT",1000);assertEquals("PROCESSING",submit().getStatus());verify(wechat).domesticRefund(any(),eq(1000),eq(1000),any(),any());}
    @Test void closedDayPendingWechatCreatesNoAdjustments(){pay("WECHAT",1000);closedDay();assertEquals("PROCESSING",submit().getStatus());verifyNoInteractions(adjustments,daily);}
    @Test void closedDayFailedWechatCreatesNoAdjustments(){pay("WECHAT",1000);closedDay();when(wechat.domesticRefund(any(),anyInt(),anyInt(),any(),any())).thenReturn(R.error("rejected"));assertNotEquals("COMPLETED",submit().getStatus());verifyNoInteractions(adjustments,daily);}
    @Test void closedDayMissingDailyMapperBlocksBeforeProvider(){pay("WECHAT",1000);closedDay();inject("dailyAdjustmentMapper",null);assertBlockedBeforeMoney();}
    @Test void partialReceivableBlocksBeforeProvider(){pay("WECHAT",1000);ReceivableClaim c=new ReceivableClaim();c.setId(1L);c.setOriginalAmountFen(2000L);c.setOutstandingFen(1000L);c.setStatus(ReceivableClaim.STATUS_PARTIAL);when(claims.selectOne(any())).thenReturn(c);assertBlockedBeforeMoney();}
    @Test void missingReceivableAuthorityNeverFallsBack(){ReceivableClaim c=new ReceivableClaim();c.setId(1L);c.setOriginalAmountFen(1000L);c.setOutstandingFen(1000L);c.setStatus(ReceivableClaim.STATUS_OPEN);when(claims.selectOne(any())).thenReturn(c);inject("receivableService",null);assertThrows(ApiException.class,this::submit);verify(claims,never()).updateById(any());}
    @Test void partialCallbackCannotCloseWithoutLedger(){pay("WECHAT",1000);OrderVoid v=pending();OrderVoidStep s=onlineStep(1000);service.onPaymentRefundSettled(order.getOrder_no(),"WECHAT",1);assertEquals("PROCESSING",s.getStatus());assertEquals("PROCESSING",v.getStatus());verify(orders,never()).updateById(any());}
    @Test void wrongChannelCallbackCannotClose(){pay("WECHAT",1000);facts.add(fact("WECHAT","REFUND",-1000));OrderVoid v=pending();OrderVoidStep s=onlineStep(1000);service.onPaymentRefundSettled(order.getOrder_no(),"CASH",1000);assertEquals("PROCESSING",s.getStatus());assertEquals("PROCESSING",v.getStatus());}
    @Test void fullAuthoritativeLedgerClosesAndReplayIsNoOp(){pay("WECHAT",1000);facts.add(fact("WECHAT","REFUND",-1000));OrderVoid v=pending();OrderVoidStep s=onlineStep(1000);service.onPaymentRefundSettled(order.getOrder_no(),"WECHAT",1000);assertEquals("SUCCESS",s.getStatus());assertEquals("COMPLETED",v.getStatus());assertEquals("cancelled",order.getTransac_status());when(voids.selectOne(any())).thenReturn(null);service.onPaymentRefundSettled(order.getOrder_no(),"WECHAT",1000);verify(orders,times(1)).updateById(any());}
    @Test void callbackWithRemainingOtherChannelCannotClose(){pay("WECHAT",1000);pay("CASH",200);facts.add(fact("WECHAT","REFUND",-1000));OrderVoid v=pending();onlineStep(1000);service.onPaymentRefundSettled(order.getOrder_no(),"WECHAT",1000);assertNotEquals("COMPLETED",v.getStatus());verify(orders,never()).updateById(any());}
    @Test void callbackOrderMismatchCannotClose(){pay("WECHAT",1000);facts.add(fact("WECHAT","REFUND",-1000));OrderVoid v=pending();onlineStep(1000);order.setShop_id(2);service.onPaymentRefundSettled(order.getOrder_no(),"WECHAT",1000);assertNotEquals("COMPLETED",v.getStatus());}
}
