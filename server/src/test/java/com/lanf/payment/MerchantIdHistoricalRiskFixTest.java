package com.lanf.payment;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import com.lanf.payment.channel.wechat.WechatMerchantKeyStore;
import com.lanf.payment.channel.wechat.WechatPlatformPublicKeyLoader;
import com.lanf.payment.config.ResolvedWechatMerchant;
import com.lanf.payment.routing.PaymentRoutingContext;
import com.lanf.payment.service.PaymentMerchantConfigService;
import com.lanf.payment.service.PaymentNinefoldService;
import com.lanf.payment.service.WechatMerchantRoutingService;
import com.lanf.payment.settlement.PaymentSettlementService;
import com.lanf.payment.support.OrderPaymentBridge;
import com.lanf.service.IOrderDetailService;
import com.lanf.service.IOrderService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.ZoneId;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MerchantIdHistoricalRiskFixTest {

    @Test
    void wechatMerchantKeyStore_resolvesSmallAmountFromLegacyMerchantId() {
        PaymentMerchantConfigService configs = mock(PaymentMerchantConfigService.class);
        ResolvedWechatMerchant cfg = new ResolvedWechatMerchant();
        cfg.merchantKey = "small_amount";
        cfg.legacyMerchantId = "2";
        cfg.dbConfigId = 20L;
        cfg.dbCredentialVersion = 1;
        cfg.dbShopId = 1;
        when(configs.resolveWechat(1, "small_amount")).thenReturn(cfg);

        WechatMerchantKeyStore store = new WechatMerchantKeyStore();
        ReflectionTestUtils.setField(store, "paymentMerchantConfigService", configs);
        ReflectionTestUtils.setField(store, "platformPublicKeyLoader", mock(WechatPlatformPublicKeyLoader.class));

        WechatMerchantKeyStore.ResolvedMerchant resolved = store.resolveForPay(1, "small_amount", null);
        assertNotNull(resolved);
        assertEquals("small_amount", resolved.merchantKey);
        assertEquals("2", resolved.legacyMerchantId, "legacyMerchantId 传入 small_amount 时 legacy 应映射为 2");
    }

    @Test
    void wechatMerchantKeyStore_resolvesSmallAmountFromLegacy2() {
        PaymentMerchantConfigService configs = mock(PaymentMerchantConfigService.class);
        ResolvedWechatMerchant cfg = new ResolvedWechatMerchant();
        cfg.merchantKey = "small_amount";
        cfg.legacyMerchantId = "2";
        cfg.dbConfigId = 21L;
        cfg.dbCredentialVersion = 1;
        cfg.dbShopId = 1;
        when(configs.resolveWechat(1, "small_amount")).thenReturn(cfg);

        WechatMerchantKeyStore store = new WechatMerchantKeyStore();
        ReflectionTestUtils.setField(store, "paymentMerchantConfigService", configs);
        ReflectionTestUtils.setField(store, "platformPublicKeyLoader", mock(WechatPlatformPublicKeyLoader.class));

        WechatMerchantKeyStore.ResolvedMerchant resolved = store.resolveForPay(1, "2", null);
        assertNotNull(resolved);
        assertEquals("small_amount", resolved.merchantKey);
        assertEquals("2", resolved.legacyMerchantId);
    }

    @Test
    void wechatMerchantKeyStore_resolvesDefaultFromLegacy1() {
        PaymentMerchantConfigService configs = mock(PaymentMerchantConfigService.class);
        ResolvedWechatMerchant cfg = new ResolvedWechatMerchant();
        cfg.merchantKey = "default";
        cfg.legacyMerchantId = "1";
        cfg.dbConfigId = 22L;
        cfg.dbCredentialVersion = 1;
        cfg.dbShopId = 1;
        when(configs.resolveWechat(1, "default")).thenReturn(cfg);

        WechatMerchantKeyStore store = new WechatMerchantKeyStore();
        ReflectionTestUtils.setField(store, "paymentMerchantConfigService", configs);
        ReflectionTestUtils.setField(store, "platformPublicKeyLoader", mock(WechatPlatformPublicKeyLoader.class));

        WechatMerchantKeyStore.ResolvedMerchant resolved = store.resolveForPay(1, "1", null);
        assertNotNull(resolved);
        assertEquals("default", resolved.merchantKey);
        assertEquals("1", resolved.legacyMerchantId);
    }

    @Test
    void paymentSettlementService_syncsBothMerchantIdAndMerchantKey() {
        PaymentSettlementService settlementService = new PaymentSettlementService();
        IOrderService mockOrderService = mock(IOrderService.class);
        IOrderDetailService mockDetailService = mock(IOrderDetailService.class);
        PaymentNinefoldService mockNinefoldService = mock(PaymentNinefoldService.class);
        WechatMerchantRoutingService mockRoutingService = mock(WechatMerchantRoutingService.class);
        OrderPaymentBridge mockBridge = mock(OrderPaymentBridge.class);

        ReflectionTestUtils.setField(settlementService, "orderService", mockOrderService);
        ReflectionTestUtils.setField(settlementService, "orderDetailService", mockDetailService);
        ReflectionTestUtils.setField(settlementService, "paymentNinefoldService", mockNinefoldService);
        ReflectionTestUtils.setField(settlementService, "merchantRoutingService", mockRoutingService);
        ReflectionTestUtils.setField(settlementService, "orderPaymentBridge", mockBridge);

        Order order = new Order();
        order.setId(2001);
        order.setOrder_no("ORD-SETTLE-001");
        order.setSett_amount(30.0);
        order.setDiscount_amount(0.0);
        order.setService_fee(0.0);
        order.setShop_id(1);

        PaymentNinefoldService.ResolvedNinefold ninefold = new PaymentNinefoldService.ResolvedNinefold();
        ninefold.enabled = false;
        ninefold.payRate = 1.0;
        ninefold.zone = ZoneId.of("Asia/Shanghai");
        when(mockNinefoldService.resolve(1)).thenReturn(ninefold);
        when(mockRoutingService.route(any(PaymentRoutingContext.class))).thenReturn("small_amount");
        when(mockOrderService.updateById(order)).thenReturn(true);
        when(mockDetailService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());

        R r = settlementService.settle(order, null, null, false);
        assertEquals(0, r.get("code"));
        assertEquals("small_amount", order.getMerchantId(), "order.merchantId 应同步为 routedMerchantKey");
        assertEquals("small_amount", order.getMerchant_key(), "order.merchant_key 应同步为 routedMerchantKey");
    }
}
