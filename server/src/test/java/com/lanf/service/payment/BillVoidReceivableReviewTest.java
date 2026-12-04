package com.lanf.service.payment;

import com.lanf.common.ApiException;
import com.lanf.entity.Shop;
import com.lanf.receivable.entity.ReceivableClaim;
import com.lanf.receivable.entity.ReceivableLedger;
import com.lanf.service.IShopService;
import com.lanf.service.payment.model.BillVoidPreviewResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.time.LocalDateTime;
import java.time.LocalTime;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class BillVoidReceivableReviewTest {
    BillVoidFinancialTruthTest f;
    @BeforeEach void setup(){f=new BillVoidFinancialTruthTest();f.setup();}
    ReceivableClaim claim(){
        f.order.setPayment_method("receivable");f.order.setMerchantId("WI123-MERCHANT");
        ReceivableClaim c=new ReceivableClaim();c.setId(7L);c.setAccountId(11L);
        c.setMerchantId("WI123-MERCHANT");c.setShopId(1);c.setOrderId(123L);c.setOrderNo(f.order.getOrder_no());
        c.setOriginalAmountFen(1000L);c.setOutstandingFen(1000L);c.setStatus("OPEN");
        when(f.claims.selectOne(any())).thenReturn(c);return c;
    }
    void blocked(){
        assertAll("malformed present claim must be unavailable in preview and submit",
            ()->{BillVoidPreviewResponse p=assertDoesNotThrow(()->f.service.preview(1,10,f.order.getOrder_no()));assertFalse(p.getCanVoid());assertFalse(p.getDirectVoidWithoutRefund());assertFalse(p.getBlockers().isEmpty());},
            ()->{ApiException e=assertThrows(ApiException.class,f::submit);assertEquals("VOID_RECEIVABLE_REQUIRES_REVIEW",e.getErrorCode());});
        verify(f.receivables,never()).reverse(any(),any(),any(),any(),any(),any());
        verify(f.voids,never()).insert(any());verify(f.claims,never()).updateById(any());
        verify(f.ledger,never()).recordRefund(any(),any(),anyInt(),any(),any(),any(),any(),any());
        verify(f.wechat,never()).domesticRefund(any(),anyInt(),anyInt(),any(),any());
        verify(f.users,never()).addBalanceAndGift(anyInt(),any(),any());
    }
    @Test void zeroOriginalOutstandingObligationCannotDisappear(){claim().setOriginalAmountFen(0L);blocked();}
    @Test void zeroOriginalAndZeroOutstandingStillRequiresVerifiedClaim(){ReceivableClaim c=claim();c.setOriginalAmountFen(0L);c.setOutstandingFen(0L);blocked();}
    @Test void negativeOriginalCannotDisappear(){claim().setOriginalAmountFen(-1L);blocked();}
    @Test void nullOriginalCannotDisappear(){claim().setOriginalAmountFen(null);blocked();}
    @Test void nullOutstandingCannotBeAssumedZero(){claim().setOutstandingFen(null);blocked();}
    @Test void negativeOutstandingCannotBeClamped(){claim().setOutstandingFen(-1L);blocked();}
    @Test void outstandingGreaterThanOriginalCannotPass(){claim().setOutstandingFen(1001L);blocked();}
    @Test void partialCollectionCannotBeAssumedReversible(){claim().setOutstandingFen(900L);blocked();}
    @Test void nullClaimIdentityCannotBeReversed(){claim().setId(null);blocked();}
    @Test void zeroClaimIdentityCannotBeReversed(){claim().setId(0L);blocked();}
    @Test void missingAccountIdentityCannotReleaseCredit(){claim().setAccountId(null);blocked();}
    @Test void nonPositiveAccountIdentityCannotReleaseCredit(){claim().setAccountId(0L);blocked();}
    @Test void foreignShopClaimCannotCloseOrder(){claim().setShopId(2);blocked();}
    @Test void missingShopClaimCannotCloseOrder(){claim().setShopId(null);blocked();}
    @Test void foreignOrderClaimCannotCloseOrder(){claim().setOrderNo("OTHER_ORDER");blocked();}
    @Test void foreignOrderIdCannotCloseOrder(){claim().setOrderId(124L);blocked();}
    @Test void missingOrderIdCannotCertifyOwnership(){claim().setOrderId(null);blocked();}
    @Test void foreignMerchantCannotReleaseCredit(){claim().setMerchantId("OTHER_MERCHANT");blocked();}
    @Test void missingMerchantCannotCertifyOwnership(){claim().setMerchantId(null);blocked();}
    @Test void unknownClaimStatusCannotCloseOrder(){claim().setStatus("UNKNOWN");blocked();}
    @Test void nullClaimStatusCannotCloseOrder(){claim().setStatus(null);blocked();}
    @Test void mixedPaidMoneyMustWaitForMalformedClaimCheck(){claim().setOriginalAmountFen(0L);f.pay("CASH",200);f.pay("WECHAT",800);blocked();}
    @Test void presentClaimOnCashOrderMustStillBeValidated(){claim().setOriginalAmountFen(0L);f.order.setPayment_method("cash");f.pay("CASH",1000);blocked();}
    @Test void validOwnedOpenClaimReversesThroughAuthority(){ReceivableClaim c=claim();ReceivableLedger l=new ReceivableLedger();l.setId(55L);when(f.receivables.reverse(any(),any(),any(),any(),any(),any())).thenReturn(l);assertTrue(f.service.preview(1,10,f.order.getOrder_no()).getCanVoid());assertEquals("COMPLETED",f.submit().getStatus());verify(f.receivables).reverse(eq(1),eq(10),eq("WI123-MERCHANT"),eq(c.getId()),anyString(),anyString());verify(f.claims,never()).updateById(any());}
    void blockedDayPreview(){BillVoidPreviewResponse p=assertDoesNotThrow(()->f.service.preview(1,10,f.order.getOrder_no()));assertFalse(p.getCanVoid());assertFalse(p.getDirectVoidWithoutRefund());assertFalse(p.getBlockers().isEmpty());assertNull(p.getStatDate());verifyNoInteractions(f.adjustments,f.daily);}
    @Test void malformedPaymentDayReturnsExistingPreviewBlockers(){f.pay("CASH",1000);f.facts.get(0).setBusiness_day("invalid");blockedDayPreview();}
    @Test void multipleOriginalPaymentDaysReturnExistingPreviewBlockers(){f.pay("CASH",500);f.pay("CASH",500);f.facts.get(0).setBusiness_day("2026-11-13");f.facts.get(1).setBusiness_day("2026-11-14");blockedDayPreview();}
    @Test void malformedPaymentDayStillRejectsBeforeEffects(){f.pay("CASH",1000);f.facts.get(0).setBusiness_day("invalid");f.assertBlockedBeforeMoney();verify(f.voids,never()).insert(any());}
    @Test void multiplePaymentDaysStillRejectBeforeEffects(){f.pay("CASH",500);f.pay("WECHAT",500);f.facts.get(0).setBusiness_day("2026-11-13");f.facts.get(1).setBusiness_day("2026-11-14");f.assertBlockedBeforeMoney();verify(f.voids,never()).insert(any());}
    @Test void configuredShopActuallyUsesOvernightOperationalDay(){
        f.pay("CASH",1000);IShopService shops=mock(IShopService.class);Shop shop=new Shop();shop.setId(1);shop.setSettle_time("23:59");when(shops.getById(1)).thenReturn(shop);f.inject("shopService",shops);
        LocalDateTime before=LocalDateTime.now();assertEquals("COMPLETED",f.submit().getStatus());LocalDateTime after=LocalDateTime.now();
        ArgumentCaptor<String> day=ArgumentCaptor.forClass(String.class);verify(f.ledger).recordRefund(any(),eq("CASH"),eq(1000),any(),any(),day.capture(),any(),any());
        String first=com.lanf.util.ShopBusinessWindowResolver.operationalBusinessDay(shop,before).toString();String second=com.lanf.util.ShopBusinessWindowResolver.operationalBusinessDay(shop,after).toString();assertTrue(day.getValue().equals(first)||day.getValue().equals(second));
        if(before.toLocalTime().isBefore(LocalTime.of(23,59))&&after.toLocalTime().isBefore(LocalTime.of(23,59)))assertEquals(before.toLocalDate().minusDays(1).toString(),day.getValue());
        verify(shops).getById(1);System.out.println("WI123_CONFIGURED_OVERNIGHT_REFUND_DAY="+day.getValue()+" observed="+before+".."+after);
    }
}
