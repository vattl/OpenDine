package com.lanf.saas.metric.service;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.lanf.common.ApiException;
import com.lanf.saas.ingestion.entity.*;
import com.lanf.saas.ingestion.mapper.*;
import com.lanf.saas.ingestion.service.SaasImportService;
import com.lanf.saas.tenant.service.SaasBusinessCalendar;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.io.ByteArrayOutputStream;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SaasFinancialReconciliationTest {
    private static final String HEADER = "order_no,ordered_at,gross_amount,discount_amount,net_amount,refund_amount,cost_amount";
    private static final String ROW = "0001,2026-10-03 03:59:59,16.00,3.00,10.00,2.50,4.00";
    private static final String DAY = "2026-10-02";
    private JdbcTemplate jdbc;
    private SqlSession session;
    private SaasImportService imports;
    private SaasMetricService metrics;

    @BeforeEach
    void setup() {
        DriverManagerDataSource ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        table(SaasDataSource.class, "tenant_id bigint,saas_store_id bigint,source_type varchar,external_provider varchar,"
                + "source_name varchar,scope varchar,authorization_status varchar,created_at timestamp,updated_at timestamp");
        table(SaasImportBatch.class, "tenant_id bigint,saas_store_id bigint,source_id bigint,mapping_id bigint,mapping_version int,"
                + "file_name varchar,file_sha256 varchar,object_key varchar,cover_from varchar,cover_to varchar,"
                + "status varchar,total_rows int,valid_rows int,error_rows int,duplicate_rows int,error_summary varchar,"
                + "created_by bigint,created_at timestamp,committed_at timestamp");
        table(SaasImportRowError.class, "batch_id bigint,tenant_id bigint,row_num int,error_code varchar,"
                + "error_message varchar,raw_row_json varchar,created_at timestamp");
        table(SaasFactOrder.class, "tenant_id bigint,saas_store_id bigint,source_id bigint,batch_id bigint,"
                + "source_record_id varchar,external_order_no varchar,business_date varchar,ordered_at timestamp,"
                + "channel varchar,order_status varchar,gross_amount_fen bigint,discount_amount_fen bigint,"
                + "net_amount_fen bigint,refund_amount_fen bigint,cost_amount_fen bigint,observed_order_count int,"
                + "close_snapshot_id bigint,close_snapshot_sha varchar,item_count int,source_version varchar,"
                + "ingested_at timestamp,record_kind varchar default 'ORDER' not null,parent_order_id bigint,"
                + "unique(saas_store_id,source_id,record_kind,source_record_id),foreign key(parent_order_id) references "
                + SaasFactOrder.class.getAnnotation(TableName.class).value() + "(id)");
        jdbc.execute("create table t_daily_close_snapshot(id bigint primary key,shop_id int,merchant_key varchar,"
                + "state varchar,business_day date,window_start timestamp,window_end timestamp,order_count int,"
                + "cutoff_ledger_id bigint,snapshot_hash varchar,financial_bridge_json varchar,"
                + "total_sales_fen bigint,discount_amount_fen bigint)");
        jdbc.execute("create table t_order(id bigint, shop_id int, order_no varchar, is_test int)");
        jdbc.execute("create table t_payment_ledger(id bigint,shop_id int,order_id bigint,order_no varchar,"
                + "entry_type varchar,channel varchar,amount_fen bigint,status varchar,source varchar,trust_level varchar,"
                + "is_test int,occurred_at timestamp)");
        MybatisConfiguration cfg = new MybatisConfiguration();
        cfg.setEnvironment(new Environment("gold", new SpringManagedTransactionFactory(), ds));
        cfg.addMapper(SaasDataSourceMapper.class);
        cfg.addMapper(SaasImportBatchMapper.class);
        cfg.addMapper(SaasImportRowErrorMapper.class);
        cfg.addMapper(SaasFactOrderMapper.class);
        session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(cfg));
        SaasBusinessCalendar calendar = mock(SaasBusinessCalendar.class);
        when(calendar.forStore(eq(1L), anyLong())).thenReturn(new SaasBusinessCalendar.Window(
                ZoneId.of("Asia/Shanghai"), LocalTime.of(4, 0)));
        SaasFactOrderMapper facts = session.getMapper(SaasFactOrderMapper.class);
        SaasImportService target = new SaasImportService(session.getMapper(SaasDataSourceMapper.class),
                session.getMapper(SaasImportBatchMapper.class), session.getMapper(SaasImportRowErrorMapper.class),
                facts, calendar);
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(ds), new AnnotationTransactionAttributeSource()));
        imports = (SaasImportService) proxy.getProxy();
        metrics = new SaasMetricService(new SaasPosCloseProjection(jdbc), facts, imports, calendar);
    }

    private void table(Class<?> entity, String columns) {
        jdbc.execute("create table " + entity.getAnnotation(TableName.class).value()
                + "(id bigint auto_increment primary key," + columns + ")");
    }

    @AfterEach
    void close() {
        if (jdbc != null) jdbc.execute("DROP ALL OBJECTS");
    }

    @Test
    void nativeCsvAndRealWorkbookReconcileAndKeepUnknownCostsUnknown() throws Exception {
        closeDay(1, DAY, 1, 8, 1600, 300, 750);
        jdbc.update("insert into t_order values(1,7,'0001',0),(2,8,'otherShop',0)");
        tender(1, "PAYMENT", "CASH", 600, 0, "2026-10-03 03:59:59");
        tender(2, "PAYMENT", "BALANCE_PRINCIPAL", 400, 0, "2026-10-03 03:59:59");
        tender(3, "PAYMENT", "GIFT", 300, 0, "2026-10-03 03:59:59");
        tender(4, "PAYMENT", "CASH", 2900, 1, "2026-10-03 03:59:59");
        tender(5, "REFUND", "CASH", -250, 0, "2026-10-03 03:59:59");
        tender(9, "PAYMENT", "CASH", 7000, 0, "2026-10-03 03:59:59");
        jdbc.update("insert into t_payment_ledger values(6,8,2,'otherShop','PAYMENT','CASH',5000,"
                + "'SUCCEEDED','NATIVE','TRUST_HIGH',0,'2026-10-02 12:00:00')");
        assertEquals(1, metrics.syncInternalPosOrders(1L, 10L, 7, DAY, DAY).get("syncedCount"));
        assertEquals(1, metrics.syncInternalPosOrders(1L, 10L, 7, DAY, DAY).get("skippedCount"));
        imports.importCsvOrders(1L, 11L, 1L, "gold.csv", "GOLD", HEADER + "\n" + ROW, null);
        byte[] file = workbook(false);
        imports.importXlsxOrders(1L, 12L, 1L, "gold.xlsx", "GOLD", file);
        assertEquals(true, imports.importXlsxOrders(1L, 12L, 1L, "renamed.xlsx", "GOLD", file).get("idempotentReplay"));
        for (long store : Arrays.asList(10L, 11L, 12L)) {
            Map<String, Object> row = summary(store);
            assertEquals(1, row.get("orderCount"));
            assertEquals(1600L, row.get("grossAmountFen"));
            assertEquals(300L, row.get("discountAmountFen"));
            assertEquals(1000L, row.get("netAmountFen"));
            assertEquals(250L, row.get("refundAmountFen"));
            assertEquals(750L, row.get("netReceiptsFen"));
            assertEquals(store == 10L ? null : 400L, row.get("costAmountFen"));
            assertEquals(store == 10L ? null : 350L, row.get("grossMarginFen"));
        }
        Map<String, Object> duplicate = imports.importXlsxOrders(1L, 11L, 1L, "gold.xlsx", "GOLD", file);
        assertEquals(1, ((SaasImportBatch) duplicate.get("batch")).getDuplicateRows().intValue());
        imports.importCsvOrders(1L, 10L, 1L, "overlap.csv", "GOLD", HEADER + "\n" + ROW, null);
        assertEquals(750L, summary(10L).get("netReceiptsFen"));
        assertEquals(1, imports.getIngestionHealth(1L, 10L).get("importRowsCoveredByPos"));
        imports.importCsvOrders(1L, 11L, 1L, "more.csv", "GOLD", HEADER + "\n0002,2026-10-02 10:00:00,5,0,5,0,", null);
        assertNull(summary(11L).get("grossMarginFen"));
        assertEquals(1, summary(11L).get("ordersWithKnownCost"));
        jdbc.update("update t_daily_close_snapshot set state='REOPENED'");
        assertEquals(0, imports.getIngestionHealth(1L, 10L).get("importRowsCoveredByPos"));
    }

    @Test
    void refundDayHasNoNewOrderAndInconsistentCloseIsRejected() {
        closeDay(1, DAY, 0, 2, 0, 0, -250);
        jdbc.update("insert into t_order values(1,7,'0001',0)");
        tender(1, "REFUND", "CASH", -250, 0, "2026-10-02 04:00:00");
        metrics.syncInternalPosOrders(1L, 10L, 7, null, null);
        assertEquals(0, summary(10L).get("orderCount"));
        assertEquals(-250L, summary(10L).get("netReceiptsFen"));
        jdbc.update("update t_payment_ledger set amount_fen=-249");
        assertThrows(ApiException.class, () -> metrics.syncInternalPosOrders(1L, 10L, 7, DAY, DAY));
    }

    private static final String EVENT_HEADER = HEADER + ",record_type,refund_id,refund_at";
    private static final String SALE = "0001,2026-10-03 03:59:59,16,3,10,0,4,ORDER,,";
    private static final String REFUND = "0001,,,,,2.50,,REFUND,R001,2026-10-03T04:00:00+08:00";

    @Test
    void threeSourcesReconcileAcrossCutoffWithRefundEventFirstInFile() throws Exception {
        String next = "2026-10-03";
        closeDay(1, DAY, 1, 1, 1600, 300, 1000);
        closeDay(2, next, 0, 2, 0, 0, -250);
        jdbc.update("insert into t_order values(1,7,'0001',0)");
        tender(1,"PAYMENT","CASH",1000,0,"2026-10-03 03:59:59");
        tender(2,"REFUND","CASH",-250,0,"2026-10-03 04:00:00");
        metrics.syncInternalPosOrders(1L,10L,7,DAY,next);
        imports.importCsvOrders(1L,11L,1L,"two-days.csv","GOLD", EVENT_HEADER + "\n" + REFUND + "\n" + SALE, null);
        byte[] xlsx;
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet sheet = book.createSheet("Orders");
            int index = 0;
            for (String line : Arrays.asList(EVENT_HEADER, REFUND, SALE)) {
                org.apache.poi.ss.usermodel.Row row = sheet.createRow(index++);
                String[] fields = line.split(",", -1);
                for (int j = 0; j < fields.length; j++) row.createCell(j).setCellValue(fields[j]);
            }
            book.write(out);
            xlsx = out.toByteArray();
        }
        imports.importXlsxOrders(1L,12L,1L,"two-days.xlsx","GOLD",xlsx);
        for (long store : Arrays.asList(10L,11L,12L)) {
            Map<?,?> first = (Map<?,?>) metrics.getTrendMetrics(1L,store,DAY,DAY).get("summary");
            Map<?,?> last = (Map<?,?>) metrics.getTrendMetrics(1L,store,next,next).get("summary");
            Map<?,?> both = (Map<?,?>) metrics.getTrendMetrics(1L,store,DAY,next).get("summary");
            assertEquals(1,first.get("orderCount")); assertEquals(1000L,first.get("netAmountFen"));
            assertEquals(0L,first.get("refundAmountFen")); assertEquals(1000L,first.get("netReceiptsFen"));
            assertEquals(0,last.get("orderCount")); assertEquals(0L,last.get("netAmountFen"));
            assertEquals(250L,last.get("refundAmountFen")); assertEquals(-250L,last.get("netReceiptsFen"));
            assertNull(last.get("averageOrderFen")); assertEquals(750L,both.get("netReceiptsFen"));
        }
        SaasImportBatch crossFormat = (SaasImportBatch) imports.importXlsxOrders(1L,11L,1L,"again.xlsx","GOLD",xlsx).get("batch");
        assertEquals(2,crossFormat.getDuplicateRows().intValue());
    }

    @Test
    void refundEvidenceCannotDoubleCountOrOutliveTheOriginalBatch() {
        SaasImportBatch parent = (SaasImportBatch) imports.importCsvOrders(1L,11L,1L,"sale.csv","GOLD",
                EVENT_HEADER + "\n" + SALE, null).get("batch");
        Map<String,Object> missing = imports.importCsvOrders(1L,11L,1L,"unknown.csv","SOMEONE_ELSE",
                EVENT_HEADER + "\n" + REFUND, null);
        assertEquals("REFUND_ORDER_NOT_FOUND",firstError(missing));
        Map<String,Object> accepted = imports.importCsvOrders(1L,11L,1L,"refund.csv","GOLD",
                EVENT_HEADER + "\n" + REFUND + "\n", null);
        long refundBatch = ((SaasImportBatch) accepted.get("batch")).getId();
        java.util.List<Long> authorizedStores = java.util.Collections.singletonList(11L);
        assertThrows(IllegalArgumentException.class, () -> imports.rollbackBatch(
                1L, java.util.Collections.singletonList(12L), refundBatch));
        assertEquals(409,assertThrows(ApiException.class,() -> imports.rollbackBatch(1L,authorizedStores,parent.getId())).getHttpStatus());
        assertEquals("REFUND_ID_CONFLICT", firstError(imports.importCsvOrders(1L,11L,1L,"conflict.csv","GOLD",
                EVENT_HEADER + "\n" + REFUND.replace("2.50","2.00"),null)));
        assertEquals("EXCESS_REFUND",firstError(imports.importCsvOrders(1L,11L,1L,"over.csv","GOLD",
                EVENT_HEADER + "\n" + REFUND.replace("R001","R002").replace("2.50","7.51"),null)));
        assertEquals("REFUND_MODE_CONFLICT",firstError(imports.importCsvOrders(1L,11L,1L,"snapshot.csv","GOLD",
                EVENT_HEADER + "\n" + SALE.replace("10,0,4","10,2.50,4"),null)));
        imports.rollbackBatch(1L,authorizedStores,refundBatch);
        assertEquals("ROLLED_BACK",imports.rollbackBatch(1L,authorizedStores,parent.getId()).getStatus());
        imports.importCsvOrders(1L,12L,1L,"old.csv","GOLD",HEADER + "\n" + ROW,null);
        assertEquals("REFUND_MODE_CONFLICT",firstError(imports.importCsvOrders(1L,12L,1L,"event.csv","GOLD",
                EVENT_HEADER + "\n" + REFUND,null)));
    }

    @SuppressWarnings("unchecked")
    private String firstError(Map<String,Object> batch) {
        return ((java.util.List<SaasImportRowError>) batch.get("rowErrors")).get(0).getErrorCode();
    }

    @Test
    void concurrentRefundsCannotExceedOneOriginalPayment() throws Exception {
        imports.importCsvOrders(1L,11L,1L,"sale.csv","GOLD",EVENT_HEADER + "\n" + SALE,null);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch begin = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            java.util.List<Future<String>> results = new java.util.ArrayList<>();
            for (String id : Arrays.asList("R002","R003")) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    if (!begin.await(8,TimeUnit.SECONDS)) throw new AssertionError("refund start barrier timed out");
                    Map<String,Object> result = imports.importCsvOrders(1L,11L,1L,id + ".csv","GOLD",
                            EVENT_HEADER + "\n" + REFUND.replace("R001",id).replace("2.50","6.00"),null);
                    return ((SaasImportBatch) result.get("batch")).getValidRows() == 1 ? "OK" : firstError(result);
                }));
            }
            assertTrue(ready.await(8,TimeUnit.SECONDS));
            begin.countDown();
            java.util.List<String> codes = Arrays.asList(results.get(0).get(12,TimeUnit.SECONDS),results.get(1).get(12,TimeUnit.SECONDS));
            java.util.Collections.sort(codes);
            assertEquals(Arrays.asList("EXCESS_REFUND","OK"), codes);
            Map<?,?> summary = (Map<?,?>) metrics.getTrendMetrics(1L,11L,DAY,"2026-10-03").get("summary");
            assertEquals(600L,summary.get("refundAmountFen"));
        } finally {
            begin.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void formulaWorkbookCannotCreateFinancialFacts() throws Exception {
        byte[] file = workbook(true);
        assertThrows(IllegalArgumentException.class, () -> imports.importXlsxOrders(1L, 12L, 1L, "bad.xlsx", "GOLD", file));
        assertEquals(0, summary(12L).get("orderCount"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> summary(long store) {
        return (Map<String, Object>) metrics.getTrendMetrics(1L, store, DAY, DAY).get("summary");
    }

    private void closeDay(long id, String day, int count, long watermark, long gross, long discount, long net) {
        String hash = String.join("", java.util.Collections.nCopies(64, "a"));
        String bridge = "{\"status\":\"OBSERVED\",\"external_tender_net_fen\":" + net + ",\"wallet_principal_tender_fen\":0}";
        jdbc.update("insert into t_daily_close_snapshot values(?,7,'ALL','CLOSED',?,?,?,?,?,?,?,?,?)",
                id, day, day + " 04:00:00", java.time.LocalDate.parse(day).plusDays(1) + " 04:00:00",
                count, watermark, hash, bridge, gross, discount);
    }

    private void tender(long id, String type, String channel, long amount, int test, String time) {
        jdbc.update("insert into t_payment_ledger values(?,7,1,'0001',?,?,?,'SUCCEEDED','NATIVE','TRUST_HIGH',?,?)",
                id, type, channel, amount, test, time);
    }

    private byte[] workbook(boolean formula) throws Exception {
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet sheet = book.createSheet("Orders");
            org.apache.poi.ss.usermodel.Row header = sheet.createRow(0);
            org.apache.poi.ss.usermodel.Row data = sheet.createRow(1);
            String[] labels = HEADER.split(",");
            String[] cells = ROW.split(",");
            for (int i = 0; i < labels.length; i++) {
                header.createCell(i).setCellValue(labels[i]);
                if (i < 2) data.createCell(i).setCellValue(cells[i]);
                else data.createCell(i).setCellValue(Double.parseDouble(cells[i]));
            }
            if (formula) data.getCell(4).setCellFormula("1+9");
            book.write(out);
            return out.toByteArray();
        }
    }
}
