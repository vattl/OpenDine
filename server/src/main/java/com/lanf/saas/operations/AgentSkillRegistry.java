package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OpenDine Agent Skill 库与按需智能路由注册中心。
 * <p>
 * 合并加载「内置 classpath Skill（saas-v21-skills/*&#47;skill.json）」与「数据库动态维护 Skill（saas_ai_skill）」，
 * 支持超管后台上传/在线编辑/启停后即时热刷新（{@link #reloadFromDatabase()}），并在运行期严格坚持渐进式按需加载。
 */
@Component
public class AgentSkillRegistry {
    private static final Logger LOG = LoggerFactory.getLogger(AgentSkillRegistry.class);
    private static final String SKILL_ROOT = "saas-v21-skills/";
    private static final String SKILL_GLOB = "classpath*:" + SKILL_ROOT + "*/skill.json";
    private static final int DEFAULT_MAX_INLINE_CHARS = 6000;
    private static final int INTENT_MATCH_THRESHOLD = 2;

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, SkillDescriptor> builtinDescriptors = new LinkedHashMap<>();
    private final Map<String, SkillDescriptor> effectiveDescriptors = new ConcurrentHashMap<>();
    private final Map<String, String> sectionContentCache = new ConcurrentHashMap<>();

    @Autowired(required = false)
    private JdbcTemplate jdbc;

    public AgentSkillRegistry() {
        loadBuiltinDescriptors();
        effectiveDescriptors.putAll(builtinDescriptors);
    }

    @PostConstruct
    public void initAfterInject() {
        reloadFromDatabase();
    }

    public void setJdbcForTest(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        reloadFromDatabase();
    }

    private void loadBuiltinDescriptors() {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        try {
            Resource[] resources = resolver.getResources(SKILL_GLOB);
            for (Resource resource : resources) {
                try (InputStream in = resource.getInputStream()) {
                    JsonNode root = mapper.readTree(in);
                    SkillDescriptor desc = parseDescriptor(root, true);
                    if (desc != null) {
                        builtinDescriptors.put(desc.skillId, desc);
                    }
                } catch (Exception ex) {
                    LOG.warn("agent_skill_manifest_load_failed resource={} msg={}", resource.getFilename(), ex.getMessage());
                }
            }
            LOG.info("agent_skill_registry_initialized count={} skills={}", builtinDescriptors.size(), builtinDescriptors.keySet());
        } catch (IOException ex) {
            LOG.warn("agent_skill_scan_failed msg={}", ex.getMessage());
        }
    }

    /**
     * 从 saas_ai_skill 热刷新数据库自定义/覆写 Skill，并与内置 Skill 合并。
     * 若表尚未创建（例如未跑 V229 的测试库），安全降级为仅内置 Skill。
     */
    public synchronized void reloadFromDatabase() {
        Map<String, SkillDescriptor> merged = new LinkedHashMap<>(builtinDescriptors);
        sectionContentCache.clear();
        if (jdbc != null) {
            try {
                List<Map<String, Object>> rows = jdbc.queryForList(
                        "SELECT skill_id, name, version, source, license, summary, triggers_json, "
                                + "related_capabilities_json, adaptation_notes, content_md, frameworks_md, "
                                + "edge_cases_md, max_inline_chars, enabled, is_builtin "
                                + "FROM saas_ai_skill ORDER BY id ASC");
                for (Map<String, Object> row : rows) {
                    SkillDescriptor dbDesc = parseDbRow(row, builtinDescriptors.get(str(row.get("skill_id"))));
                    if (dbDesc != null) {
                        merged.put(dbDesc.skillId, dbDesc);
                    }
                }
            } catch (Exception ex) {
                LOG.debug("agent_skill_db_reload_skipped msg={}", ex.getMessage());
            }
        }
        effectiveDescriptors.clear();
        effectiveDescriptors.putAll(merged);
    }

