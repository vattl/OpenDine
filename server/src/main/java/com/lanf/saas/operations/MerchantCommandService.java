package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lanf.saas.tenant.service.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

@Service
public class MerchantCommandService {
    private static final Logger LOG = LoggerFactory.getLogger(MerchantCommandService.class);
    private final CapabilityRegistry registry;
    private final MerchantModelAdapter model;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private MerchantReadQueryService readQueryService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SaasAiRuntimeConfigService runtimeConfigService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AgentSkillRegistry agentSkillRegistry;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private MerchantActionDomains actionDomains;

    private static final java.util.regex.Pattern WRITE_SUCCESS_CLAIM_PATTERN = java.util.regex.Pattern.compile(
            "(?:已(?:成功|全部|批量|为您|经)?(?:写入|配置完成|更新完成|更新成功|保存成功|保存完成|落库|生效|初始化完成)|已完成(?:全部|批量)?(?:写入|配置|更新|初始化))");
    private static final java.util.regex.Pattern WRITE_NEGATION_PATTERN = java.util.regex.Pattern.compile(
            "(?:尚未|还未|暂未|未执行|未写入|没有写入|不会自动写入|待确认|需您确认|请确认|无法写入|写入失败)");
    private static final java.util.regex.Pattern USER_WRITE_INTENT_PATTERN = java.util.regex.Pattern.compile(
            "(?:写入|批量配置|初始化|修改画像|更新画像|修正画像|设置画像|落库|batchSet)");

    public MerchantCommandService(CapabilityRegistry registry, MerchantModelAdapter model) {
        this.registry = registry;
        this.model = model;
    }

    int resolveMaxSteps() {
        return runtimeConfigService != null ? runtimeConfigService.resolveReactMaxSteps() : 1;
    }

    public ObjectNode resolve(TenantContext ctx, String text) {
        return resolve(ctx, text, null, state -> { }, java.util.Collections.emptyList(), null);
    }

    public ObjectNode resolve(TenantContext ctx, String text, Consumer<ObjectNode> progressListener) {
        return resolve(ctx, text, null, state -> { }, java.util.Collections.emptyList(), progressListener);
    }

    ObjectNode resolve(TenantContext ctx, String text, JsonNode previous, Consumer<ObjectNode> remember) {
        return resolve(ctx, text, previous, remember, java.util.Collections.emptyList(), null);
    }

    ObjectNode resolve(TenantContext ctx, String text, JsonNode previous, Consumer<ObjectNode> remember,
                       List<String[]> recentTurns) {
        return resolve(ctx, text, previous, remember, recentTurns, null);
    }

