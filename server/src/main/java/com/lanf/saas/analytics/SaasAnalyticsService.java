package com.lanf.saas.analytics;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.saas.TenantAccess;
import com.lanf.saas.billing.SaasBillingEntitlements;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
class SaasAnalyticsService {
    static final long RUNNING_WINDOW_MS = Duration.ofMinutes(5).toMillis();
    private static final String VERSION = "sale-close-v1";
    private static final String AI_FEATURE = "ai.diagnosis.run";
    private static final String BATCH_COLUMNS = "id,source_sha256,covered_from,covered_through,row_count,source_type";
    private static final String REPORT_COLUMNS = "id,evidence_sha256,evidence_json,status,model,prompt_version,result_json, "
            + "started_at_ms,finished_at_ms,reserved_cost_micros,input_tokens,output_tokens";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final SaasBillingEntitlements entitlements;
    private final SaasAnalyticsProvider provider;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    SaasAnalyticsService(JdbcTemplate jdbc, TenantAccess access, SaasBillingEntitlements entitlements,
                         SaasAnalyticsProvider provider, PlatformTransactionManager manager) {
        this(jdbc, access, entitlements, provider, manager, Clock.systemUTC());
    }

    SaasAnalyticsService(JdbcTemplate jdbc, TenantAccess access, SaasBillingEntitlements entitlements,
                         SaasAnalyticsProvider provider, PlatformTransactionManager manager, Clock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.entitlements = entitlements;
        this.provider = provider;
        this.tx = new TransactionTemplate(manager);
        this.clock = clock;
    }

    Map<String, Object> importBatch(int actor, long tenantId, long storeId, String from, String through, byte[] contents) {
        SaasAnalyticsCsv.requireSize(contents);
        return importSaleRows(actor, tenantId, storeId, Window.parse(from, through), contents,
                SaasAnalyticsCsv.sha256(contents), "CSV");
    }

    Map<String, Object> importWorkbook(int actor, long tenantId, long storeId, String from, String through, byte[] workbook) {
        Window window = Window.parse(from, through);
        access.requireStore(actor, tenantId, storeId, TenantAccess.Permission.IMPORT);
        byte[] normalized = SaasAnalyticsXlsx.normalize(workbook);
        return importSaleRows(actor, tenantId, storeId, window, normalized, SaasAnalyticsCsv.sha256(workbook), "EXCEL");
    }

    private Map<String, Object> importSaleRows(int actor, long tenantId, long storeId, Window window,
                                                byte[] contents, String hash, String sourceType) {
        return tx.execute(transaction -> {
            TenantAccess.StoreScope store = scope(actor, tenantId, storeId, TenantAccess.Permission.IMPORT);
            requireClosed(window, store);
            Batch prior = findReplayOrRequireNew(tenantId, storeId, window, hash, sourceType);
            if (prior != null) {
                return prior.response(true);
            }
            List<SaasAnalyticsCsv.Sale> sales = SaasAnalyticsCsv.parse(contents, window.from, window.through,
                    store.timezone, store.settleTime);
            entitlements.reserve(tenantId, storeId, SaasBillingEntitlements.IMPORT);
            Batch batch = insertSource(actor, tenantId, storeId, window, hash, sales.size(), sourceType);
            List<Object[]> rows = new ArrayList<>();
            for (SaasAnalyticsCsv.Sale sale : sales) {
                rows.add(new Object[]{tenantId, storeId, batch.id, sale.externalRefHash, sale.closedAtMs,
                        Date.valueOf(sale.businessDay), sale.paidFen, sale.refundedFen, sale.costFen});
            }
            try {
                jdbc.batchUpdate("INSERT INTO saas_analytics_sale(tenant_id,store_id,batch_id,external_ref_hash,"
                        + "closed_at_ms,business_day,paid_fen,refunded_fen,cost_fen) VALUES (?,?,?,?,?,?,?,?,?)", rows);
            } catch (DuplicateKeyException e) {
                throw new ApiException(409, "SAAS_IMPORT_ORDER_CONFLICT", "导入包含已有订单，未写入任何记录");
            }
            return batch.response(false);
        });
    }

