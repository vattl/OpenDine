package com.lanf.service;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.service.impl.*;
import com.lanf.controller.cashier.CashierShiftController;
import com.lanf.service.payment.model.*;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.util.AopTestUtils;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
/** Actual checkout/close/open/refund/report pipeline; old payment and closed session stay immutable. */
public class JointCashShiftOwnershipMySqlTest {
 @Test void manualCashRefundBelongsToCurrentDrawerAndKeepsTaggedMoney(){run("manual");}
 @Test void cashUncheckoutBelongsToCurrentDrawerAndKeepsTaggedMoney(){run("uncheckout");}
 @Test void cashVoidBelongsToCurrentDrawerAndKeepsTaggedMoney(){run("void");}
 private void run(String mode){
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
   DrawerSessionService drawer=ReflectionTestUtils.invokeMethod(JointUncheckoutOriginMySqlTest.class,"drawer",f);
   SqlSessionTemplate sql=(SqlSessionTemplate)ReflectionTestUtils.getField(Proxy.getInvocationHandler(f.userMapper),"sqlSession");for(Class<?> type:new Class<?>[]{ShiftMapper.class,PaymentMapper.class,ShopMapper.class})if(!sql.getConfiguration().hasMapper(type))sql.getConfiguration().addMapper(type);
   ShiftServiceImpl shifts=new ShiftServiceImpl();ReflectionTestUtils.setField(shifts,"baseMapper",sql.getMapper(ShiftMapper.class));ReflectionTestUtils.setField((Object)AopTestUtils.getUltimateTargetObject(drawer),"shiftService",shifts);
   DrawerSession existing=drawer.getActiveSession(1,null,null);if(existing!=null)drawer.closeSession(1,existing.getId(),1,drawer.getCurrentCashBalanceFen(existing.getId()),null,null,null,"SHIFT-PRE-"+f.token);
   ShopServiceImpl shops=new ShopServiceImpl();ReflectionTestUtils.setField(shops,"baseMapper",sql.getMapper(ShopMapper.class));ReflectionTestUtils.setField((Object)AopTestUtils.getUltimateTargetObject(f.cashier),"shopService",shops);
   String currentBusinessDay=com.lanf.util.ShopBusinessWindowResolver.operationalBusinessDay(sql.getMapper(ShopMapper.class).selectById(1)).toString();
   String oldDay=LocalDate.parse(currentBusinessDay).minusDays(1).toString();DrawerSession old=drawer.openSession(1,null,null,1,0,oldDay,"SHIFT-OLD-"+f.token);Shift oldShift=shifts.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<Shift>().eq("drawer_session_id",old.getId()));assertNotNull(oldShift);
   Order o=f.order("SHIFT-CASH",f.user("joint-guest","0.00","0.00").getOpenid());Map<String,Object>b=new LinkedHashMap<>();b.put("order_no",o.getOrder_no());b.put("payment_method","cash");b.put("request_id","SHIFT-P-"+f.token);b.put("drawer_session_id",old.getId());b.put("employee_shift_id",oldShift.getId());b.put("operator_id",1);b.put("terminal_id","POS-01");b.put("business_day",oldDay);assertEquals(0,f.cashier.checkout(1,b).get("code"));
   PaymentLedger paid=f.ledgers.listByOrder(1,o.getOrder_no()).get(0);assertEquals(old.getId(),paid.getDrawer_session_id());assertEquals(2000,drawer.getCurrentCashBalanceFen(old.getId()));
   f.jdbc.update("UPDATE t_payment_ledger SET is_test=1 WHERE id=?",paid.getId());sql.clearCache();drawer.closeSession(1,old.getId(),1,2000,null,null,null,"SHIFT-CLOSE-OLD-"+f.token);
   Map<String,Object> sealed=f.jdbc.queryForMap("SELECT * FROM t_drawer_session WHERE id=?",old.getId());Map<String,Object> original=f.jdbc.queryForMap("SELECT * FROM t_payment_ledger WHERE id=?",paid.getId());List<Map<String,Object>> days=f.jdbc.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id");
   DrawerSession current=drawer.openSession(1,null,null,1,10000,currentBusinessDay,"SHIFT-NEW-"+f.token);Shift currentShift=shifts.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<Shift>().eq("drawer_session_id",current.getId()));assertNotNull(currentShift);assertNotEquals(oldShift.getId(),currentShift.getId());
   int amount="manual".equals(mode)?500:2000;
   if("manual".equals(mode)){Map<String,Object> request=new LinkedHashMap<>();request.put("order_no",o.getOrder_no());request.put("request_id","SHIFT-R-"+f.token);request.put("refund_amount",5);request.put("operator_id",1);assertEquals(0,f.cashier.refundCashComponent(1,request).get("code"));}
   else if("uncheckout".equals(mode))assertEquals(0,f.cashier.unCheckout(1,o.getOrder_no(),true,"actual new shift cash return").get("code"));
   else {ReflectionTestUtils.invokeMethod(new JointLegacyTerminalMySqlTest(),"wireVoids",f);ReflectionTestUtils.setField((Object)AopTestUtils.getUltimateTargetObject(f.billVoids),"drawerSessionService",drawer);assertEquals("COMPLETED",f.billVoids.submitVoid(1,1,BillVoidSubmitRequest.builder().orderNo(o.getOrder_no()).reason("actual new shift cash void").offlineConfirmed(true).build()).getStatus());}
   PaymentLedger refund=f.ledgers.listByOrder(1,o.getOrder_no()).stream().filter(x->x.getAmount_fen()<0).findFirst().get();f.jdbc.update("UPDATE t_payment_ledger SET is_test=1 WHERE id=?",refund.getId());sql.clearCache();
   CashierShiftController controller=new CashierShiftController();ReflectionTestUtils.setField(controller,"paymentLedgerService",f.ledgers);PaymentServiceImpl payments=new PaymentServiceImpl();ReflectionTestUtils.setField(payments,"baseMapper",sql.getMapper(PaymentMapper.class));ReflectionTestUtils.setField(controller,"paymentService",payments);Object[] stats=ReflectionTestUtils.invokeMethod(controller,"shiftStats",currentShift);Object[] oldStats=ReflectionTestUtils.invokeMethod(controller,"shiftStats",oldShift);
   int cash=drawer.getCurrentCashBalanceFen(current.getId());drawer.closeSession(1,current.getId(),1,cash,null,null,null,"SHIFT-CLOSE-NEW-"+f.token);Map<String,Object> report=drawer.getShiftSummaryReport(current.getId());Map<String,Object> oldReport=drawer.getShiftSummaryReport(old.getId());
   assertAll("JOINT_CASH_SHIFT_OWNERSHIP",()->assertEquals(current.getId(),refund.getDrawer_session_id()),()->assertEquals(currentShift.getId(),refund.getEmployee_shift_id()),()->assertEquals("POS-01",refund.getTerminal_id()),()->assertEquals(currentBusinessDay,refund.getBusiness_day()),()->assertEquals(paid.getId(),refund.getOriginal_ledger_id()),()->assertEquals(BigDecimal.valueOf(-amount,2),stats[1]),()->assertEquals(new BigDecimal("20.00"),oldStats[1]),()->assertEquals(10000-amount,cash),()->assertEquals(-amount,((Number)report.get("total_collections_fen")).intValue(),"test labels cannot erase real current refund money"),()->assertEquals(2000,((Number)oldReport.get("total_collections_fen")).intValue(),"test label cannot erase actual old payment money"),()->assertEquals(sealed,f.jdbc.queryForMap("SELECT * FROM t_drawer_session WHERE id=?",old.getId())),()->assertEquals(original,f.jdbc.queryForMap("SELECT * FROM t_payment_ledger WHERE id=?",paid.getId())),()->assertEquals(days,f.jdbc.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id")));
  });}catch(Exception e){throw new RuntimeException(e);}
 }
}
