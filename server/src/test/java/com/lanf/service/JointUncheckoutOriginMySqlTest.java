package com.lanf.service;

import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.payment.service.PaymentRefundLedger;
import com.lanf.service.impl.DrawerSessionServiceImpl;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Actual original money fixture and public callers; no external provider or invented refund authority. */
public class JointUncheckoutOriginMySqlTest {
 @Test void cashZeroProjectionStillRequiresOfflineConfirmation() throws Exception { cash(false); }
 @Test void cashZeroProjectionWithExplicitConfirmationRemainsUsable() throws Exception { cash(true); }
 private void cash(boolean confirmed) throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()) {
   f.rollbackOnly(() -> {
    DrawerSessionService drawer=drawer(f);
    DrawerSession session=drawer.openSession(1,null,null,1,0,f.businessDay,"R08-OPEN-"+f.token);
    Order o=f.order("R08-CASH",f.user("joint-guest","0.00","0.00").getOpenid());
    Map<String,Object> body=new LinkedHashMap<>();body.put("order_no",o.getOrder_no());body.put("payment_method","cash");body.put("request_id","R08-CASH-"+f.token);body.put("drawer_session_id",session.getId());body.put("operator_id",1);
    assertEquals(0,f.cashier.checkout(1,body).get("code"),"real cash checkout positive control");
    assertEquals(2000,drawer.getCurrentCashBalanceFen(session.getId()));
    assertEquals(2000L,sum(f,o,PaymentLedger.ENTRY_TYPE_PAYMENT));
    assertEquals(1,f.jdbc.update("UPDATE t_order SET pay_amount_cash=0 WHERE id=?",o.getId()));
    R response=null;ApiException refused=null;
    try {response=f.cashier.unCheckout(1,o.getOrder_no(),confirmed,"legacy cash projection");}catch(ApiException e){refused=e;}
    String status=f.orders.selectById(o.getId()).getTransac_status();
    long negative=f.ledgers.listByOrder(1,o.getOrder_no()).stream().filter(x->x.getAmount_fen()<0).mapToLong(PaymentLedger::getAmount_fen).sum();
    int cash=drawer.getCurrentCashBalanceFen(session.getId());
    final R result=response;final ApiException error=refused;
    assertAll("JOINT_CASH_PROJECTION_AUTHORITY",
     ()->{if(confirmed){assertNull(error);assertNotNull(result);assertEquals(0,result.get("code"));}else{assertNotNull(error,"unconfirmed actual cash cannot succeed despite zero projection");assertEquals(409,error.getHttpStatus());assertEquals("OFFLINE_REFUND_CONFIRMATION_REQUIRED",error.getErrorCode());}},
     ()->assertEquals(confirmed?"unsettled":"success",status),
     ()->assertEquals(confirmed?-2000L:0L,negative),
     ()->assertEquals(confirmed?0:2000,cash));
   });
  }
 }
 @Test void onlineOriginalCannotBecomeRefundedFromZeroProjection() throws Exception { online(false); }
 @Test void onlineOriginalCannotBecomeOfflineFromMutablePrefix() throws Exception { online(true); }
 private void online(boolean fakeOffline) throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()) {
   f.rollbackOnly(() -> {
    Order o=f.order("R08-WX",f.user("joint-guest","0.00","0.00").getOpenid());String transaction="WX-ORIGINAL-"+f.token;
    // Explicit known-original fixture, not a claimed live provider authentication/receipt.
    PaymentLedger payment=PaymentLedger.builder().ledger_no("R08-L-"+f.token).request_id("R08-P-"+f.token).shop_id(1).order_id(o.getId().longValue()).order_no(o.getOrder_no()).entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).channel(PaymentLedger.CHANNEL_WECHAT).merchant_key("original").mch_id("synthetic-original-mch").amount_fen(2000).status(PaymentLedger.STATUS_SUCCEEDED).source(PaymentLedger.SOURCE_NATIVE).trust_level(PaymentLedger.TRUST_HIGH).provider_transaction_id(transaction).business_day(f.businessDay).occurred_at(new Date()).created_at(new Date()).is_test(0).build();
    assertTrue(f.ledgers.save(payment));
    assertEquals(1,f.jdbc.update("INSERT INTO t_wechat_jsapi_payment_attempt(shop_id,order_id,order_no,out_trade_no,merchant_id,merchant_config_id,merchant_key,merchant_config_version,amount_fen,status,trade_state,transaction_id,payer_openid) VALUES(?,?,?,?,?,1,'original',1,2000,'SUCCESS','SUCCESS',?,?)",1,o.getId(),o.getOrder_no(),"R08T"+f.token.substring(0,28),"1",transaction,o.getOpenid()));
    PaymentRefundLedger authority=new PaymentRefundLedger(f.jdbc);
    assertEquals(payment.getId(),authority.originalPayment(1,o.getOrder_no(),transaction).id,"actual successful attempt/native payment positive control");
    ReflectionTestUtils.setField((Object)AopTestUtils.getUltimateTargetObject(f.cashier),"paymentRefundLedger",authority);
    assertEquals(1,f.jdbc.update("UPDATE t_order SET transac_status='success',payment_method='wechat',pay_amount_wechat=?,transaction_id=? WHERE id=?",fakeOffline?20:0,fakeOffline?"OFFLINE_FALSE":transaction,o.getId()));
    R response=null;ApiException refused=null;
    try {response=f.cashier.unCheckout(1,o.getOrder_no(),true,"contradictory online projection");}catch(ApiException e){refused=e;}
    final R result=response;final ApiException error=refused;
    String status=f.orders.selectById(o.getId()).getTransac_status();List<PaymentLedger> rows=f.ledgers.listByOrder(1,o.getOrder_no());
    assertAll("JOINT_ONLINE_PROJECTION_AUTHORITY",
      ()->assertNotNull(error,"original online money cannot become code0 through zero/fake offline projection: "+result),
      ()->assertEquals(409,error==null?0:error.getHttpStatus()),
      ()->assertEquals("UNCHECKOUT_FUNDS_REQUIRES_REVIEW",error==null?null:error.getErrorCode()),
      ()->assertEquals("success",status),()->assertEquals(1,rows.size(),"no generic reversal may substitute for original online refund"),
      ()->assertEquals(2000L,rows.stream().mapToLong(PaymentLedger::getAmount_fen).sum()));
   });
  }
 }
 @Test void fullyVerifiedWalletRefundWithZeroProjectionRemainsUsable() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()) {
   User u=f.user("joint-original","50.00","10.00");f.wallet(u.getId(),2,"50.00","10.00");Order o=f.order("R08-DONE",u.getOpenid());
   Map<String,Object>b=new LinkedHashMap<>();b.put("order_no",o.getOrder_no());b.put("payment_method","balance");b.put("openid",u.getOpenid());b.put("request_id","R08-P-"+f.token);assertEquals(0,f.cashier.checkout(1,b).get("code"));
   Map<String,Object>q=new LinkedHashMap<>();q.put("refund_amount",20);q.put("request_id","R08-R-"+f.token);assertEquals(0,f.cashier.refundWalletComponent(o.getOrder_no(),q,1).get("code"));
   assertEquals(0.0,f.orders.selectById(o.getId()).getBalance_pay_principal());
   assertEquals(0,f.cashier.unCheckout(1,o.getOrder_no(),false,"actual refund complete").get("code"));
   assertAll("JOINT_VERIFIED_ZERO_USABLE",()->assertEquals(new BigDecimal("60.00"),f.userMapper.selectById(u.getId()).getBalance()),()->assertEquals(new BigDecimal("50.00"),f.walletPrincipal(u.getId(),2)),()->assertEquals(new BigDecimal("10.00"),f.walletGift(u.getId(),2)),()->assertEquals(-2000L,sum(f,o,PaymentLedger.ENTRY_TYPE_REFUND)),()->assertEquals("unsettled",f.orders.selectById(o.getId()).getTransac_status()));
  }
 }
 private static long sum(JointMemberWalletPrivacyFixture f,Order o,String type){return f.ledgers.listByOrder(1,o.getOrder_no()).stream().filter(x->type.equals(x.getEntry_type())).mapToLong(PaymentLedger::getAmount_fen).sum();}
 private static DrawerSessionService drawer(JointMemberWalletPrivacyFixture f) {
  SqlSessionTemplate sql=(SqlSessionTemplate)ReflectionTestUtils.getField(Proxy.getInvocationHandler(f.userMapper),"sqlSession");
  for(Class<?> c:new Class<?>[]{DrawerSessionMapper.class,CashMovementMapper.class})if(!sql.getConfiguration().hasMapper(c))sql.getConfiguration().addMapper(c);
  DrawerSessionServiceImpl raw=new DrawerSessionServiceImpl();ReflectionTestUtils.setField(raw,"baseMapper",sql.getMapper(DrawerSessionMapper.class));ReflectionTestUtils.setField(raw,"cashMovementMapper",sql.getMapper(CashMovementMapper.class));ReflectionTestUtils.setField(raw,"paymentLedgerService",f.ledgers);
  ProxyFactory pf=new ProxyFactory(raw);pf.addAdvice(new TransactionInterceptor(f.transactions,new AnnotationTransactionAttributeSource()));DrawerSessionService service=(DrawerSessionService)pf.getProxy();ReflectionTestUtils.setField((Object)AopTestUtils.getUltimateTargetObject(f.cashier),"drawerSessionService",service);return service;
 }
}