    Map<String, Object> importPosDays(int actor, long tenantId, long storeId, Window window,
                                      int legacyShop, List<SaasPosSourceService.PosDay> days) {
        return tx.execute(transaction -> {
            TenantAccess.StoreScope store = scope(actor, tenantId, storeId, TenantAccess.Permission.IMPORT);
            requireClosed(window, store);
            entitlements.requireFeature(tenantId, storeId, SaasBillingEntitlements.HISTORY);
            StringBuilder evidence = new StringBuilder("POS:").append(legacyShop);
            for (SaasPosSourceService.PosDay day : days) {
                evidence.append('|').append(day.day).append(':').append(day.snapshotId).append(':')
                        .append(day.snapshotSha).append(':').append(day.cutoffLedgerId).append(':')
                        .append(day.orderCount).append(':').append(day.paidFen).append(':').append(day.refundedFen);
            }
            String hash = SaasAnalyticsCsv.sha256(evidence.toString().getBytes(StandardCharsets.US_ASCII));
            Batch prior = findReplayOrRequireNew(tenantId, storeId, window, hash, "POS");
            if (prior != null) {
                return prior.response(true);
            }
            Batch batch = insertSource(actor, tenantId, storeId, window, hash, days.size(), "POS");
            List<Object[]> rows = new ArrayList<>();
            for (SaasPosSourceService.PosDay day : days) {
                rows.add(new Object[]{tenantId, storeId, batch.id, Date.valueOf(day.day), legacyShop,
                        day.snapshotId, day.snapshotSha, day.cutoffLedgerId, day.orderCount, day.paidFen, day.refundedFen});
            }
            jdbc.batchUpdate("INSERT INTO saas_analytics_pos_day(tenant_id,store_id,batch_id,business_day,"
                    + "legacy_shop_id,close_snapshot_id,close_snapshot_sha256,cutoff_ledger_id,order_count,paid_fen,"
                    + "refunded_fen) VALUES (?,?,?,?,?,?,?,?,?,?,?)", rows);
            return batch.response(false);
        });
    }

    private Batch findReplayOrRequireNew(long tenantId, long storeId, Window window, String hash, String sourceType) {
        List<Batch> prior = jdbc.query("SELECT " + BATCH_COLUMNS + " FROM saas_analytics_batch"
                        + " WHERE tenant_id = ? AND store_id = ? AND source_sha256 = ?",
                (row, index) -> readBatch(row), tenantId, storeId, hash);
        if (!prior.isEmpty()) {
            Batch batch = prior.get(0);
            if (!window.from.equals(batch.from) || !window.through.equals(batch.through)
                    || !sourceType.equals(batch.sourceType)) {
                throw new ApiException(409, "SAAS_IMPORT_WINDOW_CONFLICT", "该来源已关联其他类型或营业日期间");
            }
            return batch;
        }
        if (!sources(tenantId, storeId, window).isEmpty()) {
            throw new ApiException(409, "SAAS_IMPORT_OVERLAP", "导入期间已存在来源，需核对覆盖范围");
        }
        return null;
    }

    private Batch insertSource(int actor, long tenantId, long storeId, Window window, String hash, int count,
                               String sourceType) {
        jdbc.update("INSERT INTO saas_analytics_batch(tenant_id,store_id,source_sha256,covered_from,covered_through,"
                        + "row_count,imported_by_admin,imported_at_ms,source_type) VALUES (?,?,?,?,?,?,?,?,?)",
                tenantId, storeId, hash, Date.valueOf(window.from), Date.valueOf(window.through),
                count, actor, clock.millis(), sourceType);
        long id = jdbc.queryForObject("SELECT id FROM saas_analytics_batch WHERE tenant_id = ? "
                + "AND store_id = ? AND source_sha256 = ?", Long.class, tenantId, storeId, hash);
        return new Batch(id, hash, window.from, window.through, count, sourceType);
    }

