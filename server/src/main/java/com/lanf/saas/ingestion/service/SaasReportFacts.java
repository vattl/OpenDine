package com.lanf.saas.ingestion.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.saas.ingestion.entity.SaasFactOrder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A whole-store closed day owns its date. Exclude estimates and count each observed order once. */
public final class SaasReportFacts {
    public static final String POS_CLOSE = "pos-close-v2";
    public final List<SaasFactOrder> included = new ArrayList<>();
    public int legacyCsvRows;
    public int legacyPosRows;
    public int coveredImportRows;

    public SaasReportFacts(List<SaasFactOrder> raw) {
        Set<String> closedDays = new HashSet<>();
        for (SaasFactOrder row : raw) {
            if (POS_CLOSE.equals(row.getSourceVersion())) {
                closedDays.add(row.getSaasStoreId() + "/" + row.getBusinessDate());
            }
        }
        for (SaasFactOrder row : raw) {
            if ("csv-v1".equals(row.getSourceVersion())) {
                legacyCsvRows++;
            } else if ("pos-v1".equals(row.getSourceVersion())) {
                legacyPosRows++;
            } else if (!POS_CLOSE.equals(row.getSourceVersion())
                    && closedDays.contains(row.getSaasStoreId() + "/" + row.getBusinessDate())) {
                coveredImportRows++;
            } else {
                included.add(row);
            }
        }
    }

    public static QueryWrapper<SaasFactOrder> liveCloses(QueryWrapper<SaasFactOrder> scope) {
        return scope.and(q -> q.isNull("close_snapshot_id").or().exists(
                "SELECT 1 FROM t_daily_close_snapshot s WHERE s.id = close_snapshot_id"
                        + " AND s.snapshot_hash = close_snapshot_sha AND s.state = 'CLOSED'"));
    }

    public static int orderCount(SaasFactOrder row) {
        return row.getObservedOrderCount() == null ? 1 : row.getObservedOrderCount();
    }
}
