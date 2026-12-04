package com.lanf.saas.analytics;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.saas.SaasReadProjection;
import com.lanf.saas.TenantAccess;
import com.lanf.saas.TenantLifecycleData;
import com.lanf.saas.billing.SaasBillingEntitlements;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
class SaasScheduledReportService implements TenantLifecycleData {
    private static final Logger LOG = LoggerFactory.getLogger(SaasScheduledReportService.class);
    private static final int BATCH_SIZE = 24;
    private static final long COVERAGE_RETRY_MS = Duration.ofMinutes(30).toMillis();
    private static final long COVERAGE_WINDOW_MS = Duration.ofHours(12).toMillis();
    private static final long RIGHTS_RETRY_MS = Duration.ofHours(1).toMillis();
    private static final long FAILURE_RETRY_MS = Duration.ofMinutes(5).toMillis();
    private static final String SETTINGS_COLLECTION = "scheduled-report-settings";
    private static final String REPORTS_COLLECTION = "scheduled-reports";
    private static final String REPORT_LIST_COLUMNS = "id,kind,covered_from,covered_through,status,generated_at_ms,evidence_sha256";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> EVIDENCE_TYPE = new TypeReference<Map<String, Object>>() {};
    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final SaasAnalyticsService analytics;
    private final SaasBillingEntitlements entitlements;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    SaasScheduledReportService(JdbcTemplate jdbc, TenantAccess access, SaasAnalyticsService analytics,
                               SaasBillingEntitlements entitlements, PlatformTransactionManager transactions) {
        this(jdbc, access, analytics, entitlements, transactions, Clock.systemUTC());
    }

