package com.lanf.service;
import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.entity.Order;
import com.lanf.payment.support.PaymentChannelCatalog;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.dao.DuplicateKeyException;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.session.*;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

public class JointCashTerminalProofMySqlTest {
 @Intercepts(@Signature(type=Executor.class,method="query",args={MappedStatement.class,Object.class,RowBounds.class,ResultHandler.class}))
 static class Trace implements Interceptor {
  final List<String> queries=new ArrayList<>();
  public Object intercept(Invocation call)throws Throwable{MappedStatement m=(MappedStatement)call.getArgs()[0];String sql=m.getBoundSql(call.getArgs()[1]).getSql().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT);if(sql.contains("t_cash_movement")||sql.contains("t_drawer_session"))queries.add(sql);return call.proceed();}
  public Object plugin(Object target){return Plugin.wrap(target,this);}public void setProperties(Properties p){}
 }
 private Order cash(JointMemberWalletPrivacyFixture f){
  DrawerSessionService drawer=ReflectionTestUtils.invokeMethod(JointUncheckoutOriginMySqlTest.class,"drawer",f);DrawerSession session=drawer.openSession(1,null,null,1,0,f.businessDay,"CASH-OPEN-"+f.token);User u=f.user("joint-guest","0.00","0.00");Order o=f.order("CASH-PROOF",u.getOpenid());Map<String,Object>b=new LinkedHashMap<>();b.put("order_no",o.getOrder_no());b.put("payment_method","cash");b.put("request_id","CASH-PAY-"+f.token);b.put("drawer_session_id",session.getId());b.put("operator_id",1);assertEquals(0,f.cashier.checkout(1,b).get("code"));assertEquals(2000,drawer.getCurrentCashBalanceFen(session.getId()));assertEquals(0,f.cashier.unCheckout(1,o.getOrder_no(),true,"actual cash repayment").get("code"));assertEquals(0,drawer.getCurrentCashBalanceFen(session.getId()));assertEquals(1,f.jdbc.queryForObject("SELECT COUNT(*) FROM t_cash_movement WHERE order_no=? AND movement_type='CASH_REFUND'",Integer.class,o.getOrder_no()));return o;
 }
 private void clearCache(JointMemberWalletPrivacyFixture f){SqlSessionTemplate sql=(SqlSessionTemplate)ReflectionTestUtils.getField(Proxy.getInvocationHandler(f.userMapper),"sqlSession");sql.clearCache();}
 private void review(ApiException error,String message){assertNotNull(error,message);assertEquals(409,error.getHttpStatus());assertEquals("UNCHECKOUT_FUNDS_REQUIRES_REVIEW",error.getErrorCode());}
 @Test void actualCashReversalReplayUsesOneOrderBoundedProofLookup() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){
   SqlSessionTemplate sql=(SqlSessionTemplate)ReflectionTestUtils.getField(Proxy.getInvocationHandler(f.userMapper),"sqlSession");Trace trace=new Trace();sql.getConfiguration().addInterceptor(trace);
   f.rollbackOnly(()->{Order o=cash(f);List<Map<String,Object>> before=f.jdbc.queryForList("SELECT * FROM t_cash_movement WHERE order_no=? ORDER BY id",o.getOrder_no());trace.queries.clear();R replay=f.cashier.unCheckout(1,o.getOrder_no(),true,"verified replay");List<String> proof=new ArrayList<>(trace.queries);List<Map<String,Object>> after=f.jdbc.queryForList("SELECT * FROM t_cash_movement WHERE order_no=? ORDER BY id",o.getOrder_no());
    assertAll("JOINT_CASH_BOUNDED_PROOF",()->assertEquals(0,replay.get("code")),()->assertEquals(before,after),()->assertEquals(2,f.ledgers.listByOrder(1,o.getOrder_no()).size()),()->assertEquals(1,proof.size(),"one exact order/ledger lookup replaces all-shop session N+1"),()->assertTrue(proof.size()==1&&proof.get(0).contains("join t_drawer_session")&&proof.get(0).contains("order_no")&&proof.get(0).contains("order_id")&&proof.get(0).contains("payment_ledger_id")&&proof.get(0).contains(" in "),"lookup must bind shop/order/refundledger IDs and session ownership"));
   });
  }
 }
 @Test void missingActualCashMovementCannotBecomeCompletedReplay() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{Order o=cash(f);assertEquals(1,f.jdbc.update("DELETE FROM t_cash_movement WHERE order_no=? AND movement_type='CASH_REFUND'",o.getOrder_no()));clearCache(f);ApiException rejected=null;try{f.cashier.unCheckout(1,o.getOrder_no(),true,"historical missing movement");}catch(ApiException e){rejected=e;}final ApiException error=rejected;assertAll("JOINT_CASH_MISSING_PROOF",()->review(error,"ledger reversal without actual cash movement must require review"),()->assertEquals(0,f.jdbc.queryForObject("SELECT COUNT(*) FROM t_cash_movement WHERE order_no=? AND movement_type='CASH_REFUND'",Integer.class,o.getOrder_no())),()->assertEquals(2,f.ledgers.listByOrder(1,o.getOrder_no()).size()));});}
 }
 @Test void duplicateActualCashMovementCannotBecomeCompletedReplay() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{Order o=cash(f);boolean rejectedByDatabase=false;
   try{f.jdbc.update("INSERT INTO t_cash_movement(movement_no,drawer_session_id,shop_id,movement_type,amount_fen,current_balance_fen,operator_id,occurred_at,created_at,order_id,order_no,payment_ledger_id) SELECT CONCAT(movement_no,'-DUP'),drawer_session_id,shop_id,movement_type,amount_fen,current_balance_fen,operator_id,occurred_at,created_at,order_id,order_no,payment_ledger_id FROM t_cash_movement WHERE order_no=? AND movement_type='CASH_REFUND'",o.getOrder_no());}catch(DuplicateKeyException duplicate){Throwable x=duplicate;while(x!=null&&!(x instanceof java.sql.SQLException))x=x.getCause();if(!(x instanceof java.sql.SQLException)||((java.sql.SQLException)x).getErrorCode()!=1062)throw duplicate;rejectedByDatabase=true;}
   clearCache(f);ApiException rejected=null;R response=null;try{response=f.cashier.unCheckout(1,o.getOrder_no(),true,"historical duplicate movement");}catch(ApiException e){rejected=e;}final boolean dbRefusal=rejectedByDatabase;final ApiException error=rejected;final R result=response;
   assertAll("JOINT_CASH_DUPLICATE_PROOF",()->{if(dbRefusal){assertNull(error);assertNotNull(result);assertEquals(0,result.get("code"));}else review(error,"multiple cash receipts for one reversal must require review");},()->assertEquals(dbRefusal?1:2,f.jdbc.queryForObject("SELECT COUNT(*) FROM t_cash_movement WHERE order_no=? AND movement_type='CASH_REFUND'",Integer.class,o.getOrder_no())),()->assertEquals(2,f.ledgers.listByOrder(1,o.getOrder_no()).size()));
  });}
 }
 private Order alipay(JointMemberWalletPrivacyFixture f){return offline(f,PaymentChannelCatalog.NAME_ALIPAY_QR);}
 private Order offline(JointMemberWalletPrivacyFixture f,String method){f.jdbc.update("UPDATE t_payment_capability SET cashier_alipay_qr_enabled=1,cashier_wechat_qr_enabled=1 WHERE shop_id=1");clearCache(f);Object target=org.springframework.test.util.AopTestUtils.getUltimateTargetObject(f.cashier);com.lanf.payment.service.PaymentCapabilityService capabilities=(com.lanf.payment.service.PaymentCapabilityService)ReflectionTestUtils.getField(target,"paymentCapabilityService");((com.lanf.payment.config.PaymentConfigCache)ReflectionTestUtils.getField(capabilities,"configCache")).invalidateShop(1);assertTrue(capabilities.isCashierPaymentMethodEnabled(1,method),"actual QR capability fixture must be enabled");User u=f.user("joint-guest","0.00","0.00");Order o=f.order("ALI-ORIG",u.getOpenid());Map<String,Object>b=new LinkedHashMap<>();b.put("order_no",o.getOrder_no());b.put("payment_method",method);b.put("request_id","ALI-PAY-"+f.token);String session="QR-SESSION-"+f.token;String channel=PaymentChannelCatalog.NAME_WECHAT_QR.equals(method)?"wechat":"alipay";com.lanf.payment.service.CashierCollectionIntentService intents=(com.lanf.payment.service.CashierCollectionIntentService)ReflectionTestUtils.getField(target,"collectionIntentService");intents.reserve(1,o.getOrder_no(),session,channel,2000);assertEquals(2000,intents.confirm(1,o.getOrder_no(),session,channel,2000),"real manual QR collection confirmation");b.put("collection_session_id",session);R payment=f.cashier.checkout(1,b);assertEquals(0,payment.get("code"),"real supported offline QR checkout control: "+payment.get("msg"));assertEquals(2000L,f.ledgers.listByOrder(1,o.getOrder_no()).stream().mapToLong(PaymentLedger::getAmount_fen).sum());return o;}
 @Test void historicalUnsettledOfflineAlipayCannotHideUnreturnedFunds() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{Order o=alipay(f);f.jdbc.update("UPDATE t_order SET transac_status='unsettled',pay_amount_alipay=0 WHERE id=?",o.getId());ApiException rejected=null;R response=null;try{response=f.cashier.unCheckout(1,o.getOrder_no(),false,"legacy Alipay status");}catch(ApiException e){rejected=e;}final ApiException error=rejected;final R result=response;assertAll("JOINT_OTHER_TERMINAL_TRUST",()->review(error,"nonempty unsupported/unreturned money cannot become code0: "+result),()->assertEquals(1,f.ledgers.listByOrder(1,o.getOrder_no()).size()),()->assertEquals(2000L,f.ledgers.listByOrder(1,o.getOrder_no()).stream().mapToLong(PaymentLedger::getAmount_fen).sum()));});}
 }
 @Test void paidOfflineAlipayZeroProjectionStillRequiresConfirmation() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{Order o=alipay(f);f.jdbc.update("UPDATE t_order SET pay_amount_alipay=0 WHERE id=?",o.getId());R response=null;ApiException rejected=null;try{response=f.cashier.unCheckout(1,o.getOrder_no(),false,"Alipay zero projection");}catch(ApiException e){rejected=e;}final R result=response;final ApiException error=rejected;assertAll("JOINT_OTHER_OFFLINE_CONFIRMATION",()->{assertNotNull(error,"actual offline money must not be reversed through missing projection: "+result);assertEquals(409,error.getHttpStatus());assertEquals("OFFLINE_REFUND_CONFIRMATION_REQUIRED",error.getErrorCode());},()->assertEquals("success",f.orders.selectById(o.getId()).getTransac_status()),()->assertEquals(1,f.ledgers.listByOrder(1,o.getOrder_no()).size()));});}
 }
 @Test void genuineConfirmedWechatAndAlipayQrKeepInitialAndReplayCompatibility() throws Exception {
  for(String method:Arrays.asList(PaymentChannelCatalog.NAME_WECHAT_QR,PaymentChannelCatalog.NAME_ALIPAY_QR)) {
   try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
    Order o=offline(f,method);R refused=null;ApiException domain=null;try{refused=f.cashier.unCheckout(1,o.getOrder_no(),false,"unconfirmed actual QR");}catch(ApiException e){domain=e;}
    if(domain!=null){assertEquals(409,domain.getHttpStatus());assertEquals("OFFLINE_REFUND_CONFIRMATION_REQUIRED",domain.getErrorCode());}else{assertNotNull(refused);assertNotEquals(0,refused.get("code"));assertTrue(refused.get("msg").toString().contains("线下"));}
    assertEquals(1,f.ledgers.listByOrder(1,o.getOrder_no()).size());assertEquals("success",f.orders.selectById(o.getId()).getTransac_status());
    assertEquals(0,f.cashier.unCheckout(1,o.getOrder_no(),true,"confirmed actual QR repayment").get("code"),"JOINT_QR_CONFIRMED_COMPATIBILITY");
    List<Map<String,Object>> before=f.jdbc.queryForList("SELECT * FROM t_payment_ledger WHERE order_no=? ORDER BY id",o.getOrder_no());assertEquals(2,before.size());assertEquals(0L,f.ledgers.listByOrder(1,o.getOrder_no()).stream().mapToLong(PaymentLedger::getAmount_fen).sum());
    assertEquals(0,f.cashier.unCheckout(1,o.getOrder_no(),true,"confirmed QR replay").get("code"),"JOINT_QR_CONFIRMED_COMPATIBILITY");assertEquals(before,f.jdbc.queryForList("SELECT * FROM t_payment_ledger WHERE order_no=? ORDER BY id",o.getOrder_no()));
   });}
  }
 }
 @Test void orphanSuccessfulRefundIsNotAnEmptyNeverPaidOrder() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{User u=f.user("joint-guest","0.00","0.00");Order o=f.order("ORPHAN",u.getOpenid());PaymentLedger row=PaymentLedger.builder().ledger_no("ORPH-L-"+f.token).request_id("ORPH-R-"+f.token).shop_id(1).order_id(o.getId().longValue()).order_no(o.getOrder_no()).entry_type(PaymentLedger.ENTRY_TYPE_REFUND).channel(PaymentLedger.CHANNEL_OTHER).amount_fen(-2000).status(PaymentLedger.STATUS_SUCCEEDED).source(PaymentLedger.SOURCE_NATIVE).trust_level(PaymentLedger.TRUST_HIGH).business_day(f.businessDay).occurred_at(new Date()).build();assertTrue(f.ledgers.save(row));ApiException rejected=null;R response=null;try{response=f.cashier.unCheckout(1,o.getOrder_no(),false,"orphan successful refund");}catch(ApiException e){rejected=e;}final ApiException error=rejected;final R result=response;assertAll("JOINT_ORPHAN_TERMINAL_TRUST",()->review(error,"orphan successful money must not look like empty history: "+result),()->assertEquals(1,f.ledgers.listByOrder(1,o.getOrder_no()).size()),()->assertEquals(-2000L,f.ledgers.listByOrder(1,o.getOrder_no()).stream().mapToLong(PaymentLedger::getAmount_fen).sum()));});}
 }
}
