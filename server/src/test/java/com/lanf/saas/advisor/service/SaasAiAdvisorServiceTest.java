package com.lanf.saas.advisor.service;

import com.lanf.saas.advisor.entity.SaasAiDiagnosisReport;
import com.lanf.saas.advisor.mapper.SaasAiDiagnosisReportMapper;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.metric.service.SaasMetricService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SaasAiAdvisorServiceTest {

    @Mock
    private SaasMetricService saasMetricService;
    @Mock
    private EntitlementService entitlementService;
    @Mock
    private SaasAiDiagnosisReportMapper reportMapper;

    private SaasAiAdvisorService service;

    @BeforeEach
    void setUp() {
        service = new SaasAiAdvisorService(saasMetricService, entitlementService, reportMapper);
    }

    @Test
    @SuppressWarnings("unchecked")
    void runDiagnosis_returnsFactsOnlyForTwoDays() {
        when(reportMapper.selectOne(any())).thenReturn(null);
        when(entitlementService.consumeQuota(1L, 100L, "ai.diagnosis.run", 1))
                .thenReturn(EntitlementDecision.allow("ai.diagnosis.run", "AI_OPS", "ACTIVE", "OK"));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("orderCount", 10);
        summary.put("grossAmountFen", 100000L);
        summary.put("discountAmountFen", 20000L);
        summary.put("netAmountFen", 80000L);
        summary.put("refundAmountFen", 8000L);
        summary.put("avgOrderAmountFen", 8000L);
        summary.put("refundRatePct", 10.0);

        Map<String, Object> d1 = new LinkedHashMap<>();
        d1.put("businessDate", "2026-11-10");
        d1.put("netAmountFen", 60000L);
        d1.put("avgOrderAmountFen", 10000L);

        Map<String, Object> d2 = new LinkedHashMap<>();
        d2.put("businessDate", "2026-11-11");
        d2.put("netAmountFen", 20000L);
        d2.put("avgOrderAmountFen", 5000L);

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("metricVersion", "metric-v1");
        metrics.put("sourceFingerprint", "fp-123");
        metrics.put("summary", summary);
        metrics.put("dailySeries", Arrays.asList(d1, d2));
        metrics.put("dataQuality", Collections.singletonMap("factOrderCount", 10));

        when(saasMetricService.getTrendMetrics(1L, 100L, "2026-11-10", "2026-11-11")).thenReturn(metrics);

        Map<String, Object> res = service.runDiagnosis(1L, 100L, 7L, "ON_DEMAND", "2026-11-10", "2026-11-11");
        assertEquals(false, res.get("cached"));
        SaasAiDiagnosisReport report = (SaasAiDiagnosisReport) res.get("report");
        assertEquals("INSUFFICIENT_DATA", report.getStatus());
        assertEquals(0, report.getFindingsCount().intValue());
        Map<String, Object> payload = (Map<String, Object>) res.get("payload");
        assertEquals(summary, payload.get("summary"));
        assertEquals(Arrays.asList(d1, d2), payload.get("dailySeries"));
        assertTrue(((List<?>) payload.get("findings")).isEmpty());
        verify(entitlementService, times(1)).consumeQuota(1L, 100L, "ai.diagnosis.run", 1);
    }

    @Test
    void requiresBothSampleThresholdsAndRetainsFindingsForSufficientData() {
        assertEquals("INSUFFICIENT_DATA", diagnosisFor(6, 30, 0).getStatus());
        assertEquals("INSUFFICIENT_DATA", diagnosisFor(7, 29, 0).getStatus());
        assertEquals("INSUFFICIENT_DATA", diagnosisFor(7, 30, 1).getStatus());
        SaasAiDiagnosisReport ready = diagnosisFor(7, 30, 0);
        assertEquals("COMPLETED", ready.getStatus());
        assertTrue(ready.getReportJson().contains("REVENUE_DROP"));
    }

    private SaasAiDiagnosisReport diagnosisFor(int days, int orders, int unverified) {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("summary", Collections.singletonMap("orderCount", orders));
        metrics.put("sourceFingerprint", days + "-" + orders + "-" + unverified);
        metrics.put("metricVersion", "metric-v2");
        metrics.put("dataQuality", Collections.singletonMap("legacyCsvRowsRequiringReview", unverified));
        List<Map<String, Object>> facts = new java.util.ArrayList<>();
        for (int i = 0; i < days; i++) {
            Map<String, Object> day = new LinkedHashMap<>();
            day.put("businessDate", java.time.LocalDate.of(2026, 11, 1).plusDays(i).toString());
            day.put("netAmountFen", i + 1 == days ? 2000L : 10000L);
            facts.add(day);
        }
        metrics.put("dailySeries", facts);
        when(saasMetricService.getTrendMetrics(1L, 100L, "", "")).thenReturn(metrics);
        return (SaasAiDiagnosisReport) service.runDiagnosis(1L, 100L, 7L, "ON_DEMAND", null, null).get("report");
    }

    @Test
    void runDiagnosis_reusesCacheWithoutConsumingQuota() {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("metricVersion", "metric-v1");
        metrics.put("sourceFingerprint", "fp-cached");
        when(saasMetricService.getTrendMetrics(1L, 100L, "", "")).thenReturn(metrics);

        SaasAiDiagnosisReport cached = new SaasAiDiagnosisReport();
        cached.setId(88L);
        cached.setStatus("COMPLETED");
        cached.setReportJson("{\"status\":\"COMPLETED\",\"findings\":[]}");
        when(reportMapper.selectOne(any())).thenReturn(cached);

        Map<String, Object> res = service.runDiagnosis(1L, 100L, 7L, "ON_DEMAND", null, null);
        assertEquals(true, res.get("cached"));
        verify(entitlementService, never()).consumeQuota(any(), any(), any(), anyInt());
    }

    @Test
    void runDiagnosis_refundsQuotaWhenPersistenceFails() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("orderCount", 0);
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("metricVersion", "metric-v1");
        metrics.put("sourceFingerprint", "fp-empty");
        metrics.put("summary", summary);
        metrics.put("dailySeries", Collections.emptyList());
        metrics.put("dataQuality", Collections.singletonMap("factOrderCount", 0));

        when(saasMetricService.getTrendMetrics(1L, 100L, "", "")).thenReturn(metrics);
        when(reportMapper.selectOne(any())).thenReturn(null);
        when(entitlementService.consumeQuota(1L, 100L, "ai.diagnosis.run", 1))
                .thenReturn(EntitlementDecision.allow("ai.diagnosis.run", "AI_OPS", "ACTIVE", "OK"));
        doThrow(new RuntimeException("DB write timeout")).when(reportMapper).insert(any());

        assertThrows(IllegalStateException.class,
                () -> service.runDiagnosis(1L, 100L, 7L, "ON_DEMAND", null, null));
        verify(entitlementService, times(1)).refundQuota(1L, 100L, "ai.diagnosis.run", 1);
    }
}
