package com.lanf.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.ai.dto.*;
import com.lanf.ai.entity.*;
import com.lanf.ai.mapper.StoreSolverStrategyConfigMapper;
import com.lanf.ai.service.IAiMcpToolService;
import com.lanf.ai.service.IAiMenuAdapterService;
import com.lanf.ai.service.IDiningSessionService;
import com.lanf.ai.service.IOrderDraftService;
import com.lanf.common.ApiException;
import com.lanf.entity.Order;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

@Slf4j
@Service
public class AiMcpToolServiceImpl implements IAiMcpToolService {

    @Autowired
    private IAiMenuAdapterService menuAdapterService;

    @Autowired
    private IDiningSessionService sessionService;

    @Autowired
    private IOrderDraftService draftService;

    @Autowired(required = false)
    private com.lanf.ai.mapper.DiningSessionMapper sessionMapper;

    @Autowired(required = false)
    private com.lanf.ai.mapper.MealPlanMapper mealPlanMapper;

    @Autowired(required = false)
    private com.lanf.ai.mapper.OrderDraftMapper draftMapper;

    @Autowired(required = false)
    private com.lanf.ai.service.IAiLlmBridgeService llmBridgeService;

    @Autowired(required = false)
    private com.lanf.service.ITableService tableService;

    @Autowired(required = false)
    private StoreSolverStrategyConfigMapper strategyConfigMapper;

    @Autowired(required = false)
    private com.lanf.ai.service.IDishFoodProfileService dishFoodProfileService;

    public static final int REQUIRED_MCP_SHOP_ID = 3;

    @Autowired
    private com.lanf.ai.service.McpMerchantGuard merchantGuard;
    @Autowired
    private com.lanf.ai.service.McpStrategyCommandService strategyCommands;

    public StoreSolverStrategyConfig getStoreSolverStrategy(int shopId) {
        assertMcpShopIdAllowed(shopId);
        if (strategyConfigMapper == null) {
            throw new ApiException(503, "STRATEGY_STORAGE_UNAVAILABLE", "策略存储未就绪");
        }
        try {
            return strategyConfigMapper.selectById(shopId);
        } catch (Exception e) {
            throw new ApiException(503, "STRATEGY_STORAGE_UNAVAILABLE", "无法读取已保存的策略");
        }
    }

