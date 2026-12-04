package com.lanf.payment.service;
import com.lanf.entity.*;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.*;
import java.sql.Connection;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
/** Observe the real own-caller InnoDB wait graph, release only for cleanup, and assert business progress. */
public class ProviderOuterCallerProgressMySqlTest extends ProviderVoidBindingMySqlTest {
 @Test void providerMustProgressBeforeCallerCashJournalCommit() throws Exception {
  DriverManagerDataSource own=new DriverManagerDataSource(System.getenv("WI126_MYSQL_URL").replace("/wi126_synthetic?","/wi126_protocol?"),"root","");JdbcTemplate financial=new JdbcTemplate(own);DataSourceTransactionManager manager=new DataSourceTransactionManager(own);TransactionTemplate outer=new TransactionTemplate(manager);
  ProxyFactory f=new ProxyFactory(new PaymentRefundLedger(financial));f.setProxyTargetClass(true);f.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));PaymentRefundLedger authority=(PaymentRefundLedger)f.getProxy();field(channel,"paymentRefundLedger",authority);
  org.springframework.web.client.RestTemplate production=new com.lanf.config.RestTemplateConfig().restTemplate();MockRestServiceServer wire=MockRestServiceServer.bindTo(production).build();field(channel,"restTemplate",production);
  String out=com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo("ORD-1","OWN-CASH");String body=json.writeValueAsString(evidence(out,400,"PROCESSING"));CountDownLatch started=new CountDownLatch(1),accepted=new CountDownLatch(1);AtomicReference<Connection> caller=new AtomicReference<>();AtomicLong callerId=new AtomicLong();
  wire.expect(ExpectedCount.between(0,1),requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds")).andRespond(req->{accepted.countDown();return withSuccess(body,MediaType.APPLICATION_JSON).headers(signedHeader(body)).createResponse(req);});
  ExecutorService executor=Executors.newSingleThreadExecutor();Future<R> run=executor.submit(()->outer.execute(s->{try{financial.queryForList("SELECT id FROM t_order WHERE id=1 FOR UPDATE");financial.update("INSERT INTO t_payment_ledger(id,ledger_no,request_id,shop_id,order_id,order_no,entry_type,channel,amount_fen,status,source,trust_level,original_ledger_id) VALUES(30,'CALLER-CASH','CALLER-CASH',7,1,'ORD-1','REFUND','CASH',-300,'SUCCEEDED','NATIVE','TRUST_HIGH',11)");caller.set(DataSourceUtils.getConnection(own));callerId.set(financial.queryForObject("SELECT CONNECTION_ID()",Long.class));started.countDown();return channel.domesticRefund(orders.getById(1),400,1000,"own caller financial journal","OWN-CASH");}finally{s.setRollbackOnly();}}));
  boolean waitObserved=false,progress=false;try{assertTrue(started.await(10,TimeUnit.SECONDS));long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);while(accepted.getCount()>0&&System.nanoTime()<deadline){Integer waits=db.queryForObject("SELECT COUNT(*) FROM performance_schema.data_lock_waits w JOIN information_schema.innodb_trx b ON b.trx_id=w.BLOCKING_ENGINE_TRANSACTION_ID WHERE b.trx_mysql_thread_id=?",Integer.class,callerId.get());if(waits>0){waitObserved=true;break;}Thread.sleep(20);}progress=accepted.getCount()==0;System.out.println("OWN_CALLER_ROW_LOCK_WITNESS="+(waitObserved?1:0)+" callerConnection="+callerId.get()+" providerBeforeCallerRelease="+progress);
   if(!progress&&caller.get()!=null)caller.get().rollback();R result=run.get(20,TimeUnit.SECONDS);assertFalse(waitObserved,"independent provider budget must not wait on its caller uncommitted cash row");assertTrue(progress,"provider must accept original request before caller journal release");assertEquals(0,result.get("code"));assertEquals(4,count("t_payment_ledger"));assertNotNull(authority.findByOutRefundNo(out));wire.verify();
  }finally{if(!run.isDone()&&caller.get()!=null)try{caller.get().rollback();}catch(Exception ignored){}executor.shutdownNow();}
 }
 org.springframework.http.HttpHeaders signedHeader(String body){try{return signed(body,false);}catch(Exception e){throw new RuntimeException(e);}}
}
