package com.lanf.saas.advisor.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.saas.advisor.entity.SaasAiDiagnosisReport;
import com.lanf.saas.advisor.mapper.SaasAiDiagnosisReportMapper;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.metric.service.SaasMetricService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * T3-01/T3-02/T3-03 AI 经营参谋规则引擎、结构化诊断报告与配额扣减/退额服务。
 */
@Service
@RequiredArgsConstructor
public class SaasAiAdvisorService {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SaasMetricService saasMetricService;
    private final EntitlementService entitlementService;
    private final SaasAiDiagnosisReportMapper reportMapper;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> runDiagnosis(Long tenantId,
                                            Long saasStoreId,
                                            Long memberId,
                                            String reportType,
                                            String fromDate,
                                            String toDate) {
        String normType = StringUtils.hasText(reportType) ? reportType.trim().toUpperCase(Locale.ROOT) : "ON_DEMAND";
        String normFrom = StringUtils.hasText(fromDate) ? fromDate.trim() : "";
        String normTo = StringUtils.hasText(toDate) ? toDate.trim() : "";

        Map<String, Object> metrics = saasMetricService.getTrendMetrics(tenantId, saasStoreId, normFrom, normTo);
        String fingerprint = String.valueOf(metrics.get("sourceFingerprint"));
        String metricVersion = String.valueOf(metrics.get("metricVersion"));

        SaasAiDiagnosisReport cached = reportMapper.selectOne(new QueryWrapper<SaasAiDiagnosisReport>()
                .eq("tenant_id", tenantId)
                .eq("saas_store_id", saasStoreId)
                .eq("report_type", normType)
                .eq("from_date", normFrom)
                .eq("to_date", normTo)
                .eq("source_fingerprint", fingerprint)
                .eq("metric_version", metricVersion)
                .in("status", "COMPLETED", "INSUFFICIENT_DATA")
                .orderByDesc("id")
                .last("LIMIT 1"));
        if (cached != null) {
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("cached", true);
            res.put("quotaRefunded", false);
            res.put("report", cached);
            res.put("payload", parseJsonSafe(cached.getReportJson()));
            return res;
        }

        entitlementService.consumeQuota(tenantId, saasStoreId, "ai.diagnosis.run", 1);
        try {
            Map<String, Object> payload = evaluateRules(metrics);
            String status = String.valueOf(payload.get("status"));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> findings = (List<Map<String, Object>>) payload.get("findings");

            SaasAiDiagnosisReport report = new SaasAiDiagnosisReport();
            report.setTenantId(tenantId);
            report.setSaasStoreId(saasStoreId);
            report.setReportType(normType);
            report.setFromDate(normFrom);
            report.setToDate(normTo);
            report.setSourceFingerprint(fingerprint);
            report.setMetricVersion(metricVersion);
            report.setStatus(status);
            report.setFindingsCount(findings != null ? findings.size() : 0);
            report.setReportJson(MAPPER.writeValueAsString(payload));
            report.setFeedbackStatus("NONE");
            report.setCreatedBy(memberId);
            report.setCreatedAt(new Date());
            report.setUpdatedAt(new Date());
            reportMapper.insert(report);

            Map<String, Object> res = new LinkedHashMap<>();
            res.put("cached", false);
            res.put("quotaRefunded", false);
            res.put("report", report);
            res.put("payload", payload);
            return res;
        } catch (Exception ex) {
            entitlementService.refundQuota(tenantId, saasStoreId, "ai.diagnosis.run", 1);
            throw new IllegalStateException("AI 诊断生成失败，已自动退还额度: " + ex.getMessage(), ex);
        }
    }

    public List<SaasAiDiagnosisReport> listReports(Long tenantId, Long saasStoreId) {
        return reportMapper.selectList(new QueryWrapper<SaasAiDiagnosisReport>()
                .eq("tenant_id", tenantId)
                .eq(saasStoreId != null, "saas_store_id", saasStoreId)
                .orderByDesc("id")
                .last("LIMIT 30"));
    }

