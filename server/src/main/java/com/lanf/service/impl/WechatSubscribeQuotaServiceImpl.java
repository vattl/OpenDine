package com.lanf.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.SubscribeSceneTemplate;
import com.lanf.entity.SubscribeSendLog;
import com.lanf.entity.UserSubscribeQuota;
import com.lanf.mapper.SubscribeSceneTemplateMapper;
import com.lanf.mapper.SubscribeSendLogMapper;
import com.lanf.mapper.UserSubscribeQuotaMapper;
import com.lanf.service.IWechatSubscribeQuotaService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class WechatSubscribeQuotaServiceImpl implements IWechatSubscribeQuotaService {

    @Autowired(required = false)
    private SubscribeSceneTemplateMapper sceneTemplateMapper;

    @Autowired(required = false)
    private UserSubscribeQuotaMapper quotaMapper;

    @Autowired(required = false)
    private SubscribeSendLogMapper sendLogMapper;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{([a-zA-Z0-9_]+)\\}");

    @Override
    public Map<String, Object> getPromptDecision(String openid, String sceneCode) {
        return getPromptDecision(openid, sceneCode, null);
    }

    @Override
    public Map<String, Object> getPromptDecision(String openid, String sceneCode, String triggerPoint) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!StringUtils.hasText(openid)) {
            out.put("need_prompt", false);
            out.put("reason", "OPENID_REQUIRED");
            out.put("tmpl_ids", Collections.emptyList());
            return out;
        }

        // 1. 获取目标场景列表（启用中）
        QueryWrapper<SubscribeSceneTemplate> qw = new QueryWrapper<SubscribeSceneTemplate>().eq("is_active", 1);
        if (StringUtils.hasText(triggerPoint)) {
            qw.eq("trigger_point", triggerPoint.trim());
        }

        if (StringUtils.hasText(sceneCode)) {
            String[] parts = sceneCode.split("[,;\\s]+");
            List<String> codes = new ArrayList<>();
            for (String part : parts) {
                if (StringUtils.hasText(part)) {
                    codes.add(part.trim());
                }
            }
            if (codes.size() == 1) {
                qw.eq("scene_code", codes.get(0));
            } else if (codes.size() > 1) {
                qw.in("scene_code", codes);
            }
        }
        qw.orderByDesc("priority").orderByAsc("id");
        List<SubscribeSceneTemplate> scenes = sceneTemplateMapper != null ? sceneTemplateMapper.selectList(qw) : Collections.emptyList();
        if (scenes.isEmpty()) {
            out.put("need_prompt", false);
            out.put("reason", "NO_ACTIVE_SCENES");
            out.put("tmpl_ids", Collections.emptyList());
            return out;
        }

        // 2. 查询用户各场景已有的配额记录（同时按 scene_code 与 (scene_code:template_id) 建立索引）
        List<UserSubscribeQuota> userQuotas = quotaMapper != null
                ? quotaMapper.selectList(new QueryWrapper<UserSubscribeQuota>().eq("openid", openid.trim()))
                : Collections.emptyList();
        Map<String, UserSubscribeQuota> quotaBySceneAndTmpl = new HashMap<>();
        Map<String, UserSubscribeQuota> legacyQuotaByScene = new HashMap<>();
        for (UserSubscribeQuota q : userQuotas) {
            if (q != null && q.getScene_code() != null) {
                String sc = q.getScene_code().trim();
                if (StringUtils.hasText(q.getTemplate_id())) {
                    quotaBySceneAndTmpl.put(sc + ":" + q.getTemplate_id().trim(), q);
                } else {
                    legacyQuotaByScene.put(sc, q);
                }
            }
        }

        List<String> promptTmplIds = new ArrayList<>();
        List<Map<String, Object>> sceneDecisions = new ArrayList<>();
        boolean anyNeedPrompt = false;

        for (SubscribeSceneTemplate st : scenes) {
            String sc = st.getScene_code() != null ? st.getScene_code().trim() : "";
            String tmplId = st.getTemplate_id() != null ? st.getTemplate_id().trim() : "";
            UserSubscribeQuota uq = null;
            if (StringUtils.hasText(tmplId)) {
                uq = quotaBySceneAndTmpl.get(sc + ":" + tmplId);
            }
            if (uq == null) {
                uq = legacyQuotaByScene.get(sc);
            }

            int quota = (uq != null && uq.getAvailable_quota() != null) ? uq.getAvailable_quota() : 0;
            int banStatus = (uq != null && uq.getBan_status() != null) ? uq.getBan_status() : 0;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("scene_code", sc);
            item.put("template_id", tmplId);
            item.put("title", st.getTitle());
            item.put("priority", st.getPriority() != null ? st.getPriority() : 0);
            item.put("available_quota", quota);

            if (quota > 0) {
                // 已有额度，无需打扰
                item.put("need_prompt", false);
                item.put("reason", "HAS_AVAILABLE_QUOTA");
            } else if (banStatus == 1) {
                // 用户已永久拒绝
                item.put("need_prompt", false);
                item.put("reason", "USER_PERMANENTLY_DECLINED");
            } else {
                // 额度为0，需要引导用户授权
                item.put("need_prompt", true);
                item.put("reason", "QUOTA_EXHAUSTED");
                anyNeedPrompt = true;
                if (StringUtils.hasText(tmplId) && !promptTmplIds.contains(tmplId)) {
                    promptTmplIds.add(tmplId);
                }
            }
            sceneDecisions.add(item);
        }

        // 微信规定一次最多支持 3 个模板 ID
        if (promptTmplIds.size() > 3) {
            promptTmplIds = promptTmplIds.subList(0, 3);
        }

        out.put("need_prompt", anyNeedPrompt);
        out.put("tmpl_ids", promptTmplIds);
        out.put("scene_decisions", sceneDecisions);
        return out;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reportAuthResult(String openid, String sceneCode, Map<String, String> authResults) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!StringUtils.hasText(openid) || authResults == null || authResults.isEmpty()) {
            out.put("status", "IGNORED");
            out.put("message", "openid 或 authResults 不能为空");
            return out;
        }

        // 建立 template_id 到 scene_code 映射
        Map<String, String> tmplToScene = new HashMap<>();
        if (sceneTemplateMapper != null) {
            List<SubscribeSceneTemplate> list = sceneTemplateMapper.selectList(new QueryWrapper<SubscribeSceneTemplate>().eq("is_active", 1));
            for (SubscribeSceneTemplate s : list) {
                if (s != null && s.getTemplate_id() != null && s.getScene_code() != null) {
                    tmplToScene.put(s.getTemplate_id().trim(), s.getScene_code());
                }
            }
        }

        int acceptTotal = 0;
        int rejectTotal = 0;

        for (Map.Entry<String, String> entry : authResults.entrySet()) {
            String tmplId = entry.getKey() != null ? entry.getKey().trim() : "";
            String result = entry.getValue() != null ? entry.getValue().trim().toLowerCase(Locale.ROOT) : "";

            if (!StringUtils.hasText(tmplId)) continue;

            // 优先从已激活场景模板映射中提取真实业务场景；若未命中且上报附带了单场景编码，则兜底继承；多场景组合或无场景时兜底 COMMON
            String resolvedScene = tmplToScene.get(tmplId);
            if (!StringUtils.hasText(resolvedScene)) {
                if (StringUtils.hasText(sceneCode) && !sceneCode.contains(",") && !sceneCode.contains(";")) {
                    resolvedScene = sceneCode.trim();
                } else {
                    resolvedScene = "COMMON";
                }
            }

            if ("accept".equals(result)) {
                if (quotaMapper != null) {
                    quotaMapper.recordAccept(openid.trim(), resolvedScene, tmplId);
                }
                acceptTotal++;
                log.info("[subscribe-quota] Recorded accept for openid={}, scene={}, tmpl={}", openid, resolvedScene, tmplId);
            } else if ("reject".equals(result)) {
                if (quotaMapper != null) {
                    quotaMapper.recordReject(openid.trim(), resolvedScene, tmplId, 0);
                }
                rejectTotal++;
                log.info("[subscribe-quota] Recorded reject for openid={}, scene={}, tmpl={}", openid, resolvedScene, tmplId);
            } else if ("ban".equals(result)) {
                if (quotaMapper != null) {
                    quotaMapper.recordReject(openid.trim(), resolvedScene, tmplId, 1);
                }
                rejectTotal++;
                log.warn("[subscribe-quota] User permanently banned subscribe for openid={}, scene={}, tmpl={}", openid, resolvedScene, tmplId);
            }
        }

        out.put("status", "SUCCESS");
        out.put("accepted", acceptTotal);
        out.put("rejected", rejectTotal);
        out.put("quotas", getUserQuotaSummary(openid));
        return out;
    }

    @Override
    public boolean hasAvailableQuota(String openid, String sceneCode) {
        if (!StringUtils.hasText(openid) || !StringUtils.hasText(sceneCode) || quotaMapper == null) {
            return false;
        }
        List<UserSubscribeQuota> list = quotaMapper.selectList(new QueryWrapper<UserSubscribeQuota>()
                .eq("openid", openid.trim())
                .eq("scene_code", sceneCode.trim())
                .gt("available_quota", 0));
        return list != null && !list.isEmpty();
    }

    @Override
    public SubscribeSceneTemplate getActiveTemplateByScene(String sceneCode) {
        List<SubscribeSceneTemplate> list = listActiveTemplatesByScene(sceneCode);
        return (list != null && !list.isEmpty()) ? list.get(0) : null;
    }

    @Override
    public List<SubscribeSceneTemplate> listActiveTemplatesByScene(String sceneCode) {
        if (!StringUtils.hasText(sceneCode) || sceneTemplateMapper == null) {
            return Collections.emptyList();
        }
        List<SubscribeSceneTemplate> list = sceneTemplateMapper.selectList(new QueryWrapper<SubscribeSceneTemplate>()
                .eq("scene_code", sceneCode.trim())
                .eq("is_active", 1)
                .orderByDesc("priority")
                .orderByAsc("id"));
        return list != null ? list : Collections.emptyList();
    }

    @Override
    public SubscribeSceneTemplate getAvailableTemplateForUser(String openid, String sceneCode) {
        if (!StringUtils.hasText(sceneCode)) {
            return null;
        }
        List<SubscribeSceneTemplate> templates = listActiveTemplatesByScene(sceneCode);
        if (templates.isEmpty()) {
            return null;
        }
        if (!StringUtils.hasText(openid) || quotaMapper == null) {
            return templates.get(0);
        }

        List<UserSubscribeQuota> quotas = quotaMapper.selectList(new QueryWrapper<UserSubscribeQuota>()
                .eq("openid", openid.trim())
                .eq("scene_code", sceneCode.trim())
                .gt("available_quota", 0));
        if (quotas != null && !quotas.isEmpty()) {
            Set<String> quotaTmplIds = new HashSet<>();
            for (UserSubscribeQuota q : quotas) {
                if (q.getTemplate_id() != null) {
                    quotaTmplIds.add(q.getTemplate_id().trim());
                }
            }
            for (SubscribeSceneTemplate t : templates) {
                if (t != null && t.getTemplate_id() != null && quotaTmplIds.contains(t.getTemplate_id().trim())) {
                    return t;
                }
            }
        }
        return templates.get(0);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void handleSendResult(String openid, String sceneCode, String templateId,
                                  int errcode, String errmsg, String bizNo,
                                  long durationMs, String payloadSummary) {
        if (quotaMapper == null || sendLogMapper == null) {
            throw new IllegalStateException("订阅配额或发送日志存储未配置");
        }
        if (!StringUtils.hasText(openid) || !StringUtils.hasText(sceneCode)) {
            throw new IllegalArgumentException("openid和sceneCode不能为空");
        }
        String user = openid.trim();
        String scene = sceneCode.trim();
        String template = StringUtils.hasText(templateId) ? templateId.trim() : "";
        // 同一事务锁住精确记录；无模板只认legacy空记录，未知模板不回退其他额度。
        UserSubscribeQuota current = quotaMapper.selectForSendResult(user, scene, template);
        int quotaBefore = current != null ? current.getAvailable_quota() : 0;
        if (current != null) {
            if (errcode == 0) {
                if (StringUtils.hasText(template)) {
                    quotaMapper.decrementQuotaByTemplate(user, scene, template);
                } else {
                    quotaMapper.decrementQuota(user, scene);
                }
            } else if (errcode == 43101) {
                if (StringUtils.hasText(template)) {
                    quotaMapper.resetQuotaToZeroByTemplate(user, scene, template);
                } else {
                    quotaMapper.resetQuotaToZero(user, scene);
                }
            }
        }
        UserSubscribeQuota stored = quotaMapper.selectForSendResult(user, scene, template);
        int quotaAfter = stored != null ? stored.getAvailable_quota() : 0;

        // 日志记录真实存储值；持久化失败必须传播，由事务回滚，不能伪装成功。
        SubscribeSendLog sendLog = new SubscribeSendLog();
        sendLog.setBiz_no(bizNo);
        sendLog.setOpenid(user);
        sendLog.setScene_code(scene);
        sendLog.setTemplate_id(template);
        sendLog.setSend_status(errcode == 0 ? "SUCCESS" : "FAILED");
        sendLog.setErrcode(errcode);
        sendLog.setErrmsg(errmsg != null && errmsg.length() > 250 ? errmsg.substring(0, 250) : errmsg);
        sendLog.setQuota_before(quotaBefore);
        sendLog.setQuota_after(quotaAfter);
        sendLog.setDuration_ms(durationMs);
        sendLog.setPayload_summary(payloadSummary != null && payloadSummary.length() > 500 ? payloadSummary.substring(0, 500) : payloadSummary);
        sendLog.setCreated_at(new Date());
        if (sendLogMapper.insert(sendLog) != 1) {
            throw new IllegalStateException("订阅发送日志未实际写入");
        }
    }

    @Override
    public Map<String, Object> getUserQuotaSummary(String openid) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!StringUtils.hasText(openid) || quotaMapper == null) {
            return out;
        }
        List<UserSubscribeQuota> list = quotaMapper.selectList(new QueryWrapper<UserSubscribeQuota>()
                .eq("openid", openid.trim()));
        for (UserSubscribeQuota q : list) {
            if (q != null && q.getScene_code() != null) {
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("template_id", q.getTemplate_id());
                detail.put("available_quota", q.getAvailable_quota() != null ? q.getAvailable_quota() : 0);
                detail.put("accept_count", q.getAccept_count() != null ? q.getAccept_count() : 0);
                detail.put("reject_count", q.getReject_count() != null ? q.getReject_count() : 0);
                detail.put("ban_status", q.getBan_status() != null && q.getBan_status() == 1);
                detail.put("last_authorized_at", q.getLast_authorized_at());
                detail.put("last_sent_at", q.getLast_sent_at());
                out.put(q.getScene_code(), detail);
            }
        }
        return out;
    }

    @Override
    public List<SubscribeSceneTemplate> listSceneTemplates() {
        if (sceneTemplateMapper == null) return Collections.emptyList();
        return sceneTemplateMapper.selectList(new QueryWrapper<SubscribeSceneTemplate>().orderByAsc("id"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean saveOrUpdateSceneTemplate(SubscribeSceneTemplate template) {
        if (template == null || !StringUtils.hasText(template.getScene_code()) || sceneTemplateMapper == null) {
            return false;
        }
        if (template.getPriority() == null) {
            template.setPriority(0);
        }
        SubscribeSceneTemplate exist = null;
        if (template.getId() != null) {
            exist = sceneTemplateMapper.selectById(template.getId());
        } else if (StringUtils.hasText(template.getTemplate_id())) {
            List<SubscribeSceneTemplate> list = sceneTemplateMapper.selectList(new QueryWrapper<SubscribeSceneTemplate>()
                    .eq("scene_code", template.getScene_code().trim())
                    .eq("template_id", template.getTemplate_id().trim()));
            if (list != null && !list.isEmpty()) {
                exist = list.get(0);
            }
        }
        if (exist != null) {
            template.setId(exist.getId());
            template.setUpdated_at(new Date());
            return sceneTemplateMapper.updateById(template) > 0;
        } else {
            template.setCreated_at(new Date());
            template.setUpdated_at(new Date());
            return sceneTemplateMapper.insert(template) > 0;
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteSceneTemplate(String sceneCode) {
        if (!StringUtils.hasText(sceneCode) || sceneTemplateMapper == null) {
            return false;
        }
        return sceneTemplateMapper.delete(new QueryWrapper<SubscribeSceneTemplate>()
                .eq("scene_code", sceneCode.trim())) > 0;
    }

    @Override
    public List<SubscribeSendLog> listSendLogs(String bizNo, String openid, String sceneCode, String status, int limit) {
        if (sendLogMapper == null) return Collections.emptyList();
        QueryWrapper<SubscribeSendLog> qw = new QueryWrapper<SubscribeSendLog>().orderByDesc("id");
        if (StringUtils.hasText(bizNo)) {
            qw.eq("biz_no", bizNo.trim());
        }
        if (StringUtils.hasText(openid)) {
            qw.eq("openid", openid.trim());
        }
        if (StringUtils.hasText(sceneCode)) {
            qw.eq("scene_code", sceneCode.trim());
        }
        if (StringUtils.hasText(status)) {
            qw.eq("send_status", status.trim().toUpperCase(Locale.ROOT));
        }
        int l = limit > 0 && limit <= 200 ? limit : 50;
        qw.last("LIMIT " + l);
        return sendLogMapper.selectList(qw);
    }

    @Override
    public Map<String, Object> renderTemplateData(String sceneCode, Map<String, Object> variables) {
        if (!StringUtils.hasText(sceneCode)) {
            return Collections.emptyMap();
        }
        SubscribeSceneTemplate active = getActiveTemplateByScene(sceneCode.trim());
        if (active == null || !StringUtils.hasText(active.getParam_mapping_json())) {
            return Collections.emptyMap();
        }
        return renderTemplateDataByMapping(active.getParam_mapping_json(), variables);
    }

    @Override
    public Map<String, Object> renderTemplateDataByMapping(String paramMappingJson, Map<String, Object> variables) {
        if (!StringUtils.hasText(paramMappingJson)) {
            return Collections.emptyMap();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        try {
            Map<String, Object> mapping = objectMapper.readValue(paramMappingJson.trim(), new TypeReference<Map<String, Object>>() {});
            Map<String, Object> varContext = variables != null ? variables : Collections.emptyMap();
            for (Map.Entry<String, Object> entry : mapping.entrySet()) {
                String wechatKey = entry.getKey();
                if (wechatKey == null || wechatKey.trim().isEmpty()) continue;
                wechatKey = wechatKey.trim();

                Object valObj = entry.getValue();
                String rawVal = valObj != null ? String.valueOf(valObj) : "";
                Matcher matcher = PLACEHOLDER_PATTERN.matcher(rawVal);
                StringBuffer sb = new StringBuffer();
                while (matcher.find()) {
                    String placeholder = matcher.group(1);
                    Object resolved = varContext.get(placeholder);
                    String repl = resolved != null ? String.valueOf(resolved) : "";
                    matcher.appendReplacement(sb, Matcher.quoteReplacement(repl));
                }
                matcher.appendTail(sb);
                String rendered = sb.toString();

                String sanitized = sanitizeWechatValue(wechatKey, rendered);
                result.put(wechatKey, Collections.singletonMap("value", sanitized));
            }
        } catch (Exception e) {
            log.warn("[subscribe-quota] renderTemplateDataByMapping failed: {}", e.getMessage());
        }
        return result;
    }

    private String sanitizeWechatValue(String key, String value) {
        if (value == null) return "";
        String v = value.trim();
        String lowerKey = key.toLowerCase(Locale.ROOT);
        if (lowerKey.startsWith("short_thing")) {
            return v.length() > 5 ? v.substring(0, 5) : v;
        } else if (lowerKey.startsWith("thing")) {
            return v.length() > 20 ? v.substring(0, 20) : v;
        } else if (lowerKey.startsWith("phrase")) {
            String noPunct = v.replaceAll("[\\p{P}\\p{S}]", "");
            return noPunct.length() > 5 ? noPunct.substring(0, 5) : noPunct;
        } else if (lowerKey.startsWith("character_string")) {
            return v.length() > 32 ? v.substring(0, 32) : v;
        } else if (lowerKey.startsWith("phone_number")) {
            return v.length() > 17 ? v.substring(0, 17) : v;
        } else if (lowerKey.startsWith("number")) {
            return v.replaceAll("[^0-9]", "");
        }
        return v;
    }
}
