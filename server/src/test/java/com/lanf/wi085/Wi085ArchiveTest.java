package com.lanf.wi085;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.lanf.kds.KdsItemStatus;
import com.lanf.kds.entity.KdsShopConfig;
import com.lanf.kds.entity.KdsTicket;
import com.lanf.kds.job.KdsArchiveBatchExecutor;
import com.lanf.kds.job.KdsArchiveJob;
import com.lanf.kds.mapper.KdsShopConfigMapper;
import com.lanf.kds.mapper.KdsTicketMapper;
import com.lanf.kds.service.KdsV2RetentionService;
import com.lanf.kds.service.KdsWorkflowV2Service;
import org.junit.jupiter.api.Test;
import org.springframework.dao.*;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.*;
import org.springframework.transaction.support.SimpleTransactionStatus;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class Wi085ArchiveTest {
    void tickets(OwnedMySql db) {
        db.jdbc.execute("CREATE TABLE t_kds_ticket(id BIGINT PRIMARY KEY,shop_id INT,archived INT,item_status INT,created_at DATETIME,done_at DATETIME,updated_at DATETIME)");
    }
    void seed(OwnedMySql db,int count) {
        List<Object[]> rows=new ArrayList<>();
        for(int i=1;i<=count;i++) rows.add(new Object[]{i,1,0,KdsItemStatus.DONE});
        db.jdbc.batchUpdate("INSERT INTO t_kds_ticket VALUES (?,?,?,?,DATE_SUB(NOW(),INTERVAL 3 DAY),DATE_SUB(NOW(),INTERVAL 3 DAY),NOW())",rows);
    }
    KdsWorkflowV2Service workflow(OwnedMySql db) {
        KdsWorkflowV2Service s=new KdsWorkflowV2Service();
        ReflectionTestUtils.setField(s,"jdbc",db.jdbc);
        OwnedMySql.injectWhenDeclared(s,"transactionManager",new DataSourceTransactionManager(db.dataSource));
        return s;
    }
    KdsShopConfig config(int id) { KdsShopConfig c=new KdsShopConfig(); c.setShop_id(id); c.setKds_mode("kds_only"); c.setArchive_hours(2); return c; }
    @Test void staleArchiveHasFiniteOrderedBudgetAndKeepsBoundaryAndOtherShop() throws Exception {
        OwnedMySql db=new OwnedMySql(); tickets(db); seed(db,501);
        Date boundary=new Date(System.currentTimeMillis()-3600000L);
        db.jdbc.update("INSERT INTO t_kds_ticket VALUES (900,1,0,0,?,NULL,NOW()),(901,2,0,0,DATE_SUB(NOW(),INTERVAL 3 DAY),NULL,NOW()),(902,1,1,0,DATE_SUB(NOW(),INTERVAL 3 DAY),NULL,NOW())",new java.sql.Timestamp(boundary.getTime()));
        int n=workflow(db).archiveStalePastDayTickets(1,boundary);
        assertEquals(200,n,"WI085_STALE_BATCH_BUDGET");
        assertEquals(200,db.jdbc.queryForObject("SELECT COUNT(*) FROM t_kds_ticket WHERE shop_id=1 AND archived=1 AND id<900",Integer.class));
        assertEquals(200L,db.jdbc.queryForObject("SELECT MAX(id) FROM t_kds_ticket WHERE archived=1 AND id<900",Long.class));
        assertEquals(0,db.jdbc.queryForObject("SELECT SUM(archived) FROM t_kds_ticket WHERE id IN (900,901)",Integer.class));
        assertEquals(0,workflow(db).archiveStalePastDayTickets(0,boundary));
        assertEquals(0,workflow(db).archiveStalePastDayTickets(1,null));
    }
    @Test void competingSchedulersUseSmallBatchesWithoutLosingEligibleRows() throws Exception {
        OwnedMySql db=new OwnedMySql(); tickets(db); seed(db,501);
        ExecutorService workers=Executors.newFixedThreadPool(2);
        CountDownLatch start=new CountDownLatch(1);
        try {
            Callable<Integer> run=()->{start.await(); return workflow(db).archiveStalePastDayTickets(1,new Date());};
            Future<Integer> a=workers.submit(run),b=workers.submit(run); start.countDown();
            int first=assertDoesNotThrow(()->a.get(20,TimeUnit.SECONDS));
            int second=assertDoesNotThrow(()->b.get(20,TimeUnit.SECONDS));
            assertTrue(first>=0&&first<=200&&second>=0&&second<=200,"WI085_CONCURRENT_BOUNDED");
            assertEquals(first+second,db.jdbc.queryForObject("SELECT COUNT(*) FROM t_kds_ticket WHERE archived=1",Integer.class));
            assertEquals(501,db.jdbc.queryForObject("SELECT COUNT(*) FROM t_kds_ticket",Integer.class));
            assertEquals(0,db.jdbc.queryForObject("SELECT COUNT(*) FROM t_kds_ticket WHERE id>400 AND archived=1",Integer.class));
        } finally {workers.shutdownNow(); assertTrue(workers.awaitTermination(5,TimeUnit.SECONDS));}
    }
    @Test void doneJobExecutesGeneratedSqlInBoundedPrimaryKeyOrder() throws Exception {
        OwnedMySql db=new OwnedMySql(); tickets(db); seed(db,501);
        db.jdbc.update("INSERT INTO t_kds_ticket VALUES (900,1,0,?,NOW(),NOW(),NOW()),(901,1,0,0,DATE_SUB(NOW(),INTERVAL 3 DAY),DATE_SUB(NOW(),INTERVAL 3 DAY),NOW())",KdsItemStatus.DONE);
        KdsArchiveJob job=new KdsArchiveJob(); KdsTicketMapper mapper=mock(KdsTicketMapper.class);
        KdsShopConfigMapper configs=mock(KdsShopConfigMapper.class);
        ReflectionTestUtils.setField(job,"ticketMapper",mapper); ReflectionTestUtils.setField(job,"shopConfigMapper",configs);
        OwnedMySql.injectWhenDeclared(job,"transactionManager",new DataSourceTransactionManager(db.dataSource));
        when(configs.selectList(any())).thenReturn(Collections.singletonList(config(1)));
        when(mapper.update(isNull(),any())).thenAnswer(inv->{
            UpdateWrapper<KdsTicket> w=inv.getArgument(1);
            String where=w.getSqlSegment(); String set=w.getSqlSet();
            OwnedMySql.BoundSql bound=OwnedMySql.bind(w,"UPDATE t_kds_ticket SET "+set+" WHERE "+where);
            return db.jdbc.update(bound.sql,bound.args);
        });
        job.archiveDoneTickets();
        assertEquals(200,db.jdbc.queryForObject("SELECT COUNT(*) FROM t_kds_ticket WHERE archived=1",Integer.class),"WI085_DONE_BATCH_BUDGET");
        assertEquals(200L,db.jdbc.queryForObject("SELECT MAX(id) FROM t_kds_ticket WHERE archived=1",Long.class));
        assertEquals(0,db.jdbc.queryForObject("SELECT SUM(archived) FROM t_kds_ticket WHERE id IN (900,901)",Integer.class));
    }
    @Test void oneShopFailureDoesNotSkipOtherShopIntegrityWorkOrRetention() {
        KdsArchiveJob job=new KdsArchiveJob(); KdsTicketMapper mapper=mock(KdsTicketMapper.class);
        KdsShopConfigMapper configs=mock(KdsShopConfigMapper.class);
        KdsWorkflowV2Service flow=mock(KdsWorkflowV2Service.class); KdsV2RetentionService retention=mock(KdsV2RetentionService.class);
        ReflectionTestUtils.setField(job,"ticketMapper",mapper); ReflectionTestUtils.setField(job,"shopConfigMapper",configs);
        ReflectionTestUtils.setField(job,"workflowV2Service",flow); ReflectionTestUtils.setField(job,"retentionService",retention);
        OwnedMySql.injectWhenDeclared(job,"transactionManager",manager(new ArrayList<>()));
        when(configs.selectList(any())).thenReturn(Arrays.asList(config(1),config(2)));
        when(mapper.update(isNull(),any())).thenThrow(new DataIntegrityViolationException("synthetic-shop-one")).thenReturn(1);
        when(flow.businessDayStart(anyInt())).thenReturn(new Date());
        assertDoesNotThrow(job::archiveDoneTickets,"WI085_SHOP_FAILURE_ISOLATION");
        verify(flow).archiveStalePastDayTickets(eq(2),any());
        verify(flow).compensateMissingTicketsForActiveOrdersBatch(eq(2),any());
        assertDoesNotThrow(()->verify(retention).archiveTerminalCommandsAllShops(7,500),"WI085_RETENTION_AFTER_SHOP_FAILURE");
    }
    PlatformTransactionManager manager(List<TransactionDefinition> definitions) {
        PlatformTransactionManager m=mock(PlatformTransactionManager.class);
        when(m.getTransaction(any())).thenAnswer(i->{definitions.add(i.getArgument(0));return new SimpleTransactionStatus(true);});
        return m;
    }
    @Test void noConfiguredShopsStillAllowsIndependentRetention() {
        KdsArchiveJob job=new KdsArchiveJob();KdsShopConfigMapper configs=mock(KdsShopConfigMapper.class);KdsV2RetentionService retention=mock(KdsV2RetentionService.class);
        ReflectionTestUtils.setField(job,"shopConfigMapper",configs);ReflectionTestUtils.setField(job,"retentionService",retention);
        when(configs.selectList(any())).thenReturn(Collections.emptyList());job.archiveDoneTickets();
        assertDoesNotThrow(()->verify(retention).archiveTerminalCommandsAllShops(7,500),"WI085_RETENTION_WITHOUT_SHOPS");
    }
    @Test void recognizedDeadlockRetriesInFreshTransactionsAndCommitsOnlySuccess() {
        List<TransactionDefinition> defs=new ArrayList<>(); PlatformTransactionManager m=manager(defs); AtomicInteger calls=new AtomicInteger();
        int result=KdsArchiveBatchExecutor.execute(m,()->{if(calls.incrementAndGet()<3)throw new DeadlockLoserDataAccessException("synthetic-deadlock",new SQLException("deadlock","40001",1213)); return 7;});
        assertEquals(7,result,"WI085_DEADLOCK_FRESH_TRANSACTION"); assertEquals(3,calls.get()); assertEquals(3,defs.size());
        for(TransactionDefinition d:defs) assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW,d.getPropagationBehavior());
        verify(m,times(2)).rollback(any()); verify(m,times(1)).commit(any());
    }
    @Test void vendorDeadlockIsRecognizedButBudgetIsFinite() {
        PlatformTransactionManager m=manager(new ArrayList<>()); AtomicInteger calls=new AtomicInteger();
        assertThrows(DataAccessException.class,()->KdsArchiveBatchExecutor.execute(m,()->{calls.incrementAndGet();throw new UncategorizedSQLException("synthetic","UPDATE",new SQLException("deadlock","40001",1213));}),"WI085_DEADLOCK_BUDGET");
        assertEquals(3,calls.get()); verify(m,times(3)).rollback(any()); verify(m,never()).commit(any());
    }
    @Test void ordinaryFailureAndLockTimeoutAreNotBlindlyRetried() {
        for(DataAccessException failure:Arrays.asList(new DataIntegrityViolationException("synthetic-invalid"),new UncategorizedSQLException("synthetic","UPDATE",new SQLException("lock wait","HY000",1205)))) {
            PlatformTransactionManager m=manager(new ArrayList<>()); AtomicInteger calls=new AtomicInteger();
            assertSame(failure,assertThrows(DataAccessException.class,()->KdsArchiveBatchExecutor.execute(m,()->{calls.incrementAndGet();throw failure;}),"WI085_NO_BLIND_RETRY"));
            assertEquals(1,calls.get()); verify(m).rollback(any()); verify(m,never()).commit(any());
        }
    }
}
