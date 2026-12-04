package com.lanf.service;

import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.service.payment.BillVoidService;
import com.lanf.service.payment.model.*;
import com.lanf.service.impl.ShopServiceImpl;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit historical state fixtures never manufacture wallet refunds/provider terminal authority. */
public class JointLegacyTerminalMySqlTest {
 private Order paid(JointMemberWalletPrivacyFixture f,User u){
  f.wallet(u.getId(),2,"50.00","10.00");Order o=f.order("LEGACY",u.getOpenid());Map<String,Object> b=new LinkedHashMap<>();b.put("order_no",o.getOrder_no());b.put("payment_method","balance");b.put("openid",u.getOpenid());b.put("request_id","LEG-P-"+f.token);assertEquals(0,f.cashier.checkout(1,b).get("code"));assertEquals(new BigDecimal("40.00"),f.userMapper.selectById(u.getId()).getBalance());assertEquals(2000L,money(f,o));return f.orders.selectById(o.getId());
 }
 private void bareReversal(JointMemberWalletPrivacyFixture f,Order o){assertEquals(2,f.ledgers.recordReversal(o,null,"LEG-REV-"+f.token,f.businessDay,"explicit historical generic reversal fixture").size());assertEquals(0L,money(f,o));f.jdbc.update("UPDATE t_order SET balance_pay_principal=0,balance_pay_gift_wallet=0,pay_amount_balance=0,pay_amount_gift=0 WHERE id=?",o.getId());}
 private long money(JointMemberWalletPrivacyFixture f,Order o){return f.ledgers.listByOrder(1,o.getOrder_no()).stream().mapToLong(PaymentLedger::getAmount_fen).sum();}
 private void refund(JointMemberWalletPrivacyFixture f,Order o){Map<String,Object>b=new LinkedHashMap<>();b.put("refund_amount",20);b.put("request_id","LEG-R-"+f.token);assertEquals(0,f.cashier.refundWalletComponent(o.getOrder_no(),b,1).get("code"));}
 private void safeReview(ApiException error,String message){assertNotNull(error,message);assertEquals(409,error.getHttpStatus());assertTrue(Arrays.asList("WALLET_REFUND_PROVENANCE_REQUIRES_REVIEW","UNCHECKOUT_FUNDS_REQUIRES_REVIEW","VOID_REQUIRES_REVIEW").contains(error.getErrorCode()),"exact financial review reason required");}
 @Test void legacyUnsettledGenericReversalCannotHideUnreturnedWallet() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
   User u=f.user("joint-original","50.00","10.00");Order o=paid(f,u);bareReversal(f,o);f.jdbc.update("UPDATE t_order SET transac_status='unsettled' WHERE id=?",o.getId());ApiException refused=null;R response=null;try{response=f.cashier.unCheckout(1,o.getOrder_no(),false,"legacy replay");}catch(ApiException e){refused=e;}final ApiException error=refused;final R result=response;BigDecimal balance=f.userMapper.selectById(u.getId()).getBalance();int rows=f.ledgers.listByOrder(1,o.getOrder_no()).size();
   assertAll("JOINT_LEGACY_STATUS_TRUST",()->safeReview(error,"alreadyUnChecked cannot conceal missing wallet repayment: "+result),()->assertEquals(new BigDecimal("40.00"),balance),()->assertEquals(4,rows),()->assertEquals(new BigDecimal("33.33"),f.walletPrincipal(u.getId(),2)));
  });}
 }
 @Test void actualRefundThenUnsettledReplayRemainsIdempotent() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
   User u=f.user("joint-original","50.00","10.00");Order o=paid(f,u);refund(f,o);assertEquals(0,f.cashier.unCheckout(1,o.getOrder_no(),false,"actual completed refund").get("code"));int count=f.ledgers.listByOrder(1,o.getOrder_no()).size();assertEquals(0,f.cashier.unCheckout(1,o.getOrder_no(),false,"actual replay").get("code"));assertAll("JOINT_LEGACY_STATUS_POSITIVE",()->assertEquals(new BigDecimal("60.00"),f.userMapper.selectById(u.getId()).getBalance()),()->assertEquals(new BigDecimal("50.00"),f.walletPrincipal(u.getId(),2)),()->assertEquals(new BigDecimal("10.00"),f.walletGift(u.getId(),2)),()->assertEquals(count,f.ledgers.listByOrder(1,o.getOrder_no()).size()));
  });}
 }
 @Test void neverPaidUnsettledOrderRemainsIdempotent() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
   User u=f.user("joint-guest","0.00","0.00");Order o=f.order("LEG-EMPTY",u.getOpenid());assertTrue(f.ledgers.listByOrder(1,o.getOrder_no()).isEmpty());assertEquals(0,f.cashier.unCheckout(1,o.getOrder_no(),false,"never paid").get("code"),"JOINT_LEGACY_STATUS_POSITIVE");assertTrue(f.ledgers.listByOrder(1,o.getOrder_no()).isEmpty());assertEquals("unsettled",f.orders.selectById(o.getId()).getTransac_status());
  });}
 }
 private void wireVoids(JointMemberWalletPrivacyFixture f){
  SqlSessionTemplate sql=(SqlSessionTemplate)ReflectionTestUtils.getField(Proxy.getInvocationHandler(f.userMapper),"sqlSession");for(Class<?> type:new Class<?>[]{ShopMapper.class,DailyCloseSnapshotMapper.class,DailyAdjustmentMapper.class,FinancialAdjustmentMapper.class,com.lanf.receivable.mapper.ReceivableClaimMapper.class})if(!sql.getConfiguration().hasMapper(type))sql.getConfiguration().addMapper(type);
  Object target=AopTestUtils.getUltimateTargetObject(f.billVoids);Object cashier=AopTestUtils.getUltimateTargetObject(f.cashier);ReflectionTestUtils.setField(target,"walletRefundAuthority",ReflectionTestUtils.getField(cashier,"walletRefundAuthority"));ReflectionTestUtils.setField(target,"dailyCloseSnapshotMapper",sql.getMapper(DailyCloseSnapshotMapper.class));ReflectionTestUtils.setField(target,"dailyAdjustmentMapper",sql.getMapper(DailyAdjustmentMapper.class));ReflectionTestUtils.setField(target,"financialAdjustmentMapper",sql.getMapper(FinancialAdjustmentMapper.class));ReflectionTestUtils.setField(target,"receivableClaimMapper",sql.getMapper(com.lanf.receivable.mapper.ReceivableClaimMapper.class));ReflectionTestUtils.setField(target,"userCouponMapper",f.userCoupons);
  ShopServiceImpl shops=new ShopServiceImpl();ReflectionTestUtils.setField(shops,"baseMapper",sql.getMapper(ShopMapper.class));ReflectionTestUtils.setField(target,"shopService",shops);ReflectionTestUtils.setField(target,"collectionIntentService",new com.lanf.payment.service.CashierCollectionIntentService(f.jdbc));
 }
 private BillVoidSubmitRequest request(Order o){return BillVoidSubmitRequest.builder().orderNo(o.getOrder_no()).reason("real legacy terminal contract").offlineConfirmed(false).build();}
 @Test void legacyCompletedVoidCannotConcealUnreturnedWallet() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
   wireVoids(f);User u=f.user("joint-original","50.00","10.00");Order o=paid(f,u);OrderVoid legacy=OrderVoid.builder().order_id(o.getId()).order_no(o.getOrder_no()).shop_id(1).void_no("LEG-V-"+f.token).reason("explicit historical false COMPLETED fixture").status(OrderVoid.STATUS_COMPLETED).refund_amount_fen(2000L).completed_at(new Date()).build();assertEquals(1,f.voidRecords.insert(legacy));
   List<Map<String,Object>> sealed=f.jdbc.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id");ApiException refused=null;BillVoidSubmitResponse result=null;try{result=f.billVoids.submitVoid(1,1,request(o));}catch(ApiException e){refused=e;}final ApiException error=refused;final BillVoidSubmitResponse response=result;BigDecimal balance=f.userMapper.selectById(u.getId()).getBalance();
   assertAll("JOINT_LEGACY_VOID_TRUST",()->safeReview(error,"stored COMPLETED cannot prove actual repayment: "+response),()->assertEquals(new BigDecimal("40.00"),balance),()->assertEquals(2,f.ledgers.listByOrder(1,o.getOrder_no()).size()),()->assertEquals(sealed,f.jdbc.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id")),()->assertEquals(1,f.voidRecords.selectCount(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<OrderVoid>().eq("order_no",o.getOrder_no()))));
  });}
 }
 @Test void genericZeroNetWithoutOldVoidCannotProveRefundedWallet() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
   wireVoids(f);User u=f.user("joint-original","50.00","10.00");Order o=paid(f,u);bareReversal(f,o);Map<?,?> preview=new com.fasterxml.jackson.databind.ObjectMapper().convertValue(f.billVoids.preview(1,1,o.getOrder_no()),Map.class);ApiException refused=null;BillVoidSubmitResponse result=null;try{result=f.billVoids.submitVoid(1,1,request(o));}catch(ApiException e){refused=e;}final ApiException error=refused;final BillVoidSubmitResponse response=result;
   assertAll("JOINT_LEGACY_VOID_ZERO_TRUST",()->assertEquals(Boolean.FALSE,preview.get("canVoid"),"generic zero ledger net cannot make preview safe"),()->safeReview(error,"new submit cannot complete unreturned wallet: "+response),()->assertEquals(new BigDecimal("40.00"),f.userMapper.selectById(u.getId()).getBalance()),()->assertEquals(4,f.ledgers.listByOrder(1,o.getOrder_no()).size()),()->assertEquals(0,f.voidRecords.selectCount(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<OrderVoid>().eq("order_no",o.getOrder_no()))));
  });}
 }
 @Test void actualWalletVoidThenCompletedReplayRemainsIdempotent() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
   wireVoids(f);User u=f.user("joint-original","50.00","10.00");Order o=paid(f,u);BillVoidSubmitResponse first=f.billVoids.submitVoid(1,1,request(o));assertEquals(OrderVoid.STATUS_COMPLETED,first.getStatus(),"JOINT_LEGACY_VOID_POSITIVE");int rows=f.ledgers.listByOrder(1,o.getOrder_no()).size();BillVoidSubmitResponse replay=f.billVoids.submitVoid(1,1,request(o));assertAll("JOINT_LEGACY_VOID_POSITIVE",()->assertEquals(OrderVoid.STATUS_COMPLETED,replay.getStatus()),()->assertEquals(first.getVoidNo(),replay.getVoidNo()),()->assertEquals(rows,f.ledgers.listByOrder(1,o.getOrder_no()).size()),()->assertEquals(new BigDecimal("60.00"),f.userMapper.selectById(u.getId()).getBalance()),()->assertEquals(new BigDecimal("50.00"),f.walletPrincipal(u.getId(),2)),()->assertEquals(new BigDecimal("10.00"),f.walletGift(u.getId(),2)));
  });}
 }
 @Test void neverPaidVoidAndCompletedReplayRemainUsable() throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
   wireVoids(f);User u=f.user("joint-guest","0.00","0.00");Order o=f.order("LEG-EMPTY-V",u.getOpenid());assertTrue(f.ledgers.listByOrder(1,o.getOrder_no()).isEmpty());BillVoidSubmitResponse first=f.billVoids.submitVoid(1,1,request(o));assertEquals(OrderVoid.STATUS_COMPLETED,first.getStatus(),"JOINT_LEGACY_VOID_POSITIVE");BillVoidSubmitResponse replay=f.billVoids.submitVoid(1,1,request(o));assertEquals(first.getVoidNo(),replay.getVoidNo());assertTrue(f.ledgers.listByOrder(1,o.getOrder_no()).isEmpty());
  });}
 }
}
