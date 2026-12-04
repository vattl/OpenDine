package com.lanf.service;
import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.mapper.ShopMapper;
import com.lanf.service.impl.ShopServiceImpl;
import com.lanf.util.ShopBusinessWindowResolver;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.util.AopTestUtils;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
public class JointCashOperationalDayMySqlTest {
 private DrawerSessionService drawer;private DrawerSession session;private SqlSessionTemplate sql;
 private String setup(JointMemberWalletPrivacyFixture f,boolean beforeCutoff){
  drawer=ReflectionTestUtils.invokeMethod(JointUncheckoutOriginMySqlTest.class,"drawer",f);sql=(SqlSessionTemplate)ReflectionTestUtils.getField(Proxy.getInvocationHandler(f.userMapper),"sqlSession");if(!sql.getConfiguration().hasMapper(ShopMapper.class))sql.getConfiguration().addMapper(ShopMapper.class);
  if(beforeCutoff)f.jdbc.update("UPDATE t_shop SET settle_time='23:59' WHERE id=1");
  ShopServiceImpl shops=new ShopServiceImpl();ReflectionTestUtils.setField(shops,"baseMapper",sql.getMapper(ShopMapper.class));ReflectionTestUtils.setField((Object)AopTestUtils.getUltimateTargetObject(f.cashier),"shopService",shops);
  String day=ShopBusinessWindowResolver.operationalBusinessDay(shops.getById(1)).toString();
  DrawerSession existing=drawer.getActiveSession(1,null,null);if(existing!=null)drawer.closeSession(1,existing.getId(),1,drawer.getCurrentCashBalanceFen(existing.getId()),null,null,null,"OP-PRE-"+f.token);return day;
 }
 private Order checkout(JointMemberWalletPrivacyFixture f,String drawerDay,String paymentDay){
  session=drawer.openSession(1,null,null,1,0,drawerDay,"OP-OPEN-"+f.token);Order o=f.order("OP-CASH",f.user("joint-guest","0.00","0.00").getOpenid());Map<String,Object>b=new LinkedHashMap<>();b.put("order_no",o.getOrder_no());b.put("payment_method","cash");b.put("request_id","OP-P-"+f.token);b.put("drawer_session_id",session.getId());b.put("operator_id",1);b.put("business_day",paymentDay);assertEquals(0,f.cashier.checkout(1,b).get("code"));return o;
 }
 @Test void staleOpenDrawerCannotBackdateCurrentManualRefund() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
   String trusted=setup(f,false);String old=LocalDate.parse(trusted).minusDays(1).toString();Order o=checkout(f,old,trusted);List<Map<String,Object>> sealed=f.jdbc.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id");Map<String,Object> paid=f.jdbc.queryForMap("SELECT * FROM t_payment_ledger WHERE order_no=?",o.getOrder_no());Map<String,Object>b=new LinkedHashMap<>();b.put("order_no",o.getOrder_no());b.put("request_id","OP-R-"+f.token);b.put("refund_amount",5);R response=null;ApiException refused=null;try{response=f.cashier.refundCashComponent(1,b);}catch(ApiException e){refused=e;}final R result=response;final ApiException error=refused;
   assertAll("JOINT_CASH_OPERATIONAL_DAY_TRUST",()->{if(error!=null){assertEquals(409,error.getHttpStatus());assertEquals("CASH_REFUND_BUSINESS_DAY_REQUIRES_REVIEW",error.getErrorCode());assertEquals(1,f.ledgers.listByOrder(1,o.getOrder_no()).size());assertEquals(2000,drawer.getCurrentCashBalanceFen(session.getId()));assertEquals(0.0,f.jdbc.queryForObject("SELECT refund_amount FROM t_order WHERE id=?",Double.class,o.getId()));}else{assertNotNull(result);assertEquals(0,result.get("code"));PaymentLedger refund=f.ledgers.listByOrder(1,o.getOrder_no()).stream().filter(x->x.getAmount_fen()<0).findFirst().get();assertEquals(trusted,refund.getBusiness_day(),"drawer opening date cannot override trusted current refund business day");assertEquals(1500,drawer.getCurrentCashBalanceFen(session.getId()));}},()->assertEquals(sealed,f.jdbc.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id")),()->assertEquals(paid,f.jdbc.queryForMap("SELECT * FROM t_payment_ledger WHERE id=?",paid.get("id"))));
  });}
 }
 @Test void currentOperationalDayBeforeCutoffKeepsCashUncheckoutUsable() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
   String day=setup(f,true);assertNotEquals(LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString(),day,"fixture runs before actual configured23:59 cutoff; operational day differs from calendar");Order o=checkout(f,day,day);R response=f.cashier.unCheckout(1,o.getOrder_no(),true,"actual operational day before cutoff");PaymentLedger refund=f.ledgers.listByOrder(1,o.getOrder_no()).stream().filter(x->x.getAmount_fen()<0).findFirst().get();assertAll("JOINT_CASH_OPERATIONAL_DAY_POSITIVE",()->assertEquals(0,response.get("code")),()->assertEquals(day,refund.getBusiness_day()),()->assertEquals(0,drawer.getCurrentCashBalanceFen(session.getId())),()->assertEquals("unsettled",f.orders.selectById(o.getId()).getTransac_status()));
  });}
 }
}
