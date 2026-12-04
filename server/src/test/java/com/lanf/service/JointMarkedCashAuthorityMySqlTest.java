package com.lanf.service;

import com.lanf.dto.TestDataOperationRequest;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.service.impl.TestDataIsolationServiceImpl;
import com.lanf.service.payment.model.BillVoidSubmitRequest;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Actual marking and physical cash, not ledger-only test-label seeding. */
public class JointMarkedCashAuthorityMySqlTest {
 @Test void markedPartialRefundAndInterveningCashStayInClosedAuthority(){scenario("manual");}
 @Test void markedCashUncheckoutReturnsActualMoney(){scenario("uncheckout");}
 @Test void markedCashVoidReturnsActualMoney(){scenario("void");}
 private void scenario(String mode){
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
   DrawerSessionService drawer=ReflectionTestUtils.invokeMethod(JointUncheckoutOriginMySqlTest.class,"drawer",f);
   SqlSessionTemplate sql=(SqlSessionTemplate)ReflectionTestUtils.getField(Proxy.getInvocationHandler(f.userMapper),"sqlSession");
   if(!sql.getConfiguration().hasMapper(TestDataIsolationLogMapper.class))sql.getConfiguration().addMapper(TestDataIsolationLogMapper.class);
   TestDataIsolationServiceImpl raw=new TestDataIsolationServiceImpl();
   ReflectionTestUtils.setField(raw,"orderMapper",f.orders);ReflectionTestUtils.setField(raw,"paymentLedgerMapper",sql.getMapper(PaymentLedgerMapper.class));ReflectionTestUtils.setField(raw,"cashMovementMapper",sql.getMapper(CashMovementMapper.class));ReflectionTestUtils.setField(raw,"isolationLogMapper",sql.getMapper(TestDataIsolationLogMapper.class));
   ProxyFactory factory=new ProxyFactory(raw);factory.addAdvice(new TransactionInterceptor(f.transactions,new AnnotationTransactionAttributeSource()));ITestDataIsolationService marks=(ITestDataIsolationService)factory.getProxy();
   DrawerSession session=drawer.openSession(1,null,null,1,10000,f.businessDay,"MARK-OPEN-"+f.token);
   Order order=f.order("MARK-CASH",f.user("marked-guest","0.00","0.00").getOpenid());Map<String,Object> pay=new LinkedHashMap<>();pay.put("order_no",order.getOrder_no());pay.put("payment_method","cash");pay.put("request_id","MARK-P-"+f.token);pay.put("drawer_session_id",session.getId());pay.put("operator_id",1);
   assertEquals(0,f.cashier.checkout(1,pay).get("code"));assertEquals(12000,drawer.getCurrentCashBalanceFen(session.getId()));
   TestDataOperationRequest mark=TestDataOperationRequest.builder().orderId(order.getId().longValue()).targetIsTest(1).build();marks.markSingleOrder(1,mark,1,"trusted handler");sql.clearCache();
   assertEquals(1,f.jdbc.queryForObject("SELECT COUNT(*) FROM t_cash_movement WHERE order_id=? AND is_test=1",Integer.class,order.getId()));assertEquals(1,f.jdbc.queryForObject("SELECT COUNT(*) FROM t_payment_ledger WHERE order_id=? AND is_test=1",Integer.class,order.getId()));
   int markedBalance=drawer.getCurrentCashBalanceFen(session.getId()),markedExpected=drawer.calculateExpectedCashFen(session.getId()),markedEvents=drawer.listMovements(session.getId()).size();
   Map<String,Object> refund=new LinkedHashMap<>();refund.put("order_no",order.getOrder_no());refund.put("request_id","MARK-R-"+f.token);refund.put("refund_amount",5);refund.put("operator_id",1);
   int amount="manual".equals(mode)?500:2000;
   if("manual".equals(mode)){assertEquals(0,f.cashier.refundCashComponent(1,refund).get("code"));assertEquals(0,f.cashier.refundCashComponent(1,refund).get("code"));}
   else if("uncheckout".equals(mode))assertEquals(0,f.cashier.unCheckout(1,order.getOrder_no(),true,"actual marked cash return").get("code"));
   else {ReflectionTestUtils.invokeMethod(new JointLegacyTerminalMySqlTest(),"wireVoids",f);ReflectionTestUtils.setField((Object)AopTestUtils.getUltimateTargetObject(f.billVoids),"drawerSessionService",drawer);assertEquals("COMPLETED",f.billVoids.submitVoid(1,1,BillVoidSubmitRequest.builder().orderNo(order.getOrder_no()).reason("actual marked cash void").offlineConfirmed(true).build()).getStatus());}
   int refundRunning=f.jdbc.queryForObject("SELECT current_balance_fen FROM t_cash_movement WHERE order_id=? AND movement_type='CASH_REFUND'",Integer.class,order.getId());
   marks.markSingleOrder(1,mark,1,"trusted handler");sql.clearCache();
   drawer.recordManualMovement(1,session.getId(),CashMovement.TYPE_CASH_IN,200,"FLOAT_ADD","actual cash in",1,null,"MARK-IN-"+f.token);
   mark.setTargetIsTest(0);marks.markSingleOrder(1,mark,1,"trusted handler");mark.setTargetIsTest(1);marks.markSingleOrder(1,mark,1,"trusted handler");sql.clearCache();
   int physical=12000-amount+200;int balance=drawer.getCurrentCashBalanceFen(session.getId()),expected=drawer.calculateExpectedCashFen(session.getId());
   DrawerSession closed=drawer.closeSession(1,session.getId(),1,physical,"PHYSICAL_COUNT","actual counted cash",1,"MARK-CLOSE-"+f.token);
   Map<String,Object> sealed=f.jdbc.queryForMap("SELECT * FROM t_drawer_session WHERE id=?",session.getId());List<Map<String,Object>> days=f.jdbc.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id");Map<String,Object> report=drawer.getShiftSummaryReport(session.getId());
   if("manual".equals(mode))assertEquals(0,f.cashier.refundCashComponent(1,refund).get("code"));else if("uncheckout".equals(mode))assertEquals(0,f.cashier.unCheckout(1,order.getOrder_no(),true,"replay").get("code"));else assertEquals("COMPLETED",f.billVoids.submitVoid(1,1,BillVoidSubmitRequest.builder().orderNo(order.getOrder_no()).reason("replay").offlineConfirmed(true).build()).getStatus());
   Map<String,Object> cash=(Map<String,Object>)report.get("cash_summary");
   assertAll("JOINT_MARKED_CASH_AUTHORITY",()->assertEquals(12000,markedBalance),()->assertEquals(12000,markedExpected),()->assertEquals(2,markedEvents),()->assertEquals(12000-amount,refundRunning),()->assertEquals(physical,balance),()->assertEquals(physical,expected),()->assertEquals(physical,closed.getExpected_cash_fen()),()->assertEquals(0,closed.getVariance_fen()),()->assertEquals(5,drawer.listMovements(session.getId()).size(),"opening, sale, refund, cash-in and actual close COUNT remain visible"),()->assertEquals(physical,((Number)cash.get("expected_cash_fen")).intValue()),()->assertEquals(physical,((Number)cash.get("counted_cash_fen")).intValue()),()->assertEquals(2000-amount,((Number)report.get("total_collections_fen")).intValue()),()->assertEquals(sealed,f.jdbc.queryForMap("SELECT * FROM t_drawer_session WHERE id=?",session.getId())),()->assertEquals(days,f.jdbc.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id")),()->assertEquals(1,f.jdbc.queryForObject("SELECT COUNT(*) FROM t_cash_movement WHERE order_id=? AND movement_type='CASH_REFUND'",Integer.class,order.getId())));
  });}catch(Exception e){throw new RuntimeException(e);}
 }
}