    Map<String, Object> metrics(int actor, long tenantId, long storeId, String from, String through) {
        Window window = Window.parse(from, through);
        return tx.execute(transaction -> {
            TenantAccess.StoreScope store = scope(actor, tenantId, storeId, TenantAccess.Permission.ANALYTICS);
            requireClosed(window, store);
            entitlements.requireFeature(tenantId, storeId, "analytics.history.view");
            return observed(store, window).evidence;
        });
    }

    Map<String, Object> diagnose(int actor, long tenantId, long storeId, String from, String through) {
        Window window = Window.parse(from, through);
        Claim claim = tx.execute(transaction -> claim(actor, tenantId, storeId, window));
        if (claim.result != null) {
            return claim.result;
        }
        SaasAnalyticsProvider.Reply reply;
        try {
            reply = provider.choose(claim.quote, claim.providerEvidence);
        } catch (IOException | RuntimeException e) {
            // The provider may already have spent quota before a timeout. Preserve the allocation and never redispatch.
            finish(tenantId, storeId, claim.reportId, null);
            return report(actor, tenantId, storeId, claim.reportId);
        }
        finish(tenantId, storeId, claim.reportId, reply);
        return report(actor, tenantId, storeId, claim.reportId);
    }

    Map<String, Object> report(int actor, long tenantId, long storeId, long reportId) {
        return tx.execute(transaction -> {
            scope(actor, tenantId, storeId, TenantAccess.Permission.ANALYTICS);
            List<Map<String, Object>> reports = jdbc.query("SELECT " + REPORT_COLUMNS + " FROM saas_analytics_report "
                            + "WHERE tenant_id = ? AND store_id = ? AND id = ?",
                    (row, index) -> currentReport(row), tenantId, storeId, reportId);
            if (reports.isEmpty()) {
                throw new ApiException(404, "SAAS_REPORT_NOT_FOUND", "报告不存在或不在授权范围");
            }
            return reports.get(0);
        });
    }

    private Claim claim(int actor, long tenantId, long storeId, Window window) {
        TenantAccess.StoreScope store = scope(actor, tenantId, storeId, TenantAccess.Permission.ANALYTICS);
        requireClosed(window, store);
        Observed current = observed(store, window);
        Observed baseline = observed(store, window.previous());
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("current", current.evidence);
        evidence.put("baseline", baseline.evidence);
        evidence.put("promptVersion", SaasAnalyticsProvider.PROMPT_VERSION);
        String evidenceJson = encode(evidence);
        String fingerprint = SaasAnalyticsCsv.sha256(evidenceJson.getBytes(StandardCharsets.UTF_8));
        List<Map<String, Object>> prior = jdbc.query("SELECT " + REPORT_COLUMNS + " FROM saas_analytics_report "
                        + "WHERE tenant_id = ? AND store_id = ? AND evidence_sha256 = ?",
                (row, index) -> currentReport(row), tenantId, storeId, fingerprint);
        if (!prior.isEmpty()) {
            return Claim.returning(prior.get(0));
        }

        entitlements.requireFeature(tenantId, storeId, AI_FEATURE);
        if (!current.comparable() || !baseline.comparable()) {
            return Claim.returning(outcome("UNKNOWN", evidence));
        }
        Map<String, List<Long>> facts = new LinkedHashMap<>();
        changed(facts, "NET_RECEIPTS", current.netReceipts, baseline.netReceipts);
        changed(facts, "AVERAGE_ORDER", current.averageOrder, baseline.averageOrder);
        changed(facts, "REFUNDS", current.refunded, baseline.refunded);
        if (facts.isEmpty()) {
            return Claim.returning(outcome("NO_MATERIAL_CHANGE", evidence));
        }
        SaasBillingEntitlements.Grant grant = entitlements.reserve(tenantId, storeId, AI_FEATURE);
        SaasAnalyticsProvider.Quote quote = provider.quote(grant.getOutputTokenLimit());
        BigDecimal allocation = jdbc.queryForObject("SELECT COALESCE(SUM(reserved_cost_micros),0) "
                        + "FROM saas_analytics_report WHERE tenant_id = ? AND store_id = ? AND billing_order_no = ?",
                BigDecimal.class, tenantId, storeId, grant.getOrderNo());
        if (allocation.add(BigDecimal.valueOf(quote.reservedCostMicros)).compareTo(BigDecimal.valueOf(quote.budgetMicros)) > 0) {
            throw new ApiException(403, "SAAS_AI_BUDGET_EXHAUSTED", "本账期 AI 费用预算已用完");
        }
        jdbc.update("INSERT INTO saas_analytics_report(tenant_id,store_id,evidence_sha256,evidence_json,status,model,"
                        + "prompt_version,billing_order_no,reserved_cost_micros,requested_by_admin,started_at_ms) "
                        + "VALUES (?,?,?,?,'RUNNING',?,?,?,?,?,?)",
                tenantId, storeId, fingerprint, evidenceJson, quote.model, SaasAnalyticsProvider.PROMPT_VERSION,
                grant.getOrderNo(), quote.reservedCostMicros, actor, clock.millis());
        long reportId = jdbc.queryForObject("SELECT id FROM saas_analytics_report WHERE tenant_id = ? AND store_id = ? "
                + "AND evidence_sha256 = ?", Long.class, tenantId, storeId, fingerprint);
        return new Claim(reportId, quote, facts, null);
    }

