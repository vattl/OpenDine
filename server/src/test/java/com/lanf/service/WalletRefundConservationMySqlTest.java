package com.lanf.service;

import com.alibaba.druid.pool.DruidDataSource;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.lanf.entity.*;
import com.lanf.entity.Order;
import com.lanf.mapper.*;
import com.lanf.service.impl.*;
import com.lanf.service.support.MemberAssetCoordinator;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ReflectionUtils;
import java.math.BigDecimal;
import java.nio.file.Paths;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Owned, real MySQL; no provider or shared database. Native assertions are frozen before GREEN. */
public class WalletRefundConservationMySqlTest {
 static DruidDataSource ds; static JdbcTemplate db; static TransactionTemplate tx;
 static UserMapper users; static ShopMemberWalletMapper wallets; static MemberAssetCoordinator coordinator;
 static ShopMemberWalletServiceImpl wallet; static WalletRefundAuthority authority; static PaymentLedgerServiceImpl ledger;
 static void wire(Object o,String f,Object v) { if(ReflectionUtils.findField(o.getClass(),f)!=null) ReflectionTestUtils.setField(o,f,v); }
 static BigDecimal money(int fen) { return BigDecimal.valueOf(fen,2); }
 @BeforeAll static void start() throws Exception {
  String url=System.getenv("WI125_MYSQL_URL");
  if(url==null || !url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/wi125_synthetic\\?.*")) throw new IllegalStateException("Owned WI125 random-loopback MySQL required");
  ds=new DruidDataSource();ds.setUrl(url);ds.setUsername(System.getenv("WI125_MYSQL_USER"));ds.setPassword(System.getenv("WI125_MYSQL_PASSWORD"));ds.setMaxActive(10);ds.init();
  db=new JdbcTemplate(ds);
  assertEquals("wi125_synthetic",db.queryForObject("SELECT DATABASE()",String.class));
  assertEquals(Paths.get(System.getenv("WI125_MYSQL_DATADIR")).toAbsolutePath().normalize(),Paths.get(db.queryForObject("SELECT @@datadir",String.class)).toAbsolutePath().normalize());
  MybatisSqlSessionFactoryBean f=new MybatisSqlSessionFactoryBean();f.setDataSource(ds);
  f.setMapperLocations(new ClassPathResource("mybatis/mapper/UserMapper.xml"));
  MybatisConfiguration c=new MybatisConfiguration();c.setMapUnderscoreToCamelCase(false);c.addMapper(UserMapper.class);c.addMapper(ShopMemberWalletMapper.class);c.addMapper(MemberCrossShopClearingMapper.class);c.addMapper(PaymentLedgerMapper.class);
  GlobalConfig g=new GlobalConfig();g.setBanner(false);f.setConfiguration(c);f.setGlobalConfig(g);
  SqlSessionTemplate ss=new SqlSessionTemplate(f.getObject());users=ss.getMapper(UserMapper.class);wallets=ss.getMapper(ShopMemberWalletMapper.class);
  DataSourceTransactionManager tm=new DataSourceTransactionManager(ds);tx=new TransactionTemplate(tm);coordinator=new MemberAssetCoordinator(tm);
  ledger=new PaymentLedgerServiceImpl();wire(ledger,"baseMapper",ss.getMapper(PaymentLedgerMapper.class));
  authority=new WalletRefundAuthority();wire(authority,"jdbcTemplate",db);wire(authority,"assetCoordinator",coordinator);wire(authority,"userMapper",users);wire(authority,"walletMapper",wallets);wire(authority,"paymentLedgerService",ledger);
  wallet=new ShopMemberWalletServiceImpl(){ @Override public boolean isCrossShopBalanceEnabled(Integer shopId){return !flagDisabled;} };
  wire(wallet,"baseMapper",wallets);wire(wallet,"userMapper",users);wire(wallet,"assetCoordinator",coordinator);wire(wallet,"crossShopClearingMapper",ss.getMapper(MemberCrossShopClearingMapper.class));wire(wallet,"walletRefundAuthority",authority);
 }
 static boolean flagDisabled; static boolean schemaCreated;
 @AfterAll static void stop(){if(ds!=null)ds.close();}
 @BeforeEach void schema() throws Exception {
  flagDisabled=false;
  if (!schemaCreated) {
  for(String t:Arrays.asList("t_wallet_refund_source","t_wallet_refund","t_wallet_debit_payment","t_wallet_debit_source","t_wallet_debit","t_payment_ledger","t_member_cross_shop_clearing","t_shop_member_wallet","t_order","t_user"))db.execute("DROP TABLE IF EXISTS "+t);
  db.execute("CREATE TABLE t_user (id INT PRIMARY KEY AUTO_INCREMENT,avatar VARCHAR(255),name VARCHAR(100),openid VARCHAR(128),phone VARCHAR(32),points INT DEFAULT 0,balance DECIMAL(12,2),principal_balance DECIMAL(12,2),gift_balance DECIMAL(12,2),session_key VARCHAR(128),time DATETIME,user_type INT,level INT,invite_code VARCHAR(64),birthday VARCHAR(10),merged_into_user_id INT,merged_at DATETIME) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_order (id INT PRIMARY KEY,order_no VARCHAR(100) NOT NULL UNIQUE,shop_id INT,openid VARCHAR(128),pay_openid VARCHAR(128),transac_status VARCHAR(32),refund_amount DECIMAL(12,2),balance_pay_principal DECIMAL(12,2),balance_pay_gift_wallet DECIMAL(12,2)) ENGINE=InnoDB");
  try(Connection con=ds.getConnection()){
   ScriptUtils.executeSqlScript(con,new ClassPathResource("db/migration/V025__shop_member_wallet_and_clearing.sql"));
   ScriptUtils.executeSqlScript(con,new ClassPathResource("db/migration/V014__payment_ledger.sql"));
   db.execute("ALTER TABLE t_payment_ledger ADD COLUMN source VARCHAR(32) NOT NULL DEFAULT 'NATIVE', ADD COLUMN trust_level VARCHAR(32) NOT NULL DEFAULT 'TRUST_HIGH', ADD COLUMN merchant_key VARCHAR(64), ADD COLUMN mch_id VARCHAR(32), ADD COLUMN is_test INT DEFAULT 0");
   ScriptUtils.executeSqlScript(con,new ClassPathResource("db/migration/V079__wallet_refund_source_authority.sql"));
  }
  schemaCreated=true;
  } else {
   db.execute("SET FOREIGN_KEY_CHECKS=0");
   try {for(String t:Arrays.asList("t_wallet_refund_source","t_wallet_refund","t_wallet_debit_payment","t_wallet_debit_source","t_wallet_debit","t_payment_ledger","t_member_cross_shop_clearing","t_shop_member_wallet","t_order","t_user")) db.update("DELETE FROM "+t);}
   finally {db.execute("SET FOREIGN_KEY_CHECKS=1");}
  }
  db.update("INSERT INTO t_user(id,openid,balance,principal_balance,gift_balance,points) VALUES(1,'original-private',150,120,30,0),(2,'canonical-private',0,0,0,0)");
  db.update("INSERT INTO t_shop_member_wallet(user_id,shop_id,principal_balance,gift_balance,total_recharge_principal,total_recharge_gift) VALUES(1,1,70,10,70,10),(1,2,50,20,50,20)");
  db.update("INSERT INTO t_order(id,order_no,shop_id,openid,pay_openid,transac_status,refund_amount,balance_pay_principal,balance_pay_gift_wallet) VALUES(1,'same-order',3,'original-private','original-private','unsettled',0,0,0)");
 }
 Order order(){Order o=new Order();o.setId(1);o.setShop_id(3);o.setOrder_no("same-order");o.setOpenid("original-private");o.setPay_openid("original-private");o.setSett_amount(100d);o.setService_fee(0d);o.setDiscount_amount(0d);o.setPay_time(new Date());return o;}
 void lock(){db.queryForList("SELECT id FROM t_order WHERE id=1 FOR UPDATE");}
 List<PaymentLedger> settle(){return tx.execute(s->{lock();assertEquals(1,users.subtractBalanceSplitIfEnough(1,money(8000),money(2000)));
  assertTrue(wallet.deductAndClearBalance(1,3,money(8000),money(2000),"same-order"));
  Map<String,Integer> split=new LinkedHashMap<>();split.put(PaymentLedger.CHANNEL_BALANCE_PRINCIPAL,8000);split.put(PaymentLedger.CHANNEL_GIFT,2000);
  List<PaymentLedger> ps=ledger.recordSettlement(order(),null,UUID.randomUUID().toString(),null,null,null,"2026-11-15",split,null);
  assertDoesNotThrow(()->authority.sealPayments(order(),ps),"future successful wallet settlement must persist source payment authority");
  db.update("UPDATE t_order SET transac_status='success',balance_pay_principal=80,balance_pay_gift_wallet=20 WHERE id=1");return ps;});}
 boolean refund(int p,int g,String key){return tx.execute(s->{lock();return assertDoesNotThrow(()->authority.refund(order(),p,g,key,"2026-11-16"),"supported wallet refund must conserve original source liabilities");});}
 int[] remaining(){return tx.execute(s->{lock();return assertDoesNotThrow(()->authority.remaining(order()));});}
 void sums(int p,int g){assertEquals(money(p),db.queryForObject("SELECT principal_balance FROM t_user WHERE id=1",BigDecimal.class));assertEquals(money(g),db.queryForObject("SELECT gift_balance FROM t_user WHERE id=1",BigDecimal.class));assertEquals(money(p+g),db.queryForObject("SELECT balance FROM t_user WHERE id=1",BigDecimal.class));assertEquals(money(p),db.queryForObject("SELECT SUM(principal_balance) FROM t_shop_member_wallet",BigDecimal.class));assertEquals(money(g),db.queryForObject("SELECT SUM(gift_balance) FROM t_shop_member_wallet",BigDecimal.class));}
 @Test void multiSourceFullRefundConservesUserShopAndSignedClearing(){settle();sums(4000,1000);assertArrayEquals(new int[]{8000,2000},remaining());assertTrue(refund(8000,2000,"full"));sums(12000,3000);assertEquals(money(0),db.queryForObject("SELECT SUM(total_amount) FROM t_member_cross_shop_clearing",BigDecimal.class));assertEquals(money(70_00),db.queryForObject("SELECT principal_balance FROM t_shop_member_wallet WHERE shop_id=1",BigDecimal.class));assertEquals(money(50_00),db.queryForObject("SELECT principal_balance FROM t_shop_member_wallet WHERE shop_id=2",BigDecimal.class));}
 @Test void partialThenRemainderKeepsComponentAndSourceCaps(){settle();assertTrue(refund(3200,800,"partial"));sums(7200,1800);assertArrayEquals(new int[]{4800,1200},remaining());assertTrue(refund(4800,1200,"rest"));sums(12000,3000);assertArrayEquals(new int[]{0,0},remaining());}
 @Test void noRefundIncrementsRechargeCounters(){settle();refund(8000,2000,"full");assertEquals(money(12000),db.queryForObject("SELECT SUM(total_recharge_principal) FROM t_shop_member_wallet",BigDecimal.class));assertEquals(money(3000),db.queryForObject("SELECT SUM(total_recharge_gift) FROM t_shop_member_wallet",BigDecimal.class));}
 @Test void originalRecordsAndClosedDayRemainImmutable(){List<PaymentLedger> ps=settle();List<Map<String,Object>> before=db.queryForList("SELECT * FROM t_payment_ledger WHERE entry_type='PAYMENT' ORDER BY id");db.update("UPDATE t_member_cross_shop_clearing SET clearing_status='SETTLED',settled_at='2026-11-15 23:00:00'");List<Map<String,Object>> cs=db.queryForList("SELECT * FROM t_member_cross_shop_clearing ORDER BY id");refund(8000,2000,"closed-day");assertEquals(before,db.queryForList("SELECT * FROM t_payment_ledger WHERE entry_type='PAYMENT' ORDER BY id"));for(Map<String,Object> c:cs)assertEquals(c,db.queryForMap("SELECT * FROM t_member_cross_shop_clearing WHERE id=?",c.get("id")));assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM t_payment_ledger WHERE entry_type='REFUND' AND business_day='2026-11-16'",Integer.class));}
 @Test void refundIgnoresCurrentCrossShopFlagAndBalances(){settle();flagDisabled=true;db.update("UPDATE t_shop_member_wallet SET principal_balance=principal_balance+5 WHERE shop_id=2");db.update("UPDATE t_user SET principal_balance=principal_balance+5,balance=balance+5 WHERE id=1");assertTrue(refund(8000,2000,"flag"));sums(12500,3000);}
 @Test void replayIsPersistentAndReturnsNoSecondCredit(){settle();assertTrue(refund(3200,800,"stable"));assertFalse(refund(3200,800,"stable"));sums(7200,1800);assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_wallet_refund",Integer.class));}
 @Test void conflictingReplayFailsWithoutMutation(){settle();refund(3200,800,"conflict");assertThrows(RuntimeException.class,()->tx.execute(s->{lock();return authority.refund(order(),1600,400,"conflict","2026-11-16");}));sums(7200,1800);}
 @Test void overlappingConcurrentRefundCannotOvercredit() throws Exception {settle();ExecutorService es=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);Callable<Boolean> c=()->{start.await();try{return tx.execute(s->{lock();return authority.refund(order(),8000,2000,"race-"+Thread.currentThread().getId(),"2026-11-16");});}catch(RuntimeException e){return false;}};try{Future<Boolean>a=es.submit(c),b=es.submit(c);start.countDown();assertNotEquals(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS));sums(12000,3000);}finally{es.shutdownNow();}}
 @Test void oldRequestCannotCreditNewPaymentGeneration(){settle();String old=db.queryForObject("SELECT wallet_debit_generation FROM t_order",String.class);refund(8000,2000,"old-generation");db.update("UPDATE t_order SET transac_status='unsettled',balance_pay_principal=0,balance_pay_gift_wallet=0 WHERE id=1");settle();assertNotEquals(old,db.queryForObject("SELECT wallet_debit_generation FROM t_order",String.class));assertThrows(RuntimeException.class,()->tx.execute(s->{lock();return authority.refund(order(),8000,2000,"old-generation","2026-11-16");}));sums(4000,1000);assertTrue(refund(8000,2000,"new-generation"));sums(12000,3000);}
 @Test void missingLegacyProvenanceFailsClosed(){assertThrows(RuntimeException.class,()->tx.execute(s->{lock();return authority.refund(order(),8000,2000,"legacy","2026-11-16");}));sums(12000,3000);assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_wallet_refund",Integer.class));}
 @Test void conflictingBareHistoricalRefundFailsClosed(){List<PaymentLedger> ps=settle();ledger.recordRefund(order(),PaymentLedger.CHANNEL_BALANCE_PRINCIPAL,100,null,"old-bare","2026-11-15",ps.get(0).getId(),null);assertThrows(RuntimeException.class,()->tx.execute(s->{lock();return authority.refund(order(),8000,2000,"ambiguous","2026-11-16");}));sums(4000,1000);}
 @Test void failureAfterCreditRollsBackAllAssetsAndLedger(){settle();db.execute("CREATE TRIGGER wi125_refund_failure BEFORE INSERT ON t_wallet_refund_source FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic persist failure'");try{assertThrows(RuntimeException.class,()->tx.execute(s->{lock();return authority.refund(order(),8000,2000,"rollback","2026-11-16");}));}finally{db.execute("DROP TRIGGER wi125_refund_failure");}sums(4000,1000);assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_wallet_refund",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_payment_ledger WHERE entry_type='REFUND'",Integer.class));assertEquals(money(10000),db.queryForObject("SELECT SUM(total_amount) FROM t_member_cross_shop_clearing",BigDecimal.class));}
 @Test void mergedOriginalPayerRestoresCanonicalAssetsWithoutHistoryRewrite(){settle();tx.execute(s->{coordinator.lockMergePair(users,2,1);db.update("UPDATE t_user SET principal_balance=40,gift_balance=10,balance=50 WHERE id=2");db.update("UPDATE t_user SET principal_balance=0,gift_balance=0,balance=0,merged_into_user_id=2 WHERE id=1");db.update("UPDATE t_shop_member_wallet SET user_id=2 WHERE user_id=1");return null;});assertTrue(refund(8000,2000,"merged"));assertEquals(money(15000),db.queryForObject("SELECT balance FROM t_user WHERE id=2",BigDecimal.class));assertEquals(money(0),db.queryForObject("SELECT balance FROM t_user WHERE id=1",BigDecimal.class));assertEquals("original-private",db.queryForObject("SELECT openid FROM t_order",String.class));assertEquals("original-private",db.queryForObject("SELECT payer_openid FROM t_wallet_debit",String.class));assertEquals(2,db.queryForObject("SELECT canonical_user_id FROM t_wallet_refund",Integer.class));}
 @Test void sqlUniqueConstraintsRejectDuplicateSourceAndRequest(){settle();assertThrows(RuntimeException.class,()->db.update("INSERT INTO t_wallet_debit_source(generation,source_shop_id,principal_fen,gift_fen) SELECT generation,source_shop_id,principal_fen,gift_fen FROM t_wallet_debit_source LIMIT 1"));refund(3200,800,"unique");assertThrows(RuntimeException.class,()->db.update("INSERT INTO t_wallet_refund(generation,shop_id,order_no,request_id,canonical_user_id,principal_fen,gift_fen) SELECT generation,shop_id,order_no,request_id,canonical_user_id,principal_fen,gift_fen FROM t_wallet_refund LIMIT 1"));}
 @Test void alteredPaymentFactsRejectBeforeAssetMutation(){settle();db.update("UPDATE t_payment_ledger SET amount_fen=amount_fen+1 WHERE channel='GIFT'");assertThrows(RuntimeException.class,()->tx.execute(s->{lock();return authority.refund(order(),8000,2000,"tampered","2026-11-16");}));sums(4000,1000);}
 @Test void localShopSourceNeedsNoClearingReversal(){db.update("UPDATE t_order SET shop_id=1 WHERE id=1");assertDoesNotThrow(()->tx.execute(s->{lock();User u=users.selectById(1);assertEquals(1,users.subtractBalanceSplitIfEnough(1,money(5000),money(500)));assertTrue(wallet.deductAndClearBalance(1,1,money(5000),money(500),"same-order"));Order o=order();o.setShop_id(1);o.setSett_amount(55d);Map<String,Integer>split=new LinkedHashMap<>();split.put(PaymentLedger.CHANNEL_BALANCE_PRINCIPAL,5000);split.put(PaymentLedger.CHANNEL_GIFT,500);authority.sealPayments(o,ledger.recordSettlement(o,null,"local-settle",null,null,null,"2026-11-15",split,null));assertTrue(authority.refund(o,5000,500,"local-refund","2026-11-16"));return null;}));sums(12000,3000);assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_member_cross_shop_clearing",Integer.class));}
}