    SaasScheduledReportService(JdbcTemplate jdbc, TenantAccess access, SaasAnalyticsService analytics,
                               SaasBillingEntitlements entitlements, PlatformTransactionManager transactions,
                               Clock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.analytics = analytics;
        this.entitlements = entitlements;
        this.tx = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    Map<String, Object> settings(int actor, long tenantId, long storeId) {
        return tx.execute(transaction -> {
            TenantAccess.StoreScope store = scope(actor, tenantId, storeId);
            Schedule saved = schedule(tenantId, storeId);
            return (saved == null ? Schedule.defaults() : saved).view(store);
        });
    }

    Map<String, Object> saveSettings(int actor, long tenantId, long storeId, boolean dailyEnabled,
                                     boolean weeklyEnabled, int weekStartsOn, int delayMinutes) {
        if (weekStartsOn < 1 || weekStartsOn > 7 || delayMinutes < 30 || delayMinutes > 180) {
            throw invalid();
        }
        return tx.execute(transaction -> {
            TenantAccess.StoreScope store = scope(actor, tenantId, storeId);
            access.requireOwner(actor, tenantId, false);
            Schedule current = schedule(tenantId, storeId);
            if (current != null && current.sameSettings(dailyEnabled, weeklyEnabled, weekStartsOn, delayMinutes)) {
                return current.view(store);
            }
            Instant now = clock.instant();
            LocalDate yesterday = now.atZone(store.timezone).toLocalDate().minusDays(1);
            LocalDate daily = current != null && current.daily != null ? current.daily : yesterday;
            boolean sameWeek = current != null && current.weekly != null && current.weekStartsOn == weekStartsOn;
            LocalDate weekly = sameWeek ? current.weekly
                    : yesterday.with(TemporalAdjusters.previousOrSame(DayOfWeek.of(weekStartsOn).minus(1)));
            Schedule proposed = new Schedule(weekStartsOn, delayMinutes, dailyEnabled ? daily : null,
                    weeklyEnabled ? weekly : null, 0, 0);
            if (current == null) {
                jdbc.update("INSERT INTO saas_report_schedule(tenant_id,store_id,daily_enabled,weekly_enabled,"
                                + "week_starts_on,delay_minutes,daily_through,weekly_through,next_run_at_ms,"
                                + "updated_by_admin,updated_at_ms) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                        tenantId, storeId, dailyEnabled ? 1 : 0, weeklyEnabled ? 1 : 0, weekStartsOn, delayMinutes,
                        date(proposed.daily), date(proposed.weekly), proposed.nextRunAt(store), actor, now.toEpochMilli());
            } else {
                jdbc.update("UPDATE saas_report_schedule SET daily_enabled=?,weekly_enabled=?,week_starts_on=?,"
                                + "delay_minutes=?,daily_through=?,weekly_through=?,daily_retry_at_ms=0,weekly_retry_at_ms=0,"
                                + "next_run_at_ms=?,updated_by_admin=?,updated_at_ms=? WHERE tenant_id=? AND store_id=?",
                        dailyEnabled ? 1 : 0, weeklyEnabled ? 1 : 0, weekStartsOn, delayMinutes, date(proposed.daily),
                        date(proposed.weekly), proposed.nextRunAt(store), actor, now.toEpochMilli(), tenantId, storeId);
            }
            return proposed.view(store);
        });
    }

    Map<String, Object> list(int actor, long tenantId, long storeId, long afterId, int limit, String kind) {
        if (afterId < 0 || limit < 1 || limit > 100
                || kind != null && !("DAILY".equals(kind) || "WEEKLY".equals(kind))) {
            throw invalid();
        }
        return tx.execute(transaction -> {
            scope(actor, tenantId, storeId);
            List<Map<String, Object>> rows = jdbc.query("SELECT " + REPORT_LIST_COLUMNS + " FROM saas_scheduled_report "
                            + "WHERE tenant_id=? AND store_id=? AND id>? AND kind=COALESCE(?,kind) ORDER BY id LIMIT ?",
                    reportRow(false), tenantId, storeId, afterId, kind, limit + 1);
            if (!access.hasStorePermission(actor, tenantId, storeId, TenantAccess.Permission.COST)) {
                rows.forEach(row -> row.remove("evidenceSha256"));
            }
            Long next = rows.size() > limit ? ((Number) rows.get(limit - 1).get("id")).longValue() : null;
            return fields("rows", next == null ? rows : new ArrayList<>(rows.subList(0, limit)), "nextAfterId", next);
        });
    }

    Map<String, Object> report(int actor, long tenantId, long storeId, long reportId) {
        return tx.execute(transaction -> {
            scope(actor, tenantId, storeId);
            List<Map<String, Object>> rows = jdbc.query("SELECT " + REPORT_LIST_COLUMNS + ",evidence_json "
                            + "FROM saas_scheduled_report WHERE tenant_id=? AND store_id=? AND id=?",
                    reportRow(true), tenantId, storeId, reportId);
            if (rows.isEmpty()) {
                throw new ApiException(404, "SAAS_SCHEDULED_REPORT_NOT_FOUND", "自动报告不存在或不在授权范围");
            }
            Map<String, Object> report = rows.get(0);
            if (access.hasStorePermission(actor, tenantId, storeId, TenantAccess.Permission.COST)) {
                return report;
            }
            Map<String, Object> visible = new LinkedHashMap<>(SaasReadProjection.withoutCosts(report));
            visible.remove("evidenceSha256");
            return visible;
        });
    }

    void runDue() {
        List<Candidate> candidates = jdbc.query("SELECT c.tenant_id,c.store_id,c.next_run_at_ms "
                        + "FROM saas_report_schedule c JOIN saas_tenant t ON t.id=c.tenant_id AND t.status='ACTIVE' "
                        + "JOIN saas_store s ON s.tenant_id=c.tenant_id AND s.id=c.store_id AND s.status='ACTIVE' "
                        + "WHERE c.next_run_at_ms<=? ORDER BY c.next_run_at_ms,c.tenant_id,c.store_id LIMIT ?",
                (row, index) -> new Candidate(row.getLong(1), row.getLong(2), row.getLong(3)), clock.millis(), BATCH_SIZE);
        for (Candidate candidate : candidates) {
            try {
                tx.execute(transaction -> {
                    generate(candidate);
                    return null;
                });
            } catch (RuntimeException e) {
                LOG.warn("Scheduled SaaS reporting was deferred ({})", e.getClass().getSimpleName());
                try {
                    tx.execute(status -> {
                        access.lockTenant(candidate.tenantId);
                        jdbc.update("UPDATE saas_report_schedule SET next_run_at_ms=? "
                                        + "WHERE tenant_id=? AND store_id=? AND next_run_at_ms=?",
                                clock.millis() + FAILURE_RETRY_MS, candidate.tenantId, candidate.storeId, candidate.due);
                        return null;
                    });
                } catch (RuntimeException backoffUnavailable) {
                    LOG.warn("Scheduled SaaS report backoff was unavailable ({})",
                            backoffUnavailable.getClass().getSimpleName());
                }
            }
        }
    }

    private void generate(Candidate candidate) {
        long tenantId = candidate.tenantId;
        long storeId = candidate.storeId;
        if (!"ACTIVE".equals(access.lockTenant(tenantId))) {
            return;
        }
        Schedule current = schedule(tenantId, storeId);
        if (current == null) {
            return;
        }
        Long persistedWake = jdbc.queryForObject("SELECT next_run_at_ms FROM saas_report_schedule "
                        + "WHERE tenant_id=? AND store_id=?", Long.class, tenantId, storeId);
        long now = clock.millis();
        if (persistedWake == null || persistedWake > now) {
            return;
        }
        List<Integer> owners = jdbc.query("SELECT m.admin_id FROM saas_member m JOIN t_admin a ON a.id=m.admin_id "
                        + "WHERE m.tenant_id=? AND m.role_code='OWNER' AND m.status='ACTIVE' "
                        + "AND COALESCE(a.account_status,'ACTIVE')='ACTIVE' ORDER BY m.admin_id LIMIT 1",
                (row, index) -> row.getInt(1), tenantId);
        if (owners.isEmpty() || !entitled(tenantId, storeId)) {
            jdbc.update("UPDATE saas_report_schedule SET next_run_at_ms=? WHERE tenant_id=? AND store_id=?",
                    now + RIGHTS_RETRY_MS, tenantId, storeId);
            return;
        }
        int owner = owners.get(0);
        TenantAccess.StoreScope store = access.requireStore(owner, tenantId, storeId, TenantAccess.Permission.ANALYTICS);
        runPeriod(owner, store, current, false, now);
        runPeriod(owner, store, current, true, now);
        jdbc.update("UPDATE saas_report_schedule SET daily_through=?,weekly_through=?,daily_retry_at_ms=?,"
                        + "weekly_retry_at_ms=?,next_run_at_ms=? WHERE tenant_id=? AND store_id=?",
                date(current.daily), date(current.weekly), current.dailyRetryAt, current.weeklyRetryAt,
                current.nextRunAt(store), tenantId, storeId);
    }

    private boolean entitled(long tenantId, long storeId) {
        try {
            entitlements.requireFeature(tenantId, storeId, SaasBillingEntitlements.HISTORY);
            entitlements.requireFeature(tenantId, storeId, SaasBillingEntitlements.AI);
            return true;
        } catch (ApiException e) {
            if (e.getHttpStatus() != 403) {
                throw e;
            }
            return false;
        }
    }

    private void runPeriod(int owner, TenantAccess.StoreScope store, Schedule schedule, boolean weekly, long now) {
        LocalDate through = weekly ? schedule.weekly : schedule.daily;
        if (through == null || schedule.effectiveDue(store, weekly) > now) {
            return;
        }
        int days = weekly ? 7 : 1;
        LocalDate from = through.minusDays(days - 1L);
        Map<String, Object> current = analytics.metrics(owner, store.tenantId, store.storeId, from.toString(), through.toString());
        Map<String, Object> baseline = analytics.metrics(owner, store.tenantId, store.storeId,
                from.minusDays(days).toString(), through.minusDays(days).toString());
        boolean complete = "COMPLETE".equals(current.get("coverage"));
        Map<String, Object> evidence = evidence(current, baseline);
        persist(store, weekly ? "WEEKLY" : "DAILY", from, through, complete ? "READY" : "UNKNOWN", evidence, now);
        long retryEndsAt = Schedule.dueAt(through, store, schedule.delayMinutes) + COVERAGE_WINDOW_MS;
        if (!complete && now < retryEndsAt) {
            schedule.retry(weekly, Math.min(now + COVERAGE_RETRY_MS, retryEndsAt));
        } else {
            schedule.advance(weekly, through.plusDays(days));
        }
    }

    private void persist(TenantAccess.StoreScope store, String kind, LocalDate from, LocalDate through,
                         String status, Map<String, Object> evidence, long now) {
        String encoded = encode(evidence);
        String digest = SaasAnalyticsCsv.sha256(encoded.getBytes(StandardCharsets.UTF_8));
        List<String> prior = jdbc.query("SELECT evidence_sha256 FROM saas_scheduled_report "
                        + "WHERE tenant_id=? AND store_id=? AND kind=? AND covered_through=?",
                (row, index) -> row.getString(1), store.tenantId, store.storeId, kind, date(through));
        if (prior.isEmpty()) {
            jdbc.update("INSERT INTO saas_scheduled_report(tenant_id,store_id,kind,covered_from,covered_through,"
                            + "status,evidence_sha256,evidence_json,generated_at_ms) VALUES (?,?,?,?,?,?,?,?,?)",
                    store.tenantId, store.storeId, kind, date(from), date(through), status, digest, encoded, now);
        } else if (!digest.equals(prior.get(0))) {
            jdbc.update("UPDATE saas_scheduled_report SET status=?,evidence_sha256=?,evidence_json=?,generated_at_ms=? "
                            + "WHERE tenant_id=? AND store_id=? AND kind=? AND covered_through=? AND status='UNKNOWN'",
                    status, digest, encoded, now, store.tenantId, store.storeId, kind, date(through));
        }
    }

    private static Map<String, Object> evidence(Map<String, Object> current, Map<String, Object> baseline) {
        List<Map<String, Object>> changes = new ArrayList<>();
        List<Map<String, Object>> actions = new ArrayList<>();
        if ("COMPLETE".equals(current.get("coverage")) && "COMPLETE".equals(baseline.get("coverage"))) {
            appendChange(changes, actions, current, baseline, "netReceiptsFen", "CHECK_SALES_MIX");
            appendChange(changes, actions, current, baseline, "orders", "CHECK_ORDER_VOLUME");
            appendChange(changes, actions, current, baseline, "refundedFen", "REVIEW_REFUND_WORKFLOW");
        }
        return fields("current", current, "baseline", baseline, "changes", changes, "actions", actions);
    }

    private static void appendChange(List<Map<String, Object>> changes, List<Map<String, Object>> actions,
                                     Map<String, Object> current, Map<String, Object> baseline,
                                     String metric, String action) {
        Object actual = current.get(metric);
        Object reference = baseline.get(metric);
        if (!(actual instanceof Number) || !(reference instanceof Number)) {
            return;
        }
        long value = ((Number) actual).longValue();
        long previous = ((Number) reference).longValue();
        BigDecimal delta = BigDecimal.valueOf(value).subtract(BigDecimal.valueOf(previous));
        if (delta.signum() == 0) {
            return;
        }
        changes.add(fields("metric", metric, "current", value, "baseline", previous, "delta", delta));
        if (delta.abs().movePointRight(2).compareTo(BigDecimal.valueOf(previous).abs().multiply(BigDecimal.valueOf(5))) >= 0) {
            actions.add(fields("metric", metric, "action", action));
        }
    }

    private TenantAccess.StoreScope scope(int actor, long tenantId, long storeId) {
        access.requireActiveTenant(tenantId);
        return access.requireStore(actor, tenantId, storeId, TenantAccess.Permission.ANALYTICS);
    }

    private Schedule schedule(long tenantId, long storeId) {
        List<Schedule> schedules = jdbc.query("SELECT week_starts_on,delay_minutes,daily_through,weekly_through,"
                        + "daily_retry_at_ms,weekly_retry_at_ms FROM saas_report_schedule WHERE tenant_id=? AND store_id=?",
                (row, index) -> new Schedule(row.getInt(1), row.getInt(2), day(row.getDate(3)), day(row.getDate(4)),
                        row.getLong(5), row.getLong(6)), tenantId, storeId);
        return schedules.isEmpty() ? null : schedules.get(0);
    }

    @Override
    public Set<String> collections() {
        return new LinkedHashSet<>(Arrays.asList(SETTINGS_COLLECTION, REPORTS_COLLECTION));
    }

    @Override
    public List<Map<String, Object>> export(long tenantId, String collection, long afterId, int limit) {
        if (afterId < 0 || limit < 1 || limit > 201) {
            throw invalid();
        }
        if (REPORTS_COLLECTION.equals(collection)) {
            return jdbc.query("SELECT " + REPORT_LIST_COLUMNS + ",evidence_json,store_id FROM saas_scheduled_report "
                            + "WHERE tenant_id=? AND id>? ORDER BY id LIMIT ?", (row, index) -> {
                        Map<String, Object> report = reportRow(true).mapRow(row, index);
                        report.put("storeId", row.getLong("store_id"));
                        return report;
                    }, tenantId, afterId, limit);
        }
        if (SETTINGS_COLLECTION.equals(collection)) {
            return jdbc.query("SELECT store_id,daily_enabled,weekly_enabled,week_starts_on,delay_minutes,next_run_at_ms "
                            + "FROM saas_report_schedule WHERE tenant_id=? AND store_id>? ORDER BY store_id LIMIT ?",
                    (row, index) -> fields("id", row.getLong(1), "storeId", row.getLong(1),
                            "dailyEnabled", row.getBoolean(2), "weeklyEnabled", row.getBoolean(3),
                            "weekStartsOn", row.getInt(4), "delayMinutes", row.getInt(5), "nextRunAtMs", row.getObject(6)),
                    tenantId, afterId, limit);
        }
        throw invalid();
    }

    @Override
    public void delete(long tenantId) {
        jdbc.update("DELETE FROM saas_scheduled_report WHERE tenant_id=?", tenantId);
        jdbc.update("DELETE FROM saas_report_schedule WHERE tenant_id=?", tenantId);
    }

    private static RowMapper<Map<String, Object>> reportRow(boolean includeEvidence) {
        return (row, index) -> {
            Map<String, Object> report = fields("id", row.getLong("id"), "kind", row.getString("kind"),
                    "from", row.getString("covered_from"), "through", row.getString("covered_through"),
                    "status", row.getString("status"), "generatedAtMs", row.getLong("generated_at_ms"),
                    "evidenceSha256", row.getString("evidence_sha256"));
            if (includeEvidence) {
                report.put("evidence", decode(row.getString("evidence_json")));
            }
            return report;
        };
    }

    private static Map<String, Object> fields(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            result.put((String) pairs[i], pairs[i + 1]);
        }
        return result;
    }