    private void finish(long tenantId, long storeId, long reportId, SaasAnalyticsProvider.Reply reply) {
        tx.execute(transaction -> {
            access.lockTenant(tenantId);
            long now = clock.millis();
            jdbc.update("UPDATE saas_analytics_report SET status = ?, result_json = ?, input_tokens = ?, "
                            + "output_tokens = ?, finished_at_ms = ? WHERE tenant_id = ? AND store_id = ? AND id = ? "
                            + "AND status = 'RUNNING' AND started_at_ms > ?",
                    reply == null ? "FAILED" : "COMPLETED", reply == null ? null : encode(reply.actions),
                    reply == null ? null : reply.inputTokens, reply == null ? null : reply.outputTokens,
                    now, tenantId, storeId, reportId, now - RUNNING_WINDOW_MS);
            return null;
        });
    }

    private Map<String, Object> currentReport(java.sql.ResultSet row) throws java.sql.SQLException {
        Map<String, Object> result = new LinkedHashMap<>();
        long startedAt = row.getLong("started_at_ms");
        String status = row.getString("status");
        if ("RUNNING".equals(status) && clock.millis() - startedAt >= RUNNING_WINDOW_MS) {
            status = "FAILED";
        }
        result.put("id", row.getLong("id"));
        result.put("status", status);
        result.put("evidenceSha256", row.getString("evidence_sha256"));
        result.put("evidence", decode(row.getString("evidence_json")));
        result.put("model", row.getString("model"));
        result.put("promptVersion", row.getString("prompt_version"));
        result.put("actions", decode(row.getString("result_json")));
        result.put("startedAtMs", startedAt);
        result.put("finishedAtMs", row.getObject("finished_at_ms"));
        result.put("reservedCostMicros", row.getLong("reserved_cost_micros"));
        result.put("inputTokens", row.getObject("input_tokens"));
        result.put("outputTokens", row.getObject("output_tokens"));
        return result;
    }

