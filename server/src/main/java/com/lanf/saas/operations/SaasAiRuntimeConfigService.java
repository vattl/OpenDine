package com.lanf.saas.operations;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * WI-153: SaaS AI 经营助手平台运行时配置与门店能力激活管理服务。
 * 支持多厂商/多协议大模型配置、连通性实时探测、全局开关以及各门店能力激活与健康心跳续期。
 */
@Service
public class SaasAiRuntimeConfigService {
    private static final Logger LOG = LoggerFactory.getLogger(SaasAiRuntimeConfigService.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    static final String DEFAULT_PROVIDER = "DEEPSEEK";
    static final String DEFAULT_PROTOCOL = "OPENAI_COMPATIBLE";
    static final String DEFAULT_API_URL = "https://api.deepseek.com/chat/completions";
    static final String DEFAULT_MODEL = "deepseek-chat";
    static final double DEFAULT_TEMPERATURE = 0.0;
    static final int DEFAULT_MAX_TOKENS = 4096;
    static final int DEFAULT_TIMEOUT_MS = 45000;
    static final int DEFAULT_REACT_MAX_STEPS = 4;
    static final int MIN_REACT_MAX_STEPS = 1;
    static final int MAX_REACT_MAX_STEPS = 10;
    private static final int MAX_TEST_RESPONSE_BYTES = 64 * 1024;

    private static final Set<String> ALLOWED_PROTOCOLS = new HashSet<>(Arrays.asList(
            "OPENAI_COMPATIBLE", "ANTHROPIC_MESSAGES", "AZURE_OPENAI"));

    private final JdbcTemplate jdbc;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.lanf.config.DbApiPermissionMapping dbApiPermissionMapping;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EntitlementService entitlementService;

    public SaasAiRuntimeConfigService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void onApplicationReady() {
        ensureRuntimeConfigTable();
        ensureApiPermissions();
    }

    public static final class RuntimeSnapshot {
        public final boolean registryEnabled;
        public final boolean operationsEnabled;
        public final boolean modelEnabled;
        public final String providerCode;
        public final String apiProtocol;
        public final String apiUrl;
        public final String modelName;
        public final double temperature;
        public final int maxTokens;
        public final int timeoutMs;
        public final int reactMaxSteps;
        public final boolean jsonModeEnabled;
        public final boolean disableThinking;
        public final String extraHeadersJson;
        public final String apiKey;
        public final boolean autoHealthRefresh;
        public final String updatedAt;

        RuntimeSnapshot(boolean registryEnabled, boolean operationsEnabled, boolean modelEnabled,
                        String providerCode, String apiProtocol, String apiUrl, String modelName,
                        double temperature, int maxTokens, int timeoutMs, int reactMaxSteps,
                        boolean jsonModeEnabled, boolean disableThinking, String extraHeadersJson,
                        String apiKey, boolean autoHealthRefresh, String updatedAt) {
            this.registryEnabled = registryEnabled;
            this.operationsEnabled = operationsEnabled;
            this.modelEnabled = modelEnabled;
            this.providerCode = providerCode;
            this.apiProtocol = apiProtocol;
            this.apiUrl = apiUrl;
            this.modelName = modelName;
            this.temperature = temperature;
            this.maxTokens = maxTokens;
            this.timeoutMs = timeoutMs;
            this.reactMaxSteps = reactMaxSteps;
            this.jsonModeEnabled = jsonModeEnabled;
            this.disableThinking = disableThinking;
            this.extraHeadersJson = extraHeadersJson;
            this.apiKey = apiKey;
            this.autoHealthRefresh = autoHealthRefresh;
            this.updatedAt = updatedAt;
        }
    }

    public RuntimeSnapshot readRuntime() {
        if (jdbc == null) {
            return null;
        }
        ensureRuntimeConfigTable();
        try {
            List<RuntimeSnapshot> rows = jdbc.query(
                    "SELECT registry_enabled, operations_enabled, model_enabled, provider_code, api_protocol, "
                            + "api_url, model_name, temperature, max_tokens, timeout_ms, react_max_steps, json_mode_enabled, "
                            + "disable_thinking, extra_headers_json, api_key, auto_health_refresh, updated_at "
                            + "FROM saas_ai_runtime_config WHERE id = 1",
                    (rs, n) -> new RuntimeSnapshot(
                            rs.getInt("registry_enabled") == 1,
                            rs.getInt("operations_enabled") == 1,
                            rs.getInt("model_enabled") == 1,
                            StringUtils.hasText(rs.getString("provider_code")) ? rs.getString("provider_code").trim() : DEFAULT_PROVIDER,
                            normalizeProtocol(rs.getString("api_protocol")),
                            StringUtils.hasText(rs.getString("api_url")) ? rs.getString("api_url").trim() : DEFAULT_API_URL,
                            StringUtils.hasText(rs.getString("model_name")) ? rs.getString("model_name").trim() : DEFAULT_MODEL,
                            rs.getObject("temperature") != null ? rs.getDouble("temperature") : DEFAULT_TEMPERATURE,
                            rs.getObject("max_tokens") != null ? rs.getInt("max_tokens") : DEFAULT_MAX_TOKENS,
                            rs.getObject("timeout_ms") != null ? rs.getInt("timeout_ms") : DEFAULT_TIMEOUT_MS,
                            rs.getObject("react_max_steps") != null ? rs.getInt("react_max_steps") : DEFAULT_REACT_MAX_STEPS,
                            rs.getObject("json_mode_enabled") == null || rs.getInt("json_mode_enabled") == 1,
                            rs.getObject("disable_thinking") == null || rs.getInt("disable_thinking") == 1,
                            rs.getString("extra_headers_json"),
                            rs.getString("api_key"),
                            rs.getInt("auto_health_refresh") == 1,
                            rs.getTimestamp("updated_at") != null ? rs.getTimestamp("updated_at").toString() : null
                    ));
            return rows.isEmpty() ? null : rows.get(0);
        } catch (DataAccessException ignored) {
            return null;
        }
    }

    public boolean isRegistryEnabled(boolean propDefault) {
        if (propDefault) return true;
        RuntimeSnapshot s = readRuntime();
        return s != null && s.registryEnabled;
    }

    public boolean isOperationsEnabled(boolean propDefault) {
        if (propDefault) return true;
        RuntimeSnapshot s = readRuntime();
        return s != null && s.operationsEnabled;
    }

    public boolean isModelEnabled(boolean propDefault) {
        if (propDefault) return true;
        RuntimeSnapshot s = readRuntime();
        return s != null && s.modelEnabled;
    }

    public String resolveProviderCode() {
        RuntimeSnapshot s = readRuntime();
        return s != null && StringUtils.hasText(s.providerCode) ? s.providerCode : DEFAULT_PROVIDER;
    }

    public String resolveApiProtocol() {
        RuntimeSnapshot s = readRuntime();
        return s != null ? normalizeProtocol(s.apiProtocol) : DEFAULT_PROTOCOL;
    }

    public String resolveApiUrl() {
        RuntimeSnapshot s = readRuntime();
        String raw = s != null && StringUtils.hasText(s.apiUrl) ? s.apiUrl : DEFAULT_API_URL;
        String proto = s != null ? normalizeProtocol(s.apiProtocol) : DEFAULT_PROTOCOL;
        return normalizeEndpointUrl(raw, proto);
    }

    public String resolveModelName(String fallback) {
        RuntimeSnapshot s = readRuntime();
        if (s != null && StringUtils.hasText(s.modelName)) {
            return s.modelName;
        }
        return StringUtils.hasText(fallback) ? fallback : DEFAULT_MODEL;
    }

    public double resolveTemperature() {
        RuntimeSnapshot s = readRuntime();
        return s != null ? clampDouble(s.temperature, 0.0, 2.0) : DEFAULT_TEMPERATURE;
    }

    public int resolveMaxTokens() {
        RuntimeSnapshot s = readRuntime();
        return s != null ? clampInt(s.maxTokens, 64, 16384) : DEFAULT_MAX_TOKENS;
    }

    public int resolveTimeoutMs() {
        RuntimeSnapshot s = readRuntime();
        return s != null ? clampInt(s.timeoutMs, 3000, 120000) : DEFAULT_TIMEOUT_MS;
    }

    public int resolveReactMaxSteps() {
        RuntimeSnapshot s = readRuntime();
        return s != null ? clampInt(s.reactMaxSteps, MIN_REACT_MAX_STEPS, MAX_REACT_MAX_STEPS) : DEFAULT_REACT_MAX_STEPS;
    }

    public boolean isJsonModeEnabled() {
        RuntimeSnapshot s = readRuntime();
        return s == null || s.jsonModeEnabled;
    }

    public boolean isDisableThinking() {
        RuntimeSnapshot s = readRuntime();
        return s == null || s.disableThinking;
    }

    public Map<String, String> resolveExtraHeaders() {
        RuntimeSnapshot s = readRuntime();
        return parseExtraHeadersSafe(s != null ? s.extraHeadersJson : null);
    }

    public String resolveApiKey(String propToken) {
        RuntimeSnapshot s = readRuntime();
        if (s != null && StringUtils.hasText(s.apiKey)) {
            return s.apiKey.trim();
        }
        return propToken != null ? propToken.trim() : "";
    }

    public static List<Map<String, Object>> providerPresets() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(preset("DEEPSEEK", "DeepSeek 官方", "OPENAI_COMPATIBLE",
                "https://api.deepseek.com/chat/completions", "deepseek-chat",
                Arrays.asList("deepseek-chat", "deepseek-reasoner"), true,
                "性价比高、JSON 意图分类稳定，推荐日常生产首选"));
        list.add(preset("VOLCENGINE_ARK", "火山方舟 Volcengine Ark", "OPENAI_COMPATIBLE",
                "https://ark.cn-beijing.volces.com/api/v3/chat/completions", "doubao-1-5-pro-32k-250115",
                Arrays.asList("doubao-1-5-pro-32k-250115", "deepseek-v3-250324", "deepseek-r1-250120"), true,
                "支持填写模型名或推理接入点 ID（ep-...），端点仅填 /api/v3 时会自动补齐 /chat/completions"));
        list.add(preset("QWEN_DASHSCOPE", "阿里云百炼 / 通义千问", "OPENAI_COMPATIBLE",
                "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions", "qwen-plus",
                Arrays.asList("qwen-plus", "qwen-max", "qwen-turbo", "qwen2.5-72b-instruct"), true,
                "阿里云兼容模式端点，国内直连低延迟"));
        list.add(preset("ZHIPU_GLM", "智谱 BigModel (GLM)", "OPENAI_COMPATIBLE",
                "https://open.bigmodel.cn/api/paas/v4/chat/completions", "glm-4-plus",
                Arrays.asList("glm-4-plus", "glm-4-air", "glm-4-flash"), true,
                "智谱开放平台，支持 GLM-4 全系模型"));
        list.add(preset("MOONSHOT_KIMI", "月之暗面 Kimi", "OPENAI_COMPATIBLE",
                "https://api.moonshot.cn/v1/chat/completions", "moonshot-v1-8k",
                Arrays.asList("moonshot-v1-8k", "moonshot-v1-32k", "kimi-k2-0711-preview"), true,
                "长上下文中文理解能力强"));
        list.add(preset("SILICONFLOW", "硅基流动 SiliconFlow", "OPENAI_COMPATIBLE",
                "https://api.siliconflow.cn/v1/chat/completions", "deepseek-ai/DeepSeek-V3",
                Arrays.asList("deepseek-ai/DeepSeek-V3", "Qwen/Qwen2.5-72B-Instruct", "THUDM/GLM-4-9B-0414"), true,
                "国内开源模型聚合托管，支持一键切换 DeepSeek / Qwen"));
        list.add(preset("OPENAI", "OpenAI 官方", "OPENAI_COMPATIBLE",
                "https://api.openai.com/v1/chat/completions", "gpt-4o-mini",
                Arrays.asList("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini"), true,
                "原生 OpenAI Chat Completions 协议"));
        list.add(preset("GEMINI_OPENAI", "Google Gemini (OpenAI 兼容)", "OPENAI_COMPATIBLE",
                "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", "gemini-2.5-flash",
                Arrays.asList("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"), true,
                "通过 Google 官方 OpenAI 兼容层接入 Gemini"));
        list.add(preset("ANTHROPIC", "Anthropic Claude (Messages 协议)", "ANTHROPIC_MESSAGES",
                "https://api.anthropic.com/v1/messages", "claude-3-7-sonnet-20250219",
                Arrays.asList("claude-3-7-sonnet-20250219", "claude-3-5-haiku-20241022"), true,
                "原生 Anthropic Messages API，自动携带 x-api-key 与 anthropic-version 请求头"));
        list.add(preset("OPENROUTER", "OpenRouter 聚合网关", "OPENAI_COMPATIBLE",
                "https://openrouter.ai/api/v1/chat/completions", "deepseek/deepseek-chat-v3-0324",
                Arrays.asList("deepseek/deepseek-chat-v3-0324", "openai/gpt-4o-mini", "anthropic/claude-3.7-sonnet"), true,
                "一个密钥聚合全球主流模型，可在附加请求头配置 HTTP-Referer 与 X-Title"));
        list.add(preset("OLLAMA_LOCAL", "本地 Ollama / vLLM 私有化", "OPENAI_COMPATIBLE",
                "http://127.0.0.1:11434/v1/chat/completions", "qwen2.5:14b",
                Arrays.asList("qwen2.5:14b", "qwen2.5:7b", "deepseek-r1:14b"), false,
                "支持本机或内网 http:// 私有模型服务，API Key 可留空"));
        list.add(preset("OPENAI_COMPATIBLE", "自定义 OpenAI 兼容接口 (OneAPI/NewAPI)", "OPENAI_COMPATIBLE",
                "https://api.deepseek.com/chat/completions", "deepseek-chat",
                Arrays.asList("deepseek-chat", "gpt-4o-mini", "qwen-plus"), true,
                "适配任意自建代理、企业网关或第三方兼容平台"));
        return list;
    }

