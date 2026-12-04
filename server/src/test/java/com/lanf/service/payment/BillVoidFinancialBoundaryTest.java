package com.lanf.service.payment;
import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.service.payment.model.*;
import com.lanf.receivable.entity.ReceivableClaim;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class BillVoidFinancialBoundaryTest extends BillVoidFinancialTruthTest {
    @Test void providerIdentitySurvivesLocalRollbackAndOrderRevisionChange(){
        pay("WECHAT",1000);submit();order.setRevision(9);request.setOrderVersion(9);submit();
        ArgumentCaptor<String> keys=ArgumentCaptor.forClass(String.class);
        verify(wechat,times(2)).domesticRefund(any(),eq(1000),eq(1000),any(),keys.capture());
        assertEquals(keys.getAllValues().get(0),keys.getAllValues().get(1));
    }
    @Test void providerTimeoutNeverCompletesAndNeverRefundsTwiceLocally(){
        pay("WECHAT",1000);when(wechat.domesticRefund(any(),anyInt(),anyInt(),any(),any())).thenThrow(new RuntimeException("synthetic timeout"));
        BillVoidSubmitResponse r=submit();assertNotEquals("COMPLETED",r.getStatus());assertNotEquals("cancelled",order.getTransac_status());
    }
    @Test void previewUnsupportedChannelContainsBlocker(){pay("GIFT",1000);assertFalse(service.preview(1,10,order.getOrder_no()).getCanVoid());}
    @Test void cashPartialPriorRefundOnlyRefundsRemainder(){pay("CASH",1000);facts.add(fact("CASH","REFUND",-300));PaymentLedger prior=facts.get(1);cashReceipts.add(CashMovement.builder().id(299L).shop_id(order.getShop_id()).order_id(order.getId().longValue()).order_no(order.getOrder_no()).drawer_session_id(99L).payment_ledger_id(prior.getId()).amount_fen(-300).movement_type(CashMovement.TYPE_CASH_REFUND).build());assertEquals("COMPLETED",submit().getStatus());verify(ledger).recordRefund(any(),eq("CASH"),eq(700),any(),any(),any(),any(),any());}
    @Test
    void completedCashReplayDoesNotRefundAgain() {
        pay("CASH", 1000);
        facts.get(0).setBusiness_day("2026-11-13");
        assertEquals("COMPLETED", submit().getStatus());
        ArgumentCaptor<OrderVoid> created = ArgumentCaptor.forClass(OrderVoid.class);
        verify(voids).insert(created.capture());
        when(voids.selectOne(any())).thenReturn(created.getValue());
        request.setOrderVersion(2);
        assertEquals("COMPLETED", submit().getStatus());
        verify(ledger, times(1)).recordRefund(any(), any(), anyInt(), any(), any(), any(), any(), any());
    }
    @Test void closedDayCashRetainsImmutableHistoryAndRequiresBothRows(){pay("CASH",1000);closedDay();doReturn(0).when(daily).insert(any());assertThrows(ApiException.class,this::submit);verify(adjustments).insert(argThat(a->a.getAmount_fen()==-1000L));verify(closes,never()).updateById(any());verify(closes,never()).delete(any());}
    @Test void closedDayCallbackCreatesAdjustmentOnlyAfterLedgerConfirmation(){pay("WECHAT",1000);closedDay();OrderVoid v=pending();v.setRefund_amount_fen(1000L);v.setReason("synthetic");onlineStep(1000);facts.add(fact("WECHAT","REFUND",-200));service.onPaymentRefundSettled(order.getOrder_no(),"WECHAT",200);verifyNoInteractions(adjustments,daily);facts.add(fact("WECHAT","REFUND",-800));service.onPaymentRefundSettled(order.getOrder_no(),"WECHAT",800);assertEquals("COMPLETED",v.getStatus());verify(adjustments,times(1)).insert(any());verify(daily,times(1)).insert(any());}
    @Test void wrongAmountStepCannotClaimSuccess(){pay("WECHAT",1000);facts.add(fact("WECHAT","REFUND",-1000));OrderVoid v=pending();onlineStep(1001);service.onPaymentRefundSettled(order.getOrder_no(),"WECHAT",1000);assertNotEquals("COMPLETED",v.getStatus());}
    @Test void zeroCallbackIsIgnored(){pay("WECHAT",1000);facts.add(fact("WECHAT","REFUND",-1000));OrderVoid v=pending();onlineStep(1000);service.onPaymentRefundSettled(order.getOrder_no(),"WECHAT",0);assertNotEquals("COMPLETED",v.getStatus());}
    @Test void missingReceivableClaimCannotSilentlyCloseCredit(){order.setPayment_method("receivable");assertBlockedBeforeMoney();}
    @Test void nullReceivableReverseLedgerCannotComplete(){order.setPayment_method("receivable");ReceivableClaim c=new ReceivableClaim();c.setId(7L);c.setAccountId(11L);c.setMerchantId("1");c.setShopId(1);c.setOrderId(123L);c.setOrderNo(order.getOrder_no());c.setOriginalAmountFen(1000L);c.setOutstandingFen(1000L);c.setStatus("OPEN");when(claims.selectOne(any())).thenReturn(c);assertThrows(ApiException.class,this::submit);verify(claims,never()).updateById(any());}
    @Test void legacyPendingAdjustmentCannotBeDuplicated(){pay("WECHAT",1000);closedDay();facts.add(fact("WECHAT","REFUND",-1000));OrderVoid v=pending();v.setRefund_amount_fen(1000L);onlineStep(1000);when(adjustments.selectCount(any())).thenReturn(1);assertThrows(ApiException.class,()->service.onPaymentRefundSettled(order.getOrder_no(),"WECHAT",1000));verify(adjustments,never()).insert(any());verify(daily,never()).insert(any());assertNotEquals("COMPLETED",v.getStatus());}
    @Test void sourceLedgerBusinessDayWinsOverMidnightPaymentDate(){pay("CASH",1000);closedDay();facts.get(0).setBusiness_day("2023-11-13");submit();verify(daily).insert(argThat(a->"2023-11-13".equals(a.getBusiness_day())));verify(ledger).recordRefund(any(),eq("CASH"),eq(1000),any(),any(),eq(java.time.LocalDate.now().toString()),any(),any());}
}
