package com.lanf.saas.billing;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.payment.channel.wechat.WechatPayV3Crypto;
import com.lanf.payment.channel.wechat.WechatPlatformPublicKeyLoader;
import com.wechat.pay.contrib.apache.httpclient.util.PemUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestTemplate;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
@Lazy
@ConditionalOnProperty(name = {"opendine.saas.foundation.enabled", "opendine.saas.billing.wechat.enabled"},
        havingValue = "true")
class WechatSaasPayment implements SaasPaymentProvider {
    private static final String HOST = "https://api.mch.weixin.qq.com";
    static final String NOTIFY_PATH = "/saas/billing/wechat/notify";
    static final int MAX_BODY_BYTES = 65536;
    private static final String TRADES = "/v3/pay/transactions/out-trade-no/";
    private static final String REFUNDS = "/v3/refund/domestic/refunds";
    private static final DateTimeFormatter EXPIRY = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx");

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final RestTemplate http;
    private final Identity identity;
    private final String serial;
    private final PrivateKey privateKey;
    private final String platformId;
    private final PublicKey platformKey;
    private final String apiKey;
    private final String notifyUrl;
    private final Clock clock;

    @Autowired
    WechatSaasPayment(JdbcTemplate jdbc, ObjectMapper json,
                      @Value("${opendine.saas.billing.wechat.merchant-id:}") String merchantId,
                      @Value("${opendine.saas.billing.wechat.app-id:}") String appId,
                      @Value("${opendine.saas.billing.wechat.merchant-serial:}") String serial,
                      @Value("${opendine.saas.billing.wechat.private-key-path:}") String privateKeyPath,
                      @Value("${opendine.saas.billing.wechat.platform-key-id:}") String platformId,
                      @Value("${opendine.saas.billing.wechat.platform-public-key-path:}") String platformPath,
                      @Value("${opendine.saas.billing.wechat.api-v3-key:}") String apiKey,
                      @Value("${opendine.saas.billing.wechat.notify-url:}") String notifyUrl) {
        this(jdbc, json, client(), checkedIdentity(merchantId, appId), serial, privateKey(privateKeyPath),
                platformId, platformKey(platformPath), apiKey, notifyUrl, Clock.systemUTC());
    }

    WechatSaasPayment(JdbcTemplate jdbc, ObjectMapper json, RestTemplate http, Identity identity, String serial,
                      PrivateKey privateKey, String platformId, PublicKey platformKey, String apiKey,
                      String notifyUrl, Clock clock) {
        if (!serial.matches("[0-9A-Fa-f]{12,128}") || !platformId.matches("[A-Za-z0-9_]{1,128}")
                || apiKey.length() != 32 || apiKey.getBytes(StandardCharsets.UTF_8).length != 32
                || !validNotifyUrl(notifyUrl)) throw invalidConfiguration();
        this.jdbc = jdbc;
        this.json = json.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.http = http;
        this.identity = identity;
        this.serial = serial;
        this.privateKey = privateKey;
        this.platformId = platformId;
        this.platformKey = platformKey;
        this.apiKey = apiKey;
        this.notifyUrl = notifyUrl;
        this.clock = clock;
    }

    @Override
    public Identity identity() {
        int overlaps = jdbc.queryForObject("SELECT (SELECT COUNT(*) FROM t_payment_merchant_config WHERE mch_id=?)"
                        + "+(SELECT COUNT(*) FROM t_payment_merchant_config_history WHERE mch_id=?)",
                Integer.class, identity.merchant, identity.merchant);
        if (overlaps != 0) {
            throw new ApiException(503, "SAAS_PAYMENT_MERCHANT_NOT_ISOLATED", "订阅商户须独立于餐饮收款商户");
        }
        return identity;
    }

    @Override
    public String create(String tradeNo, int amountFen, Instant deadline) {
        if (!deadline.isAfter(clock.instant())) throw new Unconfirmed();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("appid", identity.app);
        body.put("mchid", identity.merchant);
        body.put("description", "OpenDine 经营分析订阅");
        body.put("out_trade_no", trade(tradeNo));
        body.put("notify_url", notifyUrl);
        body.put("time_expire", EXPIRY.format(OffsetDateTime.ofInstant(deadline, ZoneOffset.UTC)));
        body.put("amount", amounts(amountFen, false));
        return read(exchange(HttpMethod.POST, "/v3/pay/transactions/native", body)).path("code_url").textValue();
    }

    @Override
    public Payment query(String tradeNo) {
        Payment result = payment(read(exchange(HttpMethod.GET, TRADES + trade(tradeNo) + "?mchid=" + identity.merchant, null)));
        if (!tradeNo.equals(result.tradeNo)) throw new Unconfirmed();
        return result;
    }

