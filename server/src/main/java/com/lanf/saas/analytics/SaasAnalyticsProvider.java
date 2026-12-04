package com.lanf.saas.analytics;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.config.MessageConstraints;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.impl.conn.DefaultManagedHttpClientConnection;
import org.apache.http.impl.conn.PoolingHttpClientConnectionManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.annotation.PreDestroy;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@Component
class SaasAnalyticsProvider {
    static final String PROMPT_VERSION = "analytics-v1";
    static final int MAX_OUTPUT_TOKENS = 384;
    private static final int INPUT_TOKENS = 8192;
    private static final int MAX_RESPONSE_BYTES = 24 * 1024;
    private static final String SYSTEM = "Use only supplied evidence. Never assert causes or generate numbers. "
            + "Return exactly {\"actions\":[{\"evidence\":\"...\",\"action\":\"...\"}]} with 1 to 3 distinct evidence codes. "
            + "Allowed pairs: NET_RECEIPTS/CHECK_SALES_MIX, AVERAGE_ORDER/REVIEW_DISCOUNTS, "
            + "REFUNDS/REVIEW_REFUND_WORKFLOW. Select only evidence present. No other fields or text.";
    private static final ObjectMapper JSON = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Map<String, String> ALLOWED_ACTIONS;
    static {
        Map<String, String> actions = new LinkedHashMap<>();
        actions.put("NET_RECEIPTS", "CHECK_SALES_MIX");
        actions.put("AVERAGE_ORDER", "REVIEW_DISCOUNTS");
        actions.put("REFUNDS", "REVIEW_REFUND_WORKFLOW");
        ALLOWED_ACTIONS = Collections.unmodifiableMap(actions);
    }

    private final String url, key, model;
    private final long inputPrice, outputPrice, budgetPerOrder;
    private final CloseableHttpClient client;
    private final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(1, task -> {
        Thread thread = new Thread(task, "saas-analytics-deadline");
        thread.setDaemon(true);
        return thread;
    });

    @Autowired
    SaasAnalyticsProvider(
            @Value("${opendine.saas.analytics.ai.url:}") String url,
            @Value("${opendine.saas.analytics.ai.key:}") String key,
            @Value("${opendine.saas.analytics.ai.model:}") String model,
            @Value("${opendine.saas.analytics.ai.input-micros-per-million:0}") String inputPrice,
            @Value("${opendine.saas.analytics.ai.output-micros-per-million:0}") String outputPrice,
            @Value("${opendine.saas.analytics.ai.budget-micros-per-order:0}") String budgetPerOrder) {
        this(url, key, model, configNumber(inputPrice), configNumber(outputPrice), configNumber(budgetPerOrder));
    }

    SaasAnalyticsProvider(String url, String key, String model, long inputPrice, long outputPrice,
                          long budgetPerOrder) {
        this.url = url;
        this.key = key;
        this.model = model;
        this.inputPrice = inputPrice;
        this.outputPrice = outputPrice;
        this.budgetPerOrder = budgetPerOrder;
        RequestConfig limits = RequestConfig.custom().setConnectTimeout(2500).setConnectionRequestTimeout(1500)
                .setSocketTimeout(7000).build();
        MessageConstraints headers = MessageConstraints.custom().setMaxHeaderCount(48).setMaxLineLength(4096).build();
        AtomicLong connectionIds = new AtomicLong();
        // Use non-logging connections so enabling Apache HTTP diagnostics cannot expose model credentials or evidence.
        PoolingHttpClientConnectionManager pool = new PoolingHttpClientConnectionManager((route, config) ->
                new DefaultManagedHttpClientConnection("saas-ai-" + connectionIds.incrementAndGet(),
                        config.getBufferSize(), config.getFragmentSizeHint(), null, null, headers, null, null, null, null));
        pool.setMaxTotal(16);
        pool.setDefaultMaxPerRoute(8);
        client = HttpClients.custom().setDefaultRequestConfig(limits).setConnectionManager(pool)
                .disableAutomaticRetries().disableRedirectHandling().disableCookieManagement().disableContentCompression().build();
        deadlines.setRemoveOnCancelPolicy(true);
    }

    private static long configNumber(String input) {
        try {
            return Long.parseLong(input.trim());
        } catch (NumberFormatException invalidConfiguration) {
            return 0;
        }
    }

    @PreDestroy
    void close() throws IOException {
        deadlines.shutdownNow();
        client.close();
    }

