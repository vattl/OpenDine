package com.lanf.payment.service;

import com.alibaba.druid.pool.DruidDataSource;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Controlled local financial evidence only. No merchant connection or crash durability claim. */
public class ProviderRefundRecoveryMySqlTest {
 static DruidDataSource ds; static JdbcTemplate db; static TransactionTemplate tx; static DataSourceTransactionManager tm; PaymentRefundLedger ledger; static boolean schemaCreated;
 @BeforeAll static void start() throws Exception {
  String url=System.getenv("WI126_MYSQL_URL");
  if(url==null||!url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/wi126_synthetic\\?.*"))throw new IllegalStateException("Owned WI126 random-loopback MySQL required");
  ds=new DruidDataSource();ds.setUrl(url);ds.setUsername("root");ds.setPassword("");ds.setMaxActive(12);ds.init();db=new JdbcTemplate(ds);
  assertEquals("wi126_synthetic",db.queryForObject("SELECT DATABASE()",String.class));
  assertEquals(Paths.get(System.getenv("WI126_MYSQL_DATADIR")).toAbsolutePath().normalize(),Paths.get(db.queryForObject("SELECT @@datadir",String.class)).toAbsolutePath().normalize());
  tm=new DataSourceTransactionManager(ds);tx=new TransactionTemplate(tm);
 }
 PaymentRefundLedger fresh(){ProxyFactory pf=new ProxyFactory(new PaymentRefundLedger(db));pf.setProxyTargetClass(true);pf.addAdvice(new TransactionInterceptor(tm,new AnnotationTransactionAttributeSource()));return (PaymentRefundLedger)pf.getProxy();}
 @AfterAll static void stop(){if(ds!=null)ds.close();}
 @BeforeEach void setup(){
  if (!schemaCreated) {
  for(String table:Arrays.asList("t_payment_refund_request","t_payment_refund_guard","t_provider_refund_budget","t_payment_ledger","t_wechat_jsapi_payment_attempt","t_wechat_native_payment_attempt","t_wechat_micropay_attempt","t_order")) db.execute("DROP TABLE IF EXISTS "+table);
  db.execute("CREATE TABLE t_order(id INT PRIMARY KEY,shop_id INT,order_no VARCHAR(64),transaction_id VARCHAR(64),merchant_config_id BIGINT,merchant_config_version INT) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_payment_refund_request(id BIGINT AUTO_INCREMENT PRIMARY KEY,shop_id INT,order_no VARCHAR(64),idempotency_key VARCHAR(64),out_refund_no VARCHAR(64),requested_fen INT,applied_fen INT DEFAULT 0,status VARCHAR(24) DEFAULT 'REQUESTED',merchant_config_id BIGINT,merchant_config_version INT,expected_transaction_id VARCHAR(64),expected_mch_id VARCHAR(32),original_ledger_id BIGINT,total_fen INT,provider_refund_id VARCHAR(64),UNIQUE(shop_id,idempotency_key),UNIQUE(out_refund_no)) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_payment_refund_guard(shop_id INT,order_no VARCHAR(64),idempotency_key VARCHAR(64),PRIMARY KEY(shop_id,order_no)) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_provider_refund_budget(original_ledger_id BIGINT PRIMARY KEY,shop_id INT,order_id BIGINT,order_no VARCHAR(64),total_fen INT,merchant_config_id BIGINT,merchant_config_version INT,expected_transaction_id VARCHAR(64),expected_mch_id VARCHAR(32)) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_payment_ledger(id BIGINT PRIMARY KEY,shop_id INT,order_id BIGINT,order_no VARCHAR(64),entry_type VARCHAR(24),channel VARCHAR(32),amount_fen INT,status VARCHAR(24),source VARCHAR(32),trust_level VARCHAR(32),provider_transaction_id VARCHAR(64),mch_id VARCHAR(32),original_ledger_id BIGINT) ENGINE=InnoDB");
  for(String table:Arrays.asList("t_wechat_jsapi_payment_attempt","t_wechat_native_payment_attempt","t_wechat_micropay_attempt"))db.execute("CREATE TABLE "+table+"(id BIGINT PRIMARY KEY,shop_id INT,order_id INT,order_no VARCHAR(64),status VARCHAR(24),amount_fen INT,transaction_id VARCHAR(64),merchant_config_id BIGINT,merchant_config_version INT) ENGINE=InnoDB");
  schemaCreated=true;
  } else {
   for(String table:Arrays.asList("t_payment_refund_request","t_payment_refund_guard","t_provider_refund_budget","t_payment_ledger","t_wechat_jsapi_payment_attempt","t_wechat_native_payment_attempt","t_wechat_micropay_attempt","t_order"))db.update("DELETE FROM "+table);
  }
  db.update("INSERT INTO t_order VALUES(1,7,'ORD-1','TX-1',9,2)");
  db.update("INSERT INTO t_payment_ledger VALUES(10,7,1,'ORD-1','PAYMENT','WECHAT',1000,'SUCCEEDED','NATIVE','TRUST_HIGH','TX-1','MCH-7',NULL)");
  db.update("INSERT INTO t_wechat_jsapi_payment_attempt VALUES(1,7,1,'ORD-1','SUCCESS',1000,'TX-1',9,2)");ledger=fresh();
 }
 PaymentRefundLedger.Entry reserve(String key,int amount){return ledger.reserve(7,"ORD-1",key,"RF-"+key,amount,9L,2,"TX-1","MCH-7");}
 @Test void externalAcceptanceSurvivesCallerRollbackWithOuterOrderLock(){
  tx.execute(s->{db.queryForList("SELECT id FROM t_order WHERE id=1 FOR UPDATE");assertFalse(reserve("durable",400).isRejected());s.setRollbackOnly();return null;});
  assertNotNull(fresh().findByIdempotencyKey(7,"durable"),"provider accepted reservation must survive outer rollback");
 }
 @Test void completedRefundStillConsumesOriginalPaymentBudget(){reserve("first",700);tx.execute(s->{ledger.markSuccess("RF-first",700);return null;});
  boolean rejected=false;try{rejected=reserve("second",400).isRejected();}catch(IllegalStateException e){rejected=true;}
  assertTrue(rejected,"completed refund must permanently consume original payment budget");
 }
 @Test void exactReplayAndConflictingFacts(){reserve("same",400);assertEquals("RF-same",fresh().reserve(7,"ORD-1","same","RF-same",400,9L,2,"TX-1","MCH-7").outRefundNo);assertThrows(IllegalStateException.class,()->reserve("same",401));assertThrows(IllegalStateException.class,()->ledger.reserve(7,"ORD-1","same","RF-same",400,9L,2,"TX-OTHER","MCH-7"));}
 @Test void invalidOriginalBindingRejectsBeforeReservation(){assertThrows(RuntimeException.class,()->ledger.reserve(7,"ORD-1","bad","RF-bad",400,9L,2,"TX-WRONG","MCH-7"));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_payment_refund_request",Integer.class));}
 @Test void concurrentDifferentKeysNeverExceedOriginalAmount() throws Exception {ExecutorService es=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);Callable<Boolean> action=()->{start.await();try{return !reserve("race"+Thread.currentThread().getId(),700).isRejected();}catch(RuntimeException ex){return false;}};try{Future<Boolean>a=es.submit(action),b=es.submit(action);start.countDown();assertNotEquals(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS));assertTrue(db.queryForObject("SELECT COALESCE(SUM(requested_fen),0) FROM t_payment_refund_request WHERE status IN ('REQUESTED','SUCCESS')",Integer.class)<=1000);}finally{es.shutdownNow();}}
 @Test void terminalFailureHistoryDoesNotResubmitSameKey(){reserve("failed",700);tx.execute(s->{ledger.markRequestFailed(7,"failed");return null;});assertFalse(reserve("failed",700).isRejected(),"unsigned legacy failure is not authenticated CLOSED");assertThrows(IllegalStateException.class,()->reserve("new",700),"unknown original700 continues to reserve budget");assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_payment_refund_request",Integer.class));assertEquals(700,db.queryForObject("SELECT SUM(requested_fen) FROM t_payment_refund_request",Integer.class));}
}
