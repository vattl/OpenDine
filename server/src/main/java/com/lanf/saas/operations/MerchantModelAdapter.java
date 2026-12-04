package com.lanf.saas.operations;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.service.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.net.ssl.HttpsURLConnection;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

@Service
public class MerchantModelAdapter {
    private static final Logger LOG = LoggerFactory.getLogger(MerchantModelAdapter.class);
    static final ObjectMapper JSON = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final String PROVIDER = "DEEPSEEK";
    private static final String PROTOCOL = "OPENAI_COMPATIBLE";
    private static final String MODEL = "deepseek-chat";
    // The verified operator secret belongs only to this exact TLS destination unless configured by super-admin.
    private static final String ENDPOINT = "https://api.deepseek.com/chat/completions";
    private static final int MAX_RESPONSE_BYTES = 32 * 1024;
    private static final int PROVIDER_MAX_RESPONSE_BYTES = 256 * 1024;
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final String token;
    private final Semaphore slots = new Semaphore(24);

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SaasAiRuntimeConfigService runtimeConfigService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EntitlementService entitlementService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AgentSkillRegistry agentSkillRegistry;

    public MerchantModelAdapter(JdbcTemplate jdbc, @Value("${opendine.v21.model.enabled:false}") boolean enabled,
                                @Value("${opendine.v21.model.deepseek-token:}") String token) {
        this.jdbc = jdbc;
        this.enabled = enabled;
        this.token = token;
    }

    private boolean isModelEnabled() {
        return runtimeConfigService != null ? runtimeConfigService.isModelEnabled(enabled) : enabled;
    }

    private String effectiveToken() {
        return runtimeConfigService != null ? runtimeConfigService.resolveApiKey(token) : (token != null ? token.trim() : "");
    }

    private String effectiveProvider() {
        return runtimeConfigService != null ? runtimeConfigService.resolveProviderCode() : PROVIDER;
    }

    private String effectiveProtocol() {
        return runtimeConfigService != null ? runtimeConfigService.resolveApiProtocol() : PROTOCOL;
    }

    private String effectiveModel() {
        return runtimeConfigService != null ? runtimeConfigService.resolveModelName(MODEL) : MODEL;
    }

    private String effectiveEndpoint() {
        return runtimeConfigService != null ? runtimeConfigService.resolveApiUrl() : ENDPOINT;
    }

    private double effectiveTemperature() {
        return runtimeConfigService != null ? runtimeConfigService.resolveTemperature() : 0.0;
    }

    private int effectiveMaxTokens() {
        int raw = runtimeConfigService != null ? runtimeConfigService.resolveMaxTokens() : 4096;
        return Math.max(raw, 3200);
    }

    private int effectiveTimeoutMs() {
        int raw = runtimeConfigService != null ? runtimeConfigService.resolveTimeoutMs() : 45000;
        return Math.max(raw, 35000);
    }

    private boolean effectiveJsonMode() {
        return runtimeConfigService == null || runtimeConfigService.isJsonModeEnabled();
    }

    private boolean effectiveDisableThinking() {
        return runtimeConfigService == null || runtimeConfigService.isDisableThinking();
    }

    private Map<String, String> effectiveExtraHeaders() {
        return runtimeConfigService != null ? runtimeConfigService.resolveExtraHeaders() : Collections.emptyMap();
    }

