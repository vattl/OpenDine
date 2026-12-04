package com.lanf.payment.service;

import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.service.payment.impl.BillVoidServiceImpl;
import com.lanf.service.payment.BillVoidService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.junit.jupiter.api.*;
import org.springframework.util.ReflectionUtils;
import java.lang.reflect.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.*;

/** Real MySQL step/work-order/request persistence. Only explicit row-zero fault and transport are controlled. */
public class ProviderVoidBindingMySqlTest extends ProviderRefundProtocolMySqlTest {
 static SqlSessionTemplate financial;
 BillVoidService actual;OrderVoidMapper voidMapper;boolean zeroVoid;
 @BeforeAll static void financialSchema() throws Exception {
  db.execute("DROP TABLE t_order_void_step");db.execute("DROP TABLE t_order_void");entityTable(OrderVoid.class,"t_order_void");entityTable(OrderVoidStep.class,"t_order_void_step");
  MybatisSqlSessionFactoryBean f=new MybatisSqlSessionFactoryBean();f.setDataSource(ds);MybatisConfiguration c=new MybatisConfiguration();c.setMapUnderscoreToCamelCase(false);c.addMapper(OrderVoidMapper.class);c.addMapper(OrderVoidStepMapper.class);f.setConfiguration(c);financial=new SqlSessionTemplate(f.getObject());
 }
 BillVoidService fresh(){
  BillVoidServiceImpl raw=new BillVoidServiceImpl();field(raw,"orderService",orders);field(raw,"paymentLedgerService",money);field(raw,"orderVoidMapper",voidMapper);field(raw,"orderVoidStepMapper",financial.getMapper(OrderVoidStepMapper.class));field(raw,"dailyCloseSnapshotMapper",mock(DailyCloseSnapshotMapper.class));
  if(ReflectionUtils.findField(BillVoidServiceImpl.class,"paymentRefundLedger")!=null)field(raw,"paymentRefundLedger",reservations);
  return proxy(raw);
 }
 @BeforeEach void financialSetup(){
  zeroVoid=false;OrderVoidMapper persisted=financial.getMapper(OrderVoidMapper.class);voidMapper=mock(OrderVoidMapper.class,delegatesTo(persisted));
  doAnswer(i->{if(zeroVoid)return db.update("UPDATE t_order_void SET status='MANUAL_INTERVENTION' WHERE id=-987654");return persisted.updateById(i.getArgument(0));}).when(voidMapper).updateById(any());actual=fresh();
 }
 void pending(String key){
  db.update("INSERT INTO t_order_void(id,shop_id,order_id,order_no,void_no,status,refund_amount_fen) VALUES(90,7,1,'ORD-1','VOID-B','PROCESSING',1000)");
  db.update("INSERT INTO t_order_void_step(id,void_id,void_no,step_no,step_type,status,idempotency_key,target_channel,amount_fen,out_refund_no) VALUES(91,90,'VOID-B',1,'WECHAT_REFUND','PROCESSING',?,'wechat',1000,?)",key,"RF-"+key);
 }
 void close(String key){reservations.observeProvider("RF-"+key,evidence("RF-"+key,1000,"CLOSED"),"MCH-7");}
 void fail(BillVoidService service,String key){
  // The current public entry reproduces today's defect; the new explicit-origin contract replaces it after RED.
  try{Method m=service.getClass().getMethod("onProviderRefundFailed",String.class,String.class);m.invoke(service,"RF-"+key,"verified closed");}
  catch(NoSuchMethodException old){service.onPaymentRefundFailed("ORD-1","WECHAT","verified closed");}
  catch(InvocationTargetException ex){if(ex.getCause() instanceof RuntimeException)throw (RuntimeException)ex.getCause();throw new RuntimeException(ex.getCause());}
  catch(ReflectiveOperationException ex){throw new RuntimeException(ex);}
 }
 void unchanged(){assertEquals("PROCESSING",db.queryForObject("SELECT status FROM t_order_void WHERE id=90",String.class));assertEquals("PROCESSING",db.queryForObject("SELECT status FROM t_order_void_step WHERE id=91",String.class));assertEquals(4,count("t_payment_ledger"));}
 @Test void bindingRowZeroVoidWriteRollsBackStepAndRemainsRetryable(){reserve("B",1000);pending("B");close("B");zeroVoid=true;assertThrows(RuntimeException.class,()->fail(actual,"B"),"row-zero final void write must propagate and roll back step");unchanged();assertTrue(reservations.findPending(50).stream().anyMatch(e->"B".equals(e.idempotencyKey)));zeroVoid=false;fail(fresh(),"B");assertEquals("MANUAL_INTERVENTION",db.queryForObject("SELECT status FROM t_order_void WHERE id=90",String.class));assertEquals("FAILED",db.queryForObject("SELECT status FROM t_order_void_step WHERE id=91",String.class));assertTrue(reservations.findPending(50).isEmpty());}
 @Test void bindingSqlExceptionRollsBackStepAndCanRetry(){reserve("B",1000);pending("B");close("B");db.execute("CREATE TRIGGER wi126_fail_void BEFORE UPDATE ON t_order_void FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='controlled final void write failure'");try{assertThrows(RuntimeException.class,()->fail(actual,"B"),"real SQL failure must propagate");unchanged();}finally{db.execute("DROP TRIGGER wi126_fail_void");}fail(fresh(),"B");assertEquals("FAILED",db.queryForObject("SELECT status FROM t_order_void_step WHERE id=91",String.class));}
 @Test void bindingOldClosedAHasNoAuthorityOverNewB(){reserve("A",1000);close("A");reserve("B",1000);pending("B");assertAll(()->assertFalse(reservations.findPending(50).stream().anyMatch(e->"A".equals(e.idempotencyKey)),"old CLOSED A must not join B by shop/order/channel"),()->{fail(actual,"A");unchanged();});close("B");fail(fresh(),"B");assertEquals("MANUAL_INTERVENTION",db.queryForObject("SELECT status FROM t_order_void WHERE id=90",String.class));}
 @Test void bindingUnknownAndAbnormalCannotFailPendingStep(){reserve("B",1000);pending("B");fail(actual,"B");unchanged();reservations.observeProvider("RF-B",evidence("RF-B",1000,"ABNORMAL"),"MCH-7");fail(fresh(),"B");unchanged();assertThrows(RuntimeException.class,()->reserve("C",1));}
 @Test void bindingExactClosedSurvivesOuterRollbackAndFreshServiceRetry(){reserve("B",1000);pending("B");close("B");assertThrows(IllegalStateException.class,()->tx.execute(s->{fail(actual,"B");throw new IllegalStateException("controlled caller rollback");}));unchanged();assertEquals("FAILED",reservations.findByOutRefundNo("RF-B").status);fail(fresh(),"B");fail(fresh(),"B");assertEquals("MANUAL_INTERVENTION",db.queryForObject("SELECT status FROM t_order_void WHERE id=90",String.class));assertEquals("FAILED",db.queryForObject("SELECT status FROM t_order_void_step WHERE id=91",String.class));assertEquals(4,count("t_payment_ledger"));}
 @Test void bindingHistoricalMissingOriginStaysDiscrepancy(){reserve("A",1000);close("A");pending("A");db.update("UPDATE t_order_void_step SET out_refund_no=NULL,idempotency_key=NULL WHERE id=91");fail(actual,"A");unchanged();}
}