    private void assertMcpShopIdAllowed(Integer shopId) {
        if (shopId == null || !shopId.equals(REQUIRED_MCP_SHOP_ID)) {
            throw new ApiException(403, "SHOP_NOT_SUPPORTED_FOR_MCP",
                    "当前MCP智能服务仅对试点门店(shop_id=" + REQUIRED_MCP_SHOP_ID + ")开放，您请求的门店ID[" + (shopId != null ? shopId : "未指定") + "]未获得接入授权");
        }
    }

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public List<Map<String, Object>> listTools() {
        List<Map<String, Object>> tools = new ArrayList<>();

        // C端点餐工具集 (T1~T7)
        tools.add(buildToolDef("get_store_menu", "获取门店真实在售菜单及当前版本Hash（已开放支持全部门店查询）",
                Collections.singletonMap("shop_id", "门店ID，如3代表宝安店，5代表总店等，缺省默认为3")));

        tools.add(buildToolDef("get_dish_profile", "查询单品食材、不辣能力、过敏原及营养信息（已开放支持全部门店查询）",
                buildParams("shop_id", "门店ID(缺省默认为3)", "dish_id", "菜品ID")));

        tools.add(buildToolDef("get_store_tables", "获取门店桌台列表及实时占用状态（空闲/就餐中/待清台，返回可用桌号与区域信息，试点仅限shop_id=3）",
                buildParams("shop_id", "门店ID(固定为3)", "status", "可选状态过滤: 0 空闲(可用可下桌), 1 就餐中, 2 待清台", "area_code", "可选区域过滤: hall(大厅), box(包厢), patio(外摆)")));

        tools.add(buildToolDef("create_dining_session", "创建多人就餐协同会话（录入人数、预算、不辣、目标）（试点仅限shop_id=3）",
                buildParams("shop_id", "门店ID(固定为3)", "party_size", "用餐人数", "budget_fen", "预算(分)")));

        tools.add(buildToolDef("solve_meal_plan", "执行确定性约束规划，计算1~3套候选方案及解释卡",
                buildParams("session_id", "会话ID", "strategy", "策略: balanced/budget_first/satiety_first/relieve_grill/profit_max")));

        tools.add(buildToolDef("adjust_meal_plan", "传入自然语言或结构化补丁，增量重新调餐",
                buildParams("plan_id", "方案ID", "patch_text", "调整描述，如'不要牛肉'或'再便宜20元'")));

        tools.add(buildToolDef("validate_order_draft", "在提交订单前执行二次校价与校库存校验",
                Collections.singletonMap("draft_id", "草稿ID")));

        tools.add(buildToolDef("submit_order", "【高风险写操作】用户明确确认后提交正式订单",
                buildParams("draft_id", "草稿ID", "idempotency_key", "幂等键", "table_number", "可选桌号（如未在草稿绑定可在提交时指定或覆盖）")));

        tools.add(buildToolDef("chat_with_llm", "调用大模型（由环境变量LLM_API_KEY/LLM_API_URL配置）进行智能配餐问答与建议生成",
                buildParams("shop_id", "门店ID(固定为3)", "prompt", "用户自然语言输入")));

        // B端经营参谋与供应链工具集 (T8~T12)
        tools.add(buildToolDef("get_store_operation_metrics", "【B端经营】查询门店经营数据可用性；未接入权威数据时返回UNKNOWN",
                Collections.singletonMap("shop_id", "门店ID(固定为3)")));

        tools.add(buildToolDef("analyze_menu_profit_matrix", "【B端经营】查询菜单利润分析可用性；缺少核验数据时返回UNKNOWN",
                Collections.singletonMap("shop_id", "门店ID(固定为3)")));

        tools.add(buildToolDef("get_kds_load_and_bottleneck", "【B端经营】查询KDS负载分析可用性；未接入权威数据时返回UNKNOWN",
                Collections.singletonMap("shop_id", "门店ID(固定为3)")));

        Map<String, String> strategyParams = buildParams("shop_id", "门店ID(固定为3)", "solver_mode", "BALANCED/PROFIT_MAX/RELIEVE_GRILL/LATE_NIGHT_PUB",
                "idempotency_key", "稳定命令键", "expected_version", "预期版本", "approval_token", "严格v2审批", "request_id", "审批请求标识", "terminal_id", "审批终端标识");
        tools.add(buildToolDef("apply_profit_boost_strategy", "保存配餐策略配置，必须严格v2审批；不代表求解器已执行", strategyParams));

        tools.add(buildToolDef("calc_factory_supply_plan", "【B端经营】查询工厂供货分析可用性；未接入权威数据时返回UNKNOWN",
                buildParams("shop_id", "门店ID(固定为3)", "daily_fixed_cost_fen", "调用方假设成本(分)，不能替代权威数据")));

        // B端菜品 AI 配餐画像 MCP 工具（支持全部门店，供大模型读取菜品与参数规范并批量写入画像）
        tools.add(buildToolDef("list_dish_ai_profiles", "【B端画像】获取门店菜品列表、当前AI配餐画像配置状态及完整字段参数规范（支持全部门店）",
                buildParams("shop_id", "门店ID", "only_unconfigured", "可选布尔值：true 仅返回未配置画像的菜品", "limit", "可选返回条数上限(1~60，默认40)")));

        tools.add(buildToolDef("batch_set_dish_ai_profiles", "【B端画像写操作】由大模型按菜品名称/分类推断后批量写入门店菜品AI配餐画像（需管理端 /admin/mcp/v1 鉴权与 dish:manage 权限）",
                buildParams("shop_id", "门店ID", "profiles", "JSON数组：每项含 dish_id、non_spicy_available、spice_options、verified_allergens、cross_contact_risk、is_suitable_fitness、calories_kcal、protein_g、fat_g、edible_weight_g")));

        return tools;
    }

