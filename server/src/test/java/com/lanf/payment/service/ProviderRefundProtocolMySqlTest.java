package com.lanf.payment.service;

import com.alibaba.druid.pool.DruidDataSource;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.*;
import com.lanf.entity.Order;
import com.lanf.mapper.*;
import com.lanf.payment.channel.wechat.*;
import com.lanf.schedule.WechatRefundQueryScheduler;
import com.lanf.service.*;
import com.lanf.service.impl.*;
import com.lanf.service.payment.BillVoidService;
import com.lanf.service.support.MemberAssetCoordinator;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestTemplate;
import java.lang.reflect.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/** Actual service/MyBatis/MySQL financial paths; only provider transport and fault injection are controlled. */
public class ProviderRefundProtocolMySqlTest {
 static DruidDataSource ds;static JdbcTemplate db;static DataSourceTransactionManager tm;static TransactionTemplate tx;
 static SqlSessionTemplate ss;static KeyPair keys;static ObjectMapper json=new ObjectMapper();
 PaymentRefundLedger reservations;IOrderServiceImpl orders;PaymentLedgerServiceImpl money;WechatRefundSettlementService settlement;
 WechatJsapiChannel channel;WechatMerchantKeyStore keyStore;RestTemplate http;MockRestServiceServer remote;
 MemberRechargeServiceImpl recharge;BillVoidService voids;boolean failOrder;
 static final String[] TABLES={"t_payment_refund_request","t_payment_refund_guard","t_provider_refund_budget","t_payment_ledger","t_wechat_jsapi_payment_attempt","t_wechat_native_payment_attempt","t_wechat_micropay_attempt","t_order","t_user","t_member_recharge","t_order_void","t_order_void_step"};
 static void field(Object bean,String name,Object value){ReflectionTestUtils.setField(bean,name,value);}
 static <T>T proxy(T bean){ProxyFactory p=new ProxyFactory(bean);p.setProxyTargetClass(true);p.addAdvice(new TransactionInterceptor(tm,new AnnotationTransactionAttributeSource()));return (T)p.getProxy();}
 @BeforeAll static void start() throws Exception {
  String url=System.getenv("WI126_MYSQL_URL");if(url==null||!url.startsWith("jdbc:mysql://127.0.0.1:"))throw new IllegalStateException("Owned MySQL required");
  ds=new DruidDataSource();ds.setUrl(url.replace("/wi126_synthetic?","/wi126_protocol?"));ds.setUsername("root");ds.setPassword("");ds.setMaxActive(12);ds.init();db=new JdbcTemplate(ds);
  assertEquals("wi126_protocol",db.queryForObject("SELECT DATABASE()",String.class));
  assertEquals(java.nio.file.Paths.get(System.getenv("WI126_MYSQL_DATADIR")).toAbsolutePath().normalize(),java.nio.file.Paths.get(db.queryForObject("SELECT @@datadir",String.class)).toAbsolutePath().normalize());
  for(String table:TABLES)db.execute("DROP TABLE IF EXISTS "+table);
  entityTable(Order.class,"t_order");entityTable(User.class,"t_user");entityTable(MemberRecharge.class,"t_member_recharge");entityTable(PaymentLedger.class,"t_payment_ledger");
  db.execute("ALTER TABLE t_payment_ledger ADD UNIQUE(ledger_no),ADD UNIQUE(shop_id,request_id,entry_type,channel)");
  db.execute("CREATE TABLE t_payment_refund_request(id BIGINT AUTO_INCREMENT PRIMARY KEY,shop_id INT,order_no VARCHAR(64),idempotency_key VARCHAR(64),out_refund_no VARCHAR(64),requested_fen INT,applied_fen INT DEFAULT 0,status VARCHAR(24) DEFAULT 'REQUESTED',merchant_config_id BIGINT,merchant_config_version INT,expected_transaction_id VARCHAR(64),expected_mch_id VARCHAR(32),UNIQUE(shop_id,idempotency_key),UNIQUE(out_refund_no)) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_payment_refund_guard(shop_id INT,order_no VARCHAR(64),idempotency_key VARCHAR(64),PRIMARY KEY(shop_id,order_no)) ENGINE=InnoDB");
  for(String table:new String[]{"t_wechat_jsapi_payment_attempt","t_wechat_native_payment_attempt","t_wechat_micropay_attempt"})db.execute("CREATE TABLE "+table+"(id BIGINT PRIMARY KEY,shop_id INT,order_id INT,order_no VARCHAR(64),status VARCHAR(24),amount_fen INT,transaction_id VARCHAR(64),merchant_config_id BIGINT,merchant_config_version INT) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_order_void(id BIGINT PRIMARY KEY,shop_id INT,order_no VARCHAR(64),status VARCHAR(24)) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_order_void_step(id BIGINT PRIMARY KEY,void_id BIGINT,step_type VARCHAR(64),status VARCHAR(24)) ENGINE=InnoDB");
  try(java.sql.Connection c=ds.getConnection()){ScriptUtils.executeSqlScript(c,new ClassPathResource("db/migration/V080__durable_provider_refund_authority.sql"));}
  MybatisSqlSessionFactoryBean f=new MybatisSqlSessionFactoryBean();f.setDataSource(ds);MybatisConfiguration config=new MybatisConfiguration();config.setMapUnderscoreToCamelCase(false);
  for(Class<?> m:new Class[]{OrderMapper.class,PaymentLedgerMapper.class,UserMapper.class,MemberRechargeMapper.class})config.addMapper(m);
  f.setConfiguration(config);GlobalConfig g=new GlobalConfig();g.setBanner(false);f.setGlobalConfig(g);f.setMapperLocations(new ClassPathResource("mybatis/mapper/UserMapper.xml"));ss=new SqlSessionTemplate(f.getObject());
  tm=new DataSourceTransactionManager(ds);tx=new TransactionTemplate(tm);KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");gen.initialize(2048);keys=gen.generateKeyPair();
 }
 static void entityTable(Class<?> type,String name){List<String> columns=new ArrayList<>();for(Field f:type.getDeclaredFields()){
  TableField a=f.getAnnotation(TableField.class);if(Modifier.isStatic(f.getModifiers())||f.isSynthetic()||(a!=null&&!a.exist()))continue;
  String sql=f.getType()==Integer.class?"INT":f.getType()==Long.class?"BIGINT":f.getType()==Double.class||f.getType()==BigDecimal.class?"DECIMAL(18,2)":f.getType()==Date.class?"DATETIME":"TEXT";
  if(Arrays.asList("order_no","ledger_no","request_id","entry_type","channel").contains(f.getName()))sql="VARCHAR(128)";
  columns.add("`"+f.getName()+"` "+sql+(f.getName().equals("id")?" PRIMARY KEY AUTO_INCREMENT":""));
 }db.execute("CREATE TABLE "+name+"("+String.join(",",columns)+") ENGINE=InnoDB");}
 @AfterAll static void stop(){if(ds!=null)ds.close();}
 @BeforeEach void setup(){
  for(String t:TABLES)db.update("DELETE FROM "+t);failOrder=false;
  db.update("INSERT INTO t_order(id,shop_id,order_no,transaction_id,merchant_config_id,merchant_config_version,pay_amount_wechat,pay_amount_balance,pay_amount_gift,pay_amount_cash,refund_amount,sett_amount,service_fee,discount_amount,payment_method,transac_status) VALUES(1,7,'ORD-1','TX-1',9,2,10,5,2,3,0,20,0,0,'未知标签','success')");
  db.update("INSERT INTO t_payment_ledger(id,ledger_no,request_id,shop_id,order_id,order_no,entry_type,channel,amount_fen,status,source,trust_level,provider_transaction_id,mch_id,merchant_key,business_day) VALUES(10,'PAY-10','PAY-10',7,1,'ORD-1','PAYMENT','WECHAT',1000,'SUCCEEDED','NATIVE','TRUST_HIGH','TX-1','MCH-7','default','2026-11-15'),(11,'PAY-11','PAY-11',7,1,'ORD-1','PAYMENT','CASH',300,'SUCCEEDED','NATIVE','TRUST_HIGH',NULL,NULL,NULL,'2026-11-15'),(12,'PAY-12','PAY-12',7,1,'ORD-1','PAYMENT','BALANCE_PRINCIPAL',500,'SUCCEEDED','NATIVE','TRUST_HIGH',NULL,NULL,NULL,'2026-11-15'),(13,'PAY-13','PAY-13',7,1,'ORD-1','PAYMENT','GIFT',200,'SUCCEEDED','NATIVE','TRUST_HIGH',NULL,NULL,NULL,'2026-11-15')");
  db.update("INSERT INTO t_wechat_jsapi_payment_attempt VALUES(1,7,1,'ORD-1','SUCCESS',1000,'TX-1',9,2)");
  db.update("INSERT INTO t_user(id,openid,balance,principal_balance,gift_balance,points) VALUES(1,'original',0,0,0,0),(2,'canonical',0,0,0,0)");
  reservations=proxy(new PaymentRefundLedger(db));orders=new IOrderServiceImpl(){@Override public boolean updateById(Order o){if(failOrder)throw new IllegalStateException("injected order update failure");return super.updateById(o);}};field(orders,"baseMapper",ss.getMapper(OrderMapper.class));
  money=new PaymentLedgerServiceImpl();field(money,"baseMapper",ss.getMapper(PaymentLedgerMapper.class));voids=mock(BillVoidService.class);
  WechatRefundSettlementService raw=new WechatRefundSettlementService(orders,reservations,mock(InviteService.class));field(raw,"paymentLedgerService",money);field(raw,"billVoidService",voids);settlement=proxy(raw);
  channel=new WechatJsapiChannel();http=new RestTemplate();remote=MockRestServiceServer.bindTo(http).build();keyStore=mock(WechatMerchantKeyStore.class);
  WechatMerchantKeyStore.ResolvedMerchant m=new WechatMerchantKeyStore.ResolvedMerchant();m.dbConfigId=9L;m.dbConfigVersion=2;m.mchId="MCH-7";m.serialNo="SYNTHETIC_MERCHANT";m.platformPubKeyId="SYNTHETIC_PLATFORM";m.privateKey=keys.getPrivate();m.wechatPublicKey=keys.getPublic();m.refundNotifyUrl="https://invalid.example.test/refund";
  when(keyStore.resolveBound(9L,2,7)).thenReturn(m);field(channel,"merchantKeyStore",keyStore);field(channel,"paymentRefundLedger",reservations);field(channel,"objectMapper",json);field(channel,"restTemplate",http);
  recharge=new MemberRechargeServiceImpl();field(recharge,"baseMapper",ss.getMapper(MemberRechargeMapper.class));field(recharge,"userMapper",ss.getMapper(UserMapper.class));field(recharge,"assetCoordinator",new MemberAssetCoordinator(tm));
 }
 PaymentRefundLedger.Entry reserve(String key,int fen){return reservations.reserve(7,"ORD-1",key,"RF-"+key,fen,9L,2,"TX-1","MCH-7");}
 Map<String,Object> evidence(String out,int refund,String status){Map<String,Object> e=new HashMap<>(),a=new HashMap<>();e.put("out_refund_no",out);e.put("refund_id","WX-"+out);e.put("transaction_id","TX-1");e.put("status",status);a.put("refund",refund);a.put("total",1000);a.put("currency","CNY");e.put("amount",a);return e;}
 HttpHeaders signed(String body,boolean stale) throws Exception {String epoch=String.valueOf(System.currentTimeMillis()/1000-(stale?1000:0)),nonce="synthetic-nonce";Signature s=Signature.getInstance("SHA256withRSA");s.initSign(keys.getPrivate());s.update((epoch+"\n"+nonce+"\n"+body+"\n").getBytes(StandardCharsets.UTF_8));HttpHeaders h=new HttpHeaders();h.set("Wechatpay-Serial","SYNTHETIC_PLATFORM");h.set("Wechatpay-Timestamp",epoch);h.set("Wechatpay-Nonce",nonce);h.set("Wechatpay-Signature",Base64.getEncoder().encodeToString(s.sign()));return h;}
 int count(String table){return db.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class);}
 @Test void signedPostReservesBeforeTransportAndRollbackRestartQuerySettles() throws Exception {
  String out=com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo("ORD-1","durable");String body=json.writeValueAsString(evidence(out,400,"PROCESSING"));
  remote.expect(requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds")).andExpect(req->{try(java.sql.Connection independent=ds.getConnection();java.sql.PreparedStatement q=independent.prepareStatement("SELECT COUNT(*) FROM t_payment_refund_request WHERE idempotency_key='durable'")){java.sql.ResultSet rows=q.executeQuery();assertTrue(rows.next());assertEquals(1,rows.getInt(1));}catch(java.sql.SQLException failure){throw new RuntimeException(failure);}}).andRespond(withSuccess(body,MediaType.APPLICATION_JSON).headers(signed(body,false)));
  tx.execute(s->{db.queryForList("SELECT id FROM t_order WHERE id=1 FOR UPDATE");assertEquals(0,channel.domesticRefund(orders.getById(1),400,999,"test","durable").get("code"));s.setRollbackOnly();return null;});
  assertEquals(1,count("t_payment_refund_request"));remote.verify();remote.reset();
  db.update("UPDATE t_order SET transaction_id='MUTATED',merchant_config_id=99,merchant_config_version=99,payment_method='任意' WHERE id=1");
  String success=json.writeValueAsString(evidence(out,400,"SUCCESS"));remote.expect(requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds/"+out)).andRespond(withSuccess(success,MediaType.APPLICATION_JSON).headers(signed(success,false)));
  new WechatRefundQueryScheduler(proxy(new PaymentRefundLedger(db)),orders,channel,settlement).reconcilePendingWechatRefunds();
  assertEquals("SUCCESS",reservations.findByIdempotencyKey(7,"durable").status);assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_payment_ledger WHERE entry_type='REFUND'",Integer.class));assertEquals(new BigDecimal("6.00"),db.queryForObject("SELECT pay_amount_wechat FROM t_order",BigDecimal.class));assertEquals(new BigDecimal("5.00"),db.queryForObject("SELECT pay_amount_balance FROM t_order",BigDecimal.class));assertEquals(new BigDecimal("3.00"),db.queryForObject("SELECT pay_amount_cash FROM t_order",BigDecimal.class));remote.verify();
 }
 @Test void providerEvidenceMismatchesCannotSettle(){reserve("match",400);for(String field:new String[]{"out_refund_no","transaction_id","refund_id","mchid"}){Map<String,Object> e=evidence("RF-match",400,"SUCCESS");if(field.equals("refund_id")){reservations.observeProvider("RF-match",e,"MCH-7");}e.put(field,"WRONG");assertThrows(RuntimeException.class,()->settlement.settleProvider(e,"MCH-7","test"));}for(String field:new String[]{"refund","total","currency"}){Map<String,Object> e=evidence("RF-match",400,"SUCCESS");((Map)e.get("amount")).put(field,field.equals("currency")?"USD":999);assertThrows(RuntimeException.class,()->settlement.settleProvider(e,"MCH-7","test"));}assertEquals(4,count("t_payment_ledger"));assertEquals("REQUESTED",reservations.findByIdempotencyKey(7,"match").status);}
 @Test void localOrderAndVoidFailuresRollbackMoneyButKeepProviderIdentity(){reserve("atomic",400);Map<String,Object> e=evidence("RF-atomic",400,"SUCCESS");failOrder=true;assertThrows(RuntimeException.class,()->settlement.settleProvider(e,"MCH-7","test"));assertEquals(4,count("t_payment_ledger"));assertEquals("WX-RF-atomic",reservations.findByIdempotencyKey(7,"atomic").providerRefundId);failOrder=false;doThrow(new IllegalStateException("injected financial finalization failure")).when(voids).onPaymentRefundSettled(anyString(),anyString(),anyLong());assertThrows(RuntimeException.class,()->settlement.settleProvider(e,"MCH-7","test"));assertEquals(4,count("t_payment_ledger"));assertEquals("REQUESTED",reservations.findByIdempotencyKey(7,"atomic").status);reset(voids);assertTrue(settlement.settleProvider(e,"MCH-7","test"));assertFalse(settlement.settleProvider(e,"MCH-7","test"));assertEquals(5,count("t_payment_ledger"));}
 @Test void abnormalRetainsBudgetAndClosedReleasesOnlyExactHistory(){reserve("a",700);reservations.observeProvider("RF-a",evidence("RF-a",700,"ABNORMAL"),"MCH-7");assertThrows(RuntimeException.class,()->reserve("b",400));reservations.observeProvider("RF-a",evidence("RF-a",700,"CLOSED"),"MCH-7");assertTrue(reserve("a",700).isRejected());assertFalse(reserve("b",700).isRejected());}
 @Test void fairQueryWatermarkSurvivesFreshService(){for(int i=0;i<55;i++)reserve("fair"+i,1);Set<String> seen=new HashSet<>();for(PaymentRefundLedger.Entry e:reservations.findPending(50))seen.add(e.outRefundNo);for(PaymentRefundLedger.Entry e:proxy(new PaymentRefundLedger(db)).findPending(50))seen.add(e.outRefundNo);assertEquals(55,seen.size());assertEquals(55,count("t_payment_refund_request"));}
 @Test void badHttpOrMissingTamperedWrongStaleSignatureKeepsReservation() throws Exception {
  int seq=0;for(String kind:new String[]{"empty","malformed","missing","tampered","wrongSerial","stale","401","400","500","timeout"}) {
   remote.reset();String key="unknown"+(seq++),out=com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo("ORD-1",key),body=json.writeValueAsString(evidence(out,1,"PROCESSING"));HttpHeaders h=signed(body,kind.equals("stale"));if(kind.equals("wrongSerial"))h.set("Wechatpay-Serial","WRONG");
   org.springframework.test.web.client.ResponseCreator response;
   if(kind.equals("timeout"))response=req->{throw new java.net.SocketTimeoutException("controlled timeout");};
   else if(kind.matches("[0-9]+"))response=withStatus(HttpStatus.valueOf(Integer.parseInt(kind))).body("{}");
   else response=withSuccess(kind.equals("empty")?"":kind.equals("malformed")?"{":kind.equals("tampered")?body+" ":body,MediaType.APPLICATION_JSON).headers(kind.equals("missing")?new HttpHeaders():h);
   remote.expect(requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds")).andRespond(response);
   R result=channel.domesticRefund(orders.getById(1),1,1000,"test",key);assertTrue(Boolean.TRUE.equals(result.get("pending")),kind);assertEquals("REQUESTED",reservations.findByIdempotencyKey(7,key).status,kind);remote.verify();
  }
 }
 @Test void newMergedSecondaryFailsBeforeInsertAndPremergeReplaySurvives(){db.update("UPDATE t_user SET merged_into_user_id=2 WHERE id=1");assertThrows(RuntimeException.class,()->recharge.createPendingWechat(1,"original","NEW",7,new BigDecimal("10"),BigDecimal.ZERO));assertEquals(0,count("t_member_recharge"));db.update("UPDATE t_user SET merged_into_user_id=NULL WHERE id=1");Long id=recharge.createPendingWechat(1,"original","OLD",7,new BigDecimal("10"),BigDecimal.ZERO);db.update("UPDATE t_user SET merged_into_user_id=2 WHERE id=1");assertEquals(id,recharge.createPendingWechat(1,"original","OLD",7,new BigDecimal("10"),BigDecimal.ZERO));assertEquals(1,count("t_member_recharge"));assertThrows(RuntimeException.class,()->recharge.createPendingWechat(2,"original","BAD",7,new BigDecimal("10"),BigDecimal.ZERO));}
 @Test void mergeRowLockSerializesNewInitiation() throws Exception {ExecutorService es=Executors.newFixedThreadPool(2);CountDownLatch locked=new CountDownLatch(1),release=new CountDownLatch(1);try{Future<?> merge=es.submit(()->tx.execute(s->{db.queryForList("SELECT id FROM t_user WHERE id=1 FOR UPDATE");locked.countDown();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException x){throw new RuntimeException(x);}db.update("UPDATE t_user SET merged_into_user_id=2 WHERE id=1");return null;}));assertTrue(locked.await(5,TimeUnit.SECONDS));Future<Boolean> init=es.submit(()->{try{recharge.createPendingWechat(1,"original","RACE",7,new BigDecimal("10"),BigDecimal.ZERO);return true;}catch(RuntimeException x){return false;}});Thread.sleep(50);release.countDown();merge.get(10,TimeUnit.SECONDS);assertFalse(init.get(10,TimeUnit.SECONDS));assertEquals(0,count("t_member_recharge"));}finally{release.countDown();es.shutdownNow();}}
 @Test void refundLedgerUsesImmutableOriginalAccount(){
  Order current=orders.getById(1);current.setMerchant_key("ROTATED-CURRENT-KEY");
  PaymentLedger refund=money.recordRefund(current,PaymentLedger.CHANNEL_WECHAT,400,null,"REF_METADATA","2026-11-16",10L,"RF_METADATA");
  assertEquals("MCH-7",refund.getMch_id(),"provider refund ledger must retain original successful payment merchant account");
  assertEquals("default",refund.getMerchant_key(),"provider refund ledger must retain original merchant key");
  assertEquals("2026-11-15",money.getById(10).getBusiness_day());
 }
}
