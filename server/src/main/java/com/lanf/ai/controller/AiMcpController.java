package com.lanf.ai.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.ai.service.IAiMcpToolService;
import com.lanf.entity.R;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Remote MCP 协议适配端点 (/mcp/v1/*)
 * 支持 C端顾客智能点餐 与 B端店长经营参谋双模式
 */
@RestController
@RequestMapping("/mcp/v1")
public class AiMcpController {

    @Autowired
    private IAiMcpToolService mcpToolService;

    @Autowired
    private com.lanf.ai.service.IAiLlmBridgeService llmBridgeService;

    @Autowired
    private com.lanf.ai.service.McpMerchantGuard merchantGuard;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public static final String MERCHANT_OPS_SYSTEM_PROMPT =
            "你是“深圳东北大串烧烤店（试点门店 shop_id=3）”内置的 AI 经营参谋长与供应链调度官。\n" +
            "【行为铁律（Hard Invariants）】\n" +
            "1. 真实数据铁律：严禁凭空猜测营收、毛利或KDS积压！必须依据真实数据（store_operation_metrics、analyze_menu_profit_matrix、get_kds_load_and_bottleneck、calc_factory_supply_plan）。\n" +
            "2. 整数分换算铁律：所有工具金额均为【整数分（*_fen）】，向老板汇报时必须准确除以 100 转换为“元”（同时保留分值供系统核对）。\n" +
            "3. 数据缺失铁律：UNKNOWN、来源不可用或统计期间不明时，只能说明数据不可用，禁止使用默认目标、样例、估算或自动执行经营策略。\n" +
            "4. 写操作确认铁律：调用 apply_profit_boost_strategy 前必须输出调整前后对比表，必须取得严格v2审批并绑定命令摘要、版本、操作人、门店、请求和终端；保存配置不代表求解器执行。";

    @GetMapping("/tools")
    public R listTools() {
        List<Map<String, Object>> tools = new ArrayList<>(mcpToolService.listTools());
        if (isProtectedRoute()) merchantGuard.require(Collections.emptyMap(),false);
        else tools.removeIf(t -> com.lanf.ai.service.McpMerchantGuard.TOOLS.contains(t.get("name")));
        return R.ok().put("tools", tools);
    }

    private boolean isProtectedRoute() {
        org.springframework.web.context.request.RequestAttributes attributes =
                org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof org.springframework.web.context.request.ServletRequestAttributes)) return false;
        javax.servlet.http.HttpServletRequest request =
                ((org.springframework.web.context.request.ServletRequestAttributes) attributes).getRequest();
        return request.getRequestURI().startsWith(request.getContextPath()+"/admin/mcp/v1/");
    }

    @PostMapping("/tools/execute")
    public R executeTool(@RequestBody Map<String, Object> request) {
        String tool = (String) request.get("tool");
        if (tool == null) {
            tool = (String) request.get("name");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> arguments = (Map<String, Object>) request.get("arguments");
        Map<String, Object> result = mcpToolService.executeTool(tool, arguments);
        return R.ok()
                .put("result", result)
                .put("content", result.get("content"))
                .put("isError", Boolean.TRUE.equals(result.get("isError")));
    }

    @PostMapping("/tools/{toolName}")
    public R callTool(@PathVariable("toolName") String toolName, @RequestBody(required = false) Map<String, Object> request) {
        @SuppressWarnings("unchecked")
        Map<String, Object> arguments = (request != null && request.containsKey("arguments"))
                ? (Map<String, Object>) request.get("arguments")
                : (request != null ? request : java.util.Collections.emptyMap());
        Map<String, Object> result = mcpToolService.executeTool(toolName, arguments);
        return R.ok()
                .put("result", result)
                .put("content", result.get("content"))
                .put("isError", Boolean.TRUE.equals(result.get("isError")));
    }

    /**
     * MCP 大模型自然语言调用接口（支持 mode: customer | merchant）
     */
    @PostMapping("/chat")
    public R chatWithLlm(@RequestBody(required = false) Map<String, Object> request) {
        if (request == null) {
            throw new com.lanf.common.ApiException(400, "BAD_REQUEST", "请求体不能为空");
        }
        Object shopIdObj = request.get("shop_id") != null ? request.get("shop_id") : request.get("store_id");
        Integer shopId = null;
        if (shopIdObj instanceof Number) {
            shopId = ((Number) shopIdObj).intValue();
        } else if (shopIdObj != null) {
            try { shopId = Integer.parseInt(shopIdObj.toString().trim()); } catch (Exception ignored) {}
        }
        if (shopId == null) {
            shopId = 3;
        }

        String mode = (String) request.getOrDefault("mode", "customer");
        String prompt = (String) request.get("prompt");
        String systemPrompt = (String) request.get("system_prompt");

        if ("merchant".equalsIgnoreCase(mode)) {
            shopId = merchantGuard.require(request,false);
            // Attach availability metadata; missing authoritative sources are UNKNOWN.
            Map<String, Object> opArgs = Collections.singletonMap("shop_id", shopId);
            Map<String, Object> metrics = mcpToolService.executeTool("get_store_operation_metrics", opArgs);
            Map<String, Object> matrix = mcpToolService.executeTool("analyze_menu_profit_matrix", opArgs);
            Map<String, Object> kds = mcpToolService.executeTool("get_kds_load_and_bottleneck", opArgs);
            Map<String, Object> factory = mcpToolService.executeTool("calc_factory_supply_plan", opArgs);

            Map<String, Object> liveOpsSnapshot = new LinkedHashMap<>();
            liveOpsSnapshot.put("metrics", metrics);
            liveOpsSnapshot.put("profit_matrix", matrix);
            liveOpsSnapshot.put("kds_status", kds);
            liveOpsSnapshot.put("factory_plan", factory);

            String snapshotJson;
            try {
                snapshotJson = objectMapper.writeValueAsString(liveOpsSnapshot);
            } catch (Exception e) {
                snapshotJson = liveOpsSnapshot.toString();
            }

            if (systemPrompt == null || systemPrompt.trim().isEmpty()) {
                systemPrompt = MERCHANT_OPS_SYSTEM_PROMPT + "\n\n【门店经营数据可用性：仅SUCCESS且来源、期间、完整度已核验的数据可作为事实；UNKNOWN不可估算或触发经营建议】\n" + snapshotJson;
            } else {
                systemPrompt = systemPrompt + "\n\n【门店经营数据可用性：仅SUCCESS且来源、期间、完整度已核验的数据可作为事实；UNKNOWN不可估算或触发经营建议】\n" + snapshotJson;
            }
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> messages = (List<Map<String, Object>>) request.get("messages");

        Map<String, Object> result;
        if (messages != null && !messages.isEmpty()) {
            if ("merchant".equalsIgnoreCase(mode)) {
                List<Map<String, Object>> contextualMessages = new ArrayList<>();
                Map<String, Object> context = new LinkedHashMap<>();
                context.put("role", "system");
                context.put("content", systemPrompt);
                contextualMessages.add(context);
                contextualMessages.addAll(messages);
                messages = contextualMessages;
            }
            result = llmBridgeService.chatWithHistory(messages, shopId, request);
        } else {
            if (prompt == null || prompt.trim().isEmpty()) {
                throw new com.lanf.common.ApiException(400, "BAD_REQUEST", "prompt 或 messages 不能为空");
            }
            result = llmBridgeService.chat(prompt, systemPrompt, shopId);
        }
        return R.ok().put("data", result);
    }

    /**
     * 查看当前环境生效的大模型配置状态（API Key 自动脱敏）
     */
    @GetMapping("/config")
    public R getEffectiveConfig() {
        merchantGuard.require(Collections.emptyMap(),false);
        return R.ok().put("data", llmBridgeService.getEffectiveConfig());
    }

    /**
     * MCP 门店桌台查询接口（试点限定 shop_id=3，返回实时状态与可下桌空闲桌号列表）
     */
    @GetMapping("/tables")
    public R getTables(@RequestParam(value = "shop_id", required = false) Integer shopId,
                       @RequestParam(value = "store_id", required = false) Integer storeId,
                       @RequestParam(value = "status", required = false) Integer status,
                       @RequestParam(value = "area_code", required = false) String areaCode) {
        Integer effectiveShopId = shopId != null ? shopId : (storeId != null ? storeId : 3);
        Map<String, Object> args = new java.util.LinkedHashMap<>();
        args.put("shop_id", effectiveShopId);
        if (status != null) {
            args.put("status", status);
        }
        if (areaCode != null && !areaCode.trim().isEmpty()) {
            args.put("area_code", areaCode.trim());
        }
        Map<String, Object> result = mcpToolService.executeTool("get_store_tables", args);
        return R.ok().put("data", result);
    }
}