    @Override
    public void close(String tradeNo) {
        WireReply answer = exchange(HttpMethod.POST, TRADES + trade(tradeNo) + "/close",
                Collections.singletonMap("mchid", identity.merchant));
        if (answer.status != 204 || answer.body.length != 0) throw new Unconfirmed();
    }

    @Override
    public Refund initiateRefund(String transactionId, String refundNo, int amountFen) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("transaction_id", transactionId);
        body.put("out_refund_no", refundNumber(refundNo));
        body.put("amount", amounts(amountFen, true));
        body.put("notify_url", notifyUrl);
        Refund reply = refund(read(exchange(HttpMethod.POST, REFUNDS, body)));
        if (!refundNo.equals(reply.refundNo) || !transactionId.equals(reply.transactionId)) throw new Unconfirmed();
        return reply;
    }

    @Override
    public Refund queryRefund(String refundNo) {
        Refund result = refund(read(exchange(HttpMethod.GET, REFUNDS + "/" + refundNumber(refundNo), null)));
        if (!refundNo.equals(result.refundNo)) throw new Unconfirmed();
        return result;
    }

    void processNotice(byte[] original, HttpHeaders headers, SaasBillingService service) {
        if (original.length == 0 || original.length > MAX_BODY_BYTES) throw invalidNotice();
        final JsonNode event;
        final JsonNode payload;
        try {
            String signed = verify(original, headers);
            event = parse(signed);
            if (!"encrypt-resource".equals(text(event, "resource_type"))) throw invalidNotice();
            JsonNode resource = event.path("resource");
            if (!"AEAD_AES_256_GCM".equals(text(resource, "algorithm"))) throw invalidNotice();
            payload = parse(WechatPayV3Crypto.decryptAesGcm(text(resource, "ciphertext"),
                    text(resource, "associated_data"), text(resource, "nonce"), apiKey));
        } catch (Exception invalid) {
            throw invalidNotice();
        }
        if (!identity().merchant.equals(text(payload, "mchid"))) throw invalidNotice();
        String type = text(event, "event_type");
        if ("TRANSACTION.SUCCESS".equals(type)) {
            if (!"SUCCESS".equals(text(payload, "trade_state"))) throw invalidNotice();
            service.applyPayment(payment(payload));
        } else if ("REFUND.SUCCESS".equals(type) || "REFUND.CLOSED".equals(type) || "REFUND.ABNORMAL".equals(type)) {
            service.handleRefundNotice(text(payload, "out_trade_no"), text(payload, "out_refund_no"),
                    text(payload, "mchid"), text(payload, "transaction_id"));
        } else {
            throw invalidNotice();
        }
    }

    private WireReply exchange(HttpMethod method, String path, Map<String, Object> body) {
        try {
            String raw = body == null ? "" : json.writeValueAsString(body);
            String nonce = WechatPayV3Crypto.generateNonceStr();
            String time = Long.toString(clock.instant().getEpochSecond());
            String signature = WechatPayV3Crypto.signApiRequest(method.name(), path, time, nonce, raw, privateKey);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
            headers.set("Authorization", String.format("WECHATPAY2-SHA256-RSA2048 mchid=\"%s\",nonce_str=\"%s\","
                            + "timestamp=\"%s\",signature=\"%s\",serial_no=\"%s\"",
                    identity.merchant, nonce, time, signature, serial));
            headers.set("Wechatpay-Serial", platformId);
            HttpEntity<byte[]> entity = body == null ? new HttpEntity<>(headers)
                    : new HttpEntity<>(raw.getBytes(StandardCharsets.UTF_8), headers);
            WireReply reply = http.execute(URI.create(HOST + path), method, http.httpEntityCallback(entity),
                    response -> new WireReply(response.getRawStatusCode(),
                            boundedBody(response.getBody(), MAX_BODY_BYTES), response.getHeaders()));
            if (reply == null) throw new Unconfirmed();
            String verified = verify(reply.body, reply.headers);
            if (reply.status >= 200 && reply.status < 300) return reply;
            if (reply.status == 404 && path.startsWith(TRADES)
                    && "ORDER_NOT_EXIST".equals(text(parse(verified), "code"))) throw new Unconfirmed(true);
            throw new Unconfirmed();
        } catch (Unconfirmed failure) {
            throw failure;
        } catch (Exception failure) {
            throw new Unconfirmed();
        }
    }

    private String verify(byte[] original, HttpHeaders headers) throws Exception {
        String ts = headers.getFirst("Wechatpay-Timestamp");
        String nonce = headers.getFirst("Wechatpay-Nonce");
        String signature = headers.getFirst("Wechatpay-Signature");
        if (!platformId.equals(headers.getFirst("Wechatpay-Serial")) || ts == null || !ts.matches("[0-9]{1,12}")
                || nonce == null || nonce.isEmpty() || nonce.length() > 128
                || signature == null || signature.length() > 1024) throw invalidNotice();
        long seconds = Long.parseLong(ts);
        long now = clock.instant().getEpochSecond();
        String body = new String(original, StandardCharsets.UTF_8);
        if (seconds < now - 300 || seconds > now + 300 || !Arrays.equals(original, body.getBytes(StandardCharsets.UTF_8))
                || !WechatPayV3Crypto.verifyNotifySignature(body, ts, nonce, signature, platformKey)) throw invalidNotice();
        return body;
    }

    private JsonNode read(WireReply reply) {
        try {
            return parse(new String(reply.body, StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            throw new Unconfirmed();
        }
    }

    private JsonNode parse(String body) throws IOException {
        JsonNode root = json.readTree(body);
        if (root == null || !root.isObject()) throw new IOException("Expected JSON object");
        return root;
    }

    private static Payment payment(JsonNode node) {
        JsonNode amount = node.path("amount");
        return new Payment(new Identity(text(node, "mchid"), text(node, "appid")), text(node, "out_trade_no"),
                text(node, "transaction_id"), text(node, "trade_state"), text(node, "trade_type"),
                integer(amount, "total"), text(amount, "currency"), instant(node, "success_time"));
    }

    private Refund refund(JsonNode node) {
        JsonNode amount = node.path("amount");
        // The authenticated query is made under the dedicated merchant; the refund query schema has no mchid field.
        return new Refund(identity.merchant, text(node, "out_trade_no"), text(node, "transaction_id"),
                text(node, "out_refund_no"), text(node, "refund_id"), text(node, "status"), integer(amount, "total"),
                integer(amount, "refund"), text(amount, "currency"), instant(node, "success_time"));
    }

    private static Map<String, Object> amounts(int amount, boolean refund) {
        Map<String, Object> amounts = new LinkedHashMap<>();
        amounts.put("total", amount);
        amounts.put("currency", "CNY");
        if (refund) amounts.put("refund", amount);
        return amounts;
    }

    private static String text(JsonNode node, String field) { return node.path(field).textValue(); }
    private static Integer integer(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
    }
    private static Instant instant(JsonNode node, String field) {
        String value = text(node, field);
        if (value == null) return null;
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (RuntimeException invalid) {
            throw new Unconfirmed();
        }
    }

    private static String trade(String number) {
        if (number == null || !number.matches("AS[a-f0-9]{30}")) throw new Unconfirmed();
        return number;
    }

    private static String refundNumber(String number) {
        if (number == null || !number.matches("AR[a-f0-9]{30}")) throw new Unconfirmed();
        return number;
    }

    private static Identity checkedIdentity(String merchant, String app) {
        if (!merchant.matches("[0-9]{6,32}") || !app.matches("[A-Za-z0-9_-]{2,32}")) throw invalidConfiguration();
        return new Identity(merchant, app);
    }

    private static boolean validNotifyUrl(String value) {
        try {
            URI uri = URI.create(value);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getPath().endsWith(NOTIFY_PATH);
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    private static PrivateKey privateKey(String path) {
        try (InputStream input = Files.newInputStream(Paths.get(path))) {
            return PemUtil.loadPrivateKey(new ByteArrayInputStream(boundedBody(input, 16384)));
        } catch (Exception ignored) {
            throw invalidConfiguration();
        }
    }

    private static PublicKey platformKey(String path) {
        try (InputStream input = Files.newInputStream(Paths.get(path))) {
            return WechatPlatformPublicKeyLoader.parsePemPublicKey(
                    new String(boundedBody(input, 16384), StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            throw invalidConfiguration();
        }
    }

    static byte[] boundedBody(InputStream source, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int size;
        while ((size = source.read(buffer)) != -1) {
            if (size > limit - output.size()) throw new IOException("Body exceeds size limit");
            output.write(buffer, 0, size);
        }
        return output.toByteArray();
    }

    private static RestTemplate client() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String method) throws IOException {
                super.prepareConnection(connection, method);
                connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(3000);
        RestTemplate client = new RestTemplate(factory);
        client.setErrorHandler(new ResponseErrorHandler() {
            @Override public boolean hasError(ClientHttpResponse response) { return false; }
            @Override public void handleError(ClientHttpResponse response) {}
        });
        return client;
    }

    private static ApiException invalidNotice() { return new ApiException(400, "SAAS_WECHAT_NOTICE_INVALID", "支付通知验证失败"); }
    private static IllegalStateException invalidConfiguration() { return new IllegalStateException("SaaS payment configuration is incomplete"); }

    private static final class WireReply {
        final int status;
        final byte[] body;
        final HttpHeaders headers;
        WireReply(int status, byte[] body, HttpHeaders headers) {
            this.status = status;
            this.body = body;
            this.headers = headers;
        }
    }
}