    @Transactional(rollbackFor = Exception.class)
    public SaasAiDiagnosisReport submitFeedback(Long tenantId, List<Long> allowedStoreIds, Long reportId, String feedbackStatus, String feedbackNote) {
        if (allowedStoreIds.isEmpty()) {
            throw new IllegalArgumentException("诊断报告不存在");
        }
        SaasAiDiagnosisReport report = reportMapper.selectOne(new QueryWrapper<SaasAiDiagnosisReport>()
                .eq("id", reportId)
                .eq("tenant_id", tenantId)
                .in("saas_store_id", allowedStoreIds)
                .last("LIMIT 1"));
        if (report == null) {
            throw new IllegalArgumentException("诊断报告不存在");
        }
        String norm = StringUtils.hasText(feedbackStatus) ? feedbackStatus.trim().toUpperCase(Locale.ROOT) : "HELPFUL";
        if (!"HELPFUL".equals(norm) && !"NOT_HELPFUL".equals(norm)) {
            throw new IllegalArgumentException("feedbackStatus 仅支持 HELPFUL / NOT_HELPFUL");
        }
        report.setFeedbackStatus(norm);
        report.setFeedbackNote(feedbackNote);
        report.setUpdatedAt(new Date());
        reportMapper.updateById(report);
        return report;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> evaluateRules(Map<String, Object> metrics) {
        Map<String, Object> summary = (Map<String, Object>) metrics.get("summary");
        List<Map<String, Object>> dailySeries = (List<Map<String, Object>>) metrics.get("dailySeries");
        Map<String, Object> dataQuality = (Map<String, Object>) metrics.get("dataQuality");

        int orderCount = asInt(summary.get("orderCount"));
        List<Map<String, Object>> findings = new ArrayList<>();

        if (orderCount < 30 || dailySeries == null || dailySeries.size() < 7
                || (dataQuality != null && asInt(dataQuality.get("legacyCsvRowsRequiringReview")) > 0)) {
            Map<String, Object> emptyRes = new LinkedHashMap<>();
            emptyRes.put("status", "INSUFFICIENT_DATA");
            emptyRes.put("headline", "样本不足或仍有待核实记录。趋势分析至少需要 7 个有数据的营业日和 30 笔有效订单。");
            emptyRes.put("summary", summary);
            emptyRes.put("dailySeries", dailySeries);
            emptyRes.put("findings", findings);
            emptyRes.put("dataQuality", dataQuality);
            return emptyRes;
        }

        long grossFen = asLong(summary.get("grossAmountFen"));
        long discountFen = asLong(summary.get("discountAmountFen"));
        double refundRatePct = asDouble(summary.get("refundRatePct"));

        // 规则 1：单日营收骤降（>= 2 天且最近一天较前期均值下降 >= 20%）
        if (dailySeries.size() >= 2) {
            long priorSum = 0L;
            for (int i = 0; i < dailySeries.size() - 1; i++) {
                priorSum += asLong(dailySeries.get(i).get("netAmountFen"));
            }
            double priorAvg = priorSum * 1.0 / (dailySeries.size() - 1);
            long latestNet = asLong(dailySeries.get(dailySeries.size() - 1).get("netAmountFen"));
            if (priorAvg > 0 && latestNet < priorAvg * 0.8) {
                double dropPct = Math.round((1.0 - latestNet / priorAvg) * 1000.0) / 10.0;
                findings.add(buildFinding(
                        "REVENUE_DROP",
                        "HIGH",
                        "daily_net_amount_fen",
                        latestNet,
                        Math.round(priorAvg * 0.8),
                        "最近营业日实收净额较前期日均下降 " + dropPct + "%",
                        "可能受天气/客流波动、外卖平台活动下线或核心菜品沽清影响",
                        "核查当日各渠道订单分布及热门菜品库存与曝光状态"));
            }
        }

        // 规则 2：退款率偏高（>= 5%）
        if (refundRatePct >= 5.0) {
            findings.add(buildFinding(
                    "REFUND_SPIKE",
                    "HIGH",
                    "refund_rate_pct",
                    refundRatePct,
                    5.0,
                    "周期内退款率达 " + refundRatePct + "%，高于 5% 预警线",
                    "可能存在高峰出餐延迟、错单漏单或特定菜品品质波动",
                    "按退款原因与时段复盘异常订单，重点排查 KDS 超时工单"));
        }

        // 规则 3：折扣/优惠占比过高（>= 15%）
        if (grossFen > 0) {
            double discountPct = Math.round(discountFen * 1000.0 / grossFen) / 10.0;
            if (discountPct >= 15.0) {
                findings.add(buildFinding(
                        "DISCOUNT_RATIO_HIGH",
                        "MEDIUM",
                        "discount_rate_pct",
                        discountPct,
                        15.0,
                        "周期内优惠补贴占应收总额 " + discountPct + "%",
                        "可能存在多张满减券叠加或员工手工折扣授权过宽",
                        "收紧手工改价审批阈值，并复核外卖/堂食活动ROI"));
            }
        }

        // 规则 4：客单价波动（>= 2 天且最近一天客单价较均值下降 >= 15%）
        long avgOrderFen = asLong(summary.get("avgOrderAmountFen"));
        if (dailySeries.size() >= 2 && avgOrderFen > 0) {
            long latestAov = asLong(dailySeries.get(dailySeries.size() - 1).get("avgOrderAmountFen"));
            if (latestAov > 0 && latestAov < avgOrderFen * 0.85) {
                findings.add(buildFinding(
                        "AOV_FLUCTUATION",
                        "MEDIUM",
                        "avg_order_amount_fen",
                        latestAov,
                        Math.round(avgOrderFen * 0.85),
                        "最近营业日客单价明显低于周期均值",
                        "可能受单人快餐占比上升或高客单套餐售罄影响",
                        "在收银点餐与小程序端强化双人套餐及加购推荐"));
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "COMPLETED");
        result.put("headline", findings.isEmpty()
                ? "经营指标整体平稳，暂未触发高风险异常规则。"
                : "共检测到 " + findings.size() + " 项经营异常信号，均已关联可追溯指标。");
        result.put("findings", findings);
        result.put("summary", summary);
        result.put("dataQuality", dataQuality);
        return result;
    }

    private static Map<String, Object> buildFinding(String ruleCode,
                                                    String severity,
                                                    String metricId,
                                                    Object observedValue,
                                                    Object threshold,
                                                    String factSummary,
                                                    String hypothesis,
                                                    String recommendedAction) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("ruleCode", ruleCode);
        f.put("severity", severity);
        f.put("metricId", metricId);
        f.put("observedValue", observedValue);
        f.put("threshold", threshold);
        f.put("fact", factSummary);
        f.put("hypothesis", hypothesis);
        f.put("recommendedAction", recommendedAction);
        return f;
    }

    private static Map<String, Object> parseJsonSafe(String json) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed = MAPPER.readValue(json, Map.class);
            return parsed;
        } catch (Exception ex) {
            return new LinkedHashMap<>();
        }
    }

    private static int asInt(Object v) {
        return v instanceof Number ? ((Number) v).intValue() : 0;
    }

    private static long asLong(Object v) {
        return v instanceof Number ? ((Number) v).longValue() : 0L;
    }

    private static double asDouble(Object v) {
        return v instanceof Number ? ((Number) v).doubleValue() : 0.0;
    }
}