    private static Date date(LocalDate day) {
        return day == null ? null : Date.valueOf(day);
    }

    private static LocalDate day(Date value) {
        return value == null ? null : value.toLocalDate();
    }

    private static ApiException invalid() {
        return new ApiException(400, "SAAS_SCHEDULED_REPORT_INVALID", "自动报告计划或查询参数无效");
    }

    private static String encode(Map<String, Object> evidence) {
        try {
            return JSON.writeValueAsString(evidence);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot encode scheduled report evidence", e);
        }
    }

    private static Map<String, Object> decode(String encoded) {
        try {
            return JSON.readValue(encoded, EVIDENCE_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot decode scheduled report evidence", e);
        }
    }

    private static final class Candidate {
        final long tenantId;
        final long storeId;
        final long due;

        Candidate(long tenantId, long storeId, long due) {
            this.tenantId = tenantId;
            this.storeId = storeId;
            this.due = due;
        }
    }

    private static final class Schedule {
        final int weekStartsOn;
        final int delayMinutes;
        LocalDate daily;
        LocalDate weekly;
        long dailyRetryAt;
        long weeklyRetryAt;

        Schedule(int weekStartsOn, int delayMinutes, LocalDate daily, LocalDate weekly,
                 long dailyRetryAt, long weeklyRetryAt) {
            this.weekStartsOn = weekStartsOn;
            this.delayMinutes = delayMinutes;
            this.daily = daily;
            this.weekly = weekly;
            this.dailyRetryAt = dailyRetryAt;
            this.weeklyRetryAt = weeklyRetryAt;
        }

        static Schedule defaults() {
            return new Schedule(1, 45, null, null, 0, 0);
        }

        boolean sameSettings(boolean dailyEnabled, boolean weeklyEnabled, int firstDay, int lag) {
            return dailyEnabled == (daily != null) && weeklyEnabled == (weekly != null)
                    && weekStartsOn == firstDay && delayMinutes == lag;
        }

        static long dueAt(LocalDate through, TenantAccess.StoreScope store, int delayMinutes) {
            return through.plusDays(1).atTime(store.settleTime).atZone(store.timezone)
                    .withLaterOffsetAtOverlap().plusMinutes(delayMinutes).toInstant().toEpochMilli();
        }

        long effectiveDue(TenantAccess.StoreScope store, boolean weeklyPeriod) {
            LocalDate through = weeklyPeriod ? weekly : daily;
            if (through == null) {
                return Long.MAX_VALUE;
            }
            return Math.max(dueAt(through, store, delayMinutes), weeklyPeriod ? weeklyRetryAt : dailyRetryAt);
        }

        Long nextRunAt(TenantAccess.StoreScope store) {
            return timeOrNull(Math.min(effectiveDue(store, false), effectiveDue(store, true)));
        }

        Map<String, Object> view(TenantAccess.StoreScope store) {
            return fields("dailyEnabled", daily != null, "weeklyEnabled", weekly != null,
                    "weekStartsOn", weekStartsOn, "delayMinutes", delayMinutes,
                    "nextDailyAtMs", timeOrNull(effectiveDue(store, false)),
                    "nextWeeklyAtMs", timeOrNull(effectiveDue(store, true)));
        }

        private static Long timeOrNull(long time) {
            return time == Long.MAX_VALUE ? null : time;
        }

        void retry(boolean weeklyPeriod, long at) {
            if (weeklyPeriod) {
                weeklyRetryAt = at;
            } else {
                dailyRetryAt = at;
            }
        }

        void advance(boolean weeklyPeriod, LocalDate next) {
            retry(weeklyPeriod, 0);
            if (weeklyPeriod) {
                weekly = next;
            } else {
                daily = next;
            }
        }
    }
}
