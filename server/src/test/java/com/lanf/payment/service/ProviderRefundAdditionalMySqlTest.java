package com.lanf.payment.service;
import com.lanf.entity.*;
import com.lanf.entity.Order;
import com.lanf.service.*;
import com.lanf.mapper.DailyCloseSnapshotMapper;
import com.lanf.schedule.WechatRefundQueryScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/** Additional real-store callers, races and restart checks. Parent's frozen metadata native remains unchanged. */
public class ProviderRefundAdditionalMySqlTest extends ProviderRefundProtocolMySqlTest {
 @Test void verifiedCallbackQueryRaceAppliesMoneyExactlyOnce() throws Exception {
  reserve("race",400);Map<String,Object> query=evidence("RF-race",400,"SUCCESS"),notify=new HashMap<>(query);notify.remove("status");notify.put("refund_status","SUCCESS");notify.put("mchid","MCH-7");
  ExecutorService es=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);try{Future<Boolean>a=es.submit(()->{start.await();return settlement.settleProvider(query,"MCH-7","compensate");}),b=es.submit(()->{start.await();return settlement.settleNotification(notify);});start.countDown();assertNotEquals(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS));assertEquals(5,count("t_payment_ledger"));assertEquals(new BigDecimal("6.00"),db.queryForObject("SELECT pay_amount_wechat FROM t_order",BigDecimal.class));}finally{es.shutdownNow();}
 }
 @Test void confirmedMismatchNeverTruncatesOrMarksZeroSuccess(){reserve("over",400);db.update("UPDATE t_order SET pay_amount_wechat=3 WHERE id=1");assertThrows(RuntimeException.class,()->settlement.settleProvider(evidence("RF-over",400,"SUCCESS"),"MCH-7","test"));assertEquals("REQUESTED",reservations.findByIdempotencyKey(7,"over").status);assertEquals(4,count("t_payment_ledger"));assertEquals(new BigDecimal("0.00"),db.queryForObject("SELECT refund_amount FROM t_order",BigDecimal.class));}
 @Test void immutableOriginalProofMissingOrMismatchingRejectsBeforeProvider(){db.update("UPDATE t_wechat_jsapi_payment_attempt SET merchant_config_version=99 WHERE id=1");R result=channel.domesticRefund(orders.getById(1),400,1000,"test","invalid");assertNotEquals(0,result.get("code"));assertEquals(0,count("t_payment_refund_request"));remote.verify();db.update("UPDATE t_wechat_jsapi_payment_attempt SET merchant_config_version=2,amount_fen=999 WHERE id=1");assertThrows(RuntimeException.class,()->reserve("wrong",400));assertEquals(0,count("t_payment_refund_request"));}
 @Test void uncheckoutStaysNonzeroPendingStableAndRetryReversesOnlyCash() throws Exception {
  db.update("DELETE FROM t_payment_ledger WHERE id IN (12,13)");db.update("UPDATE t_order SET pay_amount_balance=0,pay_amount_gift=0,sett_amount=13 WHERE id=1");
  CashierCheckoutService cashier=new CashierCheckoutService();field(cashier,"orderService",orders);field(cashier,"paymentLedgerService",money);field(cashier,"wechatJsapiChannel",channel);field(cashier,"paymentRefundLedger",reservations);ProviderUncheckoutFixture.install(cashier);CashierCheckoutService entry=proxy(cashier);
  String key=com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo("ORD-1","UNCHECKOUT_TX-1"),out=com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo("ORD-1",key);String processing=json.writeValueAsString(evidence(out,1000,"PROCESSING"));
  for(int i=0;i<2;i++)remote.expect(requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds")).andRespond(withSuccess(processing,MediaType.APPLICATION_JSON).headers(signed(processing,false)));
  assertEquals(40913,entry.unCheckout(7,"ORD-1",true,"test").get("code"));assertEquals(40913,entry.unCheckout(7,"ORD-1",true,"test").get("code"));assertEquals(1,count("t_payment_refund_request"));assertEquals("success",orders.getById(1).getTransac_status());assertEquals(2,count("t_payment_ledger"));remote.verify();remote.reset();
  settlement.settleProvider(evidence(out,1000,"SUCCESS"),"MCH-7","test");assertEquals(0,entry.unCheckout(7,"ORD-1",true,"test").get("code"));assertEquals("unsettled",orders.getById(1).getTransac_status());assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_payment_ledger WHERE entry_type='REVERSAL' AND channel='CASH' AND amount_fen=-300",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_payment_ledger WHERE entry_type='REVERSAL' AND channel='WECHAT'",Integer.class));remote.verify();
 }
 @Test void sealedDayStillRefusesUncheckoutBeforeProvider(){CashierCheckoutService cashier=new CashierCheckoutService();field(cashier,"orderService",orders);field(cashier,"paymentLedgerService",money);field(cashier,"wechatJsapiChannel",channel);IShopService shops=mock(IShopService.class);Shop shop=new Shop();shop.setId(7);when(shops.getById(7)).thenReturn(shop);field(cashier,"shopService",shops);DailyCloseSnapshotMapper closes=mock(DailyCloseSnapshotMapper.class);when(closes.selectCount(any())).thenReturn(1);field(cashier,"dailyCloseSnapshotMapper",closes);db.update("UPDATE t_order SET pay_time='2026-11-15 12:00:00' WHERE id=1");assertEquals(40936,proxy(cashier).unCheckout(7,"ORD-1",true,"test").get("code"));assertEquals(0,count("t_payment_refund_request"));assertEquals(4,count("t_payment_ledger"));remote.verify();}
 @Test void historicalSuccessFinancialFinalizationRemainsVisible(){reserve("old",400);settlement.settleProvider(evidence("RF-old",400,"SUCCESS"),"MCH-7","test");db.execute("ALTER TABLE t_order_void_step ADD idempotency_key VARCHAR(64),ADD out_refund_no VARCHAR(64),ADD target_channel VARCHAR(32),ADD amount_fen BIGINT");db.update("INSERT INTO t_order_void VALUES(1,7,'ORD-1','PROCESSING')");db.update("INSERT INTO t_order_void_step(id,void_id,step_type,status,idempotency_key,out_refund_no,target_channel,amount_fen) VALUES(1,1,'WECHAT_REFUND','PROCESSING','old','RF-old','wechat',400)");assertEquals(1,reservations.findPending(50).size());reset(voids);settlement.settleProvider(evidence("RF-old",400,"SUCCESS"),"MCH-7","compensate");verify(voids).onPaymentRefundSettled("ORD-1",PaymentLedger.CHANNEL_WECHAT,400);assertEquals(5,count("t_payment_ledger"));}
 @Test void failedMoneyLedgerInsertRollsBackThenRetry(){reserve("sql",400);db.execute("CREATE TRIGGER wi126_fail_refund BEFORE INSERT ON t_payment_ledger FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='controlled ledger insert failure'");try{assertThrows(RuntimeException.class,()->settlement.settleProvider(evidence("RF-sql",400,"SUCCESS"),"MCH-7","test"));assertEquals(4,count("t_payment_ledger"));assertEquals("REQUESTED",reservations.findByIdempotencyKey(7,"sql").status);}finally{db.execute("DROP TRIGGER wi126_fail_refund");}assertTrue(settlement.settleProvider(evidence("RF-sql",400,"SUCCESS"),"MCH-7","test"));}
 @Test void durableRequestRecoversInActualFreshJvm() throws Exception {
  tx.execute(s->{db.queryForList("SELECT id FROM t_order WHERE id=1 FOR UPDATE");reserve("process",400);s.setRollbackOnly();return null;});
  java.nio.file.Path log=java.nio.file.Paths.get("target/wi126-fresh-jvm-recovery.log").toAbsolutePath();
  String javaExecutable=java.nio.file.Paths.get(System.getProperty("java.home"),"bin","java.exe").toString();
  String classpath=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
  Process child=new ProcessBuilder(javaExecutable,"-cp",classpath,"com.lanf.payment.service.ProviderRefundRestartProbe").redirectErrorStream(true).redirectOutput(log.toFile()).start();
  assertTrue(child.waitFor(60,TimeUnit.SECONDS),"fresh owned JVM recovery must finish within bound");assertEquals(0,child.exitValue(),new String(java.nio.file.Files.readAllBytes(log),java.nio.charset.StandardCharsets.UTF_8));
  assertEquals("SUCCESS",reservations.findByIdempotencyKey(7,"process").status);assertEquals(5,count("t_payment_ledger"));
 }
 @Test void invalidMoneyAndOwnershipFailBeforeReservationOrTransport(){
  for(Object value:new Object[]{Double.NaN,Double.POSITIVE_INFINITY,new BigDecimal("1.1"),Long.MAX_VALUE})assertThrows(RuntimeException.class,()->PaymentRefundLedger.exactFen(value));
  for(int amount:new int[]{0,-1,Integer.MAX_VALUE})assertThrows(RuntimeException.class,()->reserve("invalid"+amount,amount));
  assertThrows(RuntimeException.class,()->reservations.reserve(8,"ORD-1","wrong-shop","RF-wrong",1,9L,2,"TX-1","MCH-7"));
  Order wrong=orders.getById(1);wrong.setId(99);assertNotEquals(0,channel.domesticRefund(wrong,1,1000,"test","ownership").get("code"));assertEquals(0,count("t_payment_refund_request"));remote.verify();
 }
 @Test void unverifiedQueryResponseCannotFinalizeOrRelease() throws Exception {
  for(String kind:new String[]{"missing","wrongSerial","stale","tampered","empty","malformed"}){
   remote.reset();PaymentRefundLedger.Entry e=reserve("query"+kind,1);String body=json.writeValueAsString(evidence(e.outRefundNo,1,"SUCCESS"));org.springframework.http.HttpHeaders h=signed(body,kind.equals("stale"));if(kind.equals("wrongSerial"))h.set("Wechatpay-Serial","WRONG");
   remote.expect(requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds/"+e.outRefundNo)).andRespond(withSuccess(kind.equals("empty")?"":kind.equals("malformed")?"{":kind.equals("tampered")?body+" ":body,MediaType.APPLICATION_JSON).headers(kind.equals("missing")?new org.springframework.http.HttpHeaders():h));
   assertNotEquals(0,channel.queryDomesticRefund(e).get("code"),kind);assertEquals("REQUESTED",reservations.findByIdempotencyKey(7,e.idempotencyKey).status);assertEquals(4,count("t_payment_ledger"));remote.verify();
  }
 }
 @Test void legitimatePremergePendingLateSuccessStillCreditsCanonicalExactlyOnce() throws Exception {
  Long pending=recharge.createPendingWechat(1,"original","RCH126LATE",7,new BigDecimal("10"),new BigDecimal("2"));
  db.update("UPDATE t_user SET merged_into_user_id=2 WHERE id=1");
  db.execute("DROP TABLE IF EXISTS t_shop_member_wallet");entityTable(com.lanf.entity.ShopMemberWallet.class,"t_shop_member_wallet");db.execute("ALTER TABLE t_shop_member_wallet ADD UNIQUE(user_id,shop_id)");
  if(!ss.getConfiguration().hasMapper(com.lanf.mapper.ShopMemberWalletMapper.class))ss.getConfiguration().addMapper(com.lanf.mapper.ShopMemberWalletMapper.class);
  org.mybatis.spring.SqlSessionTemplate session=ss;com.lanf.service.support.MemberAssetCoordinator coordinator=new com.lanf.service.support.MemberAssetCoordinator(tm);
  com.lanf.service.impl.IUserServiceImpl users=new com.lanf.service.impl.IUserServiceImpl();field(users,"baseMapper",session.getMapper(com.lanf.mapper.UserMapper.class));field(users,"assetCoordinator",coordinator);
  com.lanf.service.impl.ShopMemberWalletServiceImpl wallet=new com.lanf.service.impl.ShopMemberWalletServiceImpl();field(wallet,"baseMapper",session.getMapper(com.lanf.mapper.ShopMemberWalletMapper.class));field(wallet,"userMapper",session.getMapper(com.lanf.mapper.UserMapper.class));field(wallet,"assetCoordinator",coordinator);field(wallet,"userService",users);
  field(recharge,"userService",users);field(recharge,"shopMemberWalletService",wallet);field(recharge,"shopMemberWalletMapper",session.getMapper(com.lanf.mapper.ShopMemberWalletMapper.class));
  com.lanf.payment.channel.wechat.WechatMerchantKeyStore.ResolvedMerchant m=new com.lanf.payment.channel.wechat.WechatMerchantKeyStore.ResolvedMerchant();m.dbShopId=7;m.mchId="MCH-7";m.appId="SYNTHETIC_APP";when(keyStore.resolveForPay(7,"1",null)).thenReturn(m);field(recharge,"merchantKeyStore",keyStore);
  Map<String,Object> payment=new HashMap<>();payment.put("trade_state","SUCCESS");payment.put("out_trade_no","RCH126LATE");payment.put("transaction_id","LATE-TX");payment.put("success_time","2026-11-15T20:00:00+08:00");payment.put("mchid","MCH-7");payment.put("appid","SYNTHETIC_APP");Map<String,Object> amount=new HashMap<>();amount.put("total",1000);amount.put("currency","CNY");payment.put("amount",amount);payment.put("payer",Collections.singletonMap("openid","original"));
  recharge.settleWechatRecharge("RCH126LATE","RCH126LATE",payment);recharge.settleWechatRecharge("RCH126LATE","RCH126LATE",payment);
  assertEquals(new BigDecimal("12.00"),db.queryForObject("SELECT balance FROM t_user WHERE id=2",BigDecimal.class));assertEquals(new BigDecimal("0.00"),db.queryForObject("SELECT balance FROM t_user WHERE id=1",BigDecimal.class));assertEquals(new BigDecimal("10.00"),db.queryForObject("SELECT principal_balance FROM t_shop_member_wallet WHERE user_id=2",BigDecimal.class));assertEquals("original",db.queryForObject("SELECT openid FROM t_member_recharge WHERE id=?",String.class,pending));assertEquals("original",db.queryForObject("SELECT openid FROM t_user WHERE id=1",String.class));assertEquals("canonical",db.queryForObject("SELECT openid FROM t_user WHERE id=2",String.class));
 }
 @Test void missingNotifyRejectsBeforeDurableReservationOrTransport(){com.lanf.payment.channel.wechat.WechatMerchantKeyStore.ResolvedMerchant m=keyStore.resolveBound(9L,2,7);m.refundNotifyUrl=null;assertNotEquals(0,channel.domesticRefund(orders.getById(1),400,1000,"test","missing-notify").get("code"));assertEquals(0,count("t_payment_refund_request"));remote.verify();}
 @Test void actualProductionRestTemplateRecordsSignedResponse() throws Exception {
  http=new com.lanf.config.RestTemplateConfig().restTemplate();remote=org.springframework.test.web.client.MockRestServiceServer.bindTo(http).build();field(channel,"restTemplate",http);
  String key="actual-bean",out=com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo("ORD-1",key),body=json.writeValueAsString(evidence(out,400,"PROCESSING"));
  remote.expect(requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds")).andRespond(withSuccess(body,MediaType.APPLICATION_JSON).headers(signed(body,false)));
  assertEquals(0,channel.domesticRefund(orders.getById(1),400,1000,"test",key).get("code"));
  assertEquals("WX-"+out,reservations.findByIdempotencyKey(7,key).providerRefundId,"actual production RestTemplate must preserve and verify original signed response bytes");remote.verify();remote.reset();
  String success=json.writeValueAsString(evidence(out,400,"SUCCESS"));remote.expect(requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds/"+out)).andRespond(withSuccess(success,MediaType.APPLICATION_JSON).headers(signed(success,false)));
  R queried=channel.queryDomesticRefund(reservations.findByIdempotencyKey(7,key));assertEquals(0,queried.get("code"));assertEquals("SUCCESS",queried.get("status"));remote.verify();
 }
}