    Quote quote(int entitledMaxTokens) {
        URI endpoint;
        try {
            endpoint = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw unavailable();
        }
        if (!"https".equalsIgnoreCase(endpoint.getScheme()) || endpoint.getHost() == null
                || endpoint.getUserInfo() != null || endpoint.getRawFragment() != null || endpoint.getRawQuery() != null
                || !endpoint.getPath().endsWith("/chat/completions")
                || key.trim().isEmpty() || key.chars().anyMatch(Character::isISOControl)
                || !model.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}")
                || inputPrice <= 0 || outputPrice <= 0 || budgetPerOrder <= 0 || entitledMaxTokens <= 0) {
            throw unavailable();
        }
        int outputTokens = Math.min(MAX_OUTPUT_TOKENS, entitledMaxTokens);
        try {
            long reserve = Math.addExact(cost(inputPrice, INPUT_TOKENS), cost(outputPrice, outputTokens));
            return new Quote(endpoint, model, outputTokens, reserve, budgetPerOrder);
        } catch (ArithmeticException e) {
            throw unavailable();
        }
    }

    Reply choose(Quote quote, Map<String, List<Long>> evidence) throws IOException {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", quote.model);
        request.put("messages", Arrays.asList(message("system", SYSTEM), message("user", JSON.writeValueAsString(evidence))));
        request.put("max_tokens", quote.outputTokens);
        request.put("temperature", 0);
        request.put("response_format", Collections.singletonMap("type", "json_object"));
        String payload = JSON.writeValueAsString(request);
        if (payload.getBytes(StandardCharsets.UTF_8).length > 4096) throw new IOException("Analytics request too large");
        HttpPost post = new HttpPost(quote.endpoint);
        post.setHeader("Authorization", "Bearer " + key.trim());
        post.setEntity(new StringEntity(payload, ContentType.APPLICATION_JSON));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        ScheduledFuture<?> requestTimeout = deadlines.schedule(post::abort, 12, TimeUnit.SECONDS);
        try (CloseableHttpResponse response = client.execute(post)) {
            if (response.getStatusLine().getStatusCode() != 200 || response.getEntity() == null)
                throw new IOException("Analytics provider did not return a usable result");
            JsonNode body = parseJson(boundedResponse(response.getEntity().getContent(), deadline));
            JsonNode choices = body.path("choices");
            JsonNode usage = body.path("usage");
            if (!choices.isArray() || choices.size() != 1 || !"stop".equals(choices.get(0).path("finish_reason").asText())
                    || !choices.get(0).path("message").path("content").isTextual()) throw new IOException("Invalid model result");
            return new Reply(boundedCount(usage.path("prompt_tokens"), INPUT_TOKENS),
                    boundedCount(usage.path("completion_tokens"), quote.outputTokens),
                    checkedActions(choices.get(0).path("message").path("content").textValue(), evidence.keySet()));
        } finally {
            requestTimeout.cancel(false);
        }
    }

    static List<Map<String, String>> checkedActions(String json, Set<String> grounded) throws IOException {
        JsonNode top = parseJson(json.getBytes(StandardCharsets.UTF_8));
        JsonNode actions = top.path("actions");
        if (top.size() != 1 || !actions.isArray() || actions.size() < 1 || actions.size() > 3)
            throw new IOException("Invalid analytics action structure");
        List<Map<String, String>> checked = new ArrayList<>();
        Set<String> selected = new HashSet<>();
        for (JsonNode item : actions) {
            JsonNode evidenceNode = item.path("evidence");
            JsonNode actionNode = item.path("action");
            String evidence = evidenceNode.asText();
            String action = actionNode.asText();
            if (!item.isObject() || item.size() != 2 || !evidenceNode.isTextual() || !actionNode.isTextual()
                    || !grounded.contains(evidence) || !action.equals(ALLOWED_ACTIONS.get(evidence)) || !selected.add(evidence))
                throw new IOException("Analytics action lacks matching evidence");
            Map<String, String> value = new LinkedHashMap<>();
            value.put("evidence", evidence);
            value.put("action", action);
            checked.add(value);
        }
        return checked;
    }

    private static byte[] boundedResponse(InputStream stream, long deadline) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] bytes = new byte[4096];
        int count;
        while ((count = stream.read(bytes)) != -1) {
            if (output.size() + count > MAX_RESPONSE_BYTES || System.nanoTime() - deadline > 0)
                throw new IOException("Analytics response too large or slow");
            output.write(bytes, 0, count);
        }
        return output.toByteArray();
    }

    private static JsonNode parseJson(byte[] bytes) throws IOException {
        if (bytes.length > MAX_RESPONSE_BYTES) throw new IOException("Invalid analytics JSON size");
        try (JsonParser parser = JSON.getFactory().createParser(bytes)) {
            int depth = 0;
            int tokens = 0;
            JsonToken token;
            while ((token = parser.nextToken()) != null) {
                if (token.isStructStart()) depth++;
                if (token.isStructEnd()) depth--;
                if (depth > 12 || ++tokens > 200) throw new IOException("Invalid analytics JSON depth or size");
            }
        }
        JsonNode result = JSON.readTree(bytes);
        if (result == null || !result.isObject()) throw new IOException("Invalid analytics JSON");
        return result;
    }

    private static Map<String, String> message(String role, String content) {
        Map<String, String> result = new LinkedHashMap<>();
        result.put("role", role);
        result.put("content", content);
        return result;
    }

    private static long cost(long price, int tokens) {
        return BigInteger.valueOf(price).multiply(BigInteger.valueOf(tokens)).add(BigInteger.valueOf(999999))
                .divide(BigInteger.valueOf(1000000)).longValueExact();
    }

    private static int boundedCount(JsonNode value, int max) throws IOException {
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() <= 0 || value.intValue() > max)
            throw new IOException("Invalid model token usage");
        return value.intValue();
    }

    private static ApiException unavailable() {
        return new ApiException(503, "SAAS_AI_NOT_CONFIGURED", "AI 服务尚未配置模型或费用预算");
    }

    static final class Quote {
        final URI endpoint;
        final String model;
        final int outputTokens;
        final long reservedCostMicros, budgetMicros;

        Quote(URI endpoint, String model, int outputTokens, long reservedCostMicros, long budgetMicros) {
            this.endpoint = endpoint;
            this.model = model;
            this.outputTokens = outputTokens;
            this.reservedCostMicros = reservedCostMicros;
            this.budgetMicros = budgetMicros;
        }
    }

    static final class Reply {
        final int inputTokens, outputTokens;
        final List<Map<String, String>> actions;

        Reply(int inputTokens, int outputTokens, List<Map<String, String>> actions) {
            this.inputTokens = inputTokens;
            this.outputTokens = outputTokens;
            this.actions = actions;
        }
    }
}
