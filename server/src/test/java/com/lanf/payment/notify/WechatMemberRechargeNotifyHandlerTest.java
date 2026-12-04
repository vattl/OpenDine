package com.lanf.payment.notify;

import com.lanf.common.ApiException;
import com.lanf.payment.support.PaymentNotifyState;
import com.lanf.service.IMemberRechargeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Unit tests for WechatMemberRechargeNotifyHandler responsibilities:
 * - Dispatch and invocation of authoritative settlement command
 * - Success ACK emitted strictly after database commit
 * - Handling non-success callbacks without advisory cache poisoning
 * - Guaranteeing duplicate notification IDs still invoke authoritative command
 * - Error response constants emitted without leaking internal SQL or file paths
 *
 * Note: Actual database funds balance mutations and merchant validation rules
 * (underpaid amounts, mchId, appId, shop mismatch, payer identity) are authoritatively tested
 * with production services and actual H2 SQL in WechatRechargeAtomicityTest.
 * Controlled merchant boundary; no MySQL/merchant certification.
 */
class WechatMemberRechargeNotifyHandlerTest {

    private final IMemberRechargeService memberRechargeService = mock(IMemberRechargeService.class);
    private WechatMemberRechargeNotifyHandler handler;

    @BeforeEach
    void setUp() {
        handler = new WechatMemberRechargeNotifyHandler();
        ReflectionTestUtils.setField(handler, "paymentNotifyState", new PaymentNotifyState());
        ReflectionTestUtils.setField(handler, "memberRechargeService", memberRechargeService);
    }

    private Map<String, Object> samplePaymentResult(int totalFen, String mchId, String appId) {
        Map<String, Object> result = new HashMap<>();
        result.put("trade_state", "SUCCESS");
        result.put("transaction_id", "4200002131202610211234567890");
        result.put("success_time", "2026-10-21T09:00:00+08:00");
        result.put("mchid", mchId);
        result.put("appid", appId);
        Map<String, Object> amount = new HashMap<>();
        amount.put("total", totalFen);
        result.put("amount", amount);
        return result;
    }

    @Test
    void handlesSuccessfulRechargeNotification() throws Exception {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);

        doAnswer(invocation -> {
            assertFalse(sw.toString().contains("\"code\":\"SUCCESS\""),
                    "Success ACK must NOT be written before settleWechatRecharge command commits");
            return null;
        }).when(memberRechargeService).settleWechatRecharge(any(), any(), any());

        handler.handle(pw, "NOTIFY_001", "RCH20261021001", "OUT_TRADE_001",
                samplePaymentResult(10000, "1900000001", "wx-app-1"));

        assertTrue(sw.toString().contains("\"code\":\"SUCCESS\""));
        verify(memberRechargeService).settleWechatRecharge(eq("RCH20261021001"), eq("OUT_TRADE_001"), any());
    }

    @Test
    void handlesNonSuccessCallbackWithoutPoisoningCache() throws Exception {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);

        Map<String, Object> payment = samplePaymentResult(10000, "1900000001", "wx-app-1");
        payment.put("trade_state", "USERPAYING");

        handler.handle(pw, "NOTIFY_PENDING_001", "RCH20261021001", "OUT_TRADE_001", payment);

        assertTrue(sw.toString().contains("\"code\":\"SUCCESS\""));
        verify(memberRechargeService, never()).settleWechatRecharge(any(), any(), any());
    }

    @Test
    void settlementFailurePropagatesWithoutBodyOrCacheMark() throws Exception {
        StringWriter sw = new StringWriter();
        PaymentNotifyState state=spy(new PaymentNotifyState());
        ReflectionTestUtils.setField(handler,"paymentNotifyState",state);
        RuntimeException failure=new RuntimeException("synthetic SQL /internal/path");
        doThrow(failure).when(memberRechargeService).settleWechatRecharge(any(),any(),any());
        RuntimeException observed=assertThrows(RuntimeException.class,()->handler.handle(new PrintWriter(sw),"failed","RCH103","RCH103",samplePaymentResult(10000,"mch","app")));
        assertEquals(failure,observed);assertEquals("",sw.toString());verify(state,never()).markProcessed(any());
    }

    @Test
    void duplicateNotificationStillInvokesAuthoritativeCommand() throws Exception {
        StringWriter sw1 = new StringWriter();
        PrintWriter pw1 = new PrintWriter(sw1);
        handler.handle(pw1, "NOTIFY_DUP_001", "RCH20261021001", "OUT_TRADE_001",
                samplePaymentResult(10000, "1900000001", "wx-app-1"));

        StringWriter sw2 = new StringWriter();
        PrintWriter pw2 = new PrintWriter(sw2);
        handler.handle(pw2, "NOTIFY_DUP_001", "RCH20261021001", "OUT_TRADE_001",
                samplePaymentResult(10000, "1900000001", "wx-app-1"));

        verify(memberRechargeService, times(2)).settleWechatRecharge(eq("RCH20261021001"), eq("OUT_TRADE_001"), any());
    }

    @Test
    void rejectsUnderpaidAmountAttemptingToClaimGift() throws Exception {
        doThrow(new ApiException(400, "RECHARGE_AMOUNT_MISMATCH", "充值金额不匹配"))
                .when(memberRechargeService).settleWechatRecharge(any(), any(), any());

        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);

        assertThrows(ApiException.class, () -> handler.handle(pw, "NOTIFY_002", "RCH20261021001", "OUT_TRADE_001",
                samplePaymentResult(1, "1900000001", "wx-app-1")));

        assertEquals("", sw.toString());
        verify(memberRechargeService).settleWechatRecharge(eq("RCH20261021001"), eq("OUT_TRADE_001"), any());
    }

    @Test
    void rejectsMchIdMismatch() throws Exception {
        doThrow(new ApiException(400, "MCHID_MISMATCH", "商户号不匹配"))
                .when(memberRechargeService).settleWechatRecharge(any(), any(), any());

        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);

        assertThrows(ApiException.class, () -> handler.handle(pw, "NOTIFY_003", "RCH20261021001", "OUT_TRADE_001",
                samplePaymentResult(10000, "1900000999", "wx-app-1")));

        assertEquals("", sw.toString());
        verify(memberRechargeService).settleWechatRecharge(eq("RCH20261021001"), eq("OUT_TRADE_001"), any());
    }

    @Test
    void rejectsAppIdMismatch() throws Exception {
        doThrow(new ApiException(400, "APPID_MISMATCH", "AppID不匹配"))
                .when(memberRechargeService).settleWechatRecharge(any(), any(), any());

        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);

        assertThrows(ApiException.class, () -> handler.handle(pw, "NOTIFY_004", "RCH20261021001", "OUT_TRADE_001",
                samplePaymentResult(10000, "1900000001", "wx-other-appid")));

        assertEquals("", sw.toString());
        verify(memberRechargeService).settleWechatRecharge(eq("RCH20261021001"), eq("OUT_TRADE_001"), any());
    }

    @Test
    void rejectsShopMismatch() throws Exception {
        doThrow(new ApiException(400, "SHOP_MISMATCH", "商户不属于当前门店"))
                .when(memberRechargeService).settleWechatRecharge(any(), any(), any());

        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);

        assertThrows(ApiException.class, () -> handler.handle(pw, "NOTIFY_005", "RCH20261021001", "OUT_TRADE_001",
                samplePaymentResult(10000, "1900000001", "wx-app-1")));

        assertEquals("", sw.toString());
        verify(memberRechargeService).settleWechatRecharge(eq("RCH20261021001"), eq("OUT_TRADE_001"), any());
    }
}
