package com.lanf.saas.metric.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.saas.ingestion.service.SaasReportFacts;
import com.lanf.saas.ingestion.entity.SaasDataSource;
import com.lanf.saas.ingestion.entity.SaasFactOrder;
import com.lanf.saas.ingestion.mapper.SaasFactOrderMapper;
import com.lanf.saas.ingestion.service.SaasImportService;
import com.lanf.saas.tenant.service.SaasBusinessCalendar;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * T2-01/T2-02/T2-03 内部 POS 规范投影、指标引擎 v1（Metric Engine）与数据质量服务。
 */
@Service
@RequiredArgsConstructor
public class SaasMetricService {

    private static final String METRIC_VERSION = "metric-v2";

    private final SaasPosCloseProjection posProjection;
    private final SaasFactOrderMapper factOrderMapper;
    private final SaasImportService saasImportService;
    private final SaasBusinessCalendar calendar;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> syncInternalPosOrders(Long tenantId,
                                                     Long saasStoreId,
                                                     Integer legacyShopId,
                                                     String fromDate,
                                                     String toDate) {
        if (legacyShopId == null) {
            throw new IllegalArgumentException("legacyShopId is required for internal POS projection");
        }
        SaasDataSource source = saasImportService.ensureDataSource(
                tenantId, saasStoreId, "INTERNAL_POS", "OPENDINE_POS", "OpenDine POS 内部订单");

        SaasBusinessCalendar.Window window = calendar.forStore(tenantId, saasStoreId);
        List<SaasFactOrder> days = posProjection.days(legacyShopId, window, fromDate, toDate);
        int synced = 0;
        int skipped = 0;
        for (SaasFactOrder fact : days) {
            SaasFactOrder existing = factOrderMapper.selectOne(new QueryWrapper<SaasFactOrder>()
                    .eq("tenant_id", tenantId).eq("saas_store_id", saasStoreId).eq("source_id", source.getId())
                    .eq("source_record_id", fact.getSourceRecordId()).last("LIMIT 1 FOR UPDATE"));
            if (existing != null && fact.getCloseSnapshotId().equals(existing.getCloseSnapshotId())
                    && fact.getCloseSnapshotSha().equals(existing.getCloseSnapshotSha())) {
                skipped++;
                continue;
            }
            fact.setTenantId(tenantId);
            fact.setSaasStoreId(saasStoreId);
            fact.setSourceId(source.getId());
            if (existing == null) {
                factOrderMapper.insert(fact);
            } else {
                fact.setId(existing.getId());
                factOrderMapper.updateById(fact);
            }
            synced++;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sourceId", source.getId());
        result.put("syncedCount", synced);
        result.put("skippedCount", skipped);
        return result;
    }

    public Map<String, Object> getTrendMetrics(Long tenantId,
                                               Long saasStoreId,
                                               String fromDate,
                                               String toDate) {
        QueryWrapper<SaasFactOrder> query = new QueryWrapper<SaasFactOrder>()
                .eq("tenant_id", tenantId)
                .eq("saas_store_id", saasStoreId)
                .orderByAsc("business_date");
        if (StringUtils.hasText(fromDate)) {
            query.ge("business_date", fromDate.trim());
        }
        if (StringUtils.hasText(toDate)) {
            query.le("business_date", toDate.trim());
        }
        SaasReportFacts facts = new SaasReportFacts(factOrderMapper.selectList(SaasReportFacts.liveCloses(query)));

        Map<String, DailyAgg> byDay = new TreeMap<>();
        Map<String, ChannelAgg> byChannel = new TreeMap<>();
        Set<Long> sourceIds = new HashSet<>();

        long totalGross = 0L;
        long totalDiscount = 0L;
        long totalNet = 0L;
        long totalRefund = 0L;

        int validCount = 0;
        long knownCost = 0L;
        int ordersWithKnownCost = 0;
        boolean completeCost = !facts.included.isEmpty();
        for (SaasFactOrder o : facts.included) {
            int count = SaasReportFacts.orderCount(o);
            validCount += count;
            if (o.getCostAmountFen() == null) {
                completeCost = false;
            } else {
                knownCost = Math.addExact(knownCost, o.getCostAmountFen());
                ordersWithKnownCost += count;
            }
            sourceIds.add(o.getSourceId());
            long gross = safeLong(o.getGrossAmountFen());
            long discount = safeLong(o.getDiscountAmountFen());
            long net = safeLong(o.getNetAmountFen());
            long refund = safeLong(o.getRefundAmountFen());

            totalGross += gross;
            totalDiscount += discount;
            totalNet += net;
            totalRefund += refund;

            String day = StringUtils.hasText(o.getBusinessDate()) ? o.getBusinessDate() : "UNKNOWN";
            DailyAgg dayAgg = byDay.computeIfAbsent(day, k -> new DailyAgg(k));
            dayAgg.orderCount += count;
            dayAgg.grossFen += gross;
            dayAgg.discountFen += discount;
            dayAgg.netFen += net;
            dayAgg.refundFen += refund;

            String ch = StringUtils.hasText(o.getChannel()) ? o.getChannel() : "OTHER";
            ChannelAgg chAgg = byChannel.computeIfAbsent(ch, k -> new ChannelAgg(k));
            chAgg.orderCount += count;
            chAgg.netFen += net;
            chAgg.refundFen += refund;
        }

        List<Map<String, Object>> dailySeries = new ArrayList<>();
        StringBuilder fpSeed = new StringBuilder(METRIC_VERSION).append(':').append(facts.legacyCsvRows)
                .append(':').append(facts.legacyPosRows).append(':').append(facts.coveredImportRows)
                .append(':').append(ordersWithKnownCost).append(':').append(knownCost).append(';');
        for (DailyAgg d : byDay.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("businessDate", d.businessDate);
            row.put("orderCount", d.orderCount);
            row.put("grossAmountFen", d.grossFen);
            row.put("discountAmountFen", d.discountFen);
            row.put("netAmountFen", d.netFen);
            row.put("refundAmountFen", d.refundFen);
            row.put("netReceiptsFen", d.netFen - d.refundFen);
            row.put("avgOrderAmountFen", d.orderCount > 0 ? d.netFen / d.orderCount : 0L);
            dailySeries.add(row);
            fpSeed.append(d.businessDate).append(':').append(d.orderCount).append(':').append(d.netFen)
                    .append(':').append(d.grossFen).append(':').append(d.discountFen)
                    .append(':').append(d.refundFen).append(';');
        }

        List<Map<String, Object>> channelBreakdown = new ArrayList<>();
        for (ChannelAgg c : byChannel.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("channel", c.channel);
            row.put("orderCount", c.orderCount);
            row.put("netAmountFen", c.netFen);
            row.put("refundAmountFen", c.refundFen);
            row.put("netReceiptsFen", c.netFen - c.refundFen);
            channelBreakdown.add(row);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("orderCount", validCount);
        summary.put("grossAmountFen", totalGross);
        summary.put("discountAmountFen", totalDiscount);
        summary.put("netAmountFen", totalNet);
        summary.put("netReceiptsFen", totalNet - totalRefund);
        summary.put("averageOrderFen", validCount == 0 ? null : (totalNet - totalRefund) / validCount);
        summary.put("ordersWithKnownCost", ordersWithKnownCost);
        summary.put("costCoverage", completeCost ? "COMPLETE" : "UNKNOWN");
        summary.put("costAmountFen", completeCost ? knownCost : null);
        summary.put("grossMarginFen", completeCost ? totalNet - totalRefund - knownCost : null);
        summary.put("refundAmountFen", totalRefund);
        summary.put("avgOrderAmountFen", validCount == 0 ? 0L : totalNet / validCount);
        summary.put("refundRatePct", totalNet > 0
                ? BigDecimal.valueOf(totalRefund * 100.0 / totalNet).setScale(2, RoundingMode.HALF_UP).doubleValue()
                : 0.0);

        Map<String, Object> dataQuality = new LinkedHashMap<>();
        dataQuality.put("sourceCount", sourceIds.size());
        dataQuality.put("factOrderCount", validCount);
        dataQuality.put("legacyCsvRowsRequiringReview", facts.legacyCsvRows);
        dataQuality.put("legacyPosRowsRequiringReview", facts.legacyPosRows);
        dataQuality.put("importRowsCoveredByPos", facts.coveredImportRows);
        dataQuality.put("coverageDays", byDay.size());
        dataQuality.put("costDataStatus", completeCost ? "COMPLETE" : "INSUFFICIENT_COST_DATA");
        dataQuality.put("netProfitAvailable", false);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("metricVersion", METRIC_VERSION);
        response.put("sourceFingerprint", sha256Hex(fpSeed.toString().getBytes(StandardCharsets.UTF_8)));
        response.put("summary", summary);
        response.put("dailySeries", dailySeries);
        response.put("channelBreakdown", channelBreakdown);
        response.put("dataQuality", dataQuality);
        return response;
    }

    private static long safeLong(Long val) {
        return val == null ? 0L : val;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static class DailyAgg {
        final String businessDate;
        int orderCount;
        long grossFen;
        long discountFen;
        long netFen;
        long refundFen;

        DailyAgg(String businessDate) {
            this.businessDate = businessDate;
        }
    }

    private static class ChannelAgg {
        final String channel;
        int orderCount;
        long netFen;
        long refundFen;

        ChannelAgg(String channel) {
            this.channel = channel;
        }
    }
}
