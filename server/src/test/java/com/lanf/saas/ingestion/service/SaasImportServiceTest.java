package com.lanf.saas.ingestion.service;

import com.lanf.saas.ingestion.entity.SaasDataSource;
import com.lanf.saas.ingestion.entity.SaasFactOrder;
import com.lanf.saas.ingestion.entity.SaasImportBatch;
import com.lanf.saas.ingestion.entity.SaasImportRowError;
import com.lanf.saas.ingestion.mapper.SaasDataSourceMapper;
import com.lanf.saas.ingestion.mapper.SaasFactOrderMapper;
import com.lanf.saas.ingestion.mapper.SaasImportBatchMapper;
import com.lanf.saas.ingestion.mapper.SaasImportRowErrorMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import com.lanf.saas.tenant.service.SaasBusinessCalendar;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SaasImportServiceTest {

    @Mock
    private SaasBusinessCalendar calendar;

    @Mock
    private SaasDataSourceMapper dataSourceMapper;
    @Mock
    private SaasImportBatchMapper importBatchMapper;
    @Mock
    private SaasImportRowErrorMapper rowErrorMapper;
    @Mock
    private SaasFactOrderMapper factOrderMapper;

    private SaasImportService service;

    @BeforeEach
    void setUp() {
        lenient().when(calendar.forStore(1L, 100L)).thenReturn(
                new SaasBusinessCalendar.Window(java.time.ZoneId.of("Asia/Shanghai"), java.time.LocalTime.of(6, 0)));
        service = new SaasImportService(dataSourceMapper, importBatchMapper, rowErrorMapper, factOrderMapper, calendar);
    }

    @Test
    void importCsvOrders_parsesValidAndInvalidRowsAndRecordsCoverWindow() {
        AtomicLong batchSeq = new AtomicLong(10L);
        when(importBatchMapper.selectOne(any())).thenReturn(null);
        when(dataSourceMapper.selectOne(any())).thenReturn(null);
        doAnswer(inv -> {
            SaasDataSource ds = inv.getArgument(0);
            ds.setId(5L);
            return 1;
        }).when(dataSourceMapper).insert(any(SaasDataSource.class));
        doAnswer(inv -> {
            SaasImportBatch b = inv.getArgument(0);
            b.setId(batchSeq.getAndIncrement());
            return 1;
        }).when(importBatchMapper).insert(any(SaasImportBatch.class));
        when(factOrderMapper.selectOne(any())).thenReturn(null);

        String csv = "\uFEFF订单号,下单时间,渠道,应收金额,优惠金额,实收金额,件数\n"
                + "MT001,2026-11-10 12:30:00,MEITUAN,88.50,8.50,80.00,3\n"
                + "MT002,2026-11-11 18:00:00,MEITUAN,50.00,0,50.00,2\n"
                + "MT003,2026-11-11 19:00:00,MEITUAN,-10.00,0,0,1\n"
                + ",2026-11-11 20:00:00,MEITUAN,20.00,0,20.00,1\n";

        Map<String, Object> res = service.importCsvOrders(1L, 100L, 7L, "meituan.csv", "MEITUAN", csv, null);
        assertEquals(false, res.get("idempotentReplay"));

        SaasImportBatch batch = (SaasImportBatch) res.get("batch");
        assertEquals("COMMITTED", batch.getStatus());
        assertEquals(4, batch.getTotalRows());
        assertEquals(2, batch.getValidRows());
        assertEquals(2, batch.getErrorRows());
        assertEquals(0, batch.getDuplicateRows());
        assertEquals("2026-11-10", batch.getCoverFrom());
        assertEquals("2026-11-11", batch.getCoverTo());

        @SuppressWarnings("unchecked")
        List<SaasImportRowError> errors = (List<SaasImportRowError>) res.get("rowErrors");
        assertEquals(2, errors.size());
        assertEquals("INVALID_AMOUNT", errors.get(0).getErrorCode());
        assertEquals("MISSING_FIELD", errors.get(1).getErrorCode());
        verify(factOrderMapper, times(2)).insert(any(SaasFactOrder.class));
    }

    @Test
    void importCsvOrders_replaysIdempotentlyWhenSha256Exists() {
        SaasImportBatch existing = new SaasImportBatch();
        existing.setId(99L);
        existing.setStatus("COMMITTED");
        existing.setValidRows(2);
        when(importBatchMapper.selectOne(any())).thenReturn(existing);
        when(rowErrorMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());

        Map<String, Object> res = service.importCsvOrders(1L, 100L, 7L, "dup.csv", "MEITUAN", "order_no,ordered_at,gross_amount\nA1,2026-11-10,10.00\n", null);
        assertEquals(true, res.get("idempotentReplay"));
        assertSame(existing, res.get("batch"));
        verify(factOrderMapper, never()).insert(any());
    }

    @Test
    void importCsvOrders_deduplicatesExistingOrderAndSupportsRollback() {
        SaasDataSource ds = new SaasDataSource();
        ds.setId(5L);
        ds.setExternalProvider("GENERIC_CSV");
        when(importBatchMapper.selectOne(any())).thenReturn(null);
        when(dataSourceMapper.selectOne(any())).thenReturn(ds);
        doAnswer(inv -> {
            SaasImportBatch b = inv.getArgument(0);
            b.setId(21L);
            return 1;
        }).when(importBatchMapper).insert(any(SaasImportBatch.class));

        SaasFactOrder existingOrder = new SaasFactOrder();
        existingOrder.setId(1L);
        when(factOrderMapper.selectOne(any())).thenReturn(existingOrder).thenReturn(null);

        String csv = "order_no,ordered_at,gross_amount,net_amount,order_status\n"
                + "ORD-1,2026-11-12 10:00:00,30.00,30.00,PAID\n"
                + "ORD-2,2026-11-12 11:00:00,45.00,,\n"
                + "ORD-3,2026-11-12 12:00:00,25.00,25.00,UNPAID\n"
                + "ORD-4,2026-11-12 01:00:00,35.00,30.00,PAID\n";
        Map<String, Object> res = service.importCsvOrders(1L, 100L, 7L, "orders.csv", "GENERIC_CSV", csv, null);
        SaasImportBatch batch = (SaasImportBatch) res.get("batch");
        assertEquals(1, batch.getDuplicateRows());
        assertEquals(1, batch.getValidRows());
        assertEquals(2, batch.getErrorRows());
        List<SaasImportRowError> errors = (List<SaasImportRowError>) res.get("rowErrors");
        assertEquals("MISSING_PAYMENT_EVIDENCE", errors.get(0).getErrorCode());
        assertEquals("UNSETTLED_ORDER", errors.get(1).getErrorCode());
        org.mockito.ArgumentCaptor<SaasFactOrder> fact = org.mockito.ArgumentCaptor.forClass(SaasFactOrder.class);
        verify(factOrderMapper).insert(fact.capture());
        assertEquals("ORD-4", fact.getValue().getSourceRecordId());
        assertEquals("2026-11-11", fact.getValue().getBusinessDate());
        assertEquals(3000L, fact.getValue().getNetAmountFen().longValue());

        when(importBatchMapper.selectOne(any())).thenReturn(batch);
        SaasImportBatch rolledBack = service.rollbackBatch(1L, java.util.Collections.singletonList(100L), 21L);
        assertEquals("ROLLED_BACK", rolledBack.getStatus());
        verify(factOrderMapper, times(1)).delete(any());
    }
}
