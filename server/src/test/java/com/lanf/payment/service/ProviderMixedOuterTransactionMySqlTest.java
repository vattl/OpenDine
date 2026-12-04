package com.lanf.payment.service;
import com.lanf.entity.*;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.*;
import java.sql.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
/** Actual caller order/cash locks, dedicated real JDBC transaction manager; only provider wire is controlled. */
public class ProviderMixedOuterTransactionMySqlTest extends ProviderVoidBindingMySqlTest {
 @Test void mixedCallerCashJournalMustNotBlockIndependentProviderReservation() throws Exception {
  String url=System.getenv("WI126_MYSQL_URL").replace("/wi126_synthetic?","/wi126_protocol?");
  DriverManagerDataSource owned=new DriverManagerDataSource(url,"root",""){@Override public Connection getConnection() throws SQLException {Connection c=super.getConnection();try(Statement s=c.createStatement()){s.execute("SET SESSION innodb_lock_wait_timeout=2");}return c;}};
  JdbcTemplate financial=new JdbcTemplate(owned);DataSourceTransactionManager manager=new DataSourceTransactionManager(owned);ProxyFactory pf=new ProxyFactory(new PaymentRefundLedger(financial));pf.setProxyTargetClass(true);pf.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));PaymentRefundLedger isolated=(PaymentRefundLedger)pf.getProxy();field(channel,"paymentRefundLedger",isolated);
  org.springframework.web.client.RestTemplate production=new com.lanf.config.RestTemplateConfig().restTemplate();MockRestServiceServer wire=MockRestServiceServer.bindTo(production).build();field(channel,"restTemplate",production);AtomicInteger accepted=new AtomicInteger();String out=com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo("ORD-1","MIXED-OUTER");String body=json.writeValueAsString(evidence(out,400,"PROCESSING"));wire.expect(ExpectedCount.between(0,1),requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds")).andRespond(req->{accepted.incrementAndGet();return withSuccess(body,MediaType.APPLICATION_JSON).headers(signedHeaders(body)).createResponse(req);});
  new TransactionTemplate(manager).execute(s->{try{financial.queryForList("SELECT id FROM t_order WHERE id=1 FOR UPDATE");financial.update("INSERT INTO t_payment_ledger(id,ledger_no,request_id,shop_id,order_id,order_no,entry_type,channel,amount_fen,status,source,trust_level,original_ledger_id) VALUES(30,'OUTER-CASH','OUTER-CASH',7,1,'ORD-1','REFUND','CASH',-300,'SUCCEEDED','NATIVE','TRUST_HIGH',11)");R result=channel.domesticRefund(orders.getById(1),400,1000,"real outer cash journal test","MIXED-OUTER");assertEquals(0,result.get("code"),"provider reservation/transport must not wait for its caller cash journal");assertEquals(1,accepted.get(),"provider transport must progress before caller commit, not silently become a lock-timeout pending request");return null;}finally{s.setRollbackOnly();}});
  assertEquals(4,count("t_payment_ledger"));assertNotNull(isolated.findByOutRefundNo(out));wire.verify();
 }
 org.springframework.http.HttpHeaders signedHeaders(String body){try{return signed(body,false);}catch(Exception e){throw new RuntimeException(e);}}
}
