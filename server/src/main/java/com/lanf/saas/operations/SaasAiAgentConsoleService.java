package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.ai.service.IAiMcpToolService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 超级管理员专属：AI 大模型与 Agent 控制台聚合服务。
 * <p>
 * 负责：
 * 1. Skill 库管理（内置 + 数据库自定义/覆写，支持 .md/.zip 上传、在线编辑、启停、删除、意图路由模拟与热刷新）；
 * 2. Agent 能力中心（CapabilitySpec 全部读写能力枚举与 saas_ai_capability_release 热启停）；
 * 3. MCP 管理（展示内置 MCP 工具清单 + 外部 MCP Server 登记/启停/删除/真实 HTTP 探活）；
 * 4. 控制台总览与近期调用观测统计。
 */
@Service
public class SaasAiAgentConsoleService {
    private static final Logger LOG = LoggerFactory.getLogger(SaasAiAgentConsoleService.class);
    private static final int MAX_UPLOAD_BYTES = 2 * 1024 * 1024;
    private static final int MAX_SINGLE_MD_BYTES = 512 * 1024;
    private static final Pattern SKILL_ID_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9._-]{0,79}$");
    private static final Pattern SERVER_CODE_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9._-]{0,63}$");

    private final ObjectMapper mapper = new ObjectMapper();
    private final JdbcTemplate jdbc;
    private final AgentSkillRegistry skillRegistry;

    @Autowired(required = false)
    private IAiMcpToolService mcpToolService;

    @Autowired(required = false)
    private SaasAiRuntimeConfigService runtimeConfigService;

    public SaasAiAgentConsoleService(JdbcTemplate jdbc, AgentSkillRegistry skillRegistry) {
        this.jdbc = jdbc;
        this.skillRegistry = skillRegistry;
    }

    public Map<String, Object> getConsoleOverview(boolean propRegistryEnabled, boolean propOperationsEnabled,
                                                  boolean propModelEnabled, String propDeepseekToken) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> skills = skillRegistry.listAllSkillsForAdmin();
        long enabledSkills = skills.stream().filter(s -> Boolean.TRUE.equals(s.get("enabled"))).count();
        List<Map<String, Object>> caps = listCapabilities();
        long enabledCaps = caps.stream().filter(c -> Boolean.TRUE.equals(c.get("enabled"))).count();
        List<Map<String, Object>> mcpTools = listBuiltinMcpTools();
        List<Map<String, Object>> mcpServers = listMcpServers();

        out.put("skillTotal", skills.size());
        out.put("skillEnabled", enabledSkills);
        out.put("capabilityTotal", caps.size());
        out.put("capabilityEnabled", enabledCaps);
        out.put("builtinMcpToolCount", mcpTools.size());
        out.put("externalMcpServerCount", mcpServers.size());

        if (runtimeConfigService != null) {
            Map<String, Object> aiCfg = runtimeConfigService.getSuperConfigOverview(
                    propRegistryEnabled, propOperationsEnabled, propModelEnabled, propDeepseekToken);
            out.put("aiConfig", aiCfg);
        }
        out.put("recentAudits", loadRecentModelAudits());
        return out;
    }

    // ==================== 1. Skill 库管理 ====================

    public List<Map<String, Object>> listSkills() {
        skillRegistry.reloadFromDatabase();
        return skillRegistry.listAllSkillsForAdmin();
    }

    public Map<String, Object> getSkillDetail(String skillId) {
        skillRegistry.reloadFromDatabase();
        return skillRegistry.getSkillForAdmin(skillId);
    }

    public Map<String, Object> saveSkill(Map<String, Object> body, Integer adminId) {
        if (body == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String skillId = normalizeSkillId(str(body.get("skillId")));
        if (skillId.isEmpty() || !SKILL_ID_PATTERN.matcher(skillId).matches()) {
            throw new IllegalArgumentException("skillId 仅允许小写字母、数字、点、短横线、下划线（1~80位）");
        }
        String name = str(body.get("name"));
        if (name.isEmpty()) name = skillId;
        String version = str(body.get("version"));
        if (version.isEmpty()) version = "1.0.0";
        String source = str(body.get("source"));
        if (source.isEmpty()) source = skillRegistry.isBuiltin(skillId) ? "builtin-override" : "custom";
        String license = str(body.get("license"));
        String summary = str(body.get("summary"));
        String adaptationNotes = str(body.get("adaptationNotes"));
        String contentMd = body.get("contentMd") != null ? body.get("contentMd").toString() : "";
        if (!StringUtils.hasText(contentMd)) {
            throw new IllegalArgumentException("Skill 正文（contentMd）不能为空");
        }
        String frameworksMd = body.get("frameworksMd") != null ? body.get("frameworksMd").toString() : "";
        String edgeCasesMd = body.get("edgeCasesMd") != null ? body.get("edgeCasesMd").toString() : "";
        int maxInlineChars = parseInt(body.get("maxInlineChars"), 6000);
        if (maxInlineChars < 800 || maxInlineChars > 16000) maxInlineChars = 6000;
        boolean enabled = body.get("enabled") == null || parseBool(body.get("enabled"), true);
        int isBuiltin = skillRegistry.isBuiltin(skillId) ? 1 : 0;

        String triggersJson = toJsonArray(parseStringList(body.get("triggers")));
        String relatedCapsJson = toJsonArray(parseStringList(body.get("relatedCapabilities")));

        jdbc.update(
                "INSERT INTO saas_ai_skill "
                        + "(skill_id, name, version, source, license, summary, triggers_json, related_capabilities_json, "
                        + "adaptation_notes, content_md, frameworks_md, edge_cases_md, max_inline_chars, enabled, is_builtin, updated_by) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE "
                        + "name=VALUES(name), version=VALUES(version), source=VALUES(source), license=VALUES(license), "
                        + "summary=VALUES(summary), triggers_json=VALUES(triggers_json), "
                        + "related_capabilities_json=VALUES(related_capabilities_json), "
                        + "adaptation_notes=VALUES(adaptation_notes), content_md=VALUES(content_md), "
                        + "frameworks_md=VALUES(frameworks_md), edge_cases_md=VALUES(edge_cases_md), "
                        + "max_inline_chars=VALUES(max_inline_chars), enabled=VALUES(enabled), updated_by=VALUES(updated_by)",
                skillId, name, version, source, license, summary, triggersJson, relatedCapsJson,
                adaptationNotes, contentMd, frameworksMd, edgeCasesMd, maxInlineChars, enabled ? 1 : 0, isBuiltin, adminId);

        skillRegistry.reloadFromDatabase();
        return skillRegistry.getSkillForAdmin(skillId);
    }

    /**
     * 上传 .md 或 .zip（兼容 ClawHub 导出的 skill.zip / SKILL.md + references/*.md）并持久化热加载。
     */
    public Map<String, Object> uploadSkillFile(String originalFilename, byte[] bytes, String overrideSkillId, Integer adminId) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("上传文件不能为空");
        }
        if (bytes.length > MAX_UPLOAD_BYTES) {
            throw new IllegalArgumentException("上传文件不能超过 2MB");
        }
        String lowerName = originalFilename != null ? originalFilename.trim().toLowerCase(Locale.ROOT) : "";
        Map<String, Object> payload = new LinkedHashMap<>();

        if (lowerName.endsWith(".zip")) {
            parseSkillZip(bytes, payload);
        } else if (lowerName.endsWith(".md") || lowerName.endsWith(".txt")) {
            String md = new String(bytes, StandardCharsets.UTF_8);
            payload.put("contentMd", md);
            extractFrontmatterHints(md, payload);
            String baseName = originalFilename != null ? originalFilename.replaceAll("\\.[^.]+$", "") : "custom-skill";
            if (!StringUtils.hasText(str(payload.get("skillId")))) {
                payload.put("skillId", normalizeSkillId(baseName));
            }
            if (!StringUtils.hasText(str(payload.get("name")))) {
                payload.put("name", baseName);
            }
            payload.put("source", "upload:" + originalFilename);
        } else {
            throw new IllegalArgumentException("仅支持上传 .md 或 .zip 格式的 Skill 文件");
        }

        if (StringUtils.hasText(overrideSkillId)) {
            payload.put("skillId", normalizeSkillId(overrideSkillId));
        }
        if (!StringUtils.hasText(str(payload.get("skillId")))) {
            throw new IllegalArgumentException("无法从上传文件中识别 skillId，请指定 skillId 后重试");
        }
        if (!StringUtils.hasText(str(payload.get("summary")))) {
            payload.put("summary", "上传的自定义专家 Skill：" + payload.get("name"));
        }
        payload.putIfAbsent("enabled", true);
        return saveSkill(payload, adminId);
    }

    private void parseSkillZip(byte[] zipBytes, Map<String, Object> payload) {
        String contentMd = "";
        String frameworksMd = "";
        String edgeCasesMd = "";
        int totalUnzipped = 0;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName().replace('\\', '/');
                if (name.contains("..")) continue;
                String lower = name.toLowerCase(Locale.ROOT);
                byte[] entryBytes = readBounded(zis, MAX_SINGLE_MD_BYTES);
                totalUnzipped += entryBytes.length;
                if (totalUnzipped > MAX_UPLOAD_BYTES * 2) {
                    throw new IllegalArgumentException("压缩包解压后体积超限");
                }
                String text = new String(entryBytes, StandardCharsets.UTF_8);
                if (lower.endsWith("skill.json")) {
                    try {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> meta = mapper.readValue(text, Map.class);
                        if (meta != null) payload.putAll(meta);
                    } catch (Exception ignored) {
                    }
                } else if (lower.endsWith("_meta.json")) {
                    try {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> meta = mapper.readValue(text, Map.class);
                        if (meta != null) {
                            if (meta.get("slug") != null && !StringUtils.hasText(str(payload.get("skillId")))) {
                                payload.put("skillId", normalizeSkillId(meta.get("slug").toString()));
                            }
                            if (meta.get("version") != null) payload.putIfAbsent("version", meta.get("version").toString());
                            if (meta.get("ownerId") != null) payload.putIfAbsent("source", "clawhub-upload");
                        }
                    } catch (Exception ignored) {
                    }
                } else if (lower.equals("skill.md") || lower.endsWith("/skill.md")) {
                    contentMd = text;
                } else if (lower.contains("decision-framework") && lower.endsWith(".md")) {
                    frameworksMd = text;
                } else if (lower.contains("edge-case") && lower.endsWith(".md")) {
                    edgeCasesMd = text;
                }
            }
        } catch (IOException ex) {
            throw new IllegalArgumentException("解析 Skill 压缩包失败：" + ex.getMessage());
        }
        if (!StringUtils.hasText(contentMd)) {
            throw new IllegalArgumentException("压缩包中未找到 SKILL.md");
        }
        payload.put("contentMd", contentMd);
        if (StringUtils.hasText(frameworksMd)) payload.put("frameworksMd", frameworksMd);
        if (StringUtils.hasText(edgeCasesMd)) payload.put("edgeCasesMd", edgeCasesMd);
        extractFrontmatterHints(contentMd, payload);
    }

    private static void extractFrontmatterHints(String md, Map<String, Object> payload) {
        if (md == null || !md.startsWith("---")) return;
        int end = md.indexOf("\n---", 3);
        if (end < 0) return;
        String fm = md.substring(3, end);
        Matcher nameM = Pattern.compile("(?m)^name:\\s*(.+)$").matcher(fm);
        if (nameM.find()) {
            String v = nameM.group(1).trim().replaceAll("^[\"']|[\"']$", "");
            if (!StringUtils.hasText(str(payload.get("skillId")))) {
                payload.put("skillId", normalizeSkillId(v));
            }
            if (!StringUtils.hasText(str(payload.get("name")))) {
                payload.put("name", v);
            }
        }
        Matcher descM = Pattern.compile("(?m)^description:\\s*(.+)$").matcher(fm);
        if (descM.find() && !StringUtils.hasText(str(payload.get("summary")))) {
            String d = descM.group(1).trim().replaceAll("^[\"']|[\"']$", "");
            payload.put("summary", d.length() > 480 ? d.substring(0, 480) : d);
        }
    }

    public Map<String, Object> toggleSkill(String skillId, boolean enabled, Integer adminId) {
        String id = normalizeSkillId(skillId);
        Map<String, Object> existing = skillRegistry.getSkillForAdmin(id);
        if (existing == null) {
            throw new IllegalArgumentException("未找到指定 Skill：" + skillId);
        }
        int updated = jdbc.update("UPDATE saas_ai_skill SET enabled=?, updated_by=? WHERE skill_id=?",
                enabled ? 1 : 0, adminId, id);
        if (updated == 0) {
            // Built-in skill not yet persisted in DB: materialize override row so enabled=0/1 persists cleanly.
            Map<String, Object> copy = new LinkedHashMap<>(existing);
            copy.put("enabled", enabled);
            return saveSkill(copy, adminId);
        }
        skillRegistry.reloadFromDatabase();
        return skillRegistry.getSkillForAdmin(id);
    }

    public boolean deleteSkill(String skillId) {
        String id = normalizeSkillId(skillId);
        if (skillRegistry.isBuiltin(id)) {
            // For built-in skills, deleting DB row restores the original built-in default cleanly.
            jdbc.update("DELETE FROM saas_ai_skill WHERE skill_id=?", id);
            skillRegistry.reloadFromDatabase();
            return true;
        }
        int deleted = jdbc.update("DELETE FROM saas_ai_skill WHERE skill_id=?", id);
        skillRegistry.reloadFromDatabase();
        return deleted > 0;
    }

    public Map<String, Object> testSkillRoute(String question, List<String> capabilities) {
        skillRegistry.reloadFromDatabase();
        List<Map<String, Object>> matches = skillRegistry.testRouteDetailed(question, capabilities);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("question", question != null ? question : "");
        out.put("capabilities", capabilities != null ? capabilities : Collections.emptyList());
        out.put("matchedCount", matches.size());
        out.put("willLoadSkill", !matches.isEmpty());
        out.put("matches", matches);
        return out;
    }

    // ==================== 2. Agent 能力中心 ====================

    public List<Map<String, Object>> listCapabilities() {
        Map<String, String> releaseStatus = new LinkedHashMap<>();
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT action_id, version_no, status FROM saas_ai_capability_release");
            for (Map<String, Object> r : rows) {
                String aid = str(r.get("action_id"));
                if (!aid.isEmpty()) {
                    releaseStatus.put(aid, str(r.get("status")).toUpperCase(Locale.ROOT));
                }
            }
        } catch (Exception ex) {
            LOG.debug("list_capability_release_fallback msg={}", ex.getMessage());
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, CapabilitySpec> entry : CapabilitySpec.ALL_DEPLOYED.entrySet()) {
            CapabilitySpec spec = entry.getValue();
            String aid = entry.getKey();
            String status = releaseStatus.getOrDefault(aid, "ENABLED");
            boolean enabled = !"DISABLED".equalsIgnoreCase(status) && !"REVOKED".equalsIgnoreCase(status);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("actionId", aid);
            row.put("version", spec.version());
            row.put("description", spec.text("description"));
            row.put("risk", spec.text("risk"));
            row.put("permission", spec.text("permission"));
            row.put("executorKey", spec.text("executorKey"));
            row.put("fingerprint", spec.fingerprint);
            row.put("status", status);
            row.put("enabled", enabled);
            out.add(row);
        }
        return out;
    }

    public Map<String, Object> toggleCapability(String actionId, boolean enabled) {
        CapabilitySpec spec = CapabilitySpec.find(actionId);
        if (spec == null) {
            throw new IllegalArgumentException("未注册的 Agent 能力：" + actionId);
        }
        String status = enabled ? "ENABLED" : "DISABLED";
        int updated = jdbc.update(
                "UPDATE saas_ai_capability_release SET status=?, manifest_sha256=? WHERE action_id=? AND version_no=?",
                status, spec.fingerprint, actionId, spec.version());
        if (updated == 0) {
            jdbc.update(
                    "INSERT INTO saas_ai_capability_release (action_id, version_no, status, manifest_sha256) VALUES (?, ?, ?, ?)",
                    actionId, spec.version(), status, spec.fingerprint);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("actionId", actionId);
        res.put("version", spec.version());
        res.put("status", status);
        res.put("enabled", enabled);
        return res;
    }

    // ==================== 3. MCP 工具与外部 MCP Server 管理 ====================

    public List<Map<String, Object>> listBuiltinMcpTools() {
        if (mcpToolService == null) return Collections.emptyList();
        try {
            List<Map<String, Object>> tools = mcpToolService.listTools();
            return tools != null ? tools : Collections.emptyList();
        } catch (Exception ex) {
            LOG.debug("list_builtin_mcp_tools_failed msg={}", ex.getMessage());
            return Collections.emptyList();
        }
    }

    public List<Map<String, Object>> listMcpServers() {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT id, server_code, name, protocol, endpoint_url, auth_type, auth_header_name, "
                            + "auth_secret, description, enabled, last_probe_status, last_probe_message, last_probed_at "
                            + "FROM saas_ai_mcp_server ORDER BY id ASC");
            List<Map<String, Object>> out = new ArrayList<>();
            for (Map<String, Object> r : rows) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", r.get("id"));
                item.put("serverCode", str(r.get("server_code")));
                item.put("name", str(r.get("name")));
                item.put("protocol", str(r.get("protocol")));
                item.put("endpointUrl", str(r.get("endpoint_url")));
                item.put("authType", str(r.get("auth_type")));
                item.put("authHeaderName", str(r.get("auth_header_name")));
                String secret = str(r.get("auth_secret"));
                item.put("hasAuthSecret", !secret.isEmpty());
                item.put("authSecretMasked", maskSecret(secret));
                item.put("description", str(r.get("description")));
                item.put("enabled", !(r.get("enabled") instanceof Number && ((Number) r.get("enabled")).intValue() == 0));
                item.put("lastProbeStatus", str(r.get("last_probe_status")));
                item.put("lastProbeMessage", str(r.get("last_probe_message")));
                item.put("lastProbedAt", r.get("last_probed_at") != null ? r.get("last_probed_at").toString() : "");
                out.add(item);
            }
            return out;
        } catch (Exception ex) {
            LOG.debug("list_mcp_servers_fallback msg={}", ex.getMessage());
            return Collections.emptyList();
        }
    }

    public Map<String, Object> saveMcpServer(Map<String, Object> body, Integer adminId) {
        if (body == null) throw new IllegalArgumentException("请求体不能为空");
        String serverCode = normalizeSkillId(str(body.get("serverCode")));
        if (serverCode.isEmpty() || !SERVER_CODE_PATTERN.matcher(serverCode).matches()) {
            throw new IllegalArgumentException("serverCode 仅允许小写字母、数字、点、短横线、下划线");
        }
        String name = str(body.get("name"));
        if (name.isEmpty()) name = serverCode;
        String protocol = str(body.get("protocol")).toUpperCase(Locale.ROOT);
        if (!protocol.equals("STREAMABLE_HTTP") && !protocol.equals("SSE") && !protocol.equals("HTTP_JSON")) {
            protocol = "STREAMABLE_HTTP";
        }
        String endpointUrl = str(body.get("endpointUrl"));
        validateMcpUrl(endpointUrl);
        String authType = str(body.get("authType")).toUpperCase(Locale.ROOT);
        if (!authType.equals("NONE") && !authType.equals("BEARER") && !authType.equals("API_KEY_HEADER")) {
            authType = "NONE";
        }
        String authHeader = str(body.get("authHeaderName"));
        if (authHeader.isEmpty()) authHeader = "Authorization";
        String authSecret = str(body.get("authSecret"));
        String description = str(body.get("description"));
        boolean enabled = body.get("enabled") == null || parseBool(body.get("enabled"), true);

        if (authSecret.isEmpty()) {
            // Preserve existing secret on update when left blank
            List<String> existing = jdbc.queryForList(
                    "SELECT auth_secret FROM saas_ai_mcp_server WHERE server_code=?", String.class, serverCode);
            if (!existing.isEmpty() && existing.get(0) != null) {
                authSecret = existing.get(0);
            }
        }

        jdbc.update(
                "INSERT INTO saas_ai_mcp_server "
                        + "(server_code, name, protocol, endpoint_url, auth_type, auth_header_name, auth_secret, description, enabled, updated_by) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE "
                        + "name=VALUES(name), protocol=VALUES(protocol), endpoint_url=VALUES(endpoint_url), "
                        + "auth_type=VALUES(auth_type), auth_header_name=VALUES(auth_header_name), "
                        + "auth_secret=VALUES(auth_secret), description=VALUES(description), enabled=VALUES(enabled), updated_by=VALUES(updated_by)",
                serverCode, name, protocol, endpointUrl, authType, authHeader, authSecret, description, enabled ? 1 : 0, adminId);

        for (Map<String, Object> row : listMcpServers()) {
            if (serverCode.equals(row.get("serverCode"))) return row;
        }
        return Collections.singletonMap("serverCode", serverCode);
    }

    public boolean toggleMcpServer(Long id, boolean enabled, Integer adminId) {
        return jdbc.update("UPDATE saas_ai_mcp_server SET enabled=?, updated_by=? WHERE id=?",
                enabled ? 1 : 0, adminId, id) > 0;
    }

    public boolean deleteMcpServer(Long id) {
        return jdbc.update("DELETE FROM saas_ai_mcp_server WHERE id=?", id) > 0;
    }

    public Map<String, Object> probeMcpServer(Long id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, server_code, endpoint_url, auth_type, auth_header_name, auth_secret FROM saas_ai_mcp_server WHERE id=?",
                id);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("未找到该 MCP Server");
        }
        Map<String, Object> row = rows.get(0);
        String urlStr = str(row.get("endpoint_url"));
        validateMcpUrl(urlStr);
        String authType = str(row.get("auth_type"));
        String authHeader = str(row.get("auth_header_name"));
        String authSecret = str(row.get("auth_secret"));

        long startMs = System.currentTimeMillis();
        String status = "UNREACHABLE";
        String message;
        int httpStatus = 0;
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setInstanceFollowRedirects(false);
            if ("BEARER".equals(authType) && !authSecret.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + authSecret);
            } else if ("API_KEY_HEADER".equals(authType) && !authSecret.isEmpty() && !authHeader.isEmpty()) {
                conn.setRequestProperty(authHeader, authSecret);
            }
            httpStatus = conn.getResponseCode();
            conn.disconnect();
            if (httpStatus >= 200 && httpStatus < 500) {
                status = "REACHABLE";
                message = "HTTP " + httpStatus + " (" + (System.currentTimeMillis() - startMs) + "ms)";
            } else {
                message = "HTTP " + httpStatus;
            }
        } catch (Exception ex) {
            message = ex.getClass().getSimpleName() + ": " + (ex.getMessage() != null ? ex.getMessage() : "连接失败");
        }
        if (message.length() > 240) message = message.substring(0, 240);
        jdbc.update("UPDATE saas_ai_mcp_server SET last_probe_status=?, last_probe_message=?, last_probed_at=NOW() WHERE id=?",
                status, message, id);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("status", status);
        out.put("httpStatus", httpStatus);
        out.put("message", message);
        out.put("durationMs", System.currentTimeMillis() - startMs);
        return out;
    }

    private List<Map<String, Object>> loadRecentModelAudits() {
        try {
            return jdbc.queryForList(
                    "SELECT id, store_id, provider_code, model_name, outcome, latency_ms, "
                            + "prompt_tokens, completion_tokens, created_at "
                            + "FROM saas_ai_model_audit ORDER BY id DESC LIMIT 20");
        } catch (Exception ex) {
            return Collections.emptyList();
        }
    }

    private static void validateMcpUrl(String url) {
        if (!StringUtils.hasText(url)) {
            throw new IllegalArgumentException("endpointUrl 不能为空");
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            if (!"https".equals(scheme) && !"http".equals(scheme)) {
                throw new IllegalArgumentException("MCP 地址仅支持 http/https");
            }
            if (!StringUtils.hasText(uri.getHost())) {
                throw new IllegalArgumentException("MCP 地址缺少主机名");
            }
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("MCP 地址格式无效");
        }
    }

    private static byte[] readBounded(ZipInputStream zis, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        int n;
        while ((n = zis.read(buf)) >= 0) {
            total += n;
            if (total > maxBytes) {
                throw new IllegalArgumentException("单个 Markdown 文件不能超过 512KB");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private String toJsonArray(List<String> list) {
        try {
            return mapper.writeValueAsString(list != null ? list : Collections.emptyList());
        } catch (Exception ex) {
            return "[]";
        }
    }

    private static List<String> parseStringList(Object raw) {
        if (raw == null) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        if (raw instanceof List) {
            for (Object o : (List<?>) raw) {
                String t = str(o);
                if (!t.isEmpty()) out.add(t);
            }
            return out;
        }
        for (String part : raw.toString().split("[,，;；\\n]+")) {
            String t = part.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    private static String normalizeSkillId(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-");
        cleaned = cleaned.replaceAll("^-+|-+$", "");
        return cleaned.length() > 80 ? cleaned.substring(0, 80) : cleaned;
    }

    private static String maskSecret(String secret) {
        if (secret == null || secret.isEmpty()) return "";
        if (secret.length() <= 6) return "******";
        return secret.substring(0, 3) + "****" + secret.substring(secret.length() - 3);
    }

    private static String str(Object v) {
        return v == null ? "" : v.toString().trim();
    }

    private static int parseInt(Object v, int fallback) {
        if (v instanceof Number) return ((Number) v).intValue();
        if (v == null) return fallback;
        try {
            return Integer.parseInt(v.toString().trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static boolean parseBool(Object v, boolean fallback) {
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        if (v == null) return fallback;
        String s = v.toString().trim().toLowerCase(Locale.ROOT);
        if ("true".equals(s) || "1".equals(s) || "yes".equals(s)) return true;
        if ("false".equals(s) || "0".equals(s) || "no".equals(s)) return false;
        return fallback;
    }
}
