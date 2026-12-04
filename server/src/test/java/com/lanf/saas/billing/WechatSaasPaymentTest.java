package com.lanf.saas.billing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lanf.common.ApiException;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class WechatSaasPaymentTest {
    private static final String PLATFORM_KEY_ID = "PUB_KEY_ID_2000000001";
    private static final String SECRET = "test-only-api-v3-key-32-byte-val";
    private static final String TRADE = "AS000000000000000000000000000001";
    private static final String MCH = "1234567890";
    private final ObjectMapper json = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-21T12:00:00Z"), ZoneOffset.UTC);
    private KeyPair platform;
    private JdbcTemplate jdbc;
    private RestTemplate http;
    private WechatSaasPayment channel;

    @BeforeEach
    void setup() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        platform = generator.generateKeyPair();
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:saaswx" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE t_payment_merchant_config (mch_id VARCHAR(32))");
        jdbc.execute("CREATE TABLE t_payment_merchant_config_history (mch_id VARCHAR(32))");
        http = new RestTemplate();
        channel = new WechatSaasPayment(jdbc, json, http, new SaasPaymentProvider.Identity(MCH, "wxBilling"),
                "0123456789ABCDEF", generator.generateKeyPair().getPrivate(), PLATFORM_KEY_ID, platform.getPublic(),
                SECRET, "https://example.test/saas/billing/wechat/notify", clock);
    }

    @Test
    void signedEncryptedCallbackRejectsTamperReplayAndWrongMerchant() throws Exception {
        SaasBillingService billing = mock(SaasBillingService.class);
        byte[] body = notice(MCH);
        HttpHeaders signed = sign(body, clock.instant().getEpochSecond());
        channel.processNotice(body, signed, billing);
        ArgumentCaptor<SaasPaymentProvider.Payment> evidence = ArgumentCaptor.forClass(SaasPaymentProvider.Payment.class);
        verify(billing).applyPayment(evidence.capture());
        assertEquals(TRADE, evidence.getValue().tradeNo);
        assertEquals(Integer.valueOf(1900), evidence.getValue().total);
        assertEquals("CNY", evidence.getValue().currency);

        byte[] altered = body.clone();
        altered[altered.length - 3] ^= 1;
        assertThrows(ApiException.class, () -> channel.processNotice(altered, signed, billing));
        HttpHeaders stale = sign(body, clock.instant().minusSeconds(301).getEpochSecond());
        assertThrows(ApiException.class, () -> channel.processNotice(body, stale, billing));
        byte[] wrongMerchant = notice("9876543210");
        HttpHeaders wrong = sign(wrongMerchant, clock.instant().getEpochSecond());
        assertThrows(ApiException.class, () -> channel.processNotice(wrongMerchant, wrong, billing));
        verifyNoMoreInteractions(billing);
    }

    @Test
    void verifiesOriginalQueryResponseAndRejectsAnotherOrder() throws Exception {
        MockRestServiceServer server = MockRestServiceServer.bindTo(http).build();
        String query = "https://api.mch.weixin.qq.com/v3/pay/transactions/out-trade-no/" + TRADE + "?mchid=" + MCH;
        byte[] wrong = json.writeValueAsBytes(payment(MCH).put("out_trade_no", "AS000000000000000000000000000002"));
        byte[] right = json.writeValueAsBytes(payment(MCH));
        server.expect(requestTo(query)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(wrong, MediaType.APPLICATION_JSON).headers(sign(wrong, clock.instant().getEpochSecond())));
        server.expect(requestTo(query)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(right, MediaType.APPLICATION_JSON).headers(sign(right, clock.instant().getEpochSecond())));
        assertThrows(SaasPaymentProvider.Unconfirmed.class, () -> channel.query(TRADE));
        assertEquals("900001", channel.query(TRADE).transactionId);
        server.verify();
    }

    @Test
    void refusesKnownPosMerchantIncludingRetainedCredentials() {
        assertEquals(MCH, channel.identity().merchant);
        jdbc.update("INSERT INTO t_payment_merchant_config_history VALUES (?)", MCH);
        assertEquals("SAAS_PAYMENT_MERCHANT_NOT_ISOLATED",
                assertThrows(ApiException.class, channel::identity).getErrorCode());
    }

    private ObjectNode payment(String merchant) {
        ObjectNode payment = json.createObjectNode().put("mchid", merchant).put("appid", "wxBilling")
                .put("out_trade_no", TRADE).put("transaction_id", "900001").put("trade_state", "SUCCESS")
                .put("trade_type", "NATIVE").put("success_time", "2026-11-21T12:00:00Z");
        payment.putObject("amount").put("total", 1900).put("currency", "CNY");
        return payment;
    }

    private byte[] notice(String merchant) throws Exception {
        String nonce = "0123456789ab";
        String aad = "transaction";
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "AES"),
                new GCMParameterSpec(128, nonce.getBytes(StandardCharsets.UTF_8)));
        cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
        String encrypted = Base64.getEncoder().encodeToString(cipher.doFinal(json.writeValueAsBytes(payment(merchant))));
        ObjectNode data = json.createObjectNode().put("event_type", "TRANSACTION.SUCCESS").put("resource_type", "encrypt-resource");
        data.putObject("resource").put("algorithm", "AEAD_AES_256_GCM").put("nonce", nonce)
                .put("associated_data", aad).put("ciphertext", encrypted);
        return json.writeValueAsBytes(data);
    }

    private HttpHeaders sign(byte[] body, long seconds) throws Exception {
        String nonce = "wx_test";
        Signature rsa = Signature.getInstance("SHA256withRSA");
        rsa.initSign(platform.getPrivate());
        rsa.update((seconds + "\n" + nonce + "\n").getBytes(StandardCharsets.UTF_8));
        rsa.update(body);
        rsa.update((byte) '\n');
        HttpHeaders headers = new HttpHeaders();
        headers.set("Wechatpay-Serial", PLATFORM_KEY_ID);
        headers.set("Wechatpay-Timestamp", String.valueOf(seconds));
        headers.set("Wechatpay-Nonce", nonce);
        headers.set("Wechatpay-Signature", Base64.getEncoder().encodeToString(rsa.sign()));
        return headers;
    }
}