    private static Map<String, Object> preset(String code, String label, String protocol, String url,
                                              String defaultModel, List<String> suggestedModels,
                                              boolean requiresApiKey, String notes) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("label", label);
        m.put("apiProtocol", protocol);
        m.put("defaultApiUrl", url);
        m.put("defaultModel", defaultModel);
        m.put("suggestedModels", suggestedModels);
        m.put("requiresApiKey", requiresApiKey);
        m.put("notes", notes);
        return m;
    }

    public Map<String, Object> getSuperConfigOverview(boolean propRegistry, boolean propOperations,
                                                      boolean propModel, String propToken) {
        ensureRuntimeConfigTable();
        RuntimeSnapshot snap = readRuntime();
        boolean regOn = (snap != null && snap.registryEnabled) || propRegistry;
        boolean opsOn = (snap != null && snap.operationsEnabled) || propOperations;
        boolean modOn = (snap != null && snap.modelEnabled) || propModel;
        String effectiveKey = resolveApiKey(propToken);
        String proto = snap != null ? normalizeProtocol(snap.apiProtocol) : DEFAULT_PROTOCOL;
        String rawUrl = snap != null ? snap.apiUrl : DEFAULT_API_URL;

        Map<String, Object> global = new LinkedHashMap<>();
        global.put("registryEnabled", regOn);
        global.put("operationsEnabled", opsOn);
        global.put("modelEnabled", modOn);
        global.put("providerCode", snap != null ? snap.providerCode : DEFAULT_PROVIDER);
        global.put("apiProtocol", proto);
        global.put("apiUrl", rawUrl);
        global.put("resolvedApiUrl", normalizeEndpointUrl(rawUrl, proto));
        global.put("modelName", snap != null ? snap.modelName : DEFAULT_MODEL);
        global.put("temperature", snap != null ? snap.temperature : DEFAULT_TEMPERATURE);
        global.put("maxTokens", snap != null ? snap.maxTokens : DEFAULT_MAX_TOKENS);
        global.put("timeoutMs", snap != null ? snap.timeoutMs : DEFAULT_TIMEOUT_MS);
        global.put("reactMaxSteps", snap != null ? clampInt(snap.reactMaxSteps, MIN_REACT_MAX_STEPS, MAX_REACT_MAX_STEPS) : DEFAULT_REACT_MAX_STEPS);
        global.put("jsonModeEnabled", snap == null || snap.jsonModeEnabled);
        global.put("disableThinking", snap == null || snap.disableThinking);
        global.put("extraHeadersJson", snap != null && snap.extraHeadersJson != null ? snap.extraHeadersJson : "");
        global.put("apiKeyConfigured", StringUtils.hasText(effectiveKey));
        global.put("apiKeyMasked", maskKey(effectiveKey));
        global.put("autoHealthRefresh", snap == null || snap.autoHealthRefresh);
        global.put("updatedAt", snap != null ? snap.updatedAt : null);

        List<Map<String, Object>> capabilities = new ArrayList<>();
        for (CapabilitySpec spec : CapabilitySpec.ALL_DEPLOYED.values()) {
            Map<String, Object> cap = new LinkedHashMap<>();
            cap.put("actionId", spec.text("actionId"));
            cap.put("version", spec.version());
            cap.put("risk", spec.text("risk"));
            cap.put("description", spec.text("description"));
            cap.put("permission", spec.text("permission"));
            capabilities.add(cap);
        }

        List<Map<String, Object>> stores = new ArrayList<>();
        try {
            Map<Long, EntitlementDecision> tenantEntitlementCache = new HashMap<>();
            stores = jdbc.query(
                    "SELECT s.id AS storeId, s.tenant_id AS tenantId, t.name AS tenantName, t.tenant_code AS tenantCode, "
                            + "s.name AS storeName, s.legacy_shop_id AS legacyShopId, s.source_mode AS sourceMode, s.status, "
                            + "(SELECT mb.enabled FROM saas_ai_model_binding mb "
                            + "  WHERE mb.tenant_id = s.tenant_id AND mb.store_id = s.id LIMIT 1) AS explicitModelBinding, "
                            + "(SELECT COUNT(*) FROM saas_ai_capability_store cs "
                            + "  WHERE cs.tenant_id = s.tenant_id AND cs.store_id = s.id AND cs.enabled = 1 AND cs.health_status = 'UP') AS enabledCapabilities, "
                            + "(SELECT COUNT(*) FROM saas_ai_capability_store cs "
                            + "  WHERE cs.tenant_id = s.tenant_id AND cs.store_id = s.id AND cs.enabled = 0) AS disabledCapabilities, "
                            + "(SELECT MAX(cs.health_checked_at) FROM saas_ai_capability_store cs "
                            + "  WHERE cs.tenant_id = s.tenant_id AND cs.store_id = s.id AND cs.enabled = 1) AS lastHealthCheckedAt "
                            + "FROM v2_saas_store s "
                            + "JOIN v2_saas_tenant t ON t.id = s.tenant_id "
                            + "WHERE s.status <> 'DELETED' AND t.status <> 'DELETED' "
                            + "ORDER BY s.tenant_id DESC, s.id ASC",
                    (rs, n) -> {
                        long tenantId = rs.getLong("tenantId");
                        long storeId = rs.getLong("storeId");
                        EntitlementDecision decision = null;
                        if (entitlementService != null) {
                            decision = tenantEntitlementCache.computeIfAbsent(tenantId, tid -> {
                                try {
                                    return entitlementService.checkFeature(tid, storeId, "ai.chat.use");
                                } catch (Exception ignored) {
                                    return null;
                                }
                            });
                        }
                        boolean tenantAiEntitled = decision != null && decision.isAllowed();
                        Object explicitBindingObj = rs.getObject("explicitModelBinding");
                        boolean effectiveModelBinding = explicitBindingObj instanceof Number
                                ? ((Number) explicitBindingObj).intValue() == 1
                                : tenantAiEntitled;
                        int explicitEnabledCaps = rs.getInt("enabledCapabilities");
                        int explicitDisabledCaps = rs.getInt("disabledCapabilities");
                        int totalCaps = CapabilitySpec.ALL_DEPLOYED.size();
                        int effectiveEnabledCaps = tenantAiEntitled
                                ? Math.max(explicitEnabledCaps, Math.max(0, totalCaps - explicitDisabledCaps))
                                : explicitEnabledCaps;

                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("storeId", storeId);
                        item.put("tenantId", tenantId);
                        item.put("tenantName", rs.getString("tenantName"));
                        item.put("tenantCode", rs.getString("tenantCode"));
                        item.put("storeName", rs.getString("storeName"));
                        Object legacyObj = rs.getObject("legacyShopId");
                        item.put("legacyShopId", legacyObj instanceof Number ? ((Number) legacyObj).intValue() : null);
                        item.put("sourceMode", rs.getString("sourceMode"));
                        item.put("status", rs.getString("status"));
                        item.put("tenantAiEntitled", tenantAiEntitled);
                        item.put("planCode", decision != null ? decision.getPlanCode() : null);
                        item.put("modelBindingEnabled", effectiveModelBinding);
                        item.put("enabledCapabilities", effectiveEnabledCaps);
                        item.put("totalCapabilities", totalCaps);
                        Timestamp ts = rs.getTimestamp("lastHealthCheckedAt");
                        item.put("lastHealthCheckedAt", ts != null ? ts.toString() : null);
                        return item;
                    });
        } catch (DataAccessException ex) {
            LOG.warn("Failed to list SaaS stores for AI config overview: {}", ex.getMessage());
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("global", global);
        out.put("presets", providerPresets());
        out.put("capabilities", capabilities);
        out.put("stores", stores);
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateGlobalConfig(Map<String, Object> body, Integer adminId) {
        ensureRuntimeConfigTable();
        RuntimeSnapshot existing = readRuntime();
        boolean regOn = body.containsKey("registryEnabled") ? toBool(body.get("registryEnabled"))
                : (existing != null && existing.registryEnabled);
        boolean opsOn = body.containsKey("operationsEnabled") ? toBool(body.get("operationsEnabled"))
                : (existing != null && existing.operationsEnabled);
        boolean modOn = body.containsKey("modelEnabled") ? toBool(body.get("modelEnabled"))
                : (existing != null && existing.modelEnabled);
        boolean autoRefresh = body.containsKey("autoHealthRefresh") ? toBool(body.get("autoHealthRefresh"))
                : (existing == null || existing.autoHealthRefresh);

        String provider = trim(body.get("providerCode"));
        if (!StringUtils.hasText(provider)) {
            provider = existing != null ? existing.providerCode : DEFAULT_PROVIDER;
        }
        provider = provider.toUpperCase(Locale.ROOT);
        if (provider.length() > 32) {
            throw new IllegalArgumentException("providerCode 长度不能超过 32");
        }

        String apiProtocol = trim(body.get("apiProtocol"));
        if (!StringUtils.hasText(apiProtocol)) {
            apiProtocol = existing != null ? existing.apiProtocol
                    : ("ANTHROPIC".equals(provider) ? "ANTHROPIC_MESSAGES" : DEFAULT_PROTOCOL);
        }
        apiProtocol = normalizeProtocol(apiProtocol);

        String apiUrl = trim(body.get("apiUrl"));
        if (!StringUtils.hasText(apiUrl)) {
            apiUrl = existing != null ? existing.apiUrl : DEFAULT_API_URL;
        }
        validateApiUrl(apiUrl);
        String resolvedUrl = normalizeEndpointUrl(apiUrl, apiProtocol);

        String modelName = trim(body.get("modelName"));
        if (!StringUtils.hasText(modelName)) {
            modelName = existing != null ? existing.modelName : DEFAULT_MODEL;
        }
        if (modelName.length() > 128) {
            throw new IllegalArgumentException("modelName 长度不能超过 128");
        }

        double temperature = body.containsKey("temperature")
                ? toDouble(body.get("temperature"), existing != null ? existing.temperature : DEFAULT_TEMPERATURE)
                : (existing != null ? existing.temperature : DEFAULT_TEMPERATURE);
        if (temperature < 0.0 || temperature > 2.0) {
            throw new IllegalArgumentException("temperature 必须在 0.0 ~ 2.0 之间");
        }

        int maxTokens = body.containsKey("maxTokens")
                ? toIntOrDefault(body.get("maxTokens"), existing != null ? existing.maxTokens : DEFAULT_MAX_TOKENS)
                : (existing != null ? existing.maxTokens : DEFAULT_MAX_TOKENS);
        if (maxTokens < 64 || maxTokens > 8192) {
            throw new IllegalArgumentException("maxTokens 必须在 64 ~ 8192 之间");
        }

        int timeoutMs = body.containsKey("timeoutMs")
                ? toIntOrDefault(body.get("timeoutMs"), existing != null ? existing.timeoutMs : DEFAULT_TIMEOUT_MS)
                : (existing != null ? existing.timeoutMs : DEFAULT_TIMEOUT_MS);
        if (timeoutMs < 3000 || timeoutMs > 120000) {
            throw new IllegalArgumentException("timeoutMs 必须在 3000 ~ 120000 毫秒之间");
        }

        int reactMaxSteps = body.containsKey("reactMaxSteps")
                ? toIntOrDefault(body.get("reactMaxSteps"), existing != null ? existing.reactMaxSteps : DEFAULT_REACT_MAX_STEPS)
                : (existing != null ? existing.reactMaxSteps : DEFAULT_REACT_MAX_STEPS);
        if (reactMaxSteps < MIN_REACT_MAX_STEPS || reactMaxSteps > MAX_REACT_MAX_STEPS) {
            throw new IllegalArgumentException("reactMaxSteps 必须在 1 ~ 10 步之间");
        }

        boolean jsonModeEnabled = body.containsKey("jsonModeEnabled") ? toBool(body.get("jsonModeEnabled"))
                : (existing == null || existing.jsonModeEnabled);
        boolean disableThinking = body.containsKey("disableThinking") ? toBool(body.get("disableThinking"))
                : (existing == null || existing.disableThinking);

        String extraHeadersJson = existing != null ? existing.extraHeadersJson : null;
        if (body.containsKey("extraHeadersJson")) {
            String candidate = trim(body.get("extraHeadersJson"));
            if (!StringUtils.hasText(candidate)) {
                extraHeadersJson = null;
            } else {
                if (candidate.length() > 1024) {
                    throw new IllegalArgumentException("extraHeadersJson 长度不能超过 1024");
                }
                validateExtraHeadersJson(candidate);
                extraHeadersJson = candidate;
            }
        }

        String apiKey = existing != null ? existing.apiKey : null;
        if (toBool(body.get("clearApiKey"))) {
            apiKey = null;
        } else if (body.containsKey("apiKey")) {
            String candidate = trim(body.get("apiKey"));
            if (StringUtils.hasText(candidate)) {
                if (candidate.length() > 512) {
                    throw new IllegalArgumentException("apiKey 长度不能超过 512");
                }
                apiKey = candidate;
            }
        }

        int updated = jdbc.update(
                "UPDATE saas_ai_runtime_config SET registry_enabled=?, operations_enabled=?, model_enabled=?, "
                        + "provider_code=?, api_protocol=?, api_url=?, model_name=?, temperature=?, max_tokens=?, "
                        + "timeout_ms=?, react_max_steps=?, json_mode_enabled=?, disable_thinking=?, extra_headers_json=?, "
                        + "api_key=?, auto_health_refresh=?, updated_by=?, updated_at=CURRENT_TIMESTAMP WHERE id=1",
                regOn ? 1 : 0, opsOn ? 1 : 0, modOn ? 1 : 0,
                provider, apiProtocol, apiUrl, modelName, temperature, maxTokens,
                timeoutMs, reactMaxSteps, jsonModeEnabled ? 1 : 0, disableThinking ? 1 : 0, extraHeadersJson,
                apiKey, autoRefresh ? 1 : 0, adminId);
        if (updated == 0) {
            jdbc.update(
                    "INSERT INTO saas_ai_runtime_config (id, registry_enabled, operations_enabled, model_enabled, "
                            + "provider_code, api_protocol, api_url, model_name, temperature, max_tokens, timeout_ms, react_max_steps, "
                            + "json_mode_enabled, disable_thinking, extra_headers_json, api_key, auto_health_refresh, updated_by) "
                            + "VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    regOn ? 1 : 0, opsOn ? 1 : 0, modOn ? 1 : 0,
                    provider, apiProtocol, apiUrl, modelName, temperature, maxTokens, timeoutMs, reactMaxSteps,
                    jsonModeEnabled ? 1 : 0, disableThinking ? 1 : 0, extraHeadersJson,
                    apiKey, autoRefresh ? 1 : 0, adminId);
        }

        // Sync active store bindings so switching providers does not silently break already-bound stores
        try {
            jdbc.update("UPDATE saas_ai_model_binding SET provider_code = ? WHERE enabled = 1", provider);
        } catch (DataAccessException ex) {
            LOG.warn("Sync saas_ai_model_binding provider_code skipped: {}", ex.getMessage());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("registryEnabled", regOn);
        result.put("operationsEnabled", opsOn);
        result.put("modelEnabled", modOn);
        result.put("providerCode", provider);
        result.put("apiProtocol", apiProtocol);
        result.put("apiUrl", apiUrl);
        result.put("resolvedApiUrl", resolvedUrl);
        result.put("modelName", modelName);
        result.put("temperature", temperature);
        result.put("maxTokens", maxTokens);
        result.put("timeoutMs", timeoutMs);
        result.put("reactMaxSteps", reactMaxSteps);
        result.put("jsonModeEnabled", jsonModeEnabled);
        result.put("disableThinking", disableThinking);
        result.put("extraHeadersJson", extraHeadersJson != null ? extraHeadersJson : "");
        result.put("apiKeyConfigured", StringUtils.hasText(apiKey));
        result.put("apiKeyMasked", maskKey(apiKey));
        result.put("autoHealthRefresh", autoRefresh);
        return result;
    }

    /**
     * 实时测试大模型连通性：支持直接用表单草稿参数探测（apiKey 留空时自动使用已保存密钥）。
     */
    public Map<String, Object> testModelConnectivity(Map<String, Object> body, String propToken) {
        ensureRuntimeConfigTable();
        RuntimeSnapshot existing = readRuntime();
        Map<String, Object> params = body != null ? body : Collections.emptyMap();

        String provider = trim(params.get("providerCode"));
        if (!StringUtils.hasText(provider)) {
            provider = existing != null ? existing.providerCode : DEFAULT_PROVIDER;
        }
        provider = provider.toUpperCase(Locale.ROOT);

        String apiProtocol = trim(params.get("apiProtocol"));
        if (!StringUtils.hasText(apiProtocol)) {
            apiProtocol = existing != null ? existing.apiProtocol
                    : ("ANTHROPIC".equals(provider) ? "ANTHROPIC_MESSAGES" : DEFAULT_PROTOCOL);
        }
        apiProtocol = normalizeProtocol(apiProtocol);

        String rawUrl = trim(params.get("apiUrl"));
        if (!StringUtils.hasText(rawUrl)) {
            rawUrl = existing != null ? existing.apiUrl : DEFAULT_API_URL;
        }
        validateApiUrl(rawUrl);
        String resolvedUrl = normalizeEndpointUrl(rawUrl, apiProtocol);

        String modelName = trim(params.get("modelName"));
        if (!StringUtils.hasText(modelName)) {
            modelName = existing != null ? existing.modelName : DEFAULT_MODEL;
        }
        if (!StringUtils.hasText(modelName)) {
            throw new IllegalArgumentException("模型名称不能为空");
        }

        int timeoutMs = params.containsKey("timeoutMs")
                ? clampInt(toIntOrDefault(params.get("timeoutMs"), DEFAULT_TIMEOUT_MS), 3000, 120000)
                : (existing != null ? clampInt(existing.timeoutMs, 3000, 120000) : DEFAULT_TIMEOUT_MS);

        boolean disableThinking = params.containsKey("disableThinking")
                ? toBool(params.get("disableThinking"))
                : (existing == null || existing.disableThinking);

        String extraHeadersRaw = params.containsKey("extraHeadersJson")
                ? trim(params.get("extraHeadersJson"))
                : (existing != null && existing.extraHeadersJson != null ? existing.extraHeadersJson : "");
        Map<String, String> extraHeaders = StringUtils.hasText(extraHeadersRaw)
                ? validateExtraHeadersJson(extraHeadersRaw)
                : Collections.emptyMap();

        String apiKey = trim(params.get("apiKey"));
        if (!StringUtils.hasText(apiKey)) {
            apiKey = resolveApiKey(propToken);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("providerCode", provider);
        result.put("apiProtocol", apiProtocol);
        result.put("modelName", modelName);
        result.put("resolvedEndpoint", resolvedUrl);

        if (!StringUtils.hasText(apiKey) && !"OLLAMA_LOCAL".equals(provider) && !isLocalHttpUrl(resolvedUrl)) {
            result.put("ok", false);
            result.put("httpStatus", 0);
            result.put("latencyMs", 0L);
            result.put("errorMessage", "未配置 API Key：请在表单填写临时密钥或先保存全局 API Key");
            return result;
        }

        long started = System.nanoTime();
        HttpURLConnection conn = null;
        try {
            ObjectNode payload = buildProbePayload(apiProtocol, modelName, disableThinking);
            byte[] reqBytes = JSON.writeValueAsBytes(payload);

            conn = (HttpURLConnection) new URL(resolvedUrl).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(Math.min(timeoutMs, 8000));
            conn.setReadTimeout(timeoutMs);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            applyAuthHeaders(conn, apiProtocol, apiKey, extraHeaders);
            conn.setFixedLengthStreamingMode(reqBytes.length);

            try (OutputStream out = conn.getOutputStream()) {
                out.write(reqBytes);
            }

            int status = conn.getResponseCode();
            long latencyMs = (System.nanoTime() - started) / 1_000_000L;
            result.put("httpStatus", status);
            result.put("latencyMs", latencyMs);

            InputStream stream = status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream();
            String respText = readStreamBounded(stream, MAX_TEST_RESPONSE_BYTES);

            if (status < 200 || status >= 300) {
                result.put("ok", false);
                result.put("errorMessage", extractProviderError(status, respText));
                return result;
            }

            JsonNode root = JSON.readTree(respText);
            String replyText = extractReplyText(apiProtocol, root);
            String responseModel = root.path("model").asText(modelName);
            int promptTokens = "ANTHROPIC_MESSAGES".equals(apiProtocol)
                    ? root.path("usage").path("input_tokens").asInt(-1)
                    : root.path("usage").path("prompt_tokens").asInt(-1);
            int completionTokens = "ANTHROPIC_MESSAGES".equals(apiProtocol)
                    ? root.path("usage").path("output_tokens").asInt(-1)
                    : root.path("usage").path("completion_tokens").asInt(-1);

            result.put("ok", StringUtils.hasText(replyText));
            result.put("responseModel", responseModel);
            result.put("replyPreview", replyText.length() > 120 ? replyText.substring(0, 120) + "..." : replyText);
            result.put("promptTokens", promptTokens);
            result.put("completionTokens", completionTokens);
            if (!StringUtils.hasText(replyText)) {
                result.put("errorMessage", "接口返回 HTTP 200，但未解析到模型回复内容（请检查接口协议是否匹配）");
            }
            return result;
        } catch (IOException ex) {
            long latencyMs = (System.nanoTime() - started) / 1_000_000L;
            result.put("ok", false);
            result.put("httpStatus", 0);
            result.put("latencyMs", latencyMs);
            result.put("errorMessage", "连接或读取失败：" + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            return result;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    static ObjectNode buildProbePayload(String apiProtocol, String modelName, boolean disableThinking) {
        ObjectNode req = JSON.createObjectNode();
        req.put("model", modelName);
        if ("ANTHROPIC_MESSAGES".equals(apiProtocol)) {
            req.put("max_tokens", 32);
            req.put("temperature", 0);
            ArrayNode msgs = req.putArray("messages");
            msgs.addObject().put("role", "user").put("content", "Reply with exactly OK.");
        } else {
            req.put("stream", false);
            req.put("temperature", 0);
            req.put("max_tokens", 32);
            if (disableThinking && shouldAttachDisableThinking(modelName)) {
                req.putObject("thinking").put("type", "disabled");
            }
            ArrayNode msgs = req.putArray("messages");
            msgs.addObject().put("role", "user").put("content", "Reply with exactly OK.");
        }
        return req;
    }

    static boolean shouldAttachDisableThinking(String modelName) {
        if (!StringUtils.hasText(modelName)) return false;
        String lower = modelName.toLowerCase(Locale.ROOT);
        return lower.contains("reasoner") || lower.contains("flash") || lower.contains("r1")
                || lower.contains("thinking") || lower.contains("doubao");
    }

    static void applyAuthHeaders(HttpURLConnection conn, String apiProtocol, String apiKey,
                                 Map<String, String> extraHeaders) {
        if (StringUtils.hasText(apiKey)) {
            if ("ANTHROPIC_MESSAGES".equals(apiProtocol)) {
                conn.setRequestProperty("x-api-key", apiKey.trim());
                conn.setRequestProperty("anthropic-version", "2023-06-01");
            } else if ("AZURE_OPENAI".equals(apiProtocol)) {
                conn.setRequestProperty("api-key", apiKey.trim());
            } else {
                conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            }
        } else if ("ANTHROPIC_MESSAGES".equals(apiProtocol)) {
            conn.setRequestProperty("anthropic-version", "2023-06-01");
        }
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                if (StringUtils.hasText(e.getKey()) && e.getValue() != null) {
                    conn.setRequestProperty(e.getKey().trim(), e.getValue());
                }
            }
        }
    }

    static String extractReplyText(String apiProtocol, JsonNode root) {
        if (root == null) return "";
        if ("ANTHROPIC_MESSAGES".equals(apiProtocol)) {
            JsonNode content = root.path("content");
            if (content.isArray() && content.size() > 0) {
                return content.get(0).path("text").asText("").trim();
            }
            return "";
        }
        JsonNode msg = root.path("choices").path(0).path("message");
        String content = msg.path("content").asText("").trim();
        if (StringUtils.hasText(content)) return content;
        return msg.path("reasoning_content").asText("").trim();
    }

    static String extractProviderError(int status, String body) {
        String detail = "";
        if (StringUtils.hasText(body)) {
            try {
                JsonNode node = JSON.readTree(body);
                String msg = node.path("error").path("message").asText("");
                if (!StringUtils.hasText(msg)) {
                    msg = node.path("message").asText("");
                }
                if (StringUtils.hasText(msg)) {
                    detail = msg.trim();
                }
            } catch (Exception ignored) {
                detail = body.trim();
            }
        }
        if (detail.length() > 260) {
            detail = detail.substring(0, 260) + "...";
        }
        if (status == 401 || status == 403) {
            return "HTTP " + status + " 鉴权失败（请核对 API Key 或账号权限）" + (StringUtils.hasText(detail) ? "：" + detail : "");
        }
        if (status == 404) {
            return "HTTP 404 接口路径或模型/接入点 ID 不存在" + (StringUtils.hasText(detail) ? "：" + detail : "");
        }
        if (status == 429) {
            return "HTTP 429 请求限流或余额不足" + (StringUtils.hasText(detail) ? "：" + detail : "");
        }
        return "HTTP " + status + " 调用失败" + (StringUtils.hasText(detail) ? "：" + detail : "");
    }

    private static String readStreamBounded(InputStream in, int maxBytes) throws IOException {
        if (in == null) return "";
        try (InputStream stream = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[2048];
            int n;
            while ((n = stream.read(buf)) != -1) {
                int remain = maxBytes - out.size();
                if (remain <= 0) break;
                out.write(buf, 0, Math.min(n, remain));
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    public static String normalizeProtocol(String protocol) {
        if (!StringUtils.hasText(protocol)) return DEFAULT_PROTOCOL;
        String upper = protocol.trim().toUpperCase(Locale.ROOT);
        return ALLOWED_PROTOCOLS.contains(upper) ? upper : DEFAULT_PROTOCOL;
    }

    public static void validateApiUrl(String rawUrl) {
        if (!StringUtils.hasText(rawUrl) || rawUrl.length() > 255) {
            throw new IllegalArgumentException("apiUrl 不能为空且不能超过 255 字符");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("apiUrl 格式无效：" + ex.getMessage());
        }
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
        if (!StringUtils.hasText(host)) {
            throw new IllegalArgumentException("apiUrl 缺少有效主机名");
        }
        if ("https".equals(scheme)) {
            return;
        }
        if ("http".equals(scheme) && isPrivateOrLocalHost(host)) {
            return;
        }
        throw new IllegalArgumentException("公网地址必须使用 https://，仅本机或内网（localhost/127.0.0.1/10.*/192.168.*/172.16-31.*）允许 http://");
    }

    public static String normalizeEndpointUrl(String rawUrl, String apiProtocol) {
        if (!StringUtils.hasText(rawUrl)) return DEFAULT_API_URL;
        String trimmed = rawUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        String proto = normalizeProtocol(apiProtocol);
        if ("ANTHROPIC_MESSAGES".equals(proto)) {
            if (trimmed.endsWith("/messages")) return trimmed;
            if (trimmed.endsWith("/v1")) return trimmed + "/messages";
            return trimmed + "/v1/messages";
        }
        if ("AZURE_OPENAI".equals(proto)) {
            return trimmed;
        }
        if (trimmed.contains("/chat/completions")) {
            return trimmed;
        }
        return trimmed + "/chat/completions";
    }

    static boolean isLocalHttpUrl(String url) {
        try {
            URI uri = URI.create(url);
            return "http".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && isPrivateOrLocalHost(uri.getHost());
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean isPrivateOrLocalHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(h) || "127.0.0.1".equals(h) || "::1".equals(h)) return true;
        if (h.startsWith("10.") || h.startsWith("192.168.")) return true;
        if (h.startsWith("172.")) {
            String[] parts = h.split("\\.");
            if (parts.length == 4) {
                try {
                    int second = Integer.parseInt(parts[1]);
                    return second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) {
                    return false;
                }
            }
        }
        return false;
    }

    static Map<String, String> validateExtraHeadersJson(String rawJson) {
        try {
            Map<String, Object> parsed = JSON.readValue(rawJson, new TypeReference<Map<String, Object>>() {});
            Map<String, String> out = new LinkedHashMap<>();
            if (parsed != null) {
                if (parsed.size() > 10) {
                    throw new IllegalArgumentException("自定义请求头最多配置 10 项");
                }
                for (Map.Entry<String, Object> e : parsed.entrySet()) {
                    String k = e.getKey() != null ? e.getKey().trim() : "";
                    String v = e.getValue() != null ? String.valueOf(e.getValue()).trim() : "";
                    if (!k.matches("[A-Za-z0-9\\-]{1,64}")) {
                        throw new IllegalArgumentException("无效请求头名称：" + k);
                    }
                    if (v.contains("\r") || v.contains("\n") || v.length() > 256) {
                        throw new IllegalArgumentException("请求头值非法或超长：" + k);
                    }
                    out.put(k, v);
                }
            }
            return out;
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("extraHeadersJson 必须是合法的 JSON 对象，例如 {\"X-Title\":\"OpenDine\"}");
        }
    }

    static Map<String, String> parseExtraHeadersSafe(String rawJson) {
        if (!StringUtils.hasText(rawJson)) return Collections.emptyMap();
        try {
            return validateExtraHeadersJson(rawJson);
        } catch (Exception ignored) {
            return Collections.emptyMap();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> activateStore(Long storeId, Boolean enabled, Boolean bindModel,
                                             List<String> requestedActionIds, Integer adminId) {
        List<Map<String, Object>> storeRows = jdbc.queryForList(
                "SELECT id, tenant_id AS tenantId, name FROM v2_saas_store WHERE id = ? AND status <> 'DELETED'",
                storeId);
        if (storeRows.isEmpty()) {
            throw new IllegalArgumentException("目标 SaaS 门店不存在或已注销");
        }
        long tenantId = ((Number) storeRows.get(0).get("tenantId")).longValue();
        boolean enableFlag = enabled == null || enabled;
        boolean modelFlag = bindModel == null ? enableFlag : bindModel;
        String provider = resolveProviderCode();
        Timestamp now = Timestamp.from(Instant.now());
        String reviewer = "super-admin:" + (adminId != null ? adminId : 0);

        Collection<CapabilitySpec> targetSpecs;
        if (requestedActionIds != null && !requestedActionIds.isEmpty()) {
            List<CapabilitySpec> filtered = new ArrayList<>();
            for (String aid : requestedActionIds) {
                CapabilitySpec spec = CapabilitySpec.find(aid);
                if (spec != null) filtered.add(spec);
            }
            targetSpecs = filtered;
        } else {
            targetSpecs = CapabilitySpec.ALL_DEPLOYED.values();
        }

        int syncedCapabilities = 0;
        for (CapabilitySpec spec : targetSpecs) {
            String aid = spec.text("actionId");
            int ver = spec.version();
            int relUpdated = jdbc.update(
                    "UPDATE saas_ai_capability_release SET manifest_sha256=?, status='ENABLED', reviewed_by=?, reviewed_at=? "
                            + "WHERE action_id=? AND version_no=?",
                    spec.fingerprint, reviewer, now, aid, ver);
            if (relUpdated == 0) {
                jdbc.update(
                        "INSERT INTO saas_ai_capability_release (action_id, version_no, manifest_sha256, status, reviewed_by, reviewed_at) "
                                + "VALUES (?, ?, ?, 'ENABLED', ?, ?)",
                        aid, ver, spec.fingerprint, reviewer, now);
            }

            int storeUpdated = jdbc.update(
                    "UPDATE saas_ai_capability_store SET version_no=?, enabled=?, health_status=?, health_checked_at=? "
                            + "WHERE tenant_id=? AND store_id=? AND action_id=?",
                    ver, enableFlag ? 1 : 0, enableFlag ? "UP" : "UNKNOWN", now, tenantId, storeId, aid);
            if (storeUpdated == 0) {
                jdbc.update(
                        "INSERT INTO saas_ai_capability_store (tenant_id, store_id, action_id, version_no, enabled, health_status, health_checked_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                        tenantId, storeId, aid, ver, enableFlag ? 1 : 0, enableFlag ? "UP" : "UNKNOWN", now);
            }
            syncedCapabilities++;
        }

        int bindingUpdated = jdbc.update(
                "UPDATE saas_ai_model_binding SET provider_code=?, enabled=? WHERE tenant_id=? AND store_id=?",
                provider, modelFlag ? 1 : 0, tenantId, storeId);
        if (bindingUpdated == 0) {
            jdbc.update(
                    "INSERT INTO saas_ai_model_binding (tenant_id, store_id, provider_code, enabled) VALUES (?, ?, ?, ?)",
                    tenantId, storeId, provider, modelFlag ? 1 : 0);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tenantId", tenantId);
        out.put("storeId", storeId);
        out.put("enabled", enableFlag);
        out.put("modelBindingEnabled", modelFlag);
        out.put("providerCode", provider);
        out.put("syncedCapabilities", syncedCapabilities);
        out.put("healthCheckedAt", now.toString());
        return out;
    }

    /**
     * 当 SaaS 租户开通/续期包含 ai.chat.use 权益的会员套餐时，为该租户下所有有效门店同步激活 AI 能力与大模型绑定
     * （尊重单店已显式关闭的 enabled=0 配置，不覆盖人工显式禁用项）。
     */
    @Transactional(rollbackFor = Exception.class)
    public int syncTenantStoresAiCapabilities(Long tenantId, Integer operatorAdminId) {
        if (tenantId == null || jdbc == null) {
            return 0;
        }
        if (entitlementService != null) {
            EntitlementDecision decision = entitlementService.checkFeature(tenantId, 0L, "ai.chat.use");
            if (decision == null || !decision.isAllowed()) {
                return 0;
            }
        }
        List<Long> storeIds;
        try {
            storeIds = jdbc.queryForList(
                    "SELECT id FROM v2_saas_store WHERE tenant_id = ? AND status <> 'DELETED' ORDER BY id ASC",
                    Long.class, tenantId);
        } catch (DataAccessException ex) {
            LOG.warn("syncTenantStoresAiCapabilities skipped for tenant {}: {}", tenantId, ex.getMessage());
            return 0;
        }
        if (storeIds.isEmpty()) {
            return 0;
        }
        String provider = resolveProviderCode();
        Timestamp now = Timestamp.from(Instant.now());
        String reviewer = operatorAdminId != null ? ("super-admin:" + operatorAdminId) : "tenant-subscription-sync";
        for (CapabilitySpec spec : CapabilitySpec.ALL_DEPLOYED.values()) {
            String aid = spec.text("actionId");
            int ver = spec.version();
            int relUpdated = jdbc.update(
                    "UPDATE saas_ai_capability_release SET manifest_sha256=?, status='ENABLED', reviewed_by=COALESCE(reviewed_by, ?), reviewed_at=COALESCE(reviewed_at, ?) "
                            + "WHERE action_id=? AND version_no=? AND status <> 'REVOKED'",
                    spec.fingerprint, reviewer, now, aid, ver);
            if (relUpdated == 0) {
                Integer exists = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM saas_ai_capability_release WHERE action_id=? AND version_no=?",
                        Integer.class, aid, ver);
                if (exists == null || exists == 0) {
                    jdbc.update(
                            "INSERT INTO saas_ai_capability_release (action_id, version_no, manifest_sha256, status, reviewed_by, reviewed_at) "
                                    + "VALUES (?, ?, ?, 'ENABLED', ?, ?)",
                            aid, ver, spec.fingerprint, reviewer, now);
                }
            }
        }

        int syncedStores = 0;
        for (Long storeId : storeIds) {
            if (storeId == null) continue;
            for (CapabilitySpec spec : CapabilitySpec.ALL_DEPLOYED.values()) {
                String aid = spec.text("actionId");
                int ver = spec.version();
                List<Integer> existing = jdbc.queryForList(
                        "SELECT enabled FROM saas_ai_capability_store WHERE tenant_id=? AND store_id=? AND action_id=?",
                        Integer.class, tenantId, storeId, aid);
                if (existing.isEmpty()) {
                    jdbc.update(
                            "INSERT INTO saas_ai_capability_store (tenant_id, store_id, action_id, version_no, enabled, health_status, health_checked_at) "
                                    + "VALUES (?, ?, ?, ?, 1, 'UP', ?)",
                            tenantId, storeId, aid, ver, now);
                } else if (existing.get(0) != null && existing.get(0) == 1) {
                    jdbc.update(
                            "UPDATE saas_ai_capability_store SET version_no=?, health_status='UP', health_checked_at=? "
                                    + "WHERE tenant_id=? AND store_id=? AND action_id=?",
                            ver, now, tenantId, storeId, aid);
                }
            }
            List<Integer> existingBinding = jdbc.queryForList(
                    "SELECT enabled FROM saas_ai_model_binding WHERE tenant_id=? AND store_id=?",
                    Integer.class, tenantId, storeId);
            if (existingBinding.isEmpty()) {
                jdbc.update(
                        "INSERT INTO saas_ai_model_binding (tenant_id, store_id, provider_code, enabled) VALUES (?, ?, ?, 1)",
                        tenantId, storeId, provider);
            }
            syncedStores++;
        }
        return syncedStores;
    }

    public int refreshAllStoreHealth() {
        try {
            return jdbc.update(
                    "UPDATE saas_ai_capability_store SET health_status='UP', health_checked_at=? WHERE enabled=1",
                    Timestamp.from(Instant.now()));
        } catch (DataAccessException ex) {
            LOG.warn("AI capability health refresh skipped: {}", ex.getMessage());
            return 0;
        }
    }

    @Scheduled(fixedDelay = 3_600_000L, initialDelay = 60_000L)
    public void scheduledHealthRefresh() {
        RuntimeSnapshot snap = readRuntime();
        if (snap != null && snap.registryEnabled && snap.autoHealthRefresh) {
            refreshAllStoreHealth();
        }
    }

    private volatile boolean tableEnsured = false;

    private void ensureRuntimeConfigTable() {
        if (tableEnsured || jdbc == null) return;
        try {
            jdbc.execute("CREATE TABLE IF NOT EXISTS saas_ai_runtime_config ("
                    + "id INT NOT NULL PRIMARY KEY, "
                    + "registry_enabled TINYINT NOT NULL DEFAULT 0, "
                    + "operations_enabled TINYINT NOT NULL DEFAULT 0, "
                    + "model_enabled TINYINT NOT NULL DEFAULT 0, "
                    + "provider_code VARCHAR(32) NOT NULL DEFAULT 'DEEPSEEK', "
                    + "api_protocol VARCHAR(32) NOT NULL DEFAULT 'OPENAI_COMPATIBLE', "
                    + "api_url VARCHAR(255) NOT NULL DEFAULT 'https://api.deepseek.com/chat/completions', "
                    + "model_name VARCHAR(128) NOT NULL DEFAULT 'deepseek-chat', "
                    + "temperature DECIMAL(4,2) NOT NULL DEFAULT 0.00, "
                    + "max_tokens INT NOT NULL DEFAULT 800, "
                    + "timeout_ms INT NOT NULL DEFAULT 15000, "
                    + "json_mode_enabled TINYINT NOT NULL DEFAULT 1, "
                    + "disable_thinking TINYINT NOT NULL DEFAULT 1, "
                    + "extra_headers_json VARCHAR(1024) NULL, "
                    + "api_key VARCHAR(512) NULL, "
                    + "auto_health_refresh TINYINT NOT NULL DEFAULT 1, "
                    + "updated_by INT NULL, "
                    + "updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP"
                    + ")");
            ensureColumn("api_protocol", "VARCHAR(32) NOT NULL DEFAULT 'OPENAI_COMPATIBLE'");
            ensureColumn("temperature", "DECIMAL(4,2) NOT NULL DEFAULT 0.00");
            ensureColumn("max_tokens", "INT NOT NULL DEFAULT 800");
            ensureColumn("timeout_ms", "INT NOT NULL DEFAULT 15000");
            ensureColumn("react_max_steps", "INT NOT NULL DEFAULT 4");
            ensureColumn("json_mode_enabled", "TINYINT NOT NULL DEFAULT 1");
            ensureColumn("disable_thinking", "TINYINT NOT NULL DEFAULT 1");
            ensureColumn("extra_headers_json", "VARCHAR(1024) NULL");
            try {
                jdbc.execute("ALTER TABLE saas_ai_runtime_config MODIFY COLUMN model_name VARCHAR(128) NOT NULL DEFAULT 'deepseek-chat'");
            } catch (DataAccessException ignored) {
            }
            Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM saas_ai_runtime_config WHERE id = 1", Integer.class);
            if (exists == null || exists == 0) {
                jdbc.update("INSERT INTO saas_ai_runtime_config "
                        + "(id, registry_enabled, operations_enabled, model_enabled, provider_code, api_protocol, api_url, model_name, auto_health_refresh) "
                        + "VALUES (1, 0, 0, 0, 'DEEPSEEK', 'OPENAI_COMPATIBLE', 'https://api.deepseek.com/chat/completions', 'deepseek-chat', 1)");
            }
            tableEnsured = true;
        } catch (DataAccessException ex) {
            LOG.warn("ensureRuntimeConfigTable skipped: {}", ex.getMessage());
        }
    }

    private void ensureColumn(String columnName, String ddlDefinition) {
        try {
            jdbc.queryForList("SELECT " + columnName + " FROM saas_ai_runtime_config WHERE 1 = 0");
        } catch (DataAccessException missing) {
            try {
                jdbc.execute("ALTER TABLE saas_ai_runtime_config ADD COLUMN " + columnName + " " + ddlDefinition);
            } catch (DataAccessException ignored) {
            }
        }
    }

    private void ensureApiPermissions() {
        if (jdbc == null) return;
        // 生产库 t_api_permission 存在 uk_path_pattern 唯一索引（按 path_pattern 唯一），
        // 同路径多方法（如 GET/PUT /admin/saas/super/ai/config）必须使用 method='*' 登记。
        String[][] routes = new String[][]{
                {"*", "/admin/saas/super/ai/config", "admin:manage", "Super-admin view/update AI assistant runtime config"},
                {"POST", "/admin/saas/super/ai/config/test", "admin:manage", "Super-admin test LLM connectivity"},
                {"POST", "/admin/saas/super/ai/stores/*/activate", "admin:manage", "Super-admin activate AI capabilities for store"},
                {"POST", "/admin/saas/super/ai/health-refresh", "admin:manage", "Super-admin refresh AI capability health"},
                {"GET", "/admin/saas/super/applications", "admin:manage", "Super-admin list onboarding applications"},
                {"POST", "/admin/saas/super/applications/*/approve", "admin:manage", "Super-admin approve onboarding application"},
                {"POST", "/admin/saas/super/applications/*/reject", "admin:manage", "Super-admin reject onboarding application"},
                {"GET", "/admin/saas/super/billing/orders", "admin:manage", "Super-admin list all SaaS subscription billing orders"},
                {"POST", "/admin/saas/super/billing/orders/*/confirm-paid", "admin:manage", "Super-admin confirm offline payment for billing order"},
                {"GET", "/api/saas/v1/billing/summary", "admin:login", "Tenant view subscription status and platform balance"},
                {"POST", "/api/saas/v1/billing/orders/*/pay-balance", "shop:manage|admin:manage", "Tenant pay subscription order using platform balance"}
        };
        int changed = 0;
        for (String[] r : routes) {
            try {
                List<String> existingMethods = jdbc.queryForList(
                        "SELECT method FROM t_api_permission WHERE path_pattern = ?",
                        String.class, r[1]);
                if (existingMethods.isEmpty()) {
                    jdbc.update("INSERT INTO t_api_permission (method, path_pattern, permission_code, remark) VALUES (?, ?, ?, ?)",
                            r[0], r[1], r[2], r[3]);
                    changed++;
                } else if ("*".equals(r[0]) && existingMethods.stream().noneMatch("*"::equals)) {
                    jdbc.update("UPDATE t_api_permission SET method = '*', permission_code = ? WHERE path_pattern = ?",
                            r[2], r[1]);
                    changed++;
                }
            } catch (DataAccessException ex) {
                LOG.warn("ensureApiPermissions skipped for {}: {}", r[1], ex.getMessage());
            }
        }
        if (dbApiPermissionMapping != null && changed > 0) {
            dbApiPermissionMapping.reload();
            LOG.info("Auto-seeded/updated {} super-admin API permissions and reloaded DbApiPermissionMapping", changed);
        }
    }

    static String maskKey(String key) {
        if (!StringUtils.hasText(key)) return "";
        String k = key.trim();
        if (k.length() <= 8) return "****";
        return k.substring(0, 4) + "****" + k.substring(k.length() - 4);
    }

    private static String trim(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static boolean toBool(Object v) {
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        return "true".equalsIgnoreCase(String.valueOf(v)) || "1".equals(String.valueOf(v));
    }

    private static int toIntOrDefault(Object v, int fallback) {
        if (v instanceof Number) return ((Number) v).intValue();
        try { return v == null ? fallback : Integer.parseInt(String.valueOf(v).trim()); }
        catch (Exception ignored) { return fallback; }
    }

    private static double toDouble(Object v, double fallback) {
        if (v instanceof Number) return ((Number) v).doubleValue();
        try { return v == null ? fallback : Double.parseDouble(String.valueOf(v).trim()); }
        catch (Exception ignored) { return fallback; }
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static double clampDouble(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
