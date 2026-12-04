package com.lanf.saas.metric.service;

import com.lanf.saas.ingestion.entity.SaasDataSource;
import com.lanf.saas.ingestion.entity.SaasFactOrder;
import com.lanf.saas.ingestion.mapper.SaasFactOrderMapper;
import com.lanf.saas.ingestion.service.SaasImportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import com.lanf.saas.tenant.service.SaasBusinessCalendar;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SaasMetricServiceTest {

    @Mock
    private SaasBusinessCalendar calendar;

    @Mock
    private SaasPosCloseProjection projection;
    @Mock
    private SaasFactOrderMapper factOrderMapper;
    @Mock
    private SaasImportService saasImportService;

    private SaasMetricService service;

    @BeforeEach
    void setUp() {
        lenient().when(calendar.forStore(1L, 100L)).thenReturn(
                new SaasBusinessCalendar.Window(java.time.ZoneId.of("Asia/Shanghai"), java.time.LocalTime.of(6, 0)));
        service = new SaasMetricService(projection, factOrderMapper, saasImportService, calendar);
    }

    @Test
    void syncInternalPosOrders_projectsAndDeduplicates() throws Exception {
        SaasDataSource ds = new SaasDataSource();
        ds.setId(8L);
        when(saasImportService.ensureDataSource(1L, 100L, "INTERNAL_POS", "OPENDINE_POS", "OpenDine POS 内部订单"))
                .thenReturn(ds);

        SaasFactOrder day = new SaasFactOrder();
        day.setSourceRecordId("close-day:2026-11-12");
        day.setCloseSnapshotId(30L);
        day.setCloseSnapshotSha("fixed-close-hash");
        when(projection.days(eq(1), any(), eq("2026-11-12"), eq("2026-11-12")))
                .thenReturn(Collections.singletonList(day));
        when(factOrderMapper.selectOne(any())).thenReturn(null, day);

        Map<String, Object> res = service.syncInternalPosOrders(1L, 100L, 1, "2026-11-12", "2026-11-12");
        assertEquals(1, res.get("syncedCount"));
        assertEquals(0, res.get("skippedCount"));
        assertEquals(1, service.syncInternalPosOrders(1L, 100L, 1, "2026-11-12", "2026-11-12").get("skippedCount"));
        verify(factOrderMapper, times(1)).insert(any(SaasFactOrder.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void getTrendMetrics_computesDailySeriesChannelBreakdownAndDataQuality() {
        SaasFactOrder f1 = new SaasFactOrder();
        f1.setSourceId(1L);
        f1.setBusinessDate("2026-11-10");
        f1.setChannel("MEITUAN");
        f1.setGrossAmountFen(10000L);
        f1.setDiscountAmountFen(1000L);
        f1.setNetAmountFen(9000L);
        f1.setRefundAmountFen(0L);

        SaasFactOrder f2 = new SaasFactOrder();
        f2.setSourceId(2L);
        f2.setBusinessDate("2026-11-11");
        f2.setChannel("DINE_IN");
        f2.setGrossAmountFen(6000L);
        f2.setDiscountAmountFen(0L);
        f2.setNetAmountFen(6000L);
        f2.setRefundAmountFen(1500L);

        SaasFactOrder legacy = new SaasFactOrder();
        legacy.setSourceVersion("csv-v1");
        legacy.setNetAmountFen(4500L);
        when(factOrderMapper.selectList(any())).thenReturn(Arrays.asList(f1, f2, legacy));

        Map<String, Object> metrics = service.getTrendMetrics(1L, 100L, "2026-11-10", "2026-11-11");
        assertEquals("metric-v2", metrics.get("metricVersion"));
        assertNotNull(metrics.get("sourceFingerprint"));

        Map<String, Object> summary = (Map<String, Object>) metrics.get("summary");
        assertEquals(2, summary.get("orderCount"));
        assertEquals(15000L, summary.get("netAmountFen"));
        assertEquals(1500L, summary.get("refundAmountFen"));
        assertEquals(10.0, summary.get("refundRatePct"));

        List<Map<String, Object>> daily = (List<Map<String, Object>>) metrics.get("dailySeries");
        assertEquals(2, daily.size());

        Map<String, Object> dq = (Map<String, Object>) metrics.get("dataQuality");
        assertEquals(2, dq.get("sourceCount"));
        assertEquals(1, dq.get("legacyCsvRowsRequiringReview"));
        assertEquals("INSUFFICIENT_COST_DATA", dq.get("costDataStatus"));
        assertEquals(false, dq.get("netProfitAvailable"));
    }
}
