package com.lanf.saas.analytics;

import com.lanf.common.ApiException;
import com.lanf.saas.TenantLifecycleData;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
class SaasAnalyticsLifecycleData implements TenantLifecycleData {
    private static final Map<String, String> EXPORTS;
    static {
        Map<String, String> queries = new LinkedHashMap<>();
        queries.put("analytics-batches", "SELECT id, store_id, source_type, source_sha256, covered_from, covered_through, "
                + "row_count, imported_by_admin, imported_at_ms FROM saas_analytics_batch");
        queries.put("analytics-sales", "SELECT id, store_id, batch_id, external_ref_hash, closed_at_ms, business_day, "
                + "paid_fen, refunded_fen, cost_fen FROM saas_analytics_sale");
        queries.put("analytics-reports", "SELECT id, store_id, evidence_sha256, evidence_json, status, model, "
                + "prompt_version, result_json, input_tokens, output_tokens, requested_by_admin, started_at_ms, "
                + "finished_at_ms FROM saas_analytics_report");
        queries.put("analytics-pos-bindings", "SELECT id, store_id, legacy_shop_id, status, authorized_by_admin,"
                + "authorized_at_ms, revoked_by_admin, revoked_at_ms FROM saas_analytics_pos_binding");
        queries.put("analytics-pos-days", "SELECT id, store_id, batch_id, business_day, legacy_shop_id, "
                + "close_snapshot_id, close_snapshot_sha256, cutoff_ledger_id, order_count, paid_fen, refunded_fen "
                + "FROM saas_analytics_pos_day");
        EXPORTS = Collections.unmodifiableMap(queries);
    }
    private final JdbcTemplate jdbc;

    SaasAnalyticsLifecycleData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> collections() {
        return EXPORTS.keySet();
    }

    @Override
    public List<Map<String, Object>> export(long tenantId, String collection, long afterId, int limit) {
        String query = EXPORTS.get(collection);
        if (query == null || afterId < 0 || limit < 1 || limit > 201) {
            throw new ApiException(400, "SAAS_EXPORT_FILTER_INVALID", "不支持的导出范围");
        }
        return jdbc.query(query + " WHERE tenant_id = ? AND id > ? ORDER BY id LIMIT ?",
                (row, index) -> {
                    Map<String, Object> result = new LinkedHashMap<>();
                    for (int column = 1; column <= row.getMetaData().getColumnCount(); column++) {
                        Object value = row.getObject(column);
                        if (value instanceof java.sql.Date || value instanceof java.sql.Clob) {
                            value = row.getString(column);
                        }
                        result.put(row.getMetaData().getColumnLabel(column).toLowerCase(Locale.ROOT), value);
                    }
                    return result;
                }, tenantId, afterId, limit);
    }

    @Override
    public void beforeDelete(long tenantId) {
        Integer running = jdbc.queryForObject("SELECT COUNT(*) FROM saas_analytics_report WHERE tenant_id = ? "
                + "AND status = 'RUNNING' AND started_at_ms > ?", Integer.class, tenantId,
                System.currentTimeMillis() - SaasAnalyticsService.RUNNING_WINDOW_MS);
        if (running != null && running > 0) {
            throw new ApiException(409, "SAAS_ANALYTICS_IN_PROGRESS", "存在处理中的分析，请稍后重试删除");
        }
    }

    @Override
    public void delete(long tenantId) {
        jdbc.update("DELETE FROM saas_analytics_report WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM saas_analytics_sale WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM saas_analytics_pos_day WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM saas_analytics_batch WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM saas_analytics_pos_binding WHERE tenant_id = ?", tenantId);
    }
}
