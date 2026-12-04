package com.lanf.payment.channel.wechat;

import com.lanf.payment.config.ResolvedWechatMerchant;
import com.lanf.payment.service.PaymentMerchantConfigService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WechatMerchantKeyStoreTest {
    @Test
    void preservesArbitraryMerchantKeyInsteadOfCollapsingToDefault() {
        PaymentMerchantConfigService configs = mock(PaymentMerchantConfigService.class);
        ResolvedWechatMerchant cfg = new ResolvedWechatMerchant();
        cfg.merchantKey = "delivery"; cfg.legacyMerchantId = "1"; cfg.dbConfigId = 9L;
        cfg.dbCredentialVersion = 4; cfg.dbShopId = 7;
        when(configs.resolveWechat(7, "delivery")).thenReturn(cfg);

        WechatMerchantKeyStore store = new WechatMerchantKeyStore();
        ReflectionTestUtils.setField(store, "paymentMerchantConfigService", configs);
        ReflectionTestUtils.setField(store, "platformPublicKeyLoader", mock(WechatPlatformPublicKeyLoader.class));

        WechatMerchantKeyStore.ResolvedMerchant resolved = store.resolveForPay(7, "delivery", null);

        assertEquals("delivery", resolved.merchantKey);
        assertEquals(9L, resolved.dbConfigId);
        assertEquals(4, resolved.dbConfigVersion);
    }

    @Test
    void rejectsBoundCredentialOwnedByAnotherShop() {
        PaymentMerchantConfigService configs = mock(PaymentMerchantConfigService.class);
        ResolvedWechatMerchant cfg = new ResolvedWechatMerchant();
        cfg.merchantKey = "default"; cfg.legacyMerchantId = "1"; cfg.dbConfigId = 9L;
        cfg.dbCredentialVersion = 4; cfg.dbShopId = 8;
        when(configs.resolveWechatBound(9L, 4)).thenReturn(cfg);

        WechatMerchantKeyStore store = new WechatMerchantKeyStore();
        ReflectionTestUtils.setField(store, "paymentMerchantConfigService", configs);
        ReflectionTestUtils.setField(store, "platformPublicKeyLoader", mock(WechatPlatformPublicKeyLoader.class));

        assertNull(store.resolveBound(9L, 4, 7));
    }

    @Test
    void resolveForPay_withLegacySmallAmount_mapsToSmallAmountAndLegacy2() {
        PaymentMerchantConfigService configs = mock(PaymentMerchantConfigService.class);
        ResolvedWechatMerchant cfg = new ResolvedWechatMerchant();
        cfg.merchantKey = "small_amount"; cfg.legacyMerchantId = "2"; cfg.dbConfigId = 11L;
        cfg.dbCredentialVersion = 2; cfg.dbShopId = 7;
        when(configs.resolveWechat(7, "small_amount")).thenReturn(cfg);

        WechatMerchantKeyStore store = new WechatMerchantKeyStore();
        ReflectionTestUtils.setField(store, "paymentMerchantConfigService", configs);
        ReflectionTestUtils.setField(store, "platformPublicKeyLoader", mock(WechatPlatformPublicKeyLoader.class));

        WechatMerchantKeyStore.ResolvedMerchant resolved = store.resolveForPay(7, "small_amount", null);

        assertEquals("small_amount", resolved.merchantKey);
        assertEquals("2", resolved.legacyMerchantId);
        assertEquals(11L, resolved.dbConfigId);
    }

    @Test
    void resolveForPay_withLegacy2_mapsToSmallAmountAndLegacy2() {
        PaymentMerchantConfigService configs = mock(PaymentMerchantConfigService.class);
        ResolvedWechatMerchant cfg = new ResolvedWechatMerchant();
        cfg.merchantKey = "small_amount"; cfg.legacyMerchantId = "2"; cfg.dbConfigId = 12L;
        cfg.dbCredentialVersion = 3; cfg.dbShopId = 7;
        when(configs.resolveWechat(7, "small_amount")).thenReturn(cfg);

        WechatMerchantKeyStore store = new WechatMerchantKeyStore();
        ReflectionTestUtils.setField(store, "paymentMerchantConfigService", configs);
        ReflectionTestUtils.setField(store, "platformPublicKeyLoader", mock(WechatPlatformPublicKeyLoader.class));

        WechatMerchantKeyStore.ResolvedMerchant resolved = store.resolveForPay(7, "2", null);

        assertEquals("small_amount", resolved.merchantKey);
        assertEquals("2", resolved.legacyMerchantId);
    }
}
