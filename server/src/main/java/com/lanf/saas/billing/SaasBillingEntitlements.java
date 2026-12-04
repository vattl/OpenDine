package com.lanf.saas.billing;

import com.lanf.common.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Store grants are derived from verified billing periods, never from a client or POS transaction. */
@Service
public class SaasBillingEntitlements {
    static final String PAID_STATES = "('PAID','REFUND_REQUESTED','REFUNDING','REFUND_FAILED','REFUND_REJECTED')";
    public static final String HISTORY = "analytics.history.view";
    public static final String IMPORT = "data.import.csv";
    public static final String AI = "ai.diagnosis.run";
    private final JdbcTemplate jdbc;
    private final Clock clock;

    @Autowired
    public SaasBillingEntitlements(JdbcTemplate jdbc) {
        this(jdbc, Clock.systemUTC());
    }

    SaasBillingEntitlements(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public Grant requireFeature(long tenantId, long storeId, String feature) {
        return grant(active(tenantId, storeId, clock.millis()), feature);
    }

    /** The caller holds the tenant lock and persists the deduplicated operation in this same transaction. */
    public Grant reserve(long tenantId, long storeId, String feature) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A quota reservation requires an active transaction");
        }
        String counter;
        String cap;
        if (AI.equals(feature)) {
            counter = "ai_used";
            cap = "ai_limit";
        } else if (IMPORT.equals(feature)) {
            counter = "import_used";
            cap = "import_limit";
        } else {
            throw new IllegalArgumentException("Invalid metered feature");
        }
        long now = clock.millis();
        Map<String, Object> row = active(tenantId, storeId, now);
        Grant before = grant(row, feature);
        int changed = jdbc.update("UPDATE saas_billing_order SET " + counter + "=" + counter + "+1"
                        + " WHERE tenant_id=? AND store_id=? AND order_no=? AND status IN " + PAID_STATES
                        + " AND period_from<=? AND period_until>? AND " + counter + "<" + cap,
                tenantId, storeId, before.orderNo, now, now);
        if (changed != 1) throw new ApiException(403, "SAAS_QUOTA_EXHAUSTED", "当前订阅额度已用完");
        return new Grant(before.orderNo, before.startsAt, before.expiresAt, before.outputTokenLimit, before.remaining - 1);
    }

    Map<String, Object> describe(long tenantId, long storeId) {
        long now = clock.millis();
        Map<String, Object> paid = active(tenantId, storeId, now);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("basicExport", true);
        if (paid == null) {
            int expired = jdbc.queryForObject("SELECT COUNT(*) FROM saas_billing_order"
                            + " WHERE tenant_id=? AND store_id=? AND status IN " + PAID_STATES + " AND period_until<=?",
                    Integer.class, tenantId, storeId, now);
            result.put("state", expired == 0 ? "FREE" : "EXPIRED");
            result.put("history", false);
            result.put("importRemaining", 0);
            result.put("aiRemaining", 0);
            return result;
        }
        result.put("state", "ACTIVE");
        result.put("planCode", paid.get("plan_code"));
        result.put("orderNo", paid.get("order_no"));
        result.put("startsAt", time(number(paid, "period_from")));
        result.put("expiresAt", time(number(paid, "period_until")));
        result.put("history", number(paid, "history_enabled") == 1);
        result.put("importRemaining", number(paid, "import_limit") - number(paid, "import_used"));
        result.put("aiRemaining", number(paid, "ai_limit") - number(paid, "ai_used"));
        return result;
    }

    private Map<String, Object> active(long tenantId, long storeId, long now) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT o.* FROM saas_billing_order o"
                        + " JOIN saas_tenant t ON t.id=o.tenant_id AND t.status='ACTIVE'"
                        + " JOIN saas_store s ON s.tenant_id=o.tenant_id AND s.id=o.store_id AND s.status='ACTIVE'"
                        + " WHERE o.tenant_id=? AND o.store_id=? AND o.status IN " + PAID_STATES
                        + " AND o.period_from<=? AND o.period_until>? ORDER BY o.period_from DESC, o.id DESC LIMIT 1",
                tenantId, storeId, now, now);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Grant grant(Map<String, Object> row, String feature) {
        if (row == null) throw new ApiException(403, "SAAS_FEATURE_REQUIRED", "当前门店未开通此权益");
        long remaining;
        if (AI.equals(feature) && number(row, "ai_limit") > 0) {
            remaining = number(row, "ai_limit") - number(row, "ai_used");
        } else if (IMPORT.equals(feature) && number(row, "import_limit") > 0) {
            remaining = number(row, "import_limit") - number(row, "import_used");
        } else if (HISTORY.equals(feature) && number(row, "history_enabled") == 1) {
            remaining = -1;
        } else {
            throw new ApiException(403, "SAAS_FEATURE_REQUIRED", "当前门店未开通此权益");
        }
        return new Grant((String) row.get("order_no"), Instant.ofEpochMilli(number(row, "period_from")),
                Instant.ofEpochMilli(number(row, "period_until")), Math.toIntExact(number(row, "output_token_limit")),
                Math.toIntExact(remaining));
    }

    static long number(Map<String, Object> row, String column) {
        return ((Number) row.get(column)).longValue();
    }

    static String time(long millis) {
        return Instant.ofEpochMilli(millis).toString();
    }

    public static final class Grant {
        private final String orderNo;
        private final Instant startsAt;
        private final Instant expiresAt;
        private final int outputTokenLimit;
        private final int remaining;

        private Grant(String orderNo, Instant startsAt, Instant expiresAt, int outputTokenLimit, int remaining) {
            this.orderNo = orderNo;
            this.startsAt = startsAt;
            this.expiresAt = expiresAt;
            this.outputTokenLimit = outputTokenLimit;
            this.remaining = remaining;
        }

        public String getOrderNo() { return orderNo; }
        public Instant getStartsAt() { return startsAt; }
        public Instant getExpiresAt() { return expiresAt; }
        public int getOutputTokenLimit() { return outputTokenLimit; }
        public int getRemaining() { return remaining; }
    }
}
