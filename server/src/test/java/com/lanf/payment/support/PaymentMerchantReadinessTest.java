package com.lanf.payment.support;

import com.lanf.payment.entity.PaymentMerchantConfigEntity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentMerchantReadinessTest {

    @Test
    void missingFields_shouldListEveryRequiredWechatCredentialWhenMerchantDoesNotExist() {
        List<String> missing = PaymentMerchantReadiness.missingFields(null);

        assertEquals(Arrays.asList(
                "enabled",
                "appId",
                "mchId",
                "notifyUrl",
                "serialNo",
                "platformPubKeyId",
                "platformPubKeyRef",
                "privateKeyRef",
                "apiV3Key"), missing);
    }

    @Test
    void missingFields_shouldBeEmptyForCompleteEnabledWechatMerchant() {
        PaymentMerchantConfigEntity row = new PaymentMerchantConfigEntity();
        row.setEnabled(1);
        row.setApp_id("wx-app-id");
        row.setMch_id("1900000109");
        row.setNotify_url("https://example.com/order/pay/notify");
        row.setSerial_no("ABC123");
        row.setPlatform_pub_key_id("PUB_KEY_ID_011");
        row.setPlatform_pub_key_ref("classpath:wechatpay_pub.pem");
        row.setPrivate_key_ref("classpath:apiclient_key.pem");
        row.setApi_v3_key_enc("encrypted-value");

        assertTrue(PaymentMerchantReadiness.missingFields(row).isEmpty());
    }

    @Test
    void missingFields_shouldCheckAlipayChannelWhenSpecified() {
        List<String> missing = PaymentMerchantReadiness.missingFields(null, "alipay");
        assertEquals(Arrays.asList(
                "enabled",
                "appId",
                "privateKeyRef",
                "alipayAppCertRef",
                "alipayPublicCertRef",
                "alipayRootCertRef"), missing);

        PaymentMerchantConfigEntity row = new PaymentMerchantConfigEntity();
        row.setEnabled(1);
        row.setChannel("alipay");
        row.setApp_id("20210001");
        row.setPrivate_key_ref("classpath:alipay_app_key.pem");
        row.setAlipay_app_cert_ref("classpath:appCertPublicKey.crt");
        row.setAlipay_public_cert_ref("classpath:alipayCertPublicKey_RSA2.crt");
        row.setAlipay_root_cert_ref("classpath:alipayRootCert.crt");

        assertTrue(PaymentMerchantReadiness.missingFields(row).isEmpty());
    }
}
