package com.lanf.service;

import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.receivable.mapper.*;
import com.lanf.receivable.model.ReceivableWindowSummary;
import com.lanf.receivable.service.ReceivableService;
import com.lanf.report.service.ReportOrderAggregate;
import com.lanf.service.impl.*;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;

class FinanceProjectionConservationTest {
    private DriverManagerDataSource source() {
        return new DriverManagerDataSource("jdbc:h2:mem:finance"+System.nanoTime()+";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    }
    @Test void classifiedSalesAreExcludedFromExportWithoutDroppingReceivableFacts() {
        DriverManagerDataSource ds=source(); JdbcTemplate j=new JdbcTemplate(ds);
        j.execute("CREATE TABLE t_order(shop_id INT,merchantId VARCHAR(20),transac_status VARCHAR(20),order_receiving VARCHAR(20),order_time TIMESTAMP,pay_time TIMESTAMP,sett_amount DECIMAL(12,2),service_fee DECIMAL(12,2),discount_amount DECIMAL(12,2),refund_amount DECIMAL(12,2),pay_amount_gift DECIMAL(12,2),is_test INT)");
        j.execute("CREATE TABLE t_receivable_ledger(shop_id INT,merchant_id VARCHAR(20),entry_type VARCHAR(20),amount_fen BIGINT,occurred_at TIMESTAMP)");
        String start="2026-10-01 04:00:00",end="2026-10-02 04:00:00";
        j.update("INSERT INTO t_order VALUES(1,'1','success','rec_order',?,?,100,0,0,0,0,0)",start,start);
        j.update("INSERT INTO t_order VALUES(1,'1','success','rec_order',?,?,900,0,0,0,0,1)",start,start);
        j.update("INSERT INTO t_receivable_ledger VALUES(1,'1','COLLECTION',-4000,?)",start);
        List<String> row=new ReportOrderAggregate(ds).row(1,"day",start,end);
        assertEquals("1",row.get(1),"classified orders are not eligible sales");
        assertEquals("100.00",row.get(3)); assertEquals("40.00",row.get(8));
    }
    @Test void receivableOutstandingUsesSignedFactsBeforeExclusiveEnd() throws Exception {
        JdbcTemplate j=new JdbcTemplate(source());
        j.execute("CREATE TABLE t_receivable_ledger(id BIGINT,merchant_id VARCHAR(20),shop_id INT,entry_type VARCHAR(20),amount_fen BIGINT,occurred_at TIMESTAMP)");
        j.execute("INSERT INTO t_receivable_ledger VALUES (1,'1',1,'CHARGE',10000,'2026-09-30 10:00:00'),(2,'1',1,'COLLECTION',-4000,'2026-10-01 12:00:00'),(3,'1',1,'COLLECTION',-6000,'2026-10-02 04:00:00'),(4,'1',2,'CHARGE',90000,'2026-10-01 12:00:00'),(5,'other',1,'CHARGE',90000,'2026-10-01 12:00:00')");
        String sql=String.join("",ReceivableLedgerMapper.class.getMethod("summarizeWindow",String.class,Integer.class,Date.class,Date.class).getAnnotation(Select.class).value());
        sql=sql.replace("#{merchantId}","'1'").replace("#{shopId}","1").replace("#{start}","'2026-10-01 04:00:00'").replace("#{end}","'2026-10-02 04:00:00'");
        Map<String,Object> row=j.queryForMap(sql);
        assertNotNull(row.get("OUTSTANDING_FEN"),"window summary needs historical end outstanding, not current claims");
        assertEquals(6000L,((Number)row.get("OUTSTANDING_FEN")).longValue());
        assertEquals(4000L,((Number)row.get("COLLECTED_FEN")).longValue());
    }
    @Test void receivableServiceDoesNotSubstituteCurrentClaimBalances() {
        ReceivableService s=new ReceivableService(); ReceivableLedgerMapper m=mock(ReceivableLedgerMapper.class);
        ReceivableClaimMapper claims=mock(ReceivableClaimMapper.class);
        ReflectionTestUtils.setField(s,"ledgerMapper",m); ReflectionTestUtils.setField(s,"claimMapper",claims);
        Map<String,Object> facts=new HashMap<>();facts.put("outstanding_fen",6000L);facts.put("collected_fen",4000L);
        when(m.summarizeWindow(any(),any(),any(),any())).thenReturn(facts);
        assertEquals(6000L,s.summarizeWindow("1",1,new Date(0),new Date(100)).getOutstandingFen());
        verifyNoInteractions(claims);
    }
    @Test void liveCloseEntryPointsHaveOneRepeatableDatabaseReadPoint() throws Exception {
        for(java.lang.reflect.Method m: DailyCloseServiceImpl.class.getMethods()) {
            if(Arrays.asList("precheck","getDailyContext","generateZReport").contains(m.getName())) {
                Transactional a=m.getAnnotation(Transactional.class);
                assertNotNull(a,"public projection entry point has no coherent cutoff: "+m);
                assertEquals(Isolation.REPEATABLE_READ,a.isolation()); assertTrue(a.readOnly());
            }
        }
    }
    @Test void reconciliationUsesOccurredAtNotBusinessDayLabelForFunds() {
        ReconciliationServiceImpl s=new ReconciliationServiceImpl();
        IShopService shops=mock(IShopService.class);Shop shop=new Shop();shop.setId(1);shop.setSettle_time("04:00");when(shops.getById(1)).thenReturn(shop);
        ReflectionTestUtils.setField(s,"shopService",shops);
        for(String f:Arrays.asList("batchMapper","entryMapper","caseMapper")) {
            Class<?> t=ReflectionTestUtils.getField(s,f)==null ? (f.equals("batchMapper")?ChannelStatementBatchMapper.class:f.equals("entryMapper")?ChannelStatementEntryMapper.class:ReconciliationCaseMapper.class):Object.class;
            ReflectionTestUtils.setField(s,f,mock(t));
        }
        IOrderService orders=mock(IOrderService.class);ReflectionTestUtils.setField(s,"orderService",orders);
        PaymentLedgerMapper ledgers=mock(PaymentLedgerMapper.class);ReflectionTestUtils.setField(s,"ledgerMapper",ledgers);
        List<String> sql=new ArrayList<>();when(ledgers.selectList(any())).thenAnswer(i->{sql.add(((com.baomidou.mybatisplus.core.conditions.Wrapper<?>)i.getArgument(0)).getSqlSegment());return Collections.emptyList();});
        s.getReconciliationOverview(1,"2026-10-01");
        assertFalse(sql.isEmpty()); assertTrue(sql.get(0).contains("occurred_at"),"funds must use same timestamp window as daily close");
        assertFalse(sql.get(0).contains("business_day"));
    }
}
