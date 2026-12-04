package com.lanf.service;
import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.service.payment.model.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
public class JointCashVoidProofMySqlTest {
 private Order cash(JointMemberWalletPrivacyFixture f){
  DrawerSessionService drawer=ReflectionTestUtils.invokeMethod(JointUncheckoutOriginMySqlTest.class,"drawer",f);DrawerSession session=drawer.openSession(1,null,null,1,0,f.businessDay,"V-CASH-OPEN-"+f.token);
  Order o=f.order("V-CASH",f.user("joint-guest","0.00","0.00").getOpenid());Map<String,Object>b=new LinkedHashMap<>();b.put("order_no",o.getOrder_no());b.put("payment_method","cash");b.put("request_id","V-CASH-P-"+f.token);b.put("drawer_session_id",session.getId());b.put("operator_id",1);assertEquals(0,f.cashier.checkout(1,b).get("code"));assertEquals(2000,drawer.getCurrentCashBalanceFen(session.getId()));
  ReflectionTestUtils.invokeMethod(new JointLegacyTerminalMySqlTest(),"wireVoids",f);ReflectionTestUtils.setField((Object)org.springframework.test.util.AopTestUtils.getUltimateTargetObject(f.billVoids),"drawerSessionService",drawer);return f.orders.selectById(o.getId());
 }
 private BillVoidSubmitRequest request(Order o){return BillVoidSubmitRequest.builder().orderNo(o.getOrder_no()).reason("actual cash void proof").offlineConfirmed(true).build();}
 @Test void actualCashVoidAndCompletedReplayBindOriginalPayment() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{Order o=cash(f);BillVoidSubmitResponse first=f.billVoids.submitVoid(1,1,request(o));assertEquals("COMPLETED",first.getStatus());ApiException refused=null;BillVoidSubmitResponse replay=null;try{replay=f.billVoids.submitVoid(1,1,request(o));}catch(ApiException e){refused=e;}final ApiException error=refused;final BillVoidSubmitResponse result=replay;List<PaymentLedger> rows=f.ledgers.listByOrder(1,o.getOrder_no());PaymentLedger paid=rows.stream().filter(x->x.getAmount_fen()>0).findFirst().get();PaymentLedger refund=rows.stream().filter(x->x.getAmount_fen()<0).findFirst().get();
   assertAll("JOINT_CASH_VOID_POSITIVE",()->assertTrue(error==null,"actual full cash void must retain usable idempotence"),()->assertNotNull(result),()->assertEquals(paid.getId(),refund.getOriginal_ledger_id(),"actual refund must bind its original payment"),()->assertEquals(2,rows.size()),()->assertEquals(1,f.jdbc.queryForObject("SELECT COUNT(*) FROM t_cash_movement WHERE order_no=? AND movement_type='CASH_REFUND'",Integer.class,o.getOrder_no())));
  });}
 }
 @Test void bareCashReversalCannotCompleteNewVoidWithoutReturnedCash() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{Order o=cash(f);assertEquals(1,f.ledgers.recordReversal(o,null,"V-CASH-FAKE-"+f.token,f.businessDay,"explicit historical generic reversal").size());Map<?,?> preview=new com.fasterxml.jackson.databind.ObjectMapper().convertValue(f.billVoids.preview(1,1,o.getOrder_no()),Map.class);ApiException refused=null;BillVoidSubmitResponse response=null;try{response=f.billVoids.submitVoid(1,1,request(o));}catch(ApiException e){refused=e;}final ApiException error=refused;final BillVoidSubmitResponse result=response;
   assertAll("JOINT_CASH_VOID_ZERO_TRUST",()->assertEquals(Boolean.FALSE,preview.get("canVoid")),()->{assertNotNull(error,"generic zero net cannot prove actual cash returned: "+result);assertEquals(409,error.getHttpStatus());assertTrue(Arrays.asList("VOID_REQUIRES_REVIEW","UNCHECKOUT_FUNDS_REQUIRES_REVIEW").contains(error.getErrorCode()));},()->assertEquals(0,f.jdbc.queryForObject("SELECT COUNT(*) FROM t_cash_movement WHERE order_no=? AND movement_type='CASH_REFUND'",Integer.class,o.getOrder_no())),()->assertEquals(0,f.voidRecords.selectCount(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<OrderVoid>().eq("order_no",o.getOrder_no()))));
  });}
 }
}