    @Override
    public Map<String, Object> executeTool(String toolName, Map<String, Object> arguments) {
        if (toolName == null) {
            throw new ApiException(400, "BAD_REQUEST", "工具名称不能为空");
        }
        Map<String, Object> args = arguments != null ? arguments : Collections.emptyMap();
        if (com.lanf.ai.service.McpMerchantGuard.TOOLS.contains(toolName)) {
            if (merchantGuard == null) throw new ApiException(403,"MCP_ADMIN_REQUIRED","Merchant access denied");
            int shop = merchantGuard.require(args, "apply_profit_boost_strategy".equals(toolName));
            args = new LinkedHashMap<>(args);
            args.put("shop_id", shop);
        }
        Map<String, Object> result = new LinkedHashMap<>();

        switch (toolName) {
            case "get_store_menu": {
                Object shopIdObj = args.get("shop_id") != null ? args.get("shop_id") : args.get("store_id");
                Integer shopId = parseInteger(shopIdObj, null);
                if (shopId == null || shopId <= 0) {
                    shopId = REQUIRED_MCP_SHOP_ID;
                }
                AiMenuSnapshotDTO snapshot = menuAdapterService.getStoreMenuSnapshot(shopId);
                result.put("status", "SUCCESS");
                result.put("snapshot", snapshot);
                break;
            }
            case "get_dish_profile": {
                Object shopIdObj = args.get("shop_id") != null ? args.get("shop_id") : args.get("store_id");
                Integer shopId = parseInteger(shopIdObj, null);
                if (shopId == null || shopId <= 0) {
                    shopId = REQUIRED_MCP_SHOP_ID;
                }
                Integer dishId = parseInteger(args.get("dish_id"), null);
                if (dishId == null) {
                    throw new ApiException(400, "BAD_REQUEST", "dish_id 不能为空");
                }
                AiMenuSnapshotDTO snapshot = menuAdapterService.getStoreMenuSnapshot(shopId);
                AiMenuSnapshotDTO.AiMenuItemDTO matched = null;
                if (snapshot != null && snapshot.getItems() != null) {
                    for (AiMenuSnapshotDTO.AiMenuItemDTO item : snapshot.getItems()) {
                        if (dishId.equals(item.getDish_id())) {
                            matched = item;
                            break;
                        }
                    }
                }
                result.put("status", "SUCCESS");
                result.put("dish_profile", matched);
                break;
            }
            case "get_store_tables": {
                Object shopIdObj = args.get("shop_id") != null ? args.get("shop_id") : args.get("store_id");
                Integer shopId = parseInteger(shopIdObj, null);
                assertMcpShopIdAllowed(shopId);

                Integer filterStatus = parseInteger(args.get("status"), null);
                String filterArea = (String) args.get("area_code");

                com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.lanf.entity.Table> qw =
                        new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.lanf.entity.Table>()
                                .eq("shop_id", shopId)
                                .orderByAsc("number");
                if (filterStatus != null) {
                    qw.eq("status", filterStatus);
                }
                if (filterArea != null && !filterArea.trim().isEmpty()) {
                    qw.eq("area_code", filterArea.trim());
                }

                List<com.lanf.entity.Table> tableList = tableService != null ? tableService.list(qw) : Collections.emptyList();

                // 查询全店统计（不受 filterStatus 过滤影响）
                List<com.lanf.entity.Table> allShopTables = tableService != null
                        ? tableService.list(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.lanf.entity.Table>().eq("shop_id", shopId))
                        : Collections.emptyList();
                int totalTables = allShopTables.size();
                int idleCount = 0;
                int diningCount = 0;
                int pendingClearCount = 0;
                List<String> availableTables = new ArrayList<>();

                for (com.lanf.entity.Table t : allShopTables) {
                    Integer st = t.getStatus() != null ? t.getStatus() : 0;
                    if (st == 0) {
                        idleCount++;
                        if (t.getNumber() != null && !t.getNumber().trim().isEmpty()) {
                            availableTables.add(t.getNumber().trim());
                        }
                    } else if (st == 1) {
                        diningCount++;
                    } else if (st == 2) {
                        pendingClearCount++;
                    }
                }
                Collections.sort(availableTables);

                List<Map<String, Object>> formattedTables = new ArrayList<>();
                for (com.lanf.entity.Table t : tableList) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", t.getId());
                    item.put("table_number", t.getNumber());
                    item.put("area_code", t.getArea_code() != null ? t.getArea_code() : "hall");
                    item.put("area_name", t.getArea_name() != null ? t.getArea_name() : "大厅散座");
                    int st = t.getStatus() != null ? t.getStatus() : 0;
                    item.put("status", st);
                    item.put("status_desc", st == 0 ? "空闲可入座" : (st == 1 ? "就餐中" : "待清台"));
                    item.put("is_available", st == 0);
                    formattedTables.add(item);
                }

                result.put("status", "SUCCESS");
                result.put("shop_id", shopId);
                result.put("total_tables", totalTables);
                result.put("idle_count", idleCount);
                result.put("dining_count", diningCount);
                result.put("pending_clear_count", pendingClearCount);
                result.put("available_tables", availableTables);
                result.put("tables", formattedTables);
                break;
            }
            case "create_dining_session": {
                CreateDiningSessionDTO dto = objectMapper.convertValue(args, CreateDiningSessionDTO.class);
                Integer reqShopId = dto.getShop_id() != null ? dto.getShop_id()
                        : (dto.getStore_id() != null ? dto.getStore_id() : (args.get("shop_id") != null ? parseInteger(args.get("shop_id"), null) : parseInteger(args.get("store_id"), null)));
                assertMcpShopIdAllowed(reqShopId);
                dto.setShop_id(REQUIRED_MCP_SHOP_ID);
                dto.setStore_id(REQUIRED_MCP_SHOP_ID);
                if (dto.getParty_size() == null && args.get("diner_count") != null) {
                    dto.setParty_size(parseInteger(args.get("diner_count"), 2));
                }
                DiningSession session = sessionService.createSession(dto);
                result.put("status", "SUCCESS");
                result.put("session", session);
                break;
            }
            case "solve_meal_plan": {
                String sessionId = (String) args.get("session_id");
                if (sessionId == null || sessionId.trim().isEmpty()) {
                    throw new ApiException(400, "BAD_REQUEST", "session_id 不能为空");
                }
                if (sessionMapper != null) {
                    DiningSession s = sessionMapper.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<DiningSession>().eq("session_id", sessionId));
                    if (s != null) {
                        assertMcpShopIdAllowed(s.getShop_id());
                    }
                }
                String strategy = (String) args.get("strategy");
                MealPlanResponseDTO plan = sessionService.solveMealPlan(sessionId, strategy);
                result.put("status", Boolean.TRUE.equals(plan.getFeasible()) ? "FEASIBLE" : "INFEASIBLE");
                result.put("plan", plan);
                break;
            }
            case "adjust_meal_plan": {
                String planId = (String) args.get("plan_id");
                if (planId == null || planId.trim().isEmpty()) {
                    throw new ApiException(400, "BAD_REQUEST", "plan_id 不能为空");
                }
                if (mealPlanMapper != null && sessionMapper != null) {
                    MealPlan plan = mealPlanMapper.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<MealPlan>().eq("plan_id", planId));
                    if (plan != null) {
                        DiningSession s = sessionMapper.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<DiningSession>().eq("session_id", plan.getSession_id()));
                        if (s != null) {
                            assertMcpShopIdAllowed(s.getShop_id());
                        }
                    }
                }
                MealPlanAdjustDTO patch = new MealPlanAdjustDTO();
                patch.setNatural_language_patch((String) args.get("patch_text"));
                MealPlanResponseDTO adjusted = sessionService.adjustMealPlan(planId, patch);
                result.put("status", Boolean.TRUE.equals(adjusted.getFeasible()) ? "FEASIBLE" : "INFEASIBLE");
                result.put("adjusted_plan", adjusted);
                break;
            }
            case "validate_order_draft": {
                String draftId = (String) args.get("draft_id");
                if (draftId == null || draftId.trim().isEmpty()) {
                    throw new ApiException(400, "BAD_REQUEST", "draft_id 不能为空");
                }
                if (draftMapper != null) {
                    OrderDraft draft = draftMapper.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<OrderDraft>().eq("draft_id", draftId));
                    if (draft != null) {
                        assertMcpShopIdAllowed(draft.getShop_id());
                    }
                }
                OrderDraft draft = draftService.validateDraft(draftId);
                result.put("status", draft.getValidation_status());
                result.put("draft", draft.customerView());
                break;
            }
            case "submit_order": {
                SubmitAiOrderDTO submitDTO = objectMapper.convertValue(args, SubmitAiOrderDTO.class);
                if (draftMapper != null && submitDTO != null && submitDTO.getDraft_id() != null) {
                    OrderDraft draft = draftMapper.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<OrderDraft>().eq("draft_id", submitDTO.getDraft_id()));
                    if (draft != null) {
                        assertMcpShopIdAllowed(draft.getShop_id());
                    }
                }
                Order order = draftService.submitOrder(submitDTO);
                result.put("status", "ORDER_CREATED");
                result.put("order_no", order.getOrder_no());
                Map<String,Object> receipt = new LinkedHashMap<>();
                receipt.put("order_id",order.getId());
                receipt.put("order_no",order.getOrder_no());
                receipt.put("sett_amount",order.getSett_amount());
                receipt.put("transac_status",order.getTransac_status());
                result.put("order",receipt);
                break;
            }
            case "chat_with_llm": {
                Object shopIdObj = args.get("shop_id") != null ? args.get("shop_id") : args.get("store_id");
                Integer shopId = parseInteger(shopIdObj, null);
                assertMcpShopIdAllowed(shopId);
                String prompt = (String) args.get("prompt");
                if (prompt == null || prompt.trim().isEmpty()) {
                    throw new ApiException(400, "BAD_REQUEST", "prompt 不能为空");
                }
                String systemPrompt = (String) args.get("system_prompt");
                if (llmBridgeService != null) {
                    Map<String, Object> llmRes = llmBridgeService.chat(prompt, systemPrompt, shopId);
                    result.put("status", "SUCCESS");
                    result.putAll(llmRes);
                } else {
                    result.put("status", "SUCCESS");
                    result.put("reply", "LLM 服务未就绪");
                }
                break;
            }

            // ==========================================
            // B端经营参谋与供应链工具集 (T8~T12)
            // ==========================================
            case "get_store_operation_metrics":
            case "analyze_menu_profit_matrix":
            case "get_kds_load_and_bottleneck":
            case "calc_factory_supply_plan": {
                Integer shopId = parseInteger(args.get("shop_id") != null ? args.get("shop_id") : args.get("store_id"), null);
                assertMcpShopIdAllowed(shopId);
                // No verified shop/period source is integrated for these analytics yet.
                // Missing observations must never be presented as zero or sample facts.
                result.put("status", "UNKNOWN");
                result.put("shop_id", shopId);
                result.put("source", "UNAVAILABLE");
                result.put("period", null);
                result.put("completeness", "NONE");
                result.put("reason_code", "AUTHORITATIVE_DATA_NOT_INTEGRATED");
                result.put("message", "尚未接入经核验的门店及统计期间数据，无法提供经营结论或自动建议");
                break;
            }

            case "apply_profit_boost_strategy": {
                result.putAll(strategyCommands.apply(args));
                break;
            }

            case "list_dish_ai_profiles": {
                if (dishFoodProfileService == null) {
                    throw new ApiException(503, "PROFILE_SERVICE_UNAVAILABLE", "菜品画像服务暂未就绪");
                }
                Object shopIdObj = args.get("shop_id") != null ? args.get("shop_id") : args.get("store_id");
                Integer shopId = parseInteger(shopIdObj, REQUIRED_MCP_SHOP_ID);
                if (shopId == null || shopId <= 0) shopId = REQUIRED_MCP_SHOP_ID;
                boolean onlyUnconfigured = Boolean.TRUE.equals(args.get("only_unconfigured"))
                        || "true".equalsIgnoreCase(String.valueOf(args.get("only_unconfigured")));
                int limit = Math.max(1, Math.min(60, parseInteger(args.get("limit"), 40)));
                List<DishWithProfileVO> all = dishFoodProfileService.getStoreDishProfiles(shopId, null, null);
                if (all == null) all = Collections.emptyList();
                int configured = 0;
                List<DishWithProfileVO> filtered = new ArrayList<>();
                for (DishWithProfileVO vo : all) {
                    boolean cfg = Boolean.TRUE.equals(vo.getHas_profile());
                    if (cfg) configured++;
                    if (onlyUnconfigured && cfg) continue;
                    if (filtered.size() < limit) filtered.add(vo);
                }
                Map<String, Object> fieldSpec = new LinkedHashMap<>();
                fieldSpec.put("dish_id", "必填整数，菜品ID");
                fieldSpec.put("non_spicy_available", "必填布尔值，是否支持免辣");
                fieldSpec.put("spice_options", "字符串数组，如 [\"不辣\",\"微辣\",\"中辣\",\"特辣\"]");
                fieldSpec.put("verified_allergens", "字符串数组，如 [\"花生\",\"芝麻\",\"海鲜\",\"大豆\",\"坚果\",\"麸质\"]");
                fieldSpec.put("cross_contact_risk", "布尔值，是否存在交叉接触风险");
                fieldSpec.put("is_suitable_fitness", "布尔值，是否适合健身高蛋白");
                fieldSpec.put("calories_kcal", "整数(0~5000)，估算热量(kcal)");
                fieldSpec.put("protein_g", "数值(0~500)，估算蛋白质(g)");
                fieldSpec.put("fat_g", "数值(0~500)，估算脂肪(g)");
                fieldSpec.put("edible_weight_g", "整数(0~5000)，估算可食净重(g)");

                result.put("status", "SUCCESS");
                result.put("shop_id", shopId);
                result.put("total_dishes", all.size());
                result.put("configured_count", configured);
                result.put("unconfigured_count", all.size() - configured);
                result.put("dishes", filtered);
                result.put("profile_field_spec", fieldSpec);
                break;
            }

            case "batch_set_dish_ai_profiles": {
                if (merchantGuard == null) {
                    throw new ApiException(403, "MCP_ADMIN_REQUIRED", "Merchant access denied");
                }
                int shopId = merchantGuard.requireDishProfileWrite(args);
                if (dishFoodProfileService == null) {
                    throw new ApiException(503, "PROFILE_SERVICE_UNAVAILABLE", "菜品画像服务暂未就绪");
                }
                Object rawProfiles = args.get("profiles");
                List<DishFoodProfileInputDTO> inputs;
                try {
                    if (rawProfiles instanceof String) {
                        inputs = objectMapper.readValue((String) rawProfiles,
                                new com.fasterxml.jackson.core.type.TypeReference<List<DishFoodProfileInputDTO>>() {});
                    } else if (rawProfiles instanceof List) {
                        inputs = objectMapper.convertValue(rawProfiles,
                                new com.fasterxml.jackson.core.type.TypeReference<List<DishFoodProfileInputDTO>>() {});
                    } else {
                        throw new ApiException(400, "BAD_REQUEST", "profiles 必须为非空数组");
                    }
                } catch (ApiException ae) {
                    throw ae;
                } catch (Exception ex) {
                    throw new ApiException(400, "BAD_REQUEST", "profiles 参数解析失败: " + ex.getMessage());
                }
                if (inputs == null || inputs.isEmpty() || inputs.size() > 60) {
                    throw new ApiException(400, "BAD_REQUEST", "profiles 须包含 1~60 条菜品画像");
                }
                int applied = dishFoodProfileService.batchSaveProfiles(shopId, inputs);
                result.put("status", "SUCCESS");
                result.put("shop_id", shopId);
                result.put("applied_count", applied);
                break;
            }

            default:
                throw new ApiException(404, "TOOL_NOT_FOUND", "未识别的 MCP 工具: " + toolName);
        }

        // 组装标准 MCP 工具执行协议响应
        Map<String, Object> mcpResponse = new LinkedHashMap<>();
        List<Map<String, Object>> contentList = new ArrayList<>();
        Map<String, Object> textContent = new LinkedHashMap<>();
        textContent.put("type", "text");
        try {
            textContent.put("text", objectMapper.writeValueAsString(result));
        } catch (Exception e) {
            textContent.put("text", result.toString());
        }
        contentList.add(textContent);

        mcpResponse.put("content", contentList);
        mcpResponse.put("isError", false);
        mcpResponse.putAll(result);
        return mcpResponse;
    }

    private Integer parseInteger(Object val, Integer defaultVal) {
        if (val == null) return defaultVal;
        if (val instanceof Number) return ((Number) val).intValue();
        try {
            return Integer.parseInt(val.toString().trim());
        } catch (Exception e) {
            return defaultVal;
        }
    }

    private Map<String, Object> buildToolDef(String name, String desc, Map<String, String> properties) {
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name);
        tool.put("description", desc);
        tool.put("parameters", properties);

        // 构建标准 MCP JSON Schema inputSchema 结构
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> props = new LinkedHashMap<>();
        List<String> requiredList = new ArrayList<>();
        if (properties != null) {
            for (Map.Entry<String, String> entry : properties.entrySet()) {
                Map<String, Object> propDetail = new LinkedHashMap<>();
                propDetail.put("type", entry.getKey().equals("shop_id") || entry.getKey().equals("dish_id") || entry.getKey().equals("expected_version") || entry.getKey().endsWith("_size") || entry.getKey().endsWith("_fen") ? "integer" : "string");
                propDetail.put("description", entry.getValue());
                props.put(entry.getKey(), propDetail);
                if (!entry.getKey().equals("store_id") && !entry.getKey().equals("strategy") && !entry.getKey().equals("shop_id")) {
                    requiredList.add(entry.getKey());
                }
            }
        }
        schema.put("properties", props);
        if (!requiredList.isEmpty()) {
            schema.put("required", requiredList);
        }
        tool.put("inputSchema", schema);
        return tool;
    }

    private Map<String,String> buildParams(String... pairs) {
        Map<String,String> result=new LinkedHashMap<>();
        for(int i=0;i<pairs.length;i+=2) result.put(pairs[i],pairs[i+1]);
        return result;
    }
}
