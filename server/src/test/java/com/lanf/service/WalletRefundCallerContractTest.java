package com.lanf.service;

import com.lanf.entity.Order;
import com.lanf.entity.R;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Actual cashier boundary with observed existing Dart sender payloads. SQL authority is tested separately. */
public class WalletRefundCallerContractTest {
    CashierCheckoutService service;
    WalletRefundAuthority authority;
    IOrderService orders;
    IUserService users;
    Order order;
    @BeforeEach void setup() {
        service=new CashierCheckoutService();authority=mock(WalletRefundAuthority.class);
        orders=mock(IOrderService.class);users=mock(IUserService.class);
        ReflectionTestUtils.setField(service,"walletRefundAuthority",authority);
        ReflectionTestUtils.setField(service,"orderService",orders);
        ReflectionTestUtils.setField(service,"userService",users);
        order=new Order();order.setId(1);order.setShop_id(3);order.setOrder_no("same-order");
        order.setTransac_status("success");order.setRefund_amount(0d);
        order.setBalance_pay_principal(80d);order.setBalance_pay_gift_wallet(20d);
        order.setPay_amount_balance(80d);order.setPay_amount_gift(20d);
        when(orders.getOne(any())).thenReturn(order);when(orders.updateById(any())).thenReturn(true);
        when(authority.remaining(order)).thenReturn(new int[]{8000,2000});
        when(authority.requestKey(any(),anyString(),anyInt())).thenReturn("fallback-generation-key");
        when(authority.refund(any(),anyInt(),anyInt(),anyString(),anyString())).thenReturn(true);
        when(authority.balance(any())).thenReturn(new BigDecimal("60.00"));
    }
    Map<String,Object> request(Object amount) {
        Map<String,Object> body=new HashMap<>();body.put("refundAmount",amount);body.put("request_id","contract-key");return body;
    }
    Map<String,Object> actualSender(Object amount,String alias) {
        Map<String,Object> body=request(amount);body.remove("request_id");
        body.put("orderNo","same-order");body.put("order_no","same-order");
        body.put("transaction_id","BAL_same-order");body.put("reason","synthetic caller contract");
        body.put(alias,"persisted-caller-key");return body;
    }
    R refund(Map<String,Object> body) { return service.refundWalletComponent("same-order",body,3); }
    void partial(Map<String,Object> body,String key) {
        R result=refund(body);
        assertEquals(0,result.get("code"),"existing valid numeric/string caller payload must reach wallet authority");
        ArgumentCaptor<String> used=ArgumentCaptor.forClass(String.class);
        verify(authority).refund(eq(order),eq(800),eq(200),used.capture(),anyString());
        assertEquals(key,used.getValue(),"existing persistent caller request key must not be replaced by a new cumulative fallback");
        assertEquals(10d,order.getRefund_amount());assertEquals(72d,order.getBalance_pay_principal());assertEquals(18d,order.getBalance_pay_gift_wallet());
        verify(users,never()).addBalanceAndGift(any(),any(),any());
    }
    void reject(Map<String,Object> body) {
        assertNotEquals(0,refund(body).get("code"));
        verify(authority,never()).refund(any(),anyInt(),anyInt(),anyString(),anyString());
        verify(orders,never()).updateById(any());
        assertEquals(0d,order.getRefund_amount());assertEquals(80d,order.getBalance_pay_principal());assertEquals(20d,order.getBalance_pay_gift_wallet());
    }
    @Test void actualNumericStringAndSnakeKeyReachAuthority() { partial(actualSender("10.00","idempotency_key"),"persisted-caller-key"); }
    @Test void actualNumberAndSnakeKeyRetainPersistentIdentity() { partial(actualSender(10,"idempotency_key"),"persisted-caller-key"); }
    @Test void existingCamelKeyAliasRetainsPersistentIdentity() { partial(actualSender(10,"idempotencyKey"),"persisted-caller-key"); }
    @Test void surroundingWhitespaceOnValidNumericTextRetainsExistingBehavior() { partial(request(" 10.00 "),"contract-key"); }
    @Test void equalNumberAndNumericTextAmountAliasesAreCompatible() { Map<String,Object>b=request(10);b.put("refund_amount","10.00");partial(b,"contract-key"); }
    @Test void conflictingPresentRequestAliasesRejectBeforeEffects() { Map<String,Object>b=request(10);b.put("idempotency_key","different-key");reject(b); }
    @Test void equalPresentRequestAliasesRemainSupported() { Map<String,Object>b=request(10);b.put("idempotency_key","contract-key");partial(b,"contract-key"); }
    @Test void explicitNullAmountNeverMeansOmitted() { reject(request(null)); }
    @Test void explicitEmptyAmountNeverMeansOmitted() { reject(request("")); }
    @Test void explicitWhitespaceAmountNeverMeansOmitted() { reject(request("   ")); }
    @Test void wrongJsonObjectAmountRejects() { reject(request(Collections.singletonMap("amount",10))); }
    @Test void malformedTextAmountRejects() { reject(request("not-a-number")); }
    @Test void nonfiniteNanAmountRejects() { reject(request(Double.NaN)); }
    @Test void nonfiniteInfinityAmountRejects() { reject(request(Double.POSITIVE_INFINITY)); }
    @Test void fractionalFenNumberRejectsWithoutRounding() { reject(request(new BigDecimal("0.015"))); }
    @Test void fractionalFenNumericTextRejectsWithoutRounding() { reject(request("0.015")); }
    @Test void conflictingAmountAliasesReject() { Map<String,Object>b=request(10);b.put("refund_amount",20);reject(b); }
    @Test void presentNullAmountAliasCannotBeIgnored() { Map<String,Object>b=request(10);b.put("refund_amount",null);reject(b); }
    @Test void zeroAmountRejects() { reject(request(0)); }
    @Test void outOfRangeAmountRejects() { reject(request(new BigDecimal("21474836.48"))); }
    @Test void completeOmissionRetainsFullRefund() {
        Map<String,Object>b=new HashMap<>();b.put("request_id","full");assertEquals(0,refund(b).get("code"));
        verify(authority).refund(eq(order),eq(8000),eq(2000),eq("full"),anyString());assertEquals(100d,order.getRefund_amount());
    }
    @Test void existingNumericCentAndEqualNumericAliasesRemainSupported() { Map<String,Object>b=request(10);b.put("refund_amount",new BigDecimal("10.00"));partial(b,"contract-key"); }
}