    private Observed observed(TenantAccess.StoreScope store, Window window) {
        List<Batch> sources = sources(store.tenantId, store.storeId, window);
        long covered = 0;
        List<Map<String, Object>> provenance = new ArrayList<>();
        for (Batch source : sources) {
            LocalDate from = source.from.isAfter(window.from) ? source.from : window.from;
            LocalDate to = source.through.isBefore(window.through) ? source.through : window.through;
            covered += ChronoUnit.DAYS.between(from, to) + 1;
            provenance.add(source.provenance());
        }
        long[] totals = jdbc.queryForObject("SELECT COUNT(*) AS sales, COUNT(cost_fen) AS with_cost, "
                        + "COALESCE(SUM(paid_fen),0) AS paid, COALESCE(SUM(refunded_fen),0) AS refunded, "
                        + "COALESCE(SUM(cost_fen),0) AS cost FROM saas_analytics_sale "
                        + "WHERE tenant_id = ? AND store_id = ? AND business_day BETWEEN ? AND ?",
                (row, index) -> new long[]{row.getLong("sales"), row.getLong("with_cost"), row.getLong("paid"),
                        row.getLong("refunded"), row.getLong("cost")}, store.tenantId, store.storeId,
                Date.valueOf(window.from), Date.valueOf(window.through));
        long[] pos = jdbc.queryForObject("SELECT COUNT(*) AS days, COALESCE(SUM(order_count),0) AS orders,"
                        + "COALESCE(SUM(paid_fen),0) AS paid, COALESCE(SUM(refunded_fen),0) AS refunded"
                        + " FROM saas_analytics_pos_day WHERE tenant_id = ? AND store_id = ?"
                        + " AND business_day BETWEEN ? AND ?",
                (row, index) -> new long[]{row.getLong("orders"), row.getLong("paid"), row.getLong("refunded"),
                        row.getLong("days")},
                store.tenantId, store.storeId, Date.valueOf(window.from), Date.valueOf(window.through));
        totals[0] += pos[0];
        totals[2] += pos[1];
        totals[3] += pos[2];
        return new Observed(window, store, covered, provenance, totals, pos[3] > 0);
    }

    private List<Batch> sources(long tenantId, long storeId, Window window) {
        return jdbc.query("SELECT " + BATCH_COLUMNS + " FROM saas_analytics_batch "
                        + "WHERE tenant_id = ? AND store_id = ? AND covered_from <= ? AND covered_through >= ? "
                        + "ORDER BY covered_from,id",
                (row, index) -> readBatch(row), tenantId, storeId, Date.valueOf(window.through), Date.valueOf(window.from));
    }

    private static Batch readBatch(java.sql.ResultSet row) throws java.sql.SQLException {
        return new Batch(row.getLong("id"), row.getString("source_sha256"),
                LocalDate.parse(row.getString("covered_from")), LocalDate.parse(row.getString("covered_through")),
                row.getInt("row_count"), row.getString("source_type"));
    }

    private TenantAccess.StoreScope scope(int actor, long tenantId, long storeId, TenantAccess.Permission permission) {
        access.requireActiveTenant(tenantId);
        return access.requireStore(actor, tenantId, storeId, permission);
    }

    private void requireClosed(Window window, TenantAccess.StoreScope store) {
        if (!window.through.isBefore(SaasAnalyticsCsv.businessDay(clock.instant(), store.timezone, store.settleTime))) {
            throw new ApiException(400, "SAAS_PERIOD_NOT_CLOSED", "分析期间须截止于已结束的营业日");
        }
    }

    private static void changed(Map<String, List<Long>> facts, String key, long current, long baseline) {
        BigDecimal delta = BigDecimal.valueOf(current).subtract(BigDecimal.valueOf(baseline)).abs();
        if (delta.signum() > 0 && delta.movePointRight(2).compareTo(BigDecimal.valueOf(baseline).multiply(BigDecimal.valueOf(5))) >= 0) {
            facts.put(key, Arrays.asList(current, baseline));
        }
    }

