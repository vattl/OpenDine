package com.lanf.service;
import com.lanf.common.ApiException;
import com.lanf.entity.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.util.AopTestUtils;
import org.mockito.Mockito;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
public class JointManualCashRefundMySqlTest {
 private DrawerSessionService drawer;private DrawerSession session;private int base;
 private void closeActualSession(){if(drawer!=null&&session!=null){DrawerSession current=drawer.getById(session.getId());if(current!=null&&!DrawerSession.STATE_CLOSED.equals(current.getState()))drawer.closeSession(1,current.getId(),1,drawer.getCurrentCashBalanceFen(current.getId()),null,null,null,"MAN-CLOSE-"+current.getId());}}
 private Order checkout(JointMemberWalletPrivacyFixture f){
  drawer=ReflectionTestUtils.invokeMethod(JointUncheckoutOriginMySqlTest.class,"drawer",f);session=drawer.getActiveSession(1,null,null);if(session==null)session=drawer.openSession(1,null,null,1,0,f.businessDay,"MAN-OPEN-"+f.token);assertEquals(1,session.getShop_id());assertEquals("POS-01",session.getTerminal_id());assertEquals("DEFAULT",session.getDrawer_code());base=drawer.getCurrentCashBalanceFen(session.getId());
  Order o=f.order("MAN-CASH",f.user("joint-guest","0.00","0.00").getOpenid());Map<String,Object>b=new LinkedHashMap<>();b.put("order_no",o.getOrder_no());b.put("payment_method","cash");b.put("request_id","MAN-P-"+f.token);b.put("drawer_session_id",session.getId());b.put("operator_id",1);assertEquals(0,f.cashier.checkout(1,b).get("code"));assertEquals(base+2000,drawer.getCurrentCashBalanceFen(session.getId()));return o;
 }
 private Map<String,Object> request(Order o,String key,double amount){Map<String,Object>b=new LinkedHashMap<>();b.put("order_no",o.getOrder_no());b.put("request_id",key);b.put("refund_amount",amount);b.put("operator_id",1);return b;}
 private double amount(JointMemberWalletPrivacyFixture f,Order o,String column){return f.jdbc.queryForObject("SELECT "+column+" FROM t_order WHERE id=?",Double.class,o.getId());}
 @Test void partialManualCashRefundReplayIsOneAtomicDrawerAndLedgerFact() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){try{
   Order o=checkout(f);Map<String,Object>b=request(o,"MAN-R-"+f.token,5);assertEquals(0,f.cashier.refundCashComponent(1,b).get("code"));R replay=f.cashier.refundCashComponent(1,b);
   assertAll("JOINT_MANUAL_CASH_EXACTLY_ONCE",()->assertEquals(0,replay.get("code")),()->assertEquals(5.0,amount(f,o,"refund_amount")),()->assertEquals(15.0,amount(f,o,"pay_amount_cash")),()->assertEquals(1500L,f.ledgers.listByOrder(1,o.getOrder_no()).stream().mapToLong(PaymentLedger::getAmount_fen).sum()),()->assertEquals(1,f.jdbc.queryForObject("SELECT COUNT(*) FROM t_cash_movement WHERE order_no=? AND movement_type='CASH_REFUND'",Integer.class,o.getOrder_no())),()->assertEquals(base+1500,drawer.getCurrentCashBalanceFen(session.getId())));
   Map<String,Object> different=request(o,"MAN-R-"+f.token,6);RuntimeException conflict=null;try{R result=f.cashier.refundCashComponent(1,different);assertNotEquals(0,result.get("code"),"same-key changed amount cannot succeed");}catch(ApiException e){assertEquals(409,e.getHttpStatus());assertEquals("CASH_REFUND_REQUEST_CONFLICT",e.getErrorCode());conflict=e;}catch(IllegalStateException e){assertEquals("退款请求幂等冲突，既有流水与本次事实不一致",e.getMessage());conflict=e;}assertNotNull(conflict,"exact domain conflict required");assertEquals(5.0,amount(f,o,"refund_amount"));
   assertEquals(0,f.cashier.unCheckout(1,o.getOrder_no(),true,"remaining real cash after manual partial").get("code"));assertEquals(base,drawer.getCurrentCashBalanceFen(session.getId()));assertEquals(0L,f.ledgers.listByOrder(1,o.getOrder_no()).stream().mapToLong(PaymentLedger::getAmount_fen).sum());assertEquals(0,f.cashier.unCheckout(1,o.getOrder_no(),true,"actual complete replay").get("code"));
  } finally {closeActualSession();}
  }
 }
 @Test void failedOrderWriteRollsBackManualCashLedgerAndMovementTogether() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){try{
   Order o=checkout(f);Object target=AopTestUtils.getUltimateTargetObject(f.cashier);IOrderService actual=(IOrderService)ReflectionTestUtils.getField(target,"orderService");IOrderService failing=(IOrderService)java.lang.reflect.Proxy.newProxyInstance(IOrderService.class.getClassLoader(),new Class<?>[]{IOrderService.class},(proxy,method,args)->{if("updateById".equals(method.getName())&&args!=null&&args.length==1&&args[0] instanceof Order)throw new IllegalStateException("WI124_TEST_ORDER_FAILURE");try{return method.invoke(actual,args);}catch(java.lang.reflect.InvocationTargetException e){throw e.getCause();}});ReflectionTestUtils.setField(target,"orderService",failing);
   IllegalStateException error=assertThrows(IllegalStateException.class,()->f.cashier.refundCashComponent(1,request(o,"MAN-FAIL-"+f.token,5)));assertEquals("WI124_TEST_ORDER_FAILURE",error.getMessage());ReflectionTestUtils.setField(target,"orderService",actual);
   assertAll("JOINT_MANUAL_CASH_ROLLBACK",()->assertEquals(0.0,amount(f,o,"refund_amount")),()->assertEquals(20.0,amount(f,o,"pay_amount_cash")),()->assertEquals(1,f.ledgers.listByOrder(1,o.getOrder_no()).size()),()->assertEquals(0,f.jdbc.queryForObject("SELECT COUNT(*) FROM t_cash_movement WHERE order_no=? AND movement_type='CASH_REFUND'",Integer.class,o.getOrder_no())),()->assertEquals(base+2000,drawer.getCurrentCashBalanceFen(session.getId())));
  } finally {closeActualSession();}
  }
 }
}