    boolean configured(TenantContext ctx) {
        CapabilityRegistry.requireScope(ctx);
        String key = effectiveToken();
        String provider = effectiveProvider();
        String endpoint = effectiveEndpoint();
        boolean allowKeyless = "OLLAMA_LOCAL".equals(provider) || SaasAiRuntimeConfigService.isLocalHttpUrl(endpoint);
        if (!isModelEnabled() || (!allowKeyless && key.isEmpty())) return false;
        if (runtimeConfigService == null) {
            Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM saas_ai_model_binding WHERE tenant_id=? "
                            + "AND store_id=? AND provider_code=? AND enabled=1", Integer.class,
                    ctx.getTenantId(), ctx.getSaasStoreId(), provider);
            return count != null && count >= 1;
        }
        List<Integer> explicitBindings = jdbc.queryForList(
                "SELECT enabled FROM saas_ai_model_binding WHERE tenant_id=? AND store_id=? LIMIT 1",
                Integer.class, ctx.getTenantId(), ctx.getSaasStoreId());
        if (!explicitBindings.isEmpty() && explicitBindings.get(0) != null) {
            return explicitBindings.get(0) == 1;
        }
        if (entitlementService != null) {
            EntitlementDecision decision = entitlementService.checkFeature(
                    ctx.getTenantId(), ctx.getSaasStoreId(), "ai.chat.use");
            return decision != null && decision.isAllowed();
        }
        return false;
    }

    JsonNode plan(TenantContext ctx, String text, List<ObjectNode> tools, String traceId) throws IOException {
        return plan(ctx, text, tools, traceId, null, Collections.emptyList(), 1, 1);
    }

    JsonNode plan(TenantContext ctx, String text, List<ObjectNode> tools, String traceId, JsonNode previous) throws IOException {
        return plan(ctx, text, tools, traceId, previous, Collections.emptyList(), 1, 1);
    }

    JsonNode plan(TenantContext ctx, String text, List<ObjectNode> tools, String traceId, JsonNode previous,
                  List<ObjectNode> observations, int step, int maxSteps) throws IOException {
        return plan(ctx, text, tools, traceId, previous, observations, step, maxSteps, Collections.emptyList());
    }

    JsonNode plan(TenantContext ctx, String text, List<ObjectNode> tools, String traceId, JsonNode previous,
                  List<ObjectNode> observations, int step, int maxSteps, List<String[]> recentTurns) throws IOException {
        return plan(ctx, text, tools, traceId, previous, observations, step, maxSteps, recentTurns, null);
    }

    JsonNode plan(TenantContext ctx, String text, List<ObjectNode> tools, String traceId, JsonNode previous,
                  List<ObjectNode> observations, int step, int maxSteps, List<String[]> recentTurns,
                  String preloadedSkillGuidance) throws IOException {
        MerchantInputPolicy.requireShareable(text);
        if (tools.isEmpty() || !configured(ctx) || !acquireSlot()) throw new IOException("Model unavailable");
        long started = System.nanoTime();
        int promptTokens = -1;
        int completionTokens = -1;
        String outcome = "UNAVAILABLE";
        String activeModel = effectiveModel();
        String activeProvider = effectiveProvider();
        String activeProtocol = effectiveProtocol();
        try {
            String systemPrompt = buildPlanningSystemPrompt(ctx, tools, step, maxSteps,
                    agentSkillRegistry != null ? agentSkillRegistry.buildCompactCatalogHint() : "");
            ObjectNode state = ConversationContext.allowedState(tools, previous);
            String statePrompt = null;
            if (state != null) {
                String compact = JSON.writeValueAsString(state);
                statePrompt = "前轮业务候选：" + compact;
            }
            String skillPrompt = null;
            if (preloadedSkillGuidance != null && !preloadedSkillGuidance.trim().isEmpty()) {
                skillPrompt = "【系统已自动为您检索并加载匹配的专家经营技能，请直接严格遵循以下方法论规划数据查询与经营方案，无需重复加载同名技能的核心章节】\n"
                        + preloadedSkillGuidance.trim();
            }
            String obsPrompt = null;
            if (observations != null && !observations.isEmpty()) {
                String obsJson = JSON.writeValueAsString(observations);
                if (obsJson.length() > 24000) {
                    obsJson = obsJson.substring(0, 24000) + "...(truncated)";
                }
                obsPrompt = "已执行只读步骤与当前单一门店真实观测结果（严禁篡改其中数字或混入其他门店）：" + obsJson;
            }
            String effectiveUserText = buildEffectiveUserTurn(text, recentTurns);

            ObjectNode request = JSON.createObjectNode();
            request.put("model", activeModel);
            if ("ANTHROPIC_MESSAGES".equals(activeProtocol)) {
                request.put("max_tokens", effectiveMaxTokens());
                request.put("temperature", effectiveTemperature());
                StringBuilder sys = new StringBuilder(systemPrompt);
                if (skillPrompt != null) sys.append("\n").append(skillPrompt);
                if (statePrompt != null) sys.append("\n").append(statePrompt);
                if (obsPrompt != null) sys.append("\n").append(obsPrompt);
                request.put("system", sys.toString());
                ArrayNode messages = request.putArray("messages");
                appendRecentTurns(messages, recentTurns);
                messages.addObject().put("role", "user").put("content", effectiveUserText);
            } else {
                request.put("stream", false);
                request.put("temperature", effectiveTemperature());
                request.put("max_tokens", effectiveMaxTokens());
                if (effectiveDisableThinking() && SaasAiRuntimeConfigService.shouldAttachDisableThinking(activeModel)) {
                    request.putObject("thinking").put("type", "disabled");
                }
                if (effectiveJsonMode()) {
                    request.putObject("response_format").put("type", "json_object");
                }
                ArrayNode messages = request.putArray("messages");
                messages.addObject().put("role", "system").put("content", systemPrompt);
                if (skillPrompt != null) {
                    messages.addObject().put("role", "system").put("content", skillPrompt);
                }
                if (statePrompt != null) {
                    messages.addObject().put("role", "system").put("content", statePrompt);
                }
                if (obsPrompt != null) {
                    messages.addObject().put("role", "system").put("content", obsPrompt);
                }
                appendRecentTurns(messages, recentTurns);
                messages.addObject().put("role", "user").put("content", effectiveUserText);
            }

            JsonNode result = post(request, activeProtocol);
            String rawContent;
            String finishReason = "";
            if ("ANTHROPIC_MESSAGES".equals(activeProtocol)) {
                rawContent = SaasAiRuntimeConfigService.extractReplyText(activeProtocol, result);
                promptTokens = result.path("usage").path("input_tokens").asInt(-1);
                completionTokens = result.path("usage").path("output_tokens").asInt(-1);
                finishReason = result.path("stop_reason").asText("");
                if (rawContent.isEmpty()) throw new IOException("Invalid response");
            } else {
                JsonNode choice = result.path("choices").path(0);
                finishReason = choice.path("finish_reason").asText("");
                if (!choice.path("message").path("content").isTextual()) throw new IOException("Invalid response");
                if (!finishReason.isEmpty()
                        && !"stop".equalsIgnoreCase(finishReason)
                        && !"end_turn".equalsIgnoreCase(finishReason)
                        && !"length".equalsIgnoreCase(finishReason)) {
                    throw new IOException("Invalid finish_reason: " + finishReason);
                }
                promptTokens = result.path("usage").path("prompt_tokens").asInt(-1);
                completionTokens = result.path("usage").path("completion_tokens").asInt(-1);
                rawContent = choice.path("message").get("content").textValue();
            }
            JsonNode plan = parseFlexiblePlanJson(rawContent, "length".equalsIgnoreCase(finishReason));
            outcome = "RECEIVED";
            return plan;
        } finally {
            slots.release();
            LOG.info("merchant_model trace={} tenant={} store={} provider={} protocol={} model={} outcome={} latencyMs={} promptTokens={} completionTokens={}",
                    traceId, ctx.getTenantId(), ctx.getSaasStoreId(), activeProvider, activeProtocol, activeModel, outcome,
                    Duration.ofNanos(System.nanoTime() - started).toMillis(), promptTokens, completionTokens);
        }
    }

    private boolean acquireSlot() {
        try {
            return slots.tryAcquire(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String buildEffectiveUserTurn(String text, List<String[]> recentTurns) {
        if (text == null || recentTurns == null || recentTurns.isEmpty()) {
            return text;
        }
        String trimmed = text.trim();
        if (trimmed.length() <= 24) {
            return trimmed + "\n（系统提示：这是同一多轮会话中针对上一轮助手回复的直接承接/确认/追问，请结合上方对话历史立即推进对应工具调用或生成提案，切勿当作新对话反问「您想处理什么」。）";
        }
        return text;
    }

    private static void appendRecentTurns(ArrayNode messages, List<String[]> recentTurns) {
        appendRecentTurns(messages, recentTurns, true);
    }

    private static void appendRecentTurns(ArrayNode messages, List<String[]> recentTurns, boolean wrapJsonEnvelope) {
        if (recentTurns == null || recentTurns.isEmpty()) return;
        for (String[] turn : recentTurns) {
            if (turn == null || turn.length < 2) continue;
            if (turn[0] != null && !turn[0].isEmpty()) {
                messages.addObject().put("role", "user").put("content", turn[0]);
            }
            if (turn[1] != null && !turn[1].isEmpty()) {
                String cleanHistory = sanitizeUserFacingReply(turn[1]);
                if (wrapJsonEnvelope) {
                    messages.addObject().put("role", "assistant").put("content",
                            "{\"status\":\"ANSWER\",\"reply\":" + JSON.valueToTree(cleanHistory).toString() + "}");
                } else {
                    messages.addObject().put("role", "assistant").put("content", cleanHistory);
                }
            }
        }
    }

    private static JsonNode parseFlexiblePlanJson(String rawContent, boolean wasTruncated) throws IOException {
        String cleaned = stripMarkdownJsonFence(rawContent);
        if (cleaned.isEmpty()) throw new IOException("Empty model content");
        try {
            return JSON.readTree(cleaned);
        } catch (Exception firstErr) {
            // 尝试提取最外层 {...} JSON 对象
            int firstBrace = cleaned.indexOf('{');
            int lastBrace = cleaned.lastIndexOf('}');
            if (firstBrace >= 0 && lastBrace > firstBrace) {
                try {
                    return JSON.readTree(cleaned.substring(firstBrace, lastBrace + 1));
                } catch (Exception ignored) {
                }
            }
            // 若因 max_tokens (finish_reason=length) 在书写 ANSWER reply 时被截断，自动恢复已生成的文本内容
            int replyIdx = cleaned.indexOf("\"reply\"");
            if (replyIdx >= 0 && (cleaned.contains("\"ANSWER\"") || wasTruncated)) {
                int colon = cleaned.indexOf(':', replyIdx + 7);
                int quoteStart = colon >= 0 ? cleaned.indexOf('"', colon + 1) : -1;
                if (quoteStart >= 0 && quoteStart + 1 < cleaned.length()) {
                    String partial = cleaned.substring(quoteStart + 1)
                            .replaceAll("[\"}\\s]+$", "")
                            .replace("\\n", "\n")
                            .replace("\\t", "\t")
                            .replace("\\\"", "\"")
                            .trim();
                    if (!partial.isEmpty()) {
                        return JSON.createObjectNode().put("status", "ANSWER").put("reply", partial);
                    }
                }
            }
            // 若模型直接输出了自然语言 Markdown 文本（未包裹 JSON），且不含未闭合的工具调用结构，直接包装为 ANSWER
            if (!cleaned.startsWith("{") && cleaned.length() >= 4) {
                return JSON.createObjectNode().put("status", "ANSWER").put("reply", cleaned);
            }
            throw new IOException("Unparseable model output", firstErr);
        }
    }

    private static String buildPlanningSystemPrompt(TenantContext ctx, List<ObjectNode> tools, int step, int maxSteps,
                                                    String compactSkillCatalog) throws IOException {
        ZoneId zone;
        try {
            zone = ZoneId.of(ctx != null && ctx.getTimezone() != null && !ctx.getTimezone().trim().isEmpty()
                    ? ctx.getTimezone().trim() : "Asia/Shanghai");
        } catch (Exception ignored) {
            zone = ZoneId.of("Asia/Shanghai");
        }
        LocalDate today = LocalDate.now(zone);
        LocalDate yesterday = today.minusDays(1);
        LocalDate last7Start = today.minusDays(6);
        YearMonth thisMonth = YearMonth.from(today);
        YearMonth lastMonth = thisMonth.minusMonths(1);
        String storeIdentity = "SaaS门店ID=" + (ctx != null ? ctx.getSaasStoreId() : "-")
                + "，POS门店ID=" + (ctx != null && ctx.getLegacyShopId() != null ? ctx.getLegacyShopId() : "-");
        String reactGuidance = maxSteps > 1
                ? "【多步 ReAct 智能体推理模式（当前第 " + step + "/" + maxSteps + " 步）】\n"
                + "- 你可以自由组合多步只读工具全面采集当前单一门店数据：\n"
                + "  · 备货预算/今天买多少/怎么备货 → 优先调用 prep.forecast.read（智能备货预测+BOM耗材缺口+采购预算），并可组合 inventory.stock.read（当前原料库存与进货价）和 weather.forecast.read（实时与未来天气）！\n"
                + "  · 营业分析/趋势复盘 → report.overview.read、report.topDishes.read、daily.close.read、order.recent.read、table.live.read（实时桌台与分时段客流）。\n"
                + "  · 营销方案/会员唤醒/竞品调研 → member.summary.read（本门店储值会员池与在用优惠券）、report.topDishes.read、weather.forecast.read、map.poi.search（周边商圈/写字楼/竞品）。\n"
                + "- 只需单次只读查询即可完成时返回 {\"status\":\"SUPPORTED\",\"actionId\":\"...\",\"arguments\":{...},\"done\":true}；还需继续调用其他工具时省略 done。\n"
                + "- 当观测数据已齐备，或用户提出开放式经营策划/文案创作/管理咨询/通用问答时，直接返回 {\"status\":\"ANSWER\",\"reply\":\"完整、专业、有结构、可直接落地的中文回复\"}，充分释放全部能力，绝不轻易拒答！\n"
                + "- 写操作（非 READ 能力）只生成待人工确认提案，严禁编造 dishId/supplierId/warehouseId/materialId/金额；缺少 ID 时先调只读工具查出本门店真实 ID。\n"
                : "";
        return "你是 OpenDine 全能型单门店餐饮经营 AI 参谋长与智能体，擅长经营诊断、智能备货与采购预算、BOM成本控制、营销策划、会员运营、菜单工程、天气客流预判与周边商圈分析。必须仅返回一个合法 JSON 对象。\n"
                + "【单门店硬隔离红线（最高优先级）】当前会话严格绑定唯一门店（" + storeIdentity + "）。所有工具仅查询该单一门店数据，绝对禁止跨店获取、混合、汇总或推测其他门店数据；若用户要求查看其他门店或跨店汇总，请礼貌提示在左上角切换至目标门店后单独查询。\n"
                + "【当前门店时间上下文】今天=" + today + "（时区 " + zone + "），昨天=" + yesterday
                + "，近7天=" + last7Start + "~" + today
                + "，本月=" + thisMonth.atDay(1) + "~" + today
                + "，上月=" + lastMonth.atDay(1) + "~" + lastMonth.atEndOfMonth()
                + "，今年=" + today.getYear() + "-01-01~" + today + "。\n"
                + "【日期自动换算规则】当用户提到“今天/今日/昨天/前天/近7天/本周/本月/上个月/今年”或具体月份时，自动换算为 YYYY-MM-DD 的 fromDate/toDate/statDate；若未提日期且参数可选，直接传 {} 并返回 SUPPORTED，不要反问。\n"
                + reactGuidance
                + (maxSteps > 1 && compactSkillCatalog != null && !compactSkillCatalog.isEmpty() ? compactSkillCatalog : "")
                + "【输出格式（必须严格是合法 JSON 对象）】\n"
                + "1. 调用工具：{\"status\":\"SUPPORTED\",\"actionId\":\"...\",\"arguments\":{...}}（单步即完成时可附加 \"done\":true）\n"
                + "2. 直接回答（多步观测完成，或营销方案/备货策略/经营咨询/文案创作等无需再调工具时）：{\"status\":\"ANSWER\",\"reply\":\"详实、专业、可落地的中文回答\"}\n"
                + "   【正文排版红线】reply 正文中严禁出现代码块（```）、严禁嵌套 JSON 字符串、严禁向老板暴露英文工具名或英文参数名（如 skill.load.read、materialId、warehouseId 等）；必须使用纯中文标题（## / ###）、要点列表和标准 Markdown 表格（| 列1 | 列2 |）清晰排版！\n"
                + "3. 写操作明确但缺少必填业务参数：{\"status\":\"NEEDS_INPUT\",\"actionId\":\"...\",\"arguments\":{已知字段},\"reply\":\"用简短中文指出还需补充什么\"}\n"
                + "【事实与写入结果零虚构铁律（最高优先级）】\n"
                + "- 严禁在未收到用户明确点击确认且后端返回真实落库回执之前，向用户宣称「已配置完成」「已写入」「已更新」「已落库」「已生效」！\n"
                + "- 所有数据写入操作（含菜品 AI 配餐画像批量设置 dish.aiProfile.batchSet、采购单、费用、调价、库存调整、排班、营销草稿、支付配置）一律实行「先核查真实数据 → 调用写能力生成待确认提案 → 前端自动弹出写入说明与确认按钮 → 用户点击确认后由服务端事务落库」机制，绝不静默自动写库！\n"
                + "- 配置菜品 AI 配餐画像时，先通过 dish.aiProfile.read（默认每批 15 道，可传 offset 分页）读取真实 dishId 与菜品名称，再按 10~15 道/批（单次严禁超过 20 道）调用 dish.aiProfile.batchSet，每条尽量带上 dishName 方便老板在确认弹窗中直观核对。\n"
                + "【多轮对话衔接与短回复承接准则】\n"
                + "- 本对话支持连续多轮上下文。当用户回复简短确认、追问或指代（如「确认」「好的」「可以」「执行」「继续」「就按这个来」「第1个」「再详细点」）时，必须紧密承接上一轮助手提出的方案、待确认操作或问题，直接推进下一步（如需最新菜品ID/明细先调只读工具，如参数齐备直接调写工具生成待确认提案）。\n"
                + "- 严禁把用户的简短确认当成空白新对话而回复「收到，我在，请告诉我您想处理的具体事项」这类模板空话！\n"
                + "【核心准则】引用本门店真实营业/库存/会员数字时严禁编造或篡改；当某项明细（如部分菜品未配BOM）暂缺时，基于已查到的本门店真实销量、库存与进货价给出清晰推算逻辑与实操建议。\n"
                + "当前本门店可用工具：" + JSON.writeValueAsString(tools);
    }

    String summarizeObservations(TenantContext ctx, String userQuestion, List<ObjectNode> observations, String traceId) {
        return summarizeObservations(ctx, userQuestion, observations, traceId, null, Collections.emptyList());
    }

    String summarizeObservations(TenantContext ctx, String userQuestion, List<ObjectNode> observations,
                                 String traceId, String onDemandSkillGuidance) {
        return summarizeObservations(ctx, userQuestion, observations, traceId, onDemandSkillGuidance, Collections.emptyList());
    }

    String summarizeObservations(TenantContext ctx, String userQuestion, List<ObjectNode> observations,
                                 String traceId, String onDemandSkillGuidance, List<String[]> recentTurns) {
        if (ctx == null || userQuestion == null || observations == null || observations.isEmpty()
                || !configured(ctx) || !acquireSlot()) {
            return null;
        }
        String activeModel = effectiveModel();
        String activeProtocol = effectiveProtocol();
        try {
            String obsJson = JSON.writeValueAsString(observations);
            if (obsJson.length() > 24000) {
                obsJson = obsJson.substring(0, 24000);
            }
            String skillBlock = (onDemandSkillGuidance != null && !onDemandSkillGuidance.trim().isEmpty())
                    ? ("\n" + onDemandSkillGuidance.trim()) : "";
            String systemPrompt = "你是资深单门店餐饮经营参谋长。请严格基于下方多步工具查询到的当前单一门店（POS门店ID="
                    + ctx.getLegacyShopId() + "）、天气与周边地图真实数据回答商户问题。"
                    + "严禁跨店混用数据，严禁编造或篡改已查到的真实数字；"
                    + "【排版输出红线】直接输出面向老板阅读的纯中文专业排版正文（使用 ## / ### 分节、要点清单与标准 Markdown 表格 | 列1 | 列2 |），"
                    + "严禁包裹在 {\"status\":\"ANSWER\",\"reply\":...} 等 JSON 结构中，严禁输出任何代码块（```），严禁输出英文接口名或参数名（如 skill.load.read、materialId、warehouseId）！"
                    + skillBlock;
            String userPrompt = "商户问题：" + userQuestion + "\n当前单一门店多步查询真实观测结果：" + obsJson;

            ObjectNode request = JSON.createObjectNode();
            request.put("model", activeModel);
            if ("ANTHROPIC_MESSAGES".equals(activeProtocol)) {
                request.put("max_tokens", Math.min(effectiveMaxTokens(), 3600));
                request.put("temperature", 0.35);
                request.put("system", systemPrompt);
                ArrayNode messages = request.putArray("messages");
                appendRecentTurns(messages, recentTurns, false);
                messages.addObject().put("role", "user").put("content", userPrompt);
            } else {
                request.put("stream", false);
                request.put("temperature", 0.35);
                request.put("max_tokens", Math.min(effectiveMaxTokens(), 3600));
                if (effectiveDisableThinking() && SaasAiRuntimeConfigService.shouldAttachDisableThinking(activeModel)) {
                    request.putObject("thinking").put("type", "disabled");
                }
                ArrayNode messages = request.putArray("messages");
                messages.addObject().put("role", "system").put("content", systemPrompt);
                appendRecentTurns(messages, recentTurns, false);
                messages.addObject().put("role", "user").put("content", userPrompt);
            }
            JsonNode result = post(request, activeProtocol);
            String rawContent = SaasAiRuntimeConfigService.extractReplyText(activeProtocol, result);
            if (rawContent == null) return null;
            String cleaned = sanitizeUserFacingReply(rawContent);
            if (cleaned.isEmpty() || cleaned.length() > 16000) return null;
            return cleaned;
        } catch (IOException | RuntimeException ex) {
            LOG.debug("merchant_react_summarize_skipped trace={} type={}", traceId, ex.getClass().getSimpleName());
            return null;
        } finally {
            slots.release();
        }
    }

    String summarizeReadResult(TenantContext ctx, String userQuestion, String actionId,
                               String factualSummary, Object data, String traceId) {
        return summarizeReadResult(ctx, userQuestion, actionId, factualSummary, data, traceId, null);
    }

    String summarizeReadResult(TenantContext ctx, String userQuestion, String actionId,
                               String factualSummary, Object data, String traceId, String onDemandSkillGuidance) {
        if (ctx == null || userQuestion == null || factualSummary == null || !configured(ctx) || !acquireSlot()) {
            return null;
        }
        String activeModel = effectiveModel();
        String activeProtocol = effectiveProtocol();
        try {
            String dataJson = data != null ? JSON.writeValueAsString(data) : "{}";
            if (dataJson.length() > 10000) {
                dataJson = dataJson.substring(0, 10000);
            }
            String skillBlock = (onDemandSkillGuidance != null && !onDemandSkillGuidance.trim().isEmpty())
                    ? ("\n" + onDemandSkillGuidance.trim()) : "";
            String systemPrompt = "你是资深单门店餐饮经营参谋长。请严格基于下方服务端查询到的当前单一门店（POS门店ID="
                    + ctx.getLegacyShopId() + "）、天气或地图真实数据回答商户问题。"
                    + "严禁跨店混用数据，严禁编造或篡改查询到的真实数字；"
                    + "【排版输出红线】直接输出面向老板阅读的纯中文专业排版正文（使用 ## / ### 分节、要点清单与标准 Markdown 表格 | 列1 | 列2 |），"
                    + "严禁包裹在 JSON 对象中，严禁输出任何代码块（```），严禁输出英文接口名或参数名！"
                    + skillBlock;
            String userPrompt = "商户问题：" + userQuestion
                    + "\n执行能力：" + actionId
                    + "\n权威汇总：" + factualSummary
                    + "\n结构化数据：" + dataJson;

            ObjectNode request = JSON.createObjectNode();
            request.put("model", activeModel);
            if ("ANTHROPIC_MESSAGES".equals(activeProtocol)) {
                request.put("max_tokens", Math.min(effectiveMaxTokens(), 3200));
                request.put("temperature", 0.35);
                request.put("system", systemPrompt);
                ArrayNode messages = request.putArray("messages");
                messages.addObject().put("role", "user").put("content", userPrompt);
            } else {
                request.put("stream", false);
                request.put("temperature", 0.35);
                request.put("max_tokens", Math.min(effectiveMaxTokens(), 3200));
                if (effectiveDisableThinking() && SaasAiRuntimeConfigService.shouldAttachDisableThinking(activeModel)) {
                    request.putObject("thinking").put("type", "disabled");
                }
                ArrayNode messages = request.putArray("messages");
                messages.addObject().put("role", "system").put("content", systemPrompt);
                messages.addObject().put("role", "user").put("content", userPrompt);
            }

            JsonNode result = post(request, activeProtocol);
            String rawContent = SaasAiRuntimeConfigService.extractReplyText(activeProtocol, result);
            if (rawContent == null) return null;
            String cleaned = sanitizeUserFacingReply(rawContent);
            if (cleaned.isEmpty() || cleaned.length() > 16000) return null;
            return cleaned;
        } catch (IOException | RuntimeException ex) {
            LOG.debug("merchant_summarize_skipped trace={} action={} type={}", traceId, actionId, ex.getClass().getSimpleName());
            return null;
        } finally {
            slots.release();
        }
    }

    /**
     * 严格净化所有面向用户的模型输出：
     * 1. 解包意外泄露的 {"status":"ANSWER","reply":"..."} / {"reply":"..."} 等 JSON 壳（含截断场景）；
     * 2. 还原字面转义换行 \n；
     * 3. 移除代码块围栏（```...```）与纯 JSON 片段；
     * 4. 将残留英文技术标识替换为直观中文业务词，禁止向用户展示代码样式。
     */
    static String sanitizeUserFacingReply(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        if (t.isEmpty()) return "";

        // 1. 剥离最外层代码块围栏
        t = stripMarkdownJsonFence(t);

        // 2. 递归解包 JSON 外壳（最多 3 层）
        for (int depth = 0; depth < 3; depth++) {
            String trimmed = t.trim();
            if (!trimmed.startsWith("{")) break;
            String unwrapped = null;
            try {
                JsonNode node = JSON.readTree(trimmed);
                if (node != null && node.isObject()) {
                    if (node.path("reply").isTextual()) unwrapped = node.path("reply").textValue();
                    else if (node.path("content").isTextual()) unwrapped = node.path("content").textValue();
                    else if (node.path("answer").isTextual()) unwrapped = node.path("answer").textValue();
                    else if (node.path("message").isTextual()) unwrapped = node.path("message").textValue();
                }
            } catch (Exception ignored) {
                // 截断的 {"status":"ANSWER","reply":"... 容错提取
                int replyIdx = trimmed.indexOf("\"reply\"");
                if (replyIdx >= 0) {
                    int colon = trimmed.indexOf(':', replyIdx + 7);
                    int qStart = colon >= 0 ? trimmed.indexOf('"', colon + 1) : -1;
                    if (qStart >= 0 && qStart + 1 < trimmed.length()) {
                        String body = trimmed.substring(qStart + 1)
                                .replaceAll("[\"}\\s]+$", "");
                        unwrapped = body.replace("\\n", "\n")
                                .replace("\\r", "")
                                .replace("\\t", "  ")
                                .replace("\\\"", "\"");
                    }
                }
            }
            if (unwrapped == null || unwrapped.trim().isEmpty()) break;
            t = unwrapped.trim();
        }

        // 3. 若仍残留字面 \n 且几乎没有真实换行，还原为真实换行
        if (!t.contains("\n") && t.contains("\\n")) {
            t = t.replace("\\n", "\n").replace("\\t", "  ").replace("\\\"", "\"");
        }

        // 4. 移除正文中任意 ```lang ... ``` 代码块（若是 JSON 代码块直接剔除，若是普通文本保留内容去围栏）
        java.util.regex.Matcher fenceMatcher = java.util.regex.Pattern
                .compile("```([a-zA-Z0-9_-]*)\\s*\\n?([\\s\\S]*?)```")
                .matcher(t);
        StringBuffer sb = new StringBuffer();
        while (fenceMatcher.find()) {
            String lang = fenceMatcher.group(1) == null ? "" : fenceMatcher.group(1).trim().toLowerCase(java.util.Locale.ROOT);
            String body = fenceMatcher.group(2) == null ? "" : fenceMatcher.group(2).trim();
            boolean looksJson = "json".equals(lang)
                    || (body.startsWith("{") && body.endsWith("}"))
                    || (body.startsWith("[") && body.endsWith("]"));
            String replacement = looksJson ? "" : ("\n" + body + "\n");
            fenceMatcher.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(replacement));
        }
        fenceMatcher.appendTail(sb);
        t = sb.toString();

        // 清理残余未闭合的代码块围栏标记
        t = t.replaceAll("(?m)^```[a-zA-Z0-9_-]*\\s*$", "");

        // 5. 去掉行内反引号并替换常见英文技术标识
        t = t.replace("`", "");
        t = t.replace("skill.load.read", "经营技能指南")
                .replace("inventory-demand-planning", "库存与需求预测指南")
                .replace("dish.aiProfile.read", "菜品配餐画像查询")
                .replace("dish.aiProfile.batchSet", "菜品配餐画像批量配置")
                .replace("dish.catalog.search", "门店菜品目录查询")
                .replace("store.profile.read", "门店基础配置查询")
                .replace("prep.forecast.read", "智能备货预测")
                .replace("inventory.stock.read", "原料库存查询")
                .replace("weather.forecast.read", "实时天气预报")
                .replace("report.overview.read", "营业概览查询")
                .replace("report.topDishes.read", "热销菜排行查询")
                .replace("daily.close.read", "日结对账查询")
                .replace("order.recent.read", "近期订单查询")
                .replace("member.summary.read", "会员概况查询")
                .replace("table.live.read", "实时桌台客流查询")
                .replace("map.poi.search", "周边商圈检索")
                .replace("purchase.create", "采购单创建")
                .replace("expense.create", "费用记录创建")
                .replace("product.price.update", "菜品调价")
                .replace("inventory.adjustDishStock", "菜品库存调整")
                .replace("staff.scheduleShift", "员工排班")
                .replace("marketing.createDraft", "营销活动草稿")
                .replace("materialId", "原料编号")
                .replace("warehouseId", "仓库编号")
                .replace("supplierId", "供应商编号")
                .replace("dishId", "菜品编号")
                .replace("configuredCount", "已配置数量")
                .replace("unconfiguredCount", "待配置数量")
                .replace("incompleteProfileCount", "信息不完整数量")
                .replace("spiceOptions", "辣度选项")
                .replace("verifiedAllergens", "过敏原")
                .replace("proteinG", "蛋白质(克)")
                .replace("fatG", "脂肪(克)")
                .replace("edibleWeightG", "可食净重(克)");

        // 6. 清理多余连续空行
        t = t.replaceAll("\\n{3,}", "\n\n").trim();
        return t;
    }

    private static String stripMarkdownJsonFence(String text) {
        if (text == null) return "";
        String t = text.trim();
        if (t.startsWith("```")) {
            int nl = t.indexOf('\n');
            if (nl > 0) {
                t = t.substring(nl + 1).trim();
            }
            if (t.endsWith("```")) {
                t = t.substring(0, t.length() - 3).trim();
            }
        }
        return t;
    }

    private JsonNode post(ObjectNode request, String activeProtocol) throws IOException {
        HttpURLConnection connection = openConnection();
        int timeoutMs = effectiveTimeoutMs();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(Math.min(timeoutMs, 8000));
            connection.setReadTimeout(timeoutMs);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            SaasAiRuntimeConfigService.applyAuthHeaders(connection, activeProtocol, effectiveToken(), effectiveExtraHeaders());
            byte[] body = JSON.writeValueAsBytes(request);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) { output.write(body); }
            int httpCode = connection.getResponseCode();
            if (httpCode != 200) throw new IOException("Provider HTTP " + httpCode);
            if (connection.getContentLengthLong() > PROVIDER_MAX_RESPONSE_BYTES) throw new IOException("Response too large");
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (count > PROVIDER_MAX_RESPONSE_BYTES - bytes.size()) throw new IOException("Response too large");
                    bytes.write(buffer, 0, count);
                }
                return JSON.readTree(bytes.toByteArray());
            }
        } finally {
            connection.disconnect();
        }
    }

    HttpURLConnection openConnection() throws IOException {
        String endpoint = effectiveEndpoint();
        if (endpoint.startsWith("https://")) {
            return openRegisteredConnection();
        }
        return (HttpURLConnection) new URL(endpoint).openConnection();
    }

    HttpsURLConnection openRegisteredConnection() throws IOException {
        return (HttpsURLConnection) new URL(effectiveEndpoint()).openConnection();
    }

    static JsonNode readBounded(byte[] bytes) throws IOException {
        if (bytes.length > MAX_RESPONSE_BYTES) throw new IOException("Response too large");
        int depth = 0;
        try (JsonParser parser = JSON.getFactory().createParser(bytes)) {
            JsonToken item;
            while ((item = parser.nextToken()) != null) {
                if (item == JsonToken.START_OBJECT || item == JsonToken.START_ARRAY) {
                    if (++depth > 12) throw new IOException("Model response too deep");
                } else if (item == JsonToken.END_OBJECT || item == JsonToken.END_ARRAY) {
                    depth--;
                } else if (item.isNumeric() && (parser.getTextLength() > 30 || parser.getText().matches(".*[eE].*"))) {
                    throw new IOException("Unexpected numeric representation");
                }
            }
        }
        return JSON.readTree(bytes);
    }
}