    private static Map<String, Object> outcome(String status, Map<String, Object> evidence) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", status);
        result.put("evidence", evidence);
        return result;
    }

    private static String encode(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot encode analytics evidence", e);
        }
    }

    private static JsonNode decode(String value) {
        try {
            return value == null ? null : JSON.readTree(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot decode analytics evidence", e);
        }
    }

    private static final class Claim {
        final long reportId;
        final SaasAnalyticsProvider.Quote quote;
        final Map<String, List<Long>> providerEvidence;
        final Map<String, Object> result;

        Claim(long reportId, SaasAnalyticsProvider.Quote quote, Map<String, List<Long>> providerEvidence, Map<String, Object> result) {
            this.reportId = reportId;
            this.quote = quote;
            this.providerEvidence = providerEvidence;
            this.result = result;
        }

        static Claim returning(Map<String, Object> result) {
            return new Claim(0, null, null, result);
        }
    }

    static final class Window {
        final LocalDate from, through;
        final long days;

        Window(LocalDate from, LocalDate through) {
            this.from = from;
            this.through = through;
            this.days = ChronoUnit.DAYS.between(from, through) + 1;
        }

        static Window parse(String from, String through) {
            if (from != null && through != null && from.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")
                    && through.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                try {
                    Window requested = new Window(LocalDate.parse(from), LocalDate.parse(through));
                    if (requested.from.getYear() >= 2000 && requested.days >= 1 && requested.days <= 90) {
                        return requested;
                    }
                } catch (DateTimeParseException ignored) {
                    // Respond with the same validation contract as an invalid range.
                }
            }
            throw new ApiException(400, "SAAS_INVALID_PERIOD", "请选择 1 至 90 个营业日的合法日期范围");
        }

        Window previous() {
            return new Window(from.minusDays(days), from.minusDays(1));
        }
    }

    private static final class Batch {
        final long id;
        final String sha;
        final LocalDate from, through;
        final int rows;
        final String sourceType;

        Batch(long id, String sha, LocalDate from, LocalDate through, int rows, String sourceType) {
            this.id = id;
            this.sha = sha;
            this.from = from;
            this.through = through;
            this.rows = rows;
            this.sourceType = sourceType;
        }

        Map<String, Object> response(boolean replayed) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("id", id);
            fields.put("sourceSha256", sha);
            fields.put("from", from.toString());
            fields.put("through", through.toString());
            fields.put("rowCount", rows);
            fields.put("sourceType", sourceType);
            fields.put("replayed", replayed);
            return fields;
        }

        Map<String, Object> provenance() {
            Map<String, Object> fields = response(false);
            if ("CSV".equals(sourceType)) {
                // Preserve pre-upgrade fingerprints for diagnosis reports using only CSV evidence.
                fields.remove("sourceType");
            }
            return fields;
        }
    }

    private static final class Observed {
        final Map<String, Object> evidence = new LinkedHashMap<>();
        final long coveredDays, orders, netReceipts, averageOrder, refunded;
        final boolean complete;

        Observed(Window window, TenantAccess.StoreScope store, long coveredDays, List<Map<String, Object>> sources,
                 long[] totals, boolean includesPos) {
            this.coveredDays = coveredDays;
            orders = totals[0];
            refunded = totals[3];
            netReceipts = totals[2] - refunded;
            averageOrder = orders == 0 ? 0 : BigDecimal.valueOf(netReceipts)
                    .divide(BigDecimal.valueOf(orders), 0, RoundingMode.HALF_UP).longValueExact();
            complete = coveredDays == window.days && (orders > 0 || includesPos);
            boolean costComplete = complete && !includesPos && totals[1] == orders;
            evidence.put("metricVersion", VERSION);
            evidence.put("from", window.from.toString());
            evidence.put("through", window.through.toString());
            evidence.put("timezone", store.timezone.getId());
            evidence.put("dayStartsAt", store.settleTime.toString());
            evidence.put("coveredDays", coveredDays);
            evidence.put("expectedDays", window.days);
            evidence.put("coverage", complete ? "COMPLETE" : "UNKNOWN");
            evidence.put("sources", sources);
            evidence.put("observedOrders", orders);
            evidence.put("orders", complete ? orders : null);
            evidence.put("paidFen", complete ? totals[2] : null);
            evidence.put("refundedFen", complete ? refunded : null);
            evidence.put("netReceiptsFen", complete ? netReceipts : null);
            evidence.put("averageOrderFen", complete && orders > 0 ? averageOrder : null);
            evidence.put("ordersWithKnownCost", totals[1]);
            evidence.put("costCoverage", costComplete ? "COMPLETE" : "UNKNOWN");
            evidence.put("grossMarginFen", costComplete ? netReceipts - totals[4] : null);
        }

        boolean comparable() {
            return complete && coveredDays >= 7 && orders >= 30;
        }
    }
}
