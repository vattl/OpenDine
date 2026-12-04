package com.lanf.saas.billing.service;

import com.lanf.saas.billing.entity.SaasBillingOrder;
import com.lanf.saas.billing.entity.SaasBillingPayment;
import com.lanf.saas.billing.mapper.SaasBillingOrderMapper;
import com.lanf.saas.billing.mapper.SaasBillingPaymentMapper;
import com.lanf.saas.billing.mapper.SaasStoreBillingStateMapper;
import com.lanf.saas.entitlement.entity.SaasPlan;
import com.lanf.saas.entitlement.entity.SaasPlanVersion;
import com.lanf.saas.entitlement.entity.SaasSubscription;
import com.lanf.saas.entitlement.mapper.SaasPlanMapper;
import com.lanf.saas.entitlement.mapper.SaasPlanVersionMapper;
import com.lanf.saas.entitlement.mapper.SaasSubscriptionMapper;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SaasBillingServiceTest {

    @Test
    void createOrderIsIdempotentAndComputesPriceServerSide() {
        SaasBillingOrderMapper orderMapper = mock(SaasBillingOrderMapper.class);
        SaasBillingPaymentMapper paymentMapper = mock(SaasBillingPaymentMapper.class);
        SaasStoreBillingStateMapper stateMapper = mock(SaasStoreBillingStateMapper.class);
        SaasPlanMapper planMapper = mock(SaasPlanMapper.class);
        SaasPlanVersionMapper pvMapper = mock(SaasPlanVersionMapper.class);
        SaasSubscriptionMapper subMapper = mock(SaasSubscriptionMapper.class);

        SaasPlan proPlan = new SaasPlan();
        proPlan.setId(2L);
        proPlan.setPlanCode("PRO");
        SaasPlanVersion pv = new SaasPlanVersion();
        pv.setId(21L);
        pv.setPlanId(2L);
        pv.setMonthlyPriceFen(5900);
        pv.setYearlyPriceFen(59000);

        when(planMapper.selectOne(any())).thenReturn(proPlan);
        when(pvMapper.selectOne(any())).thenReturn(pv);

        SaasBillingOrder existing = new SaasBillingOrder();
        existing.setId(100L);
        existing.setOrderNo("SB123");
        existing.setAmountFen(5900L);
        when(orderMapper.selectOne(any())).thenReturn(null).thenReturn(existing);

        SaasBillingService service = new SaasBillingService(
                orderMapper, paymentMapper, stateMapper, planMapper, pvMapper, subMapper);

        SaasBillingOrder first = service.createOrder(1L, 10L, "PRO", "MONTHLY", "idem-1");
        assertEquals(5900L, first.getAmountFen());
        assertEquals("CREATED", first.getStatus());
        verify(orderMapper, times(1)).insert(any(SaasBillingOrder.class));

        SaasBillingOrder second = service.createOrder(1L, 10L, "PRO", "MONTHLY", "idem-1");
        assertEquals("SB123", second.getOrderNo());
        verify(orderMapper, times(1)).insert(any(SaasBillingOrder.class));
    }

    @Test
    void duplicateCallbackOnlyActivatesSubscriptionOnceAndRejectsAmountMismatch() {
        SaasBillingOrderMapper orderMapper = mock(SaasBillingOrderMapper.class);
        SaasBillingPaymentMapper paymentMapper = mock(SaasBillingPaymentMapper.class);
        SaasStoreBillingStateMapper stateMapper = mock(SaasStoreBillingStateMapper.class);
        SaasPlanMapper planMapper = mock(SaasPlanMapper.class);
        SaasPlanVersionMapper pvMapper = mock(SaasPlanVersionMapper.class);
        SaasSubscriptionMapper subMapper = mock(SaasSubscriptionMapper.class);

        SaasBillingOrder order = new SaasBillingOrder();
        order.setId(50L);
        order.setTenantId(1L);
        order.setSaasStoreId(10L);
        order.setOrderNo("SB_ORDER_1");
        order.setPlanCode("AI_OPS");
        order.setPlanVersionId(31L);
        order.setBillingCycle("MONTHLY");
        order.setAmountFen(14900L);
        order.setStatus("CREATED");

        SaasBillingPayment recordedPayment = new SaasBillingPayment();
        recordedPayment.setId(77L);
        recordedPayment.setBillingOrderId(50L);
        recordedPayment.setStatus("SUCCESS");

        when(paymentMapper.selectOne(any())).thenReturn(null, null, null, null, recordedPayment);
        when(orderMapper.selectOne(any())).thenReturn(order);
        when(orderMapper.selectById(50L)).thenReturn(order);
        when(subMapper.selectOne(any())).thenReturn(null);
        when(stateMapper.selectOne(any())).thenReturn(null);

        SaasBillingService service = new SaasBillingService(
                orderMapper, paymentMapper, stateMapper, planMapper, pvMapper, subMapper);

        // 金额不匹配必须失败
        assertThrows(IllegalStateException.class, () ->
                service.handlePaymentCallback("WECHAT_PAY", "SB_ORDER_1", "TXN_BAD", "EVT_BAD", 1L, "{}"));

        // 首次回调成功开通
        Map<String, Object> firstRes = service.handlePaymentCallback(
                "WECHAT_PAY", "SB_ORDER_1", "TXN_1", "EVT_1", 14900L, "{\"ok\":true}");
        assertEquals(false, firstRes.get("duplicate"));
        assertEquals("PAID", firstRes.get("orderStatus"));
        verify(subMapper, times(1)).insert(any(SaasSubscription.class));

        // 重复回调幂等返回，不再重复开通
        Map<String, Object> dupRes = service.handlePaymentCallback(
                "WECHAT_PAY", "SB_ORDER_1", "TXN_1", "EVT_1", 14900L, "{\"ok\":true}");
        assertEquals(true, dupRes.get("duplicate"));
        verify(subMapper, times(1)).insert(any(SaasSubscription.class));
    }

    @Test
    void crossTenantOrderLookupDeniedAndHmacSignatureVerified() throws Exception {
        SaasBillingOrderMapper orderMapper = mock(SaasBillingOrderMapper.class);
        SaasBillingOrder otherTenantOrder = new SaasBillingOrder();
        otherTenantOrder.setOrderNo("SB_OTHER");
        otherTenantOrder.setTenantId(99L);
        when(orderMapper.selectOne(any())).thenReturn(otherTenantOrder);

        SaasBillingService service = new SaasBillingService(
                orderMapper,
                mock(SaasBillingPaymentMapper.class),
                mock(SaasStoreBillingStateMapper.class),
                mock(SaasPlanMapper.class),
                mock(SaasPlanVersionMapper.class),
                mock(SaasSubscriptionMapper.class));

        assertThrows(TenantAccessDeniedException.class, () -> service.getOrderByNo(1L, "SB_OTHER"));

        String secret = "test-webhook-secret";
        String ts = "1700000000";
        String nonce = "abc123";
        String body = "{\"orderNo\":\"SB_1\"}";
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] raw = mac.doFinal((ts + "\n" + nonce + "\n" + body).getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : raw) {
            hex.append(String.format("%02x", b));
        }

        assertTrue(SaasBillingService.verifyHmacSignature(ts, nonce, body, hex.toString(), secret));
        assertFalse(SaasBillingService.verifyHmacSignature(ts, nonce, body, "deadbeef", secret));
        assertFalse(SaasBillingService.verifyHmacSignature(ts, nonce, body, hex.toString(), ""));

        // 取消未支付账单成功，已支付账单拒绝取消
        SaasBillingOrder createdOrder = new SaasBillingOrder();
        createdOrder.setOrderNo("SB_OPEN");
        createdOrder.setTenantId(1L);
        createdOrder.setStatus("CREATED");
        SaasBillingOrder paidOrder = new SaasBillingOrder();
        paidOrder.setOrderNo("SB_PAID");
        paidOrder.setTenantId(1L);
        paidOrder.setStatus("PAID");
        when(orderMapper.selectOne(any())).thenReturn(createdOrder).thenReturn(paidOrder);

        SaasBillingOrder cancelled = service.cancelOrder(1L, "SB_OPEN");
        assertEquals("CANCELLED", cancelled.getStatus());
        assertThrows(IllegalStateException.class, () -> service.cancelOrder(1L, "SB_PAID"));
    }
}
