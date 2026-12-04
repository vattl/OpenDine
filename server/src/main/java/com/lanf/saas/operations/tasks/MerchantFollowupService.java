package com.lanf.saas.operations.tasks;

import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.sql.Date;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class MerchantFollowupService {
    private static final List<String> DOMAINS = Arrays.asList("ADVISOR", "INVENTORY", "STAFF", "MARKETING", "MARKET");
    private static final String ROLLED_OUT =
            " EXISTS (SELECT 1 FROM saas_ops_rollout r WHERE r.tenant_id=t.tenant_id " +
            "AND r.saas_store_id=t.saas_store_id AND r.domain=t.domain AND r.enabled=1)";
    private static final String TASKS =
            "SELECT t.id, t.domain, t.report_id AS reportId, t.title, t.owner_member_id AS ownerMemberId, " +
            "t.due_date AS dueDate, t.review_metric AS reviewMetric, t.status, t.review_note AS reviewNote, " +
            "t.reviewed_by AS reviewedBy, t.reviewed_at_ms AS reviewedAtMs, t.version, t.created_by AS createdBy " +
            "FROM saas_ops_task t WHERE t.tenant_id=? AND t.saas_store_id=? AND" + ROLLED_OUT;
    private static final String MEMBER_SCOPE =
            " FROM v2_saas_member m WHERE m.tenant_id=? AND m.status='ACTIVE' AND " +
            "(m.role_code='OWNER' OR EXISTS (SELECT 1 FROM v2_saas_member_store ms " +
            "WHERE ms.member_id=m.id AND ms.saas_store_id=?))";
    private final JdbcTemplate db;

    public MerchantFollowupService(JdbcTemplate db) { this.db = db; }

    public List<Map<String, Object>> tasks(TenantContext ctx, long beforeId) {
        return db.queryForList(TASKS + " AND (?=1 OR t.owner_member_id=?) AND t.id<? ORDER BY t.id DESC LIMIT 100",
                ctx.getTenantId(), ctx.getSaasStoreId(), canSeeTeam(ctx) ? 1 : 0, ctx.getMemberId(), beforeId);
    }

    public List<Map<String, Object>> assignees(TenantContext ctx, String domain, long afterId) {
        requireManager(ctx);
        checkDomain(ctx, domain);
        return db.queryForList("SELECT m.id AS memberId, m.role_code AS roleCode" + MEMBER_SCOPE +
                " AND m.id>? ORDER BY m.id LIMIT 100", ctx.getTenantId(), ctx.getSaasStoreId(), afterId);
    }

    public Map<String, Object> task(TenantContext ctx, long id) {
        List<Map<String, Object>> rows = db.queryForList(TASKS + " AND (?=1 OR t.owner_member_id=?) AND t.id=?",
                ctx.getTenantId(), ctx.getSaasStoreId(), canSeeTeam(ctx) ? 1 : 0, ctx.getMemberId(), id);
        if (rows.isEmpty()) throw new TenantAccessDeniedException(404, "找不到可访问的任务");
        return rows.get(0);
    }

    @Transactional
    public Map<String, Object> create(TenantContext ctx, CreateTask request) {
        requireManager(ctx);
        if (request == null) throw new IllegalArgumentException("缺少任务内容");
        checkDomain(ctx, request.domain);
        String title = field(request.title, 160, "任务名称");
        String metric = field(request.reviewMetric, 120, "复盘指标");
        if (request.requestKey == null || !request.requestKey.matches("[A-Za-z0-9_-]{8,64}"))
            throw new IllegalArgumentException("请求标识格式无效");
        Date due;
        try { due = Date.valueOf(LocalDate.parse(field(request.dueDate, 10, "截止日期"))); }
        catch (DateTimeParseException ex) { throw new IllegalArgumentException("截止日期格式无效"); }
        if (due.toLocalDate().getYear()<1000) throw new IllegalArgumentException("截止年份无效");
        if (request.ownerMemberId == null || count("SELECT COUNT(*)" + MEMBER_SCOPE + " AND m.id=?",
                ctx.getTenantId(), ctx.getSaasStoreId(), request.ownerMemberId) == 0)
            throw new TenantAccessDeniedException(403, "负责人未获本店授权");
        if ("ADVISOR".equals(request.domain) && request.reportId == null)
            throw new IllegalArgumentException("经营建议任务须关联报告");
        if (request.reportId != null && count("SELECT COUNT(*) FROM v2_saas_ai_diagnosis_report WHERE tenant_id=? AND saas_store_id=? AND id=?",
                ctx.getTenantId(), ctx.getSaasStoreId(), request.reportId) == 0)
            throw new TenantAccessDeniedException(404, "找不到可访问的报告");
        db.update("INSERT INTO saas_ops_task(tenant_id,saas_store_id,domain,report_id,title,owner_member_id,due_date," +
                "review_metric,created_by,request_key,status,created_at_ms,version) VALUES (?,?,?,?,?,?,?,?,?,?,'OPEN',?,1) " +
                "ON DUPLICATE KEY UPDATE id=id", ctx.getTenantId(), ctx.getSaasStoreId(), request.domain,
                request.reportId, title, request.ownerMemberId, due, metric, ctx.getMemberId(), request.requestKey, System.currentTimeMillis());
        Map<String,Object> row = db.queryForMap(TASKS + " AND t.created_by=? AND t.request_key=? FOR UPDATE",
                ctx.getTenantId(),ctx.getSaasStoreId(),ctx.getMemberId(),request.requestKey);
        if (!Objects.equals(request.domain,row.get("domain")) || !Objects.equals(title,row.get("title")) ||
                !Objects.equals(request.reportId,row.get("reportId")) || !Objects.equals(request.ownerMemberId,row.get("ownerMemberId")) ||
                !due.toString().equals(row.get("dueDate").toString()) || !Objects.equals(metric,row.get("reviewMetric")))
            throw new TenantAccessDeniedException(409, "同一请求标识已用于其他任务内容");
        return row;
    }

    @Transactional
    public Map<String, Object> review(TenantContext ctx, long id, ReviewTask request) {
        if (request == null || request.expectedVersion == null || request.expectedVersion < 1)
            throw new IllegalArgumentException("复盘需要有效的任务版本");
        String note = field(request.reviewNote, 512, "复盘结果");
        Map<String,Object> current = task(ctx,id);
        if (!Objects.equals(current.get("ownerMemberId"), ctx.getMemberId())) requireManager(ctx);
        checkDomain(ctx, current.get("domain").toString());
        int changed = db.update("UPDATE saas_ops_task SET status='REVIEWED',review_note=?,reviewed_by=?,reviewed_at_ms=?," +
                "version=version+1 WHERE tenant_id=? AND saas_store_id=? AND id=? AND version=? AND status='OPEN' " +
                "AND NOT EXISTS (SELECT 1 FROM saas_ops_step s JOIN saas_ops_workflow w ON w.task_id=s.task_id WHERE s.task_id=? " +
                "AND s.completed_by IS NULL AND s.skipped_by IS NULL AND w.cancelled_by IS NULL)",
                note, ctx.getMemberId(), System.currentTimeMillis(), ctx.getTenantId(), ctx.getSaasStoreId(), id, request.expectedVersion, id);
        if (changed != 1) throw new TenantAccessDeniedException(409, "任务已更改，请重新读取复盘记录");
        return task(ctx,id);
    }

    public List<Map<String, Object>> signals(TenantContext ctx, boolean includeExpired, long beforeId) {
        checkDomain(ctx, "MARKET");
        long now = System.currentTimeMillis();
        return db.queryForList("SELECT id,source_id AS sourceId,kind,summary,provider,source_ref AS sourceRef,applicability,license_terms AS licenseTerms," +
                "collected_at_ms AS collectedAtMs,expires_at_ms AS expiresAtMs," +
                "CASE WHEN expires_at_ms<=? THEN 'EXPIRED' ELSE 'CURRENT' END AS freshness " +
                "FROM saas_ops_market_signal signal WHERE tenant_id=? AND saas_store_id=? AND authorized=1 " +
                "AND EXISTS (SELECT 1 FROM saas_ops_market_source src WHERE src.id=signal.source_id AND src.tenant_id=signal.tenant_id " +
                "AND src.saas_store_id=signal.saas_store_id AND src.authorized=1 AND src.valid_from_ms<=? AND src.valid_until_ms>?) " +
                "AND collected_at_ms<=? AND expires_at_ms>collected_at_ms AND id<? " +
                "AND TRIM(provider)<>'' AND TRIM(source_ref)<>'' AND TRIM(applicability)<>'' AND TRIM(license_terms)<>'' " +
                (includeExpired ? "" : "AND expires_at_ms>? ") + "ORDER BY id DESC LIMIT 100",
                includeExpired ? new Object[]{now,ctx.getTenantId(),ctx.getSaasStoreId(),now,now,now,beforeId} :
                        new Object[]{now,ctx.getTenantId(),ctx.getSaasStoreId(),now,now,now,beforeId,now});
    }

    private int count(String sql, Object... args) { return db.queryForObject(sql, Integer.class, args); }

    void checkDomain(TenantContext ctx, String domain) {
        if (!DOMAINS.contains(domain)) throw new IllegalArgumentException("不支持此任务类别");
        if (count("SELECT COUNT(*) FROM saas_ops_rollout WHERE tenant_id=? AND saas_store_id=? AND domain=? AND enabled=1",
                ctx.getTenantId(), ctx.getSaasStoreId(), domain) == 0)
            throw new TenantAccessDeniedException(403, "门店尚未开通此功能");
    }

    private static boolean canSeeTeam(TenantContext ctx) {
        return "OWNER".equals(ctx.getRoleCode()) || "MANAGER".equals(ctx.getRoleCode());
    }

    static void requireManager(TenantContext ctx) {
        if (!canSeeTeam(ctx))
            throw new TenantAccessDeniedException(403, "仅店主或店长可管理经营任务");
    }

    static String field(String value, int limit, String label) {
        if (!StringUtils.hasText(value) || value.trim().length()>limit) throw new IllegalArgumentException(label + "为空或过长");
        return value.trim();
    }

    public static class CreateTask {
        public String domain, title, dueDate, reviewMetric, requestKey;
        public Long ownerMemberId, reportId;
    }
    public static class ReviewTask {
        public Integer expectedVersion;
        public String reviewNote;
    }
}