    private SkillDescriptor parseDbRow(Map<String, Object> row, SkillDescriptor builtinFallback) {
        String skillId = str(row.get("skill_id"));
        if (skillId.isEmpty() || !skillId.matches("[a-z0-9][a-z0-9._-]{0,79}")) return null;
        String name = str(row.get("name"));
        if (name.isEmpty()) name = skillId;
        String version = str(row.get("version"));
        if (version.isEmpty()) version = "1.0.0";
        String source = str(row.get("source"));
        if (source.isEmpty()) source = "custom";
        String license = str(row.get("license"));
        String summary = str(row.get("summary"));
        String adaptationNotes = str(row.get("adaptation_notes"));
        List<String> triggers = parseJsonStringList(row.get("triggers_json"));
        List<String> relatedCaps = parseJsonStringList(row.get("related_capabilities_json"));
        String contentMd = row.get("content_md") != null ? row.get("content_md").toString() : "";
        String frameworksMd = row.get("frameworks_md") != null ? row.get("frameworks_md").toString() : "";
        String edgeCasesMd = row.get("edge_cases_md") != null ? row.get("edge_cases_md").toString() : "";
        int maxInlineChars = row.get("max_inline_chars") instanceof Number
                ? ((Number) row.get("max_inline_chars")).intValue() : DEFAULT_MAX_INLINE_CHARS;
        if (maxInlineChars < 800 || maxInlineChars > 16000) maxInlineChars = DEFAULT_MAX_INLINE_CHARS;
        boolean enabled = !(row.get("enabled") instanceof Number && ((Number) row.get("enabled")).intValue() == 0);
        boolean isBuiltin = builtinFallback != null
                || (row.get("is_builtin") instanceof Number && ((Number) row.get("is_builtin")).intValue() == 1);

        Map<String, String> sections = new LinkedHashMap<>();
        sections.put("core", "DB:core");
        if (!frameworksMd.trim().isEmpty()) {
            sections.put("frameworks", "DB:frameworks");
        } else if (builtinFallback != null && builtinFallback.sections.containsKey("frameworks")) {
            sections.put("frameworks", builtinFallback.sections.get("frameworks"));
        }
        if (!edgeCasesMd.trim().isEmpty()) {
            sections.put("edge-cases", "DB:edge-cases");
        } else if (builtinFallback != null && builtinFallback.sections.containsKey("edge-cases")) {
            sections.put("edge-cases", builtinFallback.sections.get("edge-cases"));
        }

        Map<String, String> inlineBodies = new LinkedHashMap<>();
        inlineBodies.put("core", contentMd);
        if (!frameworksMd.trim().isEmpty()) inlineBodies.put("frameworks", frameworksMd);
        if (!edgeCasesMd.trim().isEmpty()) inlineBodies.put("edge-cases", edgeCasesMd);

        return new SkillDescriptor(
                skillId, name, version, source, license, summary, adaptationNotes,
                Collections.unmodifiableList(triggers),
                Collections.unmodifiableList(relatedCaps),
                Collections.unmodifiableMap(sections),
                Collections.unmodifiableMap(inlineBodies),
                maxInlineChars, enabled, isBuiltin
        );
    }

    private List<String> parseJsonStringList(Object raw) {
        if (raw == null) return Collections.emptyList();
        String s = raw.toString().trim();
        if (s.isEmpty()) return Collections.emptyList();
        try {
            JsonNode node = mapper.readTree(s);
            return readStringList(node);
        } catch (Exception ignored) {
            List<String> out = new ArrayList<>();
            for (String part : s.split("[,，;；\\n]+")) {
                String t = part.trim();
                if (!t.isEmpty()) out.add(t);
            }
            return out;
        }
    }