    ObjectNode resolve(TenantContext ctx, String text, JsonNode previous, Consumer<ObjectNode> remember,
                       List<String[]> recentTurns, Consumer<ObjectNode> progressListener) {
        if (text == null || text.trim().isEmpty() || text.length() > 2000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 2000 个字符");
        CapabilityRegistry.requireScope(ctx);
        String traceId = UUID.randomUUID().toString();
        ObjectNode out = MerchantModelAdapter.JSON.createObjectNode().put("traceId", traceId);
        try { MerchantInputPolicy.requireShareable(text); }
        catch (MerchantInputPolicy.Rejected rejected) { return redactionRequired(out); }
        if (!registry.enabled()) return out.put("status", "UNAVAILABLE");
        java.util.List<ObjectNode> thinkingSteps = new java.util.ArrayList<>();
        try {
            emitStep(progressListener, thinkingSteps, "intent", "thinking", "running",
                    "正在理解问题并检索匹配的经营技能", "检查门店已授权能力与专业知识库");
            List<ObjectNode> allowed = registry.discover(ctx, null);
            if (allowed.isEmpty()) return out.put("status", "DENIED");
            ObjectNode context = ConversationContext.allowedState(allowed, previous);

            // 主动匹配并预加载专家经营技能（在 Step 1 前完成，避免模型遗漏加载）
            java.util.Set<String> preloadedSkills = new java.util.LinkedHashSet<>();
            String preloadedSkillGuidance = "";
            if (agentSkillRegistry != null && !agentSkillRegistry.isEmpty()) {
                List<String> matchedIds = agentSkillRegistry.matchForIntent(text, java.util.Collections.emptyList());
                if (!matchedIds.isEmpty()) {
                    emitStep(progressListener, thinkingSteps, "intent", "thinking", "completed",
                            "已完成意图解析，匹配到 " + matchedIds.size() + " 项专业经营技能", "");
                    for (String sid : matchedIds) {
                        String skillName = agentSkillRegistry.getDisplayName(sid);
                        emitStep(progressListener, thinkingSteps, "skill:" + sid, "skill", "running",
                                "正在查看并加载经营技能「" + skillName + "」", "加载行业方法论与计算口径");
                        preloadedSkills.add(sid);
                    }
                    preloadedSkillGuidance = agentSkillRegistry.buildOnDemandSkillGuidance(preloadedSkills, 4800);
                    for (String sid : preloadedSkills) {
                        String skillName = agentSkillRegistry.getDisplayName(sid);
                        emitStep(progressListener, thinkingSteps, "skill:" + sid, "skill", "completed",
                                "已调用经营技能「" + skillName + "」", "方法论与门店口径已就绪");
                    }
                } else {
                    emitStep(progressListener, thinkingSteps, "intent", "thinking", "completed",
                            "已完成意图解析，准备调取当前门店业务数据", "");
                }
            } else {
                emitStep(progressListener, thinkingSteps, "intent", "thinking", "completed",
                        "已完成意图解析，准备规划执行步骤", "");
            }

            int maxSteps = Math.max(1, resolveMaxSteps());
            if (maxSteps == 1) {
                emitStep(progressListener, thinkingSteps, "plan:1", "plan", "running",
                        "正在分析问题并规划执行方案", "");
                JsonNode answer;
                if (!preloadedSkillGuidance.isEmpty()) {
                    answer = model.plan(ctx, text, allowed, traceId, context,
                            java.util.Collections.emptyList(), 1, 1,
                            recentTurns != null ? recentTurns : java.util.Collections.emptyList(),
                            preloadedSkillGuidance);
                } else if (recentTurns != null && !recentTurns.isEmpty()) {
                    answer = model.plan(ctx, text, allowed, traceId, context, java.util.Collections.emptyList(), 1, 1, recentTurns);
                } else {
                    answer = context == null ? model.plan(ctx, text, allowed, traceId)
                            : model.plan(ctx, text, allowed, traceId, context);
                }
                emitStep(progressListener, thinkingSteps, "plan:1", "plan", "completed",
                        "已完成规划判断", "");
                ObjectNode singleResult = handleSingleStepAnswer(ctx, text, allowed, answer, traceId, remember, out,
                        preloadedSkills, preloadedSkillGuidance, thinkingSteps, progressListener);
                attachThinkingSteps(singleResult, thinkingSteps);
                return singleResult;
            }
            ObjectNode reactResult = runReactLoop(ctx, text, allowed, context, traceId, maxSteps, remember, out,
                    recentTurns, preloadedSkills, preloadedSkillGuidance, thinkingSteps, progressListener);
            attachThinkingSteps(reactResult, thinkingSteps);
            return reactResult;
        } catch (ResponseStatusException e) {
            return out.put("status", e.getStatus() == HttpStatus.FORBIDDEN ? "DENIED" : "UNAVAILABLE");
        } catch (MerchantInputPolicy.Rejected rejected) {
            return redactionRequired(out);
        } catch (IOException | RuntimeException e) {
            // Never disclose upstream bodies, business data, credentials or raw model text.
            LOG.warn("merchant_resolve_failed trace={} type={} msg={}", traceId, e.getClass().getSimpleName(), e.getMessage());
            return out.put("status", "UNAVAILABLE");
        }
    }

    private ObjectNode handleSingleStepAnswer(TenantContext ctx, String text, List<ObjectNode> allowed,
                                              JsonNode answer, String traceId, Consumer<ObjectNode> remember, ObjectNode out,
                                              java.util.Set<String> preloadedSkills, String preloadedSkillGuidance,
                                              java.util.List<ObjectNode> thinkingSteps, Consumer<ObjectNode> progressListener) {
        if (answer == null || !answer.isObject() || !answer.path("status").isTextual()) return out.put("status", "UNAVAILABLE");
        String status = answer.path("status").textValue();
        String modelReply = MerchantModelAdapter.sanitizeUserFacingReply(
                answer.path("reply").isTextual() ? answer.path("reply").textValue() : "");
        if ("ANSWER".equals(status) && !modelReply.isEmpty()) {
            attachLoadedSkills(out, preloadedSkills);
            out.put("status", "SUPPORTED")
                    .put("actionId", "ai.general.answer")
                    .put("version", 1)
                    .put("readOnly", true)
                    .put("reply", enforceWriteEvidenceGuard(text, modelReply,
                            java.util.Collections.emptyList(), java.util.Collections.emptyList()));
            return out;
        }
        if ("NEEDS_INPUT".equals(status) || "NOT_FOUND".equals(status)) {
            if (!modelReply.isEmpty()) {
                out.put("status", status);
                out.put("reply", modelReply);
                return out;
            }
            boolean simpleReplyOnly = answer.size() == 1
                    || (answer.size() == 2 && answer.has("reply") && answer.path("reply").isTextual());
            if (simpleReplyOnly) {
                out.put("status", status);
                return out;
            }
        }
        if (!isValidActionEnvelope(answer, status)) return out.put("status", "UNAVAILABLE");
        String actionId = answer.path("actionId").textValue();
        for (ObjectNode tool : allowed) {
            if (!tool.path("actionId").asText().equals(actionId)) continue;
            JsonNode args = answer.get("arguments");
            CandidateValidator.Result checked = CandidateValidator.check(tool.path("inputSchema"), args);
            if (checked == CandidateValidator.Result.INVALID) return out.put("status", "UNAVAILABLE");
            if (checked == CandidateValidator.Result.MISSING || "NEEDS_INPUT".equals(status)) {
                remember.accept(ConversationContext.compact(tool, args));
                out.put("status", "NEEDS_INPUT");
                if (!modelReply.isEmpty()) {
                    out.put("reply", modelReply);
                } else {
                    String missingHint = buildMissingFieldHint(tool, args);
                    if (!missingHint.isEmpty()) {
                        out.put("reply", missingHint);
                    }
                }
                return out;
            }
            int version = registry.requireCurrent(ctx, actionId, tool.path("version").asInt());
            remember.accept(ConversationContext.compact(tool, args));
            out.put("status", "SUPPORTED").put("actionId", actionId).put("version", version);
            out.set("arguments", args);
            CapabilitySpec spec = CapabilitySpec.find(actionId);
            boolean isRead = spec != null && "READ".equals(spec.text("risk"));
            out.put("readOnly", isRead);
            if (isRead && readQueryService != null) {
                String friendly = friendlyActionLabel(actionId);
                emitStep(progressListener, thinkingSteps, "tool:" + actionId + ":1", "tool", "running",
                        "正在读取「" + friendly + "」", "实时查询当前门店真实数据");
                try {
                    java.util.Map<String, Object> readRes = readQueryService.executeRead(ctx, actionId, args);
                    Object summaryObj = readRes.get("summary");
                    String factualSummary = MerchantModelAdapter.sanitizeUserFacingReply(
                            summaryObj != null ? summaryObj.toString() : "");
                    emitStep(progressListener, thinkingSteps, "tool:" + actionId + ":1", "tool", "completed",
                            "已获取「" + friendly + "」", briefLine(factualSummary));
                    String finalReply = factualSummary;
                    if (!factualSummary.isEmpty() && wantsAnalyticalInsight(text)) {
                        java.util.Set<String> activeSkills = new java.util.LinkedHashSet<>(preloadedSkills);
                        activeSkills.addAll(resolveActiveSkills(text, java.util.Collections.singletonList(actionId), null));
                        String skillGuidance = !preloadedSkillGuidance.isEmpty() && activeSkills.equals(preloadedSkills)
                                ? preloadedSkillGuidance : buildSkillGuidanceIfNeeded(activeSkills);
                        emitStep(progressListener, thinkingSteps, "synth", "synthesizing", "running",
                                "正在结合真实数据与经营技能排版方案", "整理核心结论与行动建议");
                        String insight = skillGuidance.isEmpty()
                                ? model.summarizeReadResult(ctx, text, actionId, factualSummary, readRes.get("data"), traceId)
                                : model.summarizeReadResult(ctx, text, actionId, factualSummary, readRes.get("data"), traceId, skillGuidance);
                        emitStep(progressListener, thinkingSteps, "synth", "synthesizing", "completed",
                                "经营分析与排版完成", "");
                        if (insight != null && !insight.isEmpty()) {
                            finalReply = factualSummary + "\n\n【AI 经营分析】\n" + MerchantModelAdapter.sanitizeUserFacingReply(insight);
                        }
                        attachLoadedSkills(out, activeSkills);
                    } else {
                        attachLoadedSkills(out, preloadedSkills);
                    }
                    if (!finalReply.isEmpty()) {
                        out.put("reply", MerchantModelAdapter.sanitizeUserFacingReply(finalReply));
                    }
                    out.set("readResult", MerchantModelAdapter.JSON.valueToTree(readRes.get("data")));
                } catch (RuntimeException readEx) {
                    emitStep(progressListener, thinkingSteps, "tool:" + actionId + ":1", "tool", "error",
                            "读取「" + friendly + "」失败", "门店数据查询出现异常");
                    LOG.warn("merchant_read_failed trace={} action={} type={}", traceId, actionId, readEx.getClass().getSimpleName());
                    out.put("reply", "已识别查询请求「" + friendly + "」，但读取门店数据时发生异常，请稍后重试。");
                }
            } else if (!isRead) {
                String friendly = friendlyActionLabel(actionId);
                String desc = spec != null ? spec.text("description") : friendly;
                out.put("requiresConfirmation", true);
                out.put("risk", spec != null ? spec.text("risk") : "MEDIUM");
                out.put("actionLabel", friendly);
                out.put("actionDescription", desc);
                out.put("reply", "已为您准备好「" + friendly + "」写入提案（当前尚未写入数据库），请在弹出的确认窗口中核对变更明细并点击「确认写入数据库」后生效。");
                emitStep(progressListener, thinkingSteps, "proposal:1", "write", "completed",
                        "已生成待确认写入提案「" + friendly + "」", "等待您弹窗核对并点击确认");
            }
            return out;
        }
        return out.put("status", "NOT_FOUND");
    }

    private ObjectNode runReactLoop(TenantContext ctx, String text, List<ObjectNode> allowed, ObjectNode context,
                                    String traceId, int maxSteps, Consumer<ObjectNode> remember, ObjectNode out,
                                    List<String[]> recentTurns, java.util.Set<String> preloadedSkills,
                                    String preloadedSkillGuidance, java.util.List<ObjectNode> thinkingSteps,
                                    Consumer<ObjectNode> progressListener) throws IOException {
        java.util.List<ObjectNode> observations = new java.util.ArrayList<>();
        java.util.List<ObjectNode> executedWrites = new java.util.ArrayList<>();
        java.util.List<ObjectNode> failedWrites = new java.util.ArrayList<>();
        java.util.Set<String> seenCalls = new java.util.HashSet<>();
        String lastActionId = null;
        int lastVersion = 1;
        JsonNode lastArgs = null;
        JsonNode lastReadData = null;

        for (int step = 1; step <= maxSteps; step++) {
            emitStep(progressListener, thinkingSteps, "plan:" + step, "plan", "running",
                    step == 1 ? "正在规划门店数据查询与分析路径" : "正在结合已获取数据规划下一步",
                    step == 1 ? "拆解所需门店数据与经营口径" : ("已完成 " + observations.size() + " 项数据核查"));
            JsonNode answer;
            try {
                if (preloadedSkillGuidance != null && !preloadedSkillGuidance.isEmpty()) {
                    answer = model.plan(ctx, text, allowed, traceId, context, observations, step, maxSteps,
                            recentTurns != null ? recentTurns : java.util.Collections.emptyList(),
                            preloadedSkillGuidance);
                } else if (recentTurns != null && !recentTurns.isEmpty()) {
                    answer = model.plan(ctx, text, allowed, traceId, context, observations, step, maxSteps, recentTurns);
                } else {
                    answer = model.plan(ctx, text, allowed, traceId, context, observations, step, maxSteps);
                }
            } catch (IOException | RuntimeException planEx) {
                emitStep(progressListener, thinkingSteps, "plan:" + step, "plan", "error",
                        "规划步骤遇到波动，准备整理已有结果", "");
                LOG.warn("merchant_react_step_failed trace={} step={} obsCount={} type={}",
                        traceId, step, observations.size(), planEx.getClass().getSimpleName());
                if (!observations.isEmpty()) {
                    break;
                }
                throw planEx;
            }
            if (answer == null || !answer.isObject() || !answer.path("status").isTextual()) {
                if (!observations.isEmpty()) break;
                return out.put("status", "UNAVAILABLE");
            }
            String status = answer.path("status").textValue();
            String modelReply = MerchantModelAdapter.sanitizeUserFacingReply(
                    answer.path("reply").isTextual() ? answer.path("reply").textValue() : "");

            if ("ANSWER".equals(status) && !modelReply.isEmpty()) {
                emitStep(progressListener, thinkingSteps, "plan:" + step, "plan", "completed",
                        "数据核查完毕，已完成方案整理", "");
                java.util.Set<String> allSkills = new java.util.LinkedHashSet<>(preloadedSkills);
                allSkills.addAll(resolveActiveSkills(text, collectActionIds(observations), observations));
                attachLoadedSkills(out, allSkills);
                String guardedReply = enforceWriteEvidenceGuard(text, modelReply, executedWrites, failedWrites);
                if (!observations.isEmpty()) {
                    return buildReactReadResult(out, lastActionId, lastVersion, lastArgs, lastReadData,
                            guardedReply, observations, maxSteps);
                }
                out.put("status", "SUPPORTED")
                        .put("actionId", "ai.general.answer")
                        .put("version", 1)
                        .put("readOnly", true)
                        .put("reply", guardedReply);
                attachReactTrace(out, observations, maxSteps);
                return out;
            }

            if ("NEEDS_INPUT".equals(status) || "NOT_FOUND".equals(status)) {
                emitStep(progressListener, thinkingSteps, "plan:" + step, "plan", "completed",
                        "需要补充必要信息后继续", "");
                if (!modelReply.isEmpty()) {
                    if (!observations.isEmpty()) break;
                    out.put("status", status);
                    out.put("reply", modelReply);
                    return out;
                }
                boolean simpleReplyOnly = answer.size() == 1
                        || (answer.size() == 2 && answer.has("reply") && answer.path("reply").isTextual());
                if (simpleReplyOnly) {
                    if (!observations.isEmpty()) break;
                    out.put("status", status);
                    return out;
                }
            }

            if (!isValidActionEnvelope(answer, status)) {
                if (!observations.isEmpty()) break;
                return out.put("status", "UNAVAILABLE");
            }

            String actionId = answer.path("actionId").textValue();
            ObjectNode matchedTool = null;
            for (ObjectNode tool : allowed) {
                if (tool.path("actionId").asText().equals(actionId)) {
                    matchedTool = tool;
                    break;
                }
            }
            if (matchedTool == null) {
                if (!observations.isEmpty()) break;
                return out.put("status", "NOT_FOUND");
            }

            JsonNode args = answer.get("arguments");
            CandidateValidator.Result checked = CandidateValidator.check(matchedTool.path("inputSchema"), args);
            if (checked == CandidateValidator.Result.INVALID) {
                if (!observations.isEmpty()) break;
                return out.put("status", "UNAVAILABLE");
            }
            if (checked == CandidateValidator.Result.MISSING || "NEEDS_INPUT".equals(status)) {
                emitStep(progressListener, thinkingSteps, "plan:" + step, "plan", "completed",
                        "已识别目标操作，待补充必填项", "");
                remember.accept(ConversationContext.compact(matchedTool, args));
                out.put("status", "NEEDS_INPUT");
                if (!modelReply.isEmpty()) {
                    out.put("reply", modelReply);
                } else {
                    String missingHint = buildMissingFieldHint(matchedTool, args);
                    if (!missingHint.isEmpty()) {
                        out.put("reply", missingHint);
                    }
                }
                attachReactTrace(out, observations, maxSteps);
                return out;
            }

            int version = registry.requireCurrent(ctx, actionId, matchedTool.path("version").asInt());
            CapabilitySpec spec = CapabilitySpec.find(actionId);
            boolean isRead = spec != null && "READ".equals(spec.text("risk"));
            String friendly = friendlyActionLabel(actionId);
            emitStep(progressListener, thinkingSteps, "plan:" + step, "plan", "completed",
                    "规划下一步：" + friendly, "");

            // 非敏感直写能力（manifest 显式声明 autoExecute=true，如 dish.aiProfile.batchSet）在 ReAct 内真实事务落库并回传权威回执
            if (!isRead && spec != null && spec.autoExecute() && actionDomains != null) {
                remember.accept(ConversationContext.compact(matchedTool, args));
                lastActionId = actionId;
                lastVersion = version;
                lastArgs = args;
                ObjectNode writeObs = MerchantModelAdapter.JSON.createObjectNode();
                writeObs.put("step", step);
                writeObs.put("actionId", actionId);
                emitStep(progressListener, thinkingSteps, "write:" + actionId + ":" + step, "write", "running",
                        "正在执行「" + friendly + "」", "调用后端事务接口写入当前门店数据库");
                try {
                    @SuppressWarnings("unchecked")
                    java.util.Map<String, Object> argsMap = MerchantModelAdapter.JSON.convertValue(args, java.util.Map.class);
                    java.util.Map<String, Object> receipt = actionDomains.executeDirect(ctx, actionId, traceId, argsMap);
                    JsonNode receiptTree = MerchantModelAdapter.JSON.valueToTree(receipt);
                    int appliedCount = receiptTree.path("appliedCount").asInt(0);
                    String writeSummary = "【后端真实写入成功】" + friendly + " 已实际落库 " + appliedCount + " 条记录（门店 #"
                            + receiptTree.path("shopId").asText("-") + "）。";
                    writeObs.put("executed", true);
                    writeObs.put("summary", writeSummary);
                    writeObs.set("data", receiptTree);
                    observations.add(writeObs);
                    executedWrites.add(writeObs);
                    lastReadData = receiptTree;
                    emitStep(progressListener, thinkingSteps, "write:" + actionId + ":" + step, "write", "completed",
                            "已完成「" + friendly + "」", "接口返回成功，实际落库 " + appliedCount + " 条");
                    if (answer.path("done").asBoolean(false)) {
                        String doneReply = enforceWriteEvidenceGuard(text,
                                modelReply.isEmpty() ? writeSummary : modelReply, executedWrites, failedWrites);
                        attachLoadedSkills(out, preloadedSkills);
                        return buildReactReadResult(out, lastActionId, lastVersion, lastArgs, lastReadData,
                                doneReply, observations, maxSteps);
                    }
                    continue;
                } catch (RuntimeException writeEx) {
                    String safeErr = safeUserWriteError(writeEx);
                    emitStep(progressListener, thinkingSteps, "write:" + actionId + ":" + step, "write", "error",
                            "执行「" + friendly + "」未成功", briefLine(safeErr));
                    LOG.warn("merchant_react_direct_write_failed trace={} step={} action={} msg={}",
                            traceId, step, actionId, writeEx.getMessage());
                    String errSummary = "【后端写入失败，数据库未变更】" + friendly + " 失败原因：" + safeErr;
                    writeObs.put("executed", false);
                    writeObs.put("summary", errSummary);
                    writeObs.set("data", MerchantModelAdapter.JSON.createObjectNode().put("error", safeErr));
                    observations.add(writeObs);
                    failedWrites.add(writeObs);
                    continue;
                }
            }

            // 所有受控写操作严格终止 ReAct 循环，返回待人工确认提案并由前端弹出明确写入说明与确定按钮（绝不静默落库）
            if (!isRead) {
                remember.accept(ConversationContext.compact(matchedTool, args));
                out.put("status", "SUPPORTED").put("actionId", actionId).put("version", version);
                out.set("arguments", args);
                out.put("readOnly", false);
                out.put("requiresConfirmation", true);
                out.put("risk", spec != null ? spec.text("risk") : "MEDIUM");
                out.put("actionLabel", friendly);
                String desc = spec != null ? spec.text("description") : friendly;
                out.put("actionDescription", desc);
                String prefix = observations.isEmpty() ? "" : ("已通过 " + observations.size() + " 步核查门店真实数据，");
                out.put("reply", prefix + "已为您准备好「" + friendly + "」写入提案（当前尚未写入数据库），请在弹出的确认窗口中核对变更说明并点击「确认写入数据库」后生效。");
                emitStep(progressListener, thinkingSteps, "proposal:" + step, "write", "completed",
                        "已生成待确认写入提案「" + friendly + "」", "等待您弹窗核对并点击确认");
                attachLoadedSkills(out, preloadedSkills);
                attachReactTrace(out, observations, maxSteps);
                return out;
            }

            // 只读工具防死循环检测
            String callSig = actionId + "|" + MerchantModelAdapter.JSON.writeValueAsString(args);
            if (!seenCalls.add(callSig)) {
                break;
            }

            remember.accept(ConversationContext.compact(matchedTool, args));
            lastActionId = actionId;
            lastVersion = version;
            lastArgs = args;

            boolean isSkillLoad = "skill.load.read".equals(actionId);
            String stepKey = (isSkillLoad ? "skill-read:" : "tool:") + actionId + ":" + step;
            String stepPhase = isSkillLoad ? "skill" : "tool";
            String runTitle;
            String doneTitle;
            if (isSkillLoad) {
                String sid = args.path("skillId").asText("").trim();
                String sec = args.path("section").asText("core").trim();
                String sName = agentSkillRegistry != null ? agentSkillRegistry.getDisplayName(sid) : sid;
                String secLabel = "core".equals(sec) ? "" : "（进阶章节）";
                runTitle = "正在查看并调用经营技能「" + sName + "」" + secLabel;
                doneTitle = "已调用经营技能「" + sName + "」" + secLabel;
            } else {
                runTitle = "正在读取「" + friendly + "」";
                doneTitle = "已获取「" + friendly + "」";
            }
            emitStep(progressListener, thinkingSteps, stepKey, stepPhase, "running", runTitle,
                    isSkillLoad ? "按需读取专业经营方法论" : "实时查询当前门店业务数据");

            String factualSummary = "";
            JsonNode readDataTree = MerchantModelAdapter.JSON.createObjectNode();
            if (readQueryService != null) {
                try {
                    java.util.Map<String, Object> readRes = readQueryService.executeRead(ctx, actionId, args);
                    Object summaryObj = readRes.get("summary");
                    factualSummary = MerchantModelAdapter.sanitizeUserFacingReply(
                            summaryObj != null ? summaryObj.toString() : "");
                    readDataTree = MerchantModelAdapter.JSON.valueToTree(readRes.get("data"));
                    emitStep(progressListener, thinkingSteps, stepKey, stepPhase, "completed", doneTitle,
                            briefLine(factualSummary));
                } catch (RuntimeException readEx) {
                    emitStep(progressListener, thinkingSteps, stepKey, stepPhase, "error",
                            "读取「" + friendly + "」出现异常", "已跳过并继续汇总其他数据");
                    LOG.warn("merchant_react_read_failed trace={} step={} action={} type={}",
                            traceId, step, actionId, readEx.getClass().getSimpleName());
                    factualSummary = "执行「" + friendly + "」时发生异常";
                }
            }
            lastReadData = readDataTree;

            ObjectNode obs = MerchantModelAdapter.JSON.createObjectNode();
            obs.put("step", step);
            obs.put("actionId", actionId);
            obs.set("arguments", args);
            obs.put("summary", factualSummary);
            obs.set("data", readDataTree);
            observations.add(obs);

            boolean modelMarkedDone = answer.path("done").asBoolean(false);
            if (modelMarkedDone) {
                return finalizeReactObservations(ctx, text, traceId, maxSteps, out, lastActionId, lastVersion,
                        lastArgs, lastReadData, observations, executedWrites, failedWrites, recentTurns,
                        preloadedSkills, preloadedSkillGuidance, thinkingSteps, progressListener);
            }
        }

        if (observations.isEmpty()) {
            return out.put("status", "UNAVAILABLE");
        }
        return finalizeReactObservations(ctx, text, traceId, maxSteps, out, lastActionId, lastVersion,
                lastArgs, lastReadData, observations, executedWrites, failedWrites, recentTurns,
                preloadedSkills, preloadedSkillGuidance, thinkingSteps, progressListener);
    }

    private ObjectNode finalizeReactObservations(TenantContext ctx, String text, String traceId, int maxSteps,
                                                 ObjectNode out, String lastActionId, int lastVersion,
                                                 JsonNode lastArgs, JsonNode lastReadData,
                                                 List<ObjectNode> observations, List<ObjectNode> executedWrites,
                                                 List<ObjectNode> failedWrites, List<String[]> recentTurns,
                                                 java.util.Set<String> preloadedSkills, String preloadedSkillGuidance,
                                                 List<ObjectNode> thinkingSteps, Consumer<ObjectNode> progressListener) {
        java.util.Set<String> activeSkills = new java.util.LinkedHashSet<>(preloadedSkills);
        java.util.Set<String> resolved = resolveActiveSkills(text, collectActionIds(observations), observations);
        for (String sid : resolved) {
            if (!activeSkills.contains(sid)) {
                String sName = agentSkillRegistry != null ? agentSkillRegistry.getDisplayName(sid) : sid;
                emitStep(progressListener, thinkingSteps, "skill:" + sid, "skill", "running",
                        "正在补充加载经营技能「" + sName + "」", "按调用的数据能力匹配专业框架");
                activeSkills.add(sid);
            }
        }
        String skillGuidance;
        if (activeSkills.equals(preloadedSkills) && preloadedSkillGuidance != null && !preloadedSkillGuidance.isEmpty()) {
            skillGuidance = preloadedSkillGuidance;
        } else {
            skillGuidance = buildSkillGuidanceIfNeeded(activeSkills);
            for (String sid : activeSkills) {
                if (!preloadedSkills.contains(sid)) {
                    String sName = agentSkillRegistry != null ? agentSkillRegistry.getDisplayName(sid) : sid;
                    emitStep(progressListener, thinkingSteps, "skill:" + sid, "skill", "completed",
                            "已调用经营技能「" + sName + "」", "已融入分析口径");
                }
            }
        }

        String finalReply;
        if (observations.size() == 1) {
            String factualSummary = MerchantModelAdapter.sanitizeUserFacingReply(
                    observations.get(0).path("summary").asText(""));
            finalReply = factualSummary;
            if (!factualSummary.isEmpty() && (wantsAnalyticalInsight(text) || !skillGuidance.isEmpty())) {
                emitStep(progressListener, thinkingSteps, "synth", "synthesizing", "running",
                        "正在结合真实数据与经营技能排版方案", "整理结构化结论与执行清单");
                String insight = skillGuidance.isEmpty()
                        ? model.summarizeReadResult(ctx, text, lastActionId, factualSummary, lastReadData, traceId)
                        : model.summarizeReadResult(ctx, text, lastActionId, factualSummary, lastReadData, traceId, skillGuidance);
                emitStep(progressListener, thinkingSteps, "synth", "synthesizing", "completed",
                        "方案整理与排版完成", "");
                if (insight != null && !insight.isEmpty()) {
                    finalReply = factualSummary + "\n\n【AI 经营分析】\n" + MerchantModelAdapter.sanitizeUserFacingReply(insight);
                }
            }
        } else {
            emitStep(progressListener, thinkingSteps, "synth", "synthesizing", "running",
                    "正在结合多源真实数据与经营技能排版方案", "汇总数据表格与可执行建议");
            String synth = model.summarizeObservations(ctx, text, observations, traceId,
                    skillGuidance.isEmpty() ? null : skillGuidance, recentTurns);
            emitStep(progressListener, thinkingSteps, "synth", "synthesizing", "completed",
                    "方案整理与排版完成", "");
            finalReply = (synth != null && !synth.isEmpty())
                    ? MerchantModelAdapter.sanitizeUserFacingReply(synth)
                    : MerchantModelAdapter.sanitizeUserFacingReply(joinObservationSummaries(observations));
        }
        attachLoadedSkills(out, activeSkills);
        return buildReactReadResult(out, lastActionId, lastVersion, lastArgs, lastReadData,
                enforceWriteEvidenceGuard(text, MerchantModelAdapter.sanitizeUserFacingReply(finalReply),
                        executedWrites, failedWrites), observations, maxSteps);
    }

    private static void emitStep(Consumer<ObjectNode> listener, List<ObjectNode> thinkingSteps,
                                 String key, String phase, String status, String title, String detail) {
        ObjectNode ev = MerchantModelAdapter.JSON.createObjectNode();
        ev.put("key", key);
        ev.put("phase", phase);
        ev.put("status", status);
        ev.put("title", title);
        if (detail != null && !detail.trim().isEmpty()) {
            ev.put("detail", detail.trim());
        }
        ev.put("ts", System.currentTimeMillis());
        if (thinkingSteps != null) {
            boolean replaced = false;
            for (int i = 0; i < thinkingSteps.size(); i++) {
                if (key.equals(thinkingSteps.get(i).path("key").asText())) {
                    thinkingSteps.set(i, ev);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) {
                thinkingSteps.add(ev);
            }
        }
        if (listener != null) {
            try {
                listener.accept(ev.deepCopy());
            } catch (RuntimeException ignored) {
                // 客户端断开流式连接时不影响服务端正常收尾
            }
        }
    }

    private static void attachThinkingSteps(ObjectNode out, List<ObjectNode> thinkingSteps) {
        if (out == null || thinkingSteps == null || thinkingSteps.isEmpty()) return;
        com.fasterxml.jackson.databind.node.ArrayNode arr = out.putArray("thinkingSteps");
        for (ObjectNode step : thinkingSteps) {
            arr.add(step);
        }
    }

    private static String briefLine(String text) {
        if (text == null) return "";
        String one = text.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s{2,}", " ").trim();
        return one.length() > 64 ? one.substring(0, 64) + "…" : one;
    }

    private static String safeUserWriteError(Throwable ex) {
        if (ex == null) return "服务端写入校验未通过，请稍后重试";
        if (ex instanceof com.lanf.common.ApiException || ex instanceof IllegalArgumentException) {
            String msg = ex.getMessage();
            if (msg != null && !msg.trim().isEmpty() && !msg.contains("SQL") && !msg.contains("Exception")) {
                return msg.trim();
            }
        }
        return "服务端写入校验或数据保存异常，已安全回滚（数据库未变更）";
    }

    static String friendlyActionLabel(String actionId) {
        if (actionId == null || actionId.trim().isEmpty()) return "门店业务数据";
        switch (actionId.trim()) {
            case "prep.forecast.read": return "门店智能备货预测";
            case "inventory.stock.read": return "原料库存与进货价";
            case "weather.forecast.read": return "实时与未来天气预报";
            case "report.overview.read": return "门店营业概览";
            case "report.topDishes.read": return "热销菜品排行";
            case "daily.close.read": return "日结对账记录";
            case "order.recent.read": return "近期订单明细";
            case "member.summary.read": return "会员储值与优惠券概况";
            case "table.live.read": return "实时桌台与客流状态";
            case "map.poi.search": return "周边商圈与竞品检索";
            case "dish.catalog.search": return "门店菜品目录";
            case "dish.aiProfile.read": return "菜品 AI 配餐画像";
            case "dish.aiProfile.batchSet": return "批量更新菜品 AI 配餐画像";
            case "store.profile.read": return "门店基础配置";
            case "purchase.create": return "采购入库单";
            case "expense.create": return "经营费用登记";
            case "product.price.update": return "菜品价格调整";
            case "payment.channel.update": return "支付通道调整";
            case "inventory.adjustDishStock": return "菜品库存调整";
            case "staff.scheduleShift": return "员工排班调整";
            case "marketing.createDraft": return "营销活动草稿";
            case "skill.load.read": return "专业经营技能指南";
            default:
                CapabilitySpec spec = CapabilitySpec.find(actionId);
                return spec != null && !spec.text("description").isEmpty() ? spec.text("description") : "门店业务查询";
        }
    }

    private static String enforceWriteEvidenceGuard(String userText, String reply,
                                                    java.util.List<ObjectNode> executedWrites,
                                                    java.util.List<ObjectNode> failedWrites) {
        String text = reply == null ? "" : reply.trim();
        StringBuilder suffix = new StringBuilder();
        if (executedWrites != null && !executedWrites.isEmpty()) {
            int totalApplied = 0;
            String shopLabel = "";
            java.util.List<String> dishIds = new java.util.ArrayList<>();
            for (ObjectNode w : executedWrites) {
                totalApplied += w.path("data").path("appliedCount").asInt(0);
                if (shopLabel.isEmpty() && w.path("data").has("shopId")) {
                    shopLabel = "（门店 #" + w.path("data").path("shopId").asText() + "）";
                }
                JsonNode idsNode = w.path("data").path("dishIds");
                if (idsNode.isArray()) {
                    for (JsonNode idNode : idsNode) {
                        if (dishIds.size() < 20) dishIds.add(idNode.asText());
                    }
                }
            }
            if (!text.contains("【后端真实执行回执】")) {
                suffix.append("\n\n【后端真实执行回执】接口返回成功：实际落库 ")
                        .append(executedWrites.size()).append(" 批、共 ")
                        .append(totalApplied).append(" 条记录").append(shopLabel);
                if (!dishIds.isEmpty()) {
                    suffix.append("，涉及菜品编号：").append(String.join("、", dishIds));
                }
                suffix.append("。");
            }
        }
        if (failedWrites != null && !failedWrites.isEmpty()) {
            String firstErr = failedWrites.get(0).path("data").path("error").asText("未知错误");
            suffix.append("\n\n【后端写入失败回执】本次有 ").append(failedWrites.size())
                    .append(" 批写入接口返回失败（").append(firstErr).append("），失败批次未落库。");
        }
        boolean noSuccessWrite = executedWrites == null || executedWrites.isEmpty();
        if (noSuccessWrite && (failedWrites == null || failedWrites.isEmpty()) && !text.isEmpty()) {
            boolean claimsSuccess = WRITE_SUCCESS_CLAIM_PATTERN.matcher(text).find()
                    && !WRITE_NEGATION_PATTERN.matcher(text).find();
            boolean askedToWrite = userText != null && USER_WRITE_INTENT_PATTERN.matcher(userText).find();
            if (claimsSuccess || (askedToWrite && !text.contains("【接口执行核验"))) {
                suffix.append("\n\n【接口执行核验：未执行写入】本轮未收到任何后端写入成功回执，数据库尚未发生实际变更。");
            }
        }
        return suffix.length() == 0 ? text : (text + suffix);
    }

    private java.util.Set<String> resolveActiveSkills(String text, java.util.Collection<String> calledActions,
                                                      List<ObjectNode> observations) {
        java.util.Set<String> active = new java.util.LinkedHashSet<>();
        if (observations != null) {
            for (ObjectNode obs : observations) {
                if ("skill.load.read".equals(obs.path("actionId").asText())) {
                    String sid = obs.path("arguments").path("skillId").asText("").trim();
                    if (!sid.isEmpty()) active.add(sid);
                }
            }
        }
        if (agentSkillRegistry != null && !agentSkillRegistry.isEmpty()) {
            active.addAll(agentSkillRegistry.matchForIntent(text, calledActions));
        }
        return active;
    }

    private String buildSkillGuidanceIfNeeded(java.util.Set<String> activeSkills) {
        if (agentSkillRegistry == null || activeSkills == null || activeSkills.isEmpty()) {
            return "";
        }
        return agentSkillRegistry.buildOnDemandSkillGuidance(activeSkills, 4800);
    }

    private static java.util.List<String> collectActionIds(List<ObjectNode> observations) {
        if (observations == null || observations.isEmpty()) return java.util.Collections.emptyList();
        java.util.List<String> ids = new java.util.ArrayList<>(observations.size());
        for (ObjectNode obs : observations) {
            String aid = obs.path("actionId").asText("");
            if (!aid.isEmpty()) ids.add(aid);
        }
        return ids;
    }

    private static void attachLoadedSkills(ObjectNode out, java.util.Set<String> activeSkills) {
        if (out == null || activeSkills == null || activeSkills.isEmpty()) return;
        com.fasterxml.jackson.databind.node.ArrayNode arr = out.putArray("loadedSkills");
        for (String sid : activeSkills) {
            arr.add(sid);
        }
    }

    private static ObjectNode buildReactReadResult(ObjectNode out, String actionId, int version, JsonNode args,
                                                   JsonNode readData, String reply, List<ObjectNode> observations, int maxSteps) {
        out.put("status", "SUPPORTED");
        if (actionId != null) {
            out.put("actionId", actionId).put("version", version);
        }
        if (args != null) {
            out.set("arguments", args);
        }
        out.put("readOnly", true);
        if (reply != null && !reply.isEmpty()) {
            out.put("reply", reply);
        }
        if (readData != null) {
            out.set("readResult", readData);
        }
        attachReactTrace(out, observations, maxSteps);
        return out;
    }

    private static void attachReactTrace(ObjectNode out, List<ObjectNode> observations, int maxSteps) {
        if (observations == null || observations.isEmpty()) return;
        com.fasterxml.jackson.databind.node.ArrayNode arr = out.putArray("reactSteps");
        for (ObjectNode obs : observations) {
            ObjectNode stepView = arr.addObject();
            stepView.put("step", obs.path("step").asInt());
            stepView.put("actionId", obs.path("actionId").asText());
            stepView.set("arguments", obs.path("arguments"));
            stepView.put("summary", obs.path("summary").asText());
        }
        out.put("reactStepCount", observations.size());
        out.put("reactMaxSteps", maxSteps);
    }

    private static String joinObservationSummaries(List<ObjectNode> observations) {
        StringBuilder sb = new StringBuilder();
        for (ObjectNode obs : observations) {
            String s = obs.path("summary").asText("").trim();
            if (!s.isEmpty()) {
                if (sb.length() > 0) sb.append("\n\n");
                sb.append(s);
            }
        }
        return sb.toString();
    }

    private static boolean isValidActionEnvelope(JsonNode answer, String status) {
        if (!("SUPPORTED".equals(status) || "NEEDS_INPUT".equals(status))) return false;
        if (!answer.path("actionId").isTextual() || !answer.path("arguments").isObject()) return false;
        int allowedFields = 3;
        if (answer.has("reply")) {
            if (!answer.path("reply").isTextual()) return false;
            allowedFields++;
        }
        if (answer.has("done")) {
            if (!answer.path("done").isBoolean()) return false;
            allowedFields++;
        }
        return answer.size() == allowedFields;
    }

    private static boolean wantsAnalyticalInsight(String text) {
        if (text == null) return false;
        String[] cues = {"分析", "建议", "怎么样", "好不好", "原因", "为什么", "对比", "趋势", "优化", "诊断", "总结", "评估", "复盘", "如何", "怎么", "预算", "备货", "采购", "买多少", "方案", "计划", "营销", "活动", "预测", "预估", "排班"};
        for (String cue : cues) {
            if (text.contains(cue)) return true;
        }
        return false;
    }

    private static String buildMissingFieldHint(ObjectNode tool, JsonNode args) {
        JsonNode required = tool.path("inputSchema").path("required");
        if (!required.isArray() || required.size() == 0) return "";
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (JsonNode req : required) {
            String field = req.asText("");
            if (!field.isEmpty() && (args == null || !args.has(field) || args.get(field).isNull())) {
                missing.add(field);
            }
        }
        if (missing.isEmpty()) return "";
        String desc = tool.path("description").asText(tool.path("actionId").asText("该操作"));
        return "已识别意图「" + desc + "」，还需补充以下必填参数：" + String.join("、", missing) + "。";
    }

    private static ObjectNode redactionRequired(ObjectNode response) {
        return response.put("status","NEEDS_INPUT")
                .put("reasonCode",MerchantInputPolicy.Rejected.CODE)
                .put("message",MerchantInputPolicy.Rejected.HINT)
                .put("reply",MerchantInputPolicy.Rejected.HINT);
    }
}
