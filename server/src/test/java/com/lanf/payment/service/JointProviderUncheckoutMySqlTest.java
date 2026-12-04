package com.lanf.payment.service;

import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.service.CashierCheckoutService;
import org.junit.jupiter.api.*;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static com.lanf.payment.service.ProviderRefundProtocolMySqlTest.*;

/** New124 composition of actual settlement, public uncheckout and immutable reservation progress. */
public class JointProviderUncheckoutMySqlTest {
 ProviderRefundProtocolMySqlTest f;
 @BeforeAll static void open() throws Exception {ProviderRefundProtocolMySqlTest.start();ds.setConnectionInitSqls(Collections.singletonList("SET SESSION innodb_lock_wait_timeout=2"));try(java.sql.Connection c=ds.getConnection()){org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(c,new org.springframework.core.io.ClassPathResource("db/migration/V084__authenticated_provider_refund_terminal.sql"));}}
 @AfterAll static void close(){ProviderRefundProtocolMySqlTest.stop();}
 @BeforeEach void setup(){f=new ProviderRefundProtocolMySqlTest();f.setup();}
 private CashierCheckoutService cashier(){
  db.update("DELETE FROM t_payment_ledger WHERE id<>10");db.update("UPDATE t_order SET pay_amount_cash=0,pay_amount_balance=0,pay_amount_gift=0,balance_pay_principal=0,balance_pay_gift_wallet=0,sett_amount=10 WHERE id=1");
  CashierCheckoutService raw=new CashierCheckoutService();field(raw,"orderService",f.orders);field(raw,"paymentLedgerService",f.money);field(raw,"paymentRefundLedger",f.reservations);field(raw,"wechatJsapiChannel",f.channel);ProviderUncheckoutFixture.install(raw);return proxy(raw);
 }
 private void actualRefund(int amount,String key){
  PaymentRefundLedger.Entry e=f.reserve(key,amount);
  assertTrue(f.settlement.settleProvider(f.evidence(e.outRefundNo,amount,"SUCCESS"),"MCH-7","wi124-current-composition"),"real settlement positive control");
  Map<String,Object> row=db.queryForMap("SELECT * FROM t_payment_ledger WHERE entry_type='REFUND'");
  assertEquals("REF_"+e.outRefundNo,row.get("request_id"));assertEquals(e.outRefundNo,row.get("provider_transaction_id"));assertEquals(-amount,((Number)row.get("amount_fen")).intValue());
  assertEquals("SUCCESS",f.reservations.findByOutRefundNo(e.outRefundNo).status);
 }
 @Test void actualFullProviderRefundAllowsZeroProjectionUncheckout(){
  CashierCheckoutService entry=cashier();actualRefund(1000,"FULL");assertEquals(0.0,f.orders.getById(1).getPay_amount_wechat());
  R result=null;ApiException refusal=null;try{result=entry.unCheckout(7,"ORD-1",true,"actual online full refund");}catch(ApiException e){refusal=e;}
  final R observed=result;final ApiException rejected=refusal;
  assertAll("JOINT_PROVIDER_RECEIPT_TRUST",()->assertNull(rejected,"actual production receipt shape must remain usable"),()->assertNotNull(observed),()->assertEquals(0,observed==null?-1:observed.get("code")),()->assertEquals("unsettled",f.orders.getById(1).getTransac_status()),()->assertEquals(2,f.count("t_payment_ledger")),()->assertEquals(0,db.queryForObject("SELECT SUM(amount_fen) FROM t_payment_ledger",Integer.class)));
 }
 @Test void actualPartialRefundThenPublicUncheckoutProgressesBeforeCallerCommit() throws Exception {
  CashierCheckoutService entry=cashier();actualRefund(300,"PARTIAL");assertEquals(7.0,f.orders.getById(1).getPay_amount_wechat());
  AtomicInteger posts=new AtomicInteger();String out=com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo("ORD-1","UNCHECKOUT_TX-1");String body=json.writeValueAsString(f.evidence(out,700,"PROCESSING"));
  f.remote.expect(ExpectedCount.between(0,1),requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds")).andRespond(req->{posts.incrementAndGet();return withSuccess(body,MediaType.APPLICATION_JSON).headers(header(body)).createResponse(req);});
  R result=null;ApiException refusal=null;long begin=System.nanoTime();try{result=entry.unCheckout(7,"ORD-1",true,"actual partial online refund");}catch(ApiException e){refusal=e;}
  long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-begin);final R observed=result;final ApiException rejected=refusal;
  System.out.println("JOINT_PROVIDER_CALLER elapsed_ms="+elapsed+" posts_before_return="+posts.get());
  assertAll("JOINT_PROVIDER_CALLER_PROGRESS",()->assertNull(rejected,"valid settled partial receipt cannot force review"),()->assertEquals(1,posts.get(),"real remaining request must reach signed provider before caller returns"),()->assertEquals(40913,observed==null?-1:observed.get("code")),()->assertTrue(elapsed<10000,"bounded legitimate caller progress"),()->assertEquals("success",f.orders.getById(1).getTransac_status()),()->assertEquals(2,f.count("t_payment_ledger")));
  f.remote.verify();
 }
 private org.springframework.http.HttpHeaders header(String body){try{return f.signed(body,false);}catch(Exception e){throw new IllegalStateException(e);}}
 @Test void independentReservationsShareBudgetWithoutMysql1213() throws Exception {
  List<String> rounds=new ArrayList<>();int deadlocks=0;
  for(int round=0;round<8;round++){
   if(round>0)f.setup();f.reserve("HOLD",700);db.update("UPDATE t_payment_refund_request SET status='FAILED' WHERE idempotency_key='HOLD'");
   assertEquals(1000,db.queryForObject("SELECT amount_fen FROM t_payment_ledger WHERE id=10",Integer.class));assertEquals(700,db.queryForObject("SELECT requested_fen FROM t_payment_refund_request WHERE idempotency_key='HOLD'",Integer.class));
   ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);List<String> result=new ArrayList<>();
   try{
    List<Future<String>> jobs=new ArrayList<>();for(String key:Arrays.asList("NEW-B","NEW-C"))jobs.add(pool.submit(()->{start.await();try{f.reserve(key,200);return "RESERVED";}catch(DeadlockLoserDataAccessException deadlock){Throwable cause=deadlock;while(cause!=null&&!(cause instanceof SQLException))cause=cause.getCause();if(!(cause instanceof SQLException)||((SQLException)cause).getErrorCode()!=1213)throw deadlock;System.out.println("JOINT_RESERVATION_MYSQL_VENDOR_CODE=1213");return "MYSQL1213";}catch(IllegalStateException rejected){if(rejected.getMessage()!=null&&rejected.getMessage().contains("可退额度"))return "BUDGET_REJECTED";throw rejected;}}));
    start.countDown();for(Future<String> job:jobs)result.add(job.get(20,TimeUnit.SECONDS));
   }finally{pool.shutdownNow();}
   deadlocks+=Collections.frequency(result,"MYSQL1213");rounds.add(result.toString());
   assertEquals(1,Collections.frequency(result,"RESERVED"),"one legal independent request must progress");assertEquals(900,db.queryForObject("SELECT SUM(requested_fen) FROM t_payment_refund_request",Integer.class));assertEquals(2,f.count("t_payment_refund_request"));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_payment_ledger WHERE amount_fen<0",Integer.class));
  }
  assertEquals(0,deadlocks,"JOINT_RESERVATION_PROGRESS: valid serialized reservations must yield budget refusal, not MYSQL1213; rounds="+rounds);
 }
}