    private static SkillDescriptor parseDescriptor(JsonNode root, boolean builtin) {
        if (root == null || !root.isObject()) return null;
        String skillId = root.path("skillId").asText("").trim();
        if (skillId.isEmpty() || !skillId.matches("[a-z0-9][a-z0-9._-]{0,79}")) return null;
        String name = root.path("name").asText(skillId).trim();
        String version = root.path("version").asText("1.0.0").trim();
        String source = root.path("source").asText("local").trim();
        String license = root.path("license").asText("").trim();
        String summary = root.path("summary").asText("").trim();
        String adaptationNotes = root.path("adaptationNotes").asText("").trim();
        int maxInlineChars = root.path("maxInlineChars").asInt(DEFAULT_MAX_INLINE_CHARS);
        if (maxInlineChars < 800 || maxInlineChars > 16000) {
            maxInlineChars = DEFAULT_MAX_INLINE_CHARS;
        }
        List<String> triggers = readStringList(root.path("triggers"));
        List<String> relatedCapabilities = readStringList(root.path("relatedCapabilities"));
        Map<String, String> sections = new LinkedHashMap<>();
        JsonNode secNode = root.path("sections");
        if (secNode.isObject()) {
            java.util.Iterator<Map.Entry<String, JsonNode>> it = secNode.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                String secKey = e.getKey() != null ? e.getKey().trim() : "";
                String relPath = e.getValue() != null ? e.getValue().asText("").trim() : "";
                if (!secKey.isEmpty() && !relPath.isEmpty() && !relPath.contains("..") && !relPath.startsWith("/")) {
                    sections.put(secKey, relPath);
                }
            }
        }
        if (sections.isEmpty()) {
            sections.put("core", "SKILL.md");
        }
        return new SkillDescriptor(
                skillId, name, version, source, license, summary, adaptationNotes,
                Collections.unmodifiableList(triggers),
                Collections.unmodifiableList(relatedCapabilities),
                Collections.unmodifiableMap(sections),
                Collections.emptyMap(),
                maxInlineChars, true, builtin
        );
    }

    private static List<String> readStringList(JsonNode node) {
        if (node == null || !node.isArray()) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (JsonNode item : node) {
            String v = item != null ? item.asText("").trim() : "";
            if (!v.isEmpty()) out.add(v);
        }
        return out;
    }

    public boolean isEmpty() {
        for (SkillDescriptor d : effectiveDescriptors.values()) {
            if (d.enabled) return false;
        }
        return true;
    }

    public boolean isBuiltin(String skillId) {
        return skillId != null && builtinDescriptors.containsKey(skillId.trim());
    }

    public String getDisplayName(String skillId) {
        if (skillId == null) return "";
        String id = skillId.trim();
        SkillDescriptor d = effectiveDescriptors.get(id);
        return (d != null && d.name != null && !d.name.isEmpty()) ? d.name : id;
    }

    public List<Map<String, Object>> listCatalog() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (SkillDescriptor d : sortedDescriptors()) {
            if (!d.enabled) continue;
            out.add(toSummaryMap(d));
        }
        return out;
    }

    public List<Map<String, Object>> listAllSkillsForAdmin() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (SkillDescriptor d : sortedDescriptors()) {
            out.add(toSummaryMap(d));
        }
        return out;
    }

    public Map<String, Object> getSkillForAdmin(String skillId) {
        SkillDescriptor d = skillId != null ? effectiveDescriptors.get(skillId.trim()) : null;
        if (d == null) return null;
        Map<String, Object> out = toSummaryMap(d);
        out.put("contentMd", readRawSectionContent(d, "core"));
        out.put("frameworksMd", d.sections.containsKey("frameworks") ? readRawSectionContent(d, "frameworks") : "");
        out.put("edgeCasesMd", d.sections.containsKey("edge-cases") ? readRawSectionContent(d, "edge-cases") : "");
        return out;
    }

    private Map<String, Object> toSummaryMap(SkillDescriptor d) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("skillId", d.skillId);
        item.put("name", d.name);
        item.put("version", d.version);
        item.put("source", d.source);
        item.put("license", d.license);
        item.put("summary", d.summary);
        item.put("triggers", d.triggers);
        item.put("relatedCapabilities", d.relatedCapabilities);
        item.put("adaptationNotes", d.adaptationNotes);
        item.put("sections", new ArrayList<>(d.sections.keySet()));
        item.put("maxInlineChars", d.maxInlineChars);
        item.put("enabled", d.enabled);
        item.put("builtin", d.builtin);
        return item;
    }

    private List<SkillDescriptor> sortedDescriptors() {
        List<SkillDescriptor> list = new ArrayList<>(effectiveDescriptors.values());
        list.sort(Comparator.comparing((SkillDescriptor d) -> !d.enabled)
                .thenComparing(d -> d.skillId));
        return list;
    }

    public String buildCompactCatalogHint() {
        List<SkillDescriptor> active = new ArrayList<>();
        for (SkillDescriptor d : sortedDescriptors()) {
            if (d.enabled) active.add(d);
        }
        if (active.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("【按需专家 Skill 库（禁止每轮默认加载！仅在用户问题命中对应专业场景时调用 skill.load.read 加载）】\n");
        for (SkillDescriptor d : active) {
            sb.append("- skillId=\"").append(d.skillId).append("\"（").append(d.name).append("）：")
                    .append(d.summary)
                    .append("；可用章节=")
                    .append(String.join("/", d.sections.keySet()))
                    .append("\n");
        }
        return sb.toString();
    }

    public List<String> matchForIntent(String userQuestion, Collection<String> invokedCapabilities) {
        List<Map<String, Object>> detailed = testRouteDetailed(userQuestion, invokedCapabilities);
        List<String> out = new ArrayList<>();
        for (Map<String, Object> row : detailed) {
            out.add(String.valueOf(row.get("skillId")));
        }
        return out;
    }

    public List<Map<String, Object>> testRouteDetailed(String userQuestion, Collection<String> invokedCapabilities) {
        String lowerQ = userQuestion != null ? userQuestion.trim().toLowerCase(Locale.ROOT) : "";
        List<Map<String, Object>> matched = new ArrayList<>();
        for (SkillDescriptor d : sortedDescriptors()) {
            if (!d.enabled) continue;
            int score = 0;
            List<String> hitTriggers = new ArrayList<>();
            List<String> hitCaps = new ArrayList<>();
            if (!lowerQ.isEmpty()) {
                for (String trigger : d.triggers) {
                    if (lowerQ.contains(trigger.toLowerCase(Locale.ROOT))) {
                        hitTriggers.add(trigger);
                    }
                }
                score += Math.min(hitTriggers.size(), 3) * 2;
            }
            if (invokedCapabilities != null && !invokedCapabilities.isEmpty()) {
                for (String cap : invokedCapabilities) {
                    if (cap == null) continue;
                    if (!d.relatedCapabilities.isEmpty() && d.relatedCapabilities.get(0).equals(cap)) {
                        score += 3;
                        hitCaps.add(cap);
                    } else if (d.relatedCapabilities.contains(cap)) {
                        score += 1;
                        hitCaps.add(cap);
                    }
                }
            }
            if (score >= INTENT_MATCH_THRESHOLD) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("skillId", d.skillId);
                item.put("name", d.name);
                item.put("score", score);
                item.put("threshold", INTENT_MATCH_THRESHOLD);
                item.put("matchedTriggers", hitTriggers);
                item.put("matchedCapabilities", hitCaps);
                matched.add(item);
            }
        }
        matched.sort((a, b) -> Integer.compare(((Number) b.get("score")).intValue(), ((Number) a.get("score")).intValue()));
        return matched.size() > 2 ? new ArrayList<>(matched.subList(0, 2)) : matched;
    }

    public Map<String, Object> loadSkillSection(String skillId, String section) {
        String id = skillId != null ? skillId.trim() : "";
        SkillDescriptor desc = effectiveDescriptors.get(id);
        if (desc == null || !desc.enabled) {
            return null;
        }
        String secKey = (section == null || section.trim().isEmpty()) ? "core" : section.trim().toLowerCase(Locale.ROOT);
        if (!desc.sections.containsKey(secKey)) {
            secKey = "core";
        }
        String content = readTruncatedSectionContent(desc, secKey);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("skillId", desc.skillId);
        out.put("name", desc.name);
        out.put("version", desc.version);
        out.put("source", desc.source);
        out.put("license", desc.license);
        out.put("section", secKey);
        out.put("availableSections", new ArrayList<>(desc.sections.keySet()));
        if (!desc.adaptationNotes.isEmpty()) {
            out.put("adaptationNotes", desc.adaptationNotes);
        }
        out.put("content", content);
        return out;
    }

    public String buildOnDemandSkillGuidance(Collection<String> matchedSkillIds, int totalBudgetChars) {
        if (matchedSkillIds == null || matchedSkillIds.isEmpty()) return "";
        int budget = Math.max(1200, Math.min(totalBudgetChars, 8000));
        StringBuilder sb = new StringBuilder();
        for (String id : matchedSkillIds) {
            if (sb.length() >= budget) break;
            Map<String, Object> loaded = loadSkillSection(id, "core");
            if (loaded == null) continue;
            int remain = budget - sb.length();
            if (remain < 400) break;
            sb.append("\n【已按需激活专家 Skill：").append(loaded.get("name"))
                    .append("（").append(loaded.get("skillId")).append(" v").append(loaded.get("version"))
                    .append("）】\n");
            Object notes = loaded.get("adaptationNotes");
            if (notes != null && !notes.toString().isEmpty()) {
                sb.append("门店适配说明：").append(notes).append("\n");
            }
            String body = loaded.get("content") != null ? loaded.get("content").toString() : "";
            int maxBody = Math.max(300, remain - 260);
            if (body.length() > maxBody) {
                body = body.substring(0, maxBody) + "\n...(Skill 正文按预算截断，核心方法论已覆盖)";
            }
            sb.append(body).append("\n");
        }
        return sb.toString();
    }

    private String readTruncatedSectionContent(SkillDescriptor desc, String secKey) {
        String cacheKey = desc.skillId + ":" + secKey;
        return sectionContentCache.computeIfAbsent(cacheKey, k -> {
            String raw = readRawSectionContent(desc, secKey);
            String stripped = stripYamlFrontmatter(raw).trim();
            if (stripped.length() > desc.maxInlineChars) {
                return stripped.substring(0, desc.maxInlineChars) + "\n...(更多细分框架可通过 section=frameworks 或 edge-cases 按需加载)";
            }
            return stripped;
        });
    }

    private String readRawSectionContent(SkillDescriptor desc, String secKey) {
        if (desc.inlineBodies.containsKey(secKey)) {
            return desc.inlineBodies.get(secKey);
        }
        String relPath = desc.sections.get(secKey);
        if (relPath == null || relPath.startsWith("DB:")) return "";
        ClassPathResource res = new ClassPathResource(SKILL_ROOT + desc.skillId + "/" + relPath);
        try (InputStream in = res.getInputStream()) {
            return readUtf8(in);
        } catch (IOException ex) {
            LOG.warn("agent_skill_section_read_failed skill={} section={} msg={}", desc.skillId, secKey, ex.getMessage());
            return "";
        }
    }

    private static String stripYamlFrontmatter(String raw) {
        if (raw == null || !raw.startsWith("---")) return raw == null ? "" : raw;
        int end = raw.indexOf("\n---", 3);
        if (end > 0) {
            int after = raw.indexOf('\n', end + 4);
            return after > 0 ? raw.substring(after + 1) : raw;
        }
        return raw;
    }

    private static String readUtf8(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) >= 0) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String str(Object v) {
        return v == null ? "" : v.toString().trim();
    }

    static final class SkillDescriptor {
        final String skillId;
        final String name;
        final String version;
        final String source;
        final String license;
        final String summary;
        final String adaptationNotes;
        final List<String> triggers;
        final List<String> relatedCapabilities;
        final Map<String, String> sections;
        final Map<String, String> inlineBodies;
        final int maxInlineChars;
        final boolean enabled;
        final boolean builtin;

        SkillDescriptor(String skillId, String name, String version, String source, String license,
                        String summary, String adaptationNotes, List<String> triggers,
                        List<String> relatedCapabilities, Map<String, String> sections,
                        Map<String, String> inlineBodies, int maxInlineChars, boolean enabled, boolean builtin) {
            this.skillId = skillId;
            this.name = name;
            this.version = version;
            this.source = source;
            this.license = license;
            this.summary = summary;
            this.adaptationNotes = adaptationNotes;
            this.triggers = triggers;
            this.relatedCapabilities = relatedCapabilities;
            this.sections = sections;
            this.inlineBodies = inlineBodies;
            this.maxInlineChars = maxInlineChars;
            this.enabled = enabled;
            this.builtin = builtin;
        }
    }
}
