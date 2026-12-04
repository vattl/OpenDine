package com.lanf.service;

import com.alibaba.druid.pool.DruidDataSource;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.config.InviteFirstOrderRewardSettings;
import com.lanf.converter.UserCouponConverter;
import com.lanf.dto.R;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.notify.service.UnifiedNotificationService;
import com.lanf.payment.service.InviteRewardClawbackService;
import com.lanf.service.impl.*;
import com.lanf.service.support.MemberAssetCoordinator;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ReflectionUtils;
import java.nio.file.Paths;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real mapper SQL and transactional service proxy. Native assertions committed before repair. */
public class CouponGrantConservationMySqlTest {
 static DruidDataSource ds; static JdbcTemplate db; static DataSourceTransactionManager tm;
 static SqlSessionTemplate ss; static CouponMapper coupons; static UserMapper users;
 static ICouponService service; static InviteService invite; static MemberAssetCoordinator coordinator;
 static AtomicInteger notices=new AtomicInteger(); static boolean notificationFails;
 static void wire(Object o,String f,Object v){if(ReflectionUtils.findField(o.getClass(),f)!=null)ReflectionTestUtils.setField(o,f,v);}
 static Object proxy(Object o){ProxyFactory p=new ProxyFactory(o);p.addAdvice(new TransactionInterceptor(tm,new AnnotationTransactionAttributeSource()));return p.getProxy();}
 @BeforeAll static void start() throws Exception {
  String url=System.getenv("WI130_MYSQL_URL");
  if(url==null||!url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/wi130_synthetic\\?.*"))throw new IllegalStateException("Owned WI130 MySQL required");
  ds=new DruidDataSource();ds.setUrl(url);ds.setUsername(System.getenv("WI130_MYSQL_USER"));ds.setPassword(System.getenv("WI130_MYSQL_PASSWORD"));ds.setMaxActive(12);ds.init();db=new JdbcTemplate(ds);
  assertEquals(Paths.get(System.getenv("WI130_MYSQL_DATADIR")).toAbsolutePath().normalize(),Paths.get(db.queryForObject("SELECT @@datadir",String.class)).toAbsolutePath().normalize());
  try (Connection connection = ds.getConnection()) {
   ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V081__member_phone_serialization.sql"));
  }
  MybatisSqlSessionFactoryBean f=new MybatisSqlSessionFactoryBean();f.setDataSource(ds);f.setMapperLocations(new ClassPathResource("mybatis/mapper/CouponMapper.xml"),new ClassPathResource("mybatis/mapper/UserMapper.xml"));
  MybatisConfiguration c=new MybatisConfiguration();c.setMapUnderscoreToCamelCase(false);
  for(Class<?> type:Arrays.asList(CouponMapper.class,UserMapper.class,UserCouponMapper.class,CouponRedeemCodeMapper.class,InviteRecordMapper.class,ShopMemberWalletMapper.class,MemberMergeLogMapper.class,OrderMapper.class,MemberRechargeMapper.class))c.addMapper(type);
  GlobalConfig g=new GlobalConfig();g.setBanner(false);f.setConfiguration(c);f.setGlobalConfig(g);ss=new SqlSessionTemplate(f.getObject());coupons=ss.getMapper(CouponMapper.class);users=ss.getMapper(UserMapper.class);
  tm=new DataSourceTransactionManager(ds);coordinator=new MemberAssetCoordinator(tm);wireServices();
 }
 static void wireServices() throws Exception {
  ICouponServiceImpl target=new ICouponServiceImpl(coupons,ss.getMapper(CouponRedeemCodeMapper.class),ss.getMapper(UserCouponMapper.class),ss.getMapper(OrderMapper.class),mock(ComboMapper.class),mock(UserCouponConverter.class),mock(IDishService.class),mock(IShopService.class),new ObjectMapper());
  UnifiedNotificationService notifier=mock(UnifiedNotificationService.class);
  doAnswer(a->{notices.incrementAndGet();if(notificationFails)throw new IllegalStateException("synthetic notice failure");return null;}).when(notifier).publishCouponGranted(any(UserCoupon.class),any(Coupon.class));
  target.setUnifiedNotificationService(notifier);
  Object authority=null;
  try{authority=Class.forName("com.lanf.service.support.CouponIssuanceService").newInstance();}catch(ClassNotFoundException expected){/* Baseline existing writer is exercised, no stub success. */}
  if(authority!=null){wire(authority,"memberAssets",new com.lanf.security.MemberAssetAccess(db,new com.lanf.security.MemberGrantValidator(db)));wire(authority,"couponMapper",coupons);wire(authority,"userMapper",users);wire(authority,"userCouponMapper",ss.getMapper(UserCouponMapper.class));wire(authority,"redeemCodeMapper",ss.getMapper(CouponRedeemCodeMapper.class));wire(authority,"inviteRecordMapper",ss.getMapper(InviteRecordMapper.class));wire(authority,"assetCoordinator",coordinator);wire(authority,"notificationService",notifier);wire(target,"couponIssuanceService",authority);}
  service=(ICouponService)proxy(target);
  InviteServiceImpl it=new InviteServiceImpl(ss.getMapper(InviteRecordMapper.class),coupons,ss.getMapper(UserCouponMapper.class),mock(IUserService.class),mock(IOrderService.class),mock(InviteFirstOrderRewardSettings.class),mock(InviteRewardClawbackService.class));
  if(authority!=null)wire(it,"couponIssuanceService",authority);invite=(InviteService)proxy(it);
 }
 @AfterAll static void close(){if(ds!=null)ds.close();}
 static boolean schemaCreated;
 @BeforeEach void schema(){
  db.execute("DROP TRIGGER IF EXISTS wi130_fail");
  new TransactionTemplate(tm).execute(cleanup -> {
  notices.set(0);notificationFails=false;
  db.update("DELETE FROM t_member_phone_guard");
  if(!schemaCreated){
  for(String t:Arrays.asList("t_user_coupon","t_coupon_redeem_code","t_coupon","t_invite_record","t_private_record","t_member_merge_log","t_shop_member_wallet","t_order","t_member_recharge","t_user"))db.execute("DROP TABLE IF EXISTS "+t);
  db.execute("CREATE TABLE t_user(id INT PRIMARY KEY AUTO_INCREMENT,avatar VARCHAR(255),name VARCHAR(100),openid VARCHAR(128),phone VARCHAR(32),points INT DEFAULT 0,balance DECIMAL(12,2),principal_balance DECIMAL(12,2),gift_balance DECIMAL(12,2),session_key VARCHAR(128),time DATETIME,user_type INT,level INT,invite_code VARCHAR(64),birthday VARCHAR(10),merged_into_user_id INT,merged_at DATETIME) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_coupon(id BIGINT PRIMARY KEY AUTO_INCREMENT,coupon_name VARCHAR(128),coupon_type VARCHAR(32),discount_value DECIMAL(10,2),min_amount DECIMAL(10,2),start_time DATETIME,end_time DATETIME,status INT,stock INT,granted_count INT DEFAULT 0,description VARCHAR(255),create_time DATETIME,update_time DATETIME,apply_dining_type VARCHAR(32),apply_dish_ids TEXT,apply_shop_ids TEXT,validity_time INT) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_user_coupon(id BIGINT PRIMARY KEY AUTO_INCREMENT,user_openid VARCHAR(128),coupon_id BIGINT,get_time DATETIME,use_time DATETIME,order_no VARCHAR(64),status INT,expire_time DATETIME,source_user_id INT,source_user_openid VARCHAR(128)) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_coupon_redeem_code(id BIGINT PRIMARY KEY AUTO_INCREMENT,coupon_id BIGINT,redeem_code VARCHAR(64) UNIQUE,status INT,used_openid VARCHAR(128),used_time DATETIME,create_time DATETIME) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_invite_record(id BIGINT PRIMARY KEY AUTO_INCREMENT,invite_code VARCHAR(64),inviter_openid VARCHAR(128),invitee_openid VARCHAR(128),status INT,create_time DATETIME,reward_type VARCHAR(32),reward_id BIGINT,reward_time DATETIME,first_order_reward_amount DECIMAL(12,2),first_order_reward_time DATETIME,first_order_no VARCHAR(64)) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_private_record(id INT PRIMARY KEY,openid VARCHAR(128),body VARCHAR(255)) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_shop_member_wallet(id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id INT,shop_id INT,principal_balance DECIMAL(12,2),gift_balance DECIMAL(12,2),total_recharge_principal DECIMAL(12,2),total_recharge_gift DECIMAL(12,2),created_at DATETIME,updated_at DATETIME,UNIQUE KEY uk_wallet(user_id,shop_id)) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_member_merge_log(id BIGINT AUTO_INCREMENT PRIMARY KEY,primary_user_id INT,secondary_user_id INT,phone VARCHAR(32),primary_openid VARCHAR(128),secondary_openid VARCHAR(128),merged_balance DECIMAL(12,2),merged_principal DECIMAL(12,2),merged_gift DECIMAL(12,2),merged_points INT,transferred_coupons_count INT,transferred_orders_count INT,operator VARCHAR(64),reason VARCHAR(255),created_at DATETIME) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_order(id INT AUTO_INCREMENT PRIMARY KEY,openid VARCHAR(128),physical_openid VARBINARY(256),provenance VARCHAR(32),origin_user_id INT,order_no VARCHAR(64),transac_status VARCHAR(32),shop_id INT) ENGINE=InnoDB");
  db.execute("CREATE TABLE t_member_recharge(id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id INT,openid VARCHAR(128)) ENGINE=InnoDB");
  schemaCreated=true;
  } else {
   for(String t:Arrays.asList("t_user_coupon","t_coupon_redeem_code","t_coupon","t_invite_record","t_private_record","t_member_merge_log","t_shop_member_wallet","t_order","t_member_recharge","t_user"))db.update("DELETE FROM "+t);
  }
  db.update("INSERT INTO t_user(id,openid,phone,balance,principal_balance,gift_balance,points) VALUES(1,'original','13000000001',0,0,0,0),(2,'canonical',NULL,0,0,0,0),(3,'other','13000000003',0,0,0,0)");
  db.update("INSERT INTO t_private_record VALUES(1,'original','raw-private-history')");template(1,"normal",10);
  db.update("INSERT INTO t_coupon_redeem_code(coupon_id,redeem_code,status) VALUES(1,'one-use',0)");
  return null; });
 }
 void template(long id,String name,int stock){db.update("INSERT INTO t_coupon(id,coupon_name,coupon_type,discount_value,min_amount,start_time,end_time,status,stock,granted_count,validity_time,apply_shop_ids) VALUES(?,?,'direct_reduction',5,0,DATE_SUB(NOW(),INTERVAL 1 DAY),DATE_ADD(NOW(),INTERVAL 30 DAY),1,?,0,48,'[1]')",id,name,stock);}
 boolean ok(R<?> r){return r!=null&&Integer.valueOf(0).equals(r.getCode());}
 boolean receive(String user,long id){try{return ok(service.receiveCoupon(user,id));}catch(RuntimeException e){return false;}}
 boolean trusted(String user,long id){try{java.lang.reflect.Method m=service.getClass().getMethod("grantCouponTrusted",String.class,Long.class);return ok((R<?>)m.invoke(service,user,Long.valueOf(id)));}catch(NoSuchMethodException baseline){return receive(user,id);}catch(Exception e){throw new RuntimeException(e);}}
 void merged(){new TransactionTemplate(tm).execute(s->{coordinator.lockMergePair(users,2,1);db.update("UPDATE t_user SET merged_into_user_id=2,phone=NULL WHERE id=1");db.update("UPDATE t_user_coupon SET user_openid='canonical' WHERE user_openid='original'");return null;});}
 int count(){return db.queryForObject("SELECT COUNT(*) FROM t_user_coupon",Integer.class);}
 int stock(){return db.queryForObject("SELECT stock FROM t_coupon WHERE id=1",Integer.class);}
 int granted(){return db.queryForObject("SELECT granted_count FROM t_coupon WHERE id=1",Integer.class);}
 void zero(){assertEquals(0,count());assertEquals(0,granted());assertEquals(10,stock());}
 @Test void finiteGrantKeepsCounterInsteadOfStaleEntityOverwrite(){assertTrue(receive("original",1));assertEquals(1,count());assertEquals(9,stock());assertEquals(1,granted(),"finite grant must preserve incremented count");}
 @Test void stockOneConcurrentDistinctUsersCannotOversell() throws Exception {db.update("UPDATE t_coupon SET stock=1 WHERE id=1");ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch go=new CountDownLatch(1);try{Future<Boolean>a=pool.submit(()->{go.await();return receive("original",1);});Future<Boolean>b=pool.submit(()->{go.await();return receive("other",1);});go.countDown();int successes=(a.get(20,TimeUnit.SECONDS)?1:0)+(b.get(20,TimeUnit.SECONDS)?1:0);assertEquals(1,successes);assertEquals(1,count());assertEquals(0,stock());assertEquals(1,granted());}finally{pool.shutdownNow();}}
 @Test void unlimitedAllowsLegitimateRepeatClaims(){db.update("UPDATE t_coupon SET stock=-1 WHERE id=1");assertTrue(receive("original",1));assertTrue(receive("original",1));assertEquals(2,count());assertEquals(-1,stock());assertEquals(2,granted());}
 @Test void disabledCannotIssue(){db.update("UPDATE t_coupon SET status=0 WHERE id=1");assertFalse(receive("original",1));zero();}
 @Test void endedTemplateCannotIssue(){db.update("UPDATE t_coupon SET end_time=DATE_SUB(NOW(),INTERVAL 1 HOUR) WHERE id=1");assertFalse(receive("original",1));zero();}
 @Test void futureStartRemainsIssuable(){db.update("UPDATE t_coupon SET start_time=DATE_ADD(NOW(),INTERVAL 1 DAY) WHERE id=1");assertTrue(receive("original",1));assertEquals(1,count());}
 @Test void issuedPositiveValidityHoursArePreserved(){assertTrue(receive("original",1));int h=db.queryForObject("SELECT TIMESTAMPDIFF(HOUR,get_time,expire_time) FROM t_user_coupon",Integer.class);assertEquals(48,h);}
 @Test void nullValidityUsesTemplateEnd(){db.update("UPDATE t_coupon SET validity_time=NULL WHERE id=1");assertTrue(receive("original",1));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_user_coupon u JOIN t_coupon c ON u.coupon_id=c.id WHERE u.expire_time=c.end_time",Integer.class));}
 @Test void mergedOriginalSelfReceiveFailsBeforeMutation(){merged();assertFalse(receive("original",1));zero();}
 @Test void mergedOriginalCodeRejectedBeforeConsumption(){merged();try{service.receiveCouponByRedeemCode("original","one-use");}catch(RuntimeException expected){}assertEquals(0,count());assertEquals(0,db.queryForObject("SELECT status FROM t_coupon_redeem_code",Integer.class));}
 @Test void trustedLateCreditRoutesCanonicalAndPreservesPrivateHistory(){merged();assertTrue(trusted("original",1));assertEquals("canonical",db.queryForObject("SELECT user_openid FROM t_user_coupon",String.class));assertEquals("original",db.queryForObject("SELECT openid FROM t_private_record",String.class));assertEquals("original",db.queryForObject("SELECT source_user_openid FROM t_user_coupon",String.class));}
 @Test void unknownIdentityCannotCreateAssets(){assertFalse(receive("nonexistent",1));zero();}
 @Test void positivePersistedCouponIdRequired(){assertTrue(receive("original",1));assertTrue(db.queryForObject("SELECT id FROM t_user_coupon",Long.class)>0);}
 @Test void insertFailureRollsBackStockAndCount(){db.execute("CREATE TRIGGER wi130_fail BEFORE INSERT ON t_user_coupon FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic insert failure'");assertFalse(receive("original",1));zero();assertEquals(0,notices.get());}
 @Test void counterFailureRollsBackInsertAndStock(){db.execute("CREATE TRIGGER wi130_fail BEFORE UPDATE ON t_coupon FOR EACH ROW BEGIN IF NEW.granted_count > OLD.granted_count THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic count failure'; END IF; END");assertFalse(receive("original",1));zero();assertEquals(0,notices.get());}
 @Test void stockFailureRollsBackAndPublishesNoGrant(){db.execute("CREATE TRIGGER wi130_fail BEFORE UPDATE ON t_coupon FOR EACH ROW BEGIN IF NEW.stock < OLD.stock THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic stock failure'; END IF; END");assertFalse(receive("original",1));zero();assertEquals(0,notices.get(),"rolled back coupon must not be published");}
 @Test void callerRollbackPublishesNoGrant(){new TransactionTemplate(tm).execute(s->{assertTrue(ok(service.receiveCoupon("original",1L)));assertEquals(0,notices.get(),"no grant notice before outer commit");s.setRollbackOnly();return null;});zero();assertEquals(0,notices.get());}
 @Test void noticeFailureAfterCommitCannotFailCommittedGrant(){notificationFails=true;assertTrue(receive("original",1));assertEquals(1,count());assertEquals(1,granted());}
 @Test void codeReplayCannotGrantTwice(){assertTrue(ok(service.receiveCouponByRedeemCode("original","one-use")));assertFalse(ok(service.receiveCouponByRedeemCode("original","one-use")));assertEquals(1,count());assertEquals(1,granted());}
 @Test void failedCodeGrantRollsBackConsumption(){db.update("UPDATE t_coupon SET stock=0 WHERE id=1");assertThrows(RuntimeException.class,()->service.receiveCouponByRedeemCode("original","one-use"));assertEquals(0,db.queryForObject("SELECT status FROM t_coupon_redeem_code",Integer.class));assertEquals(0,count());}
 void inviteTemplates(){db.update("UPDATE t_coupon SET coupon_name='邀请好友奖励券' WHERE id=1");template(2,"新用户注册券",10);db.update("INSERT INTO t_invite_record(invite_code,inviter_openid,invitee_openid,status) VALUES('event','original','other',0)");}
 @Test void inviteTwoRecipientsAndStableEventReplay(){inviteTemplates();invite.giveReward("event","other");invite.giveReward("event","other");assertEquals(2,count());assertEquals(2,db.queryForObject("SELECT SUM(granted_count) FROM t_coupon",Integer.class));assertEquals(1,db.queryForObject("SELECT status FROM t_invite_record",Integer.class));}
 @Test void secondInviteRecipientFailureRollsBackWholeReward(){inviteTemplates();db.execute("CREATE TRIGGER wi130_fail BEFORE INSERT ON t_user_coupon FOR EACH ROW BEGIN IF NEW.user_openid='other' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic second recipient failure'; END IF; END");assertThrows(RuntimeException.class,()->invite.giveReward("event","other"));assertEquals(0,count());assertEquals(0,db.queryForObject("SELECT SUM(granted_count) FROM t_coupon",Integer.class));assertEquals(0,db.queryForObject("SELECT status FROM t_invite_record",Integer.class));assertEquals(20,db.queryForObject("SELECT SUM(stock) FROM t_coupon",Integer.class));}
 @Test void inviteTrustedCreditAfterMergeKeepsEventOriginal(){inviteTemplates();merged();invite.giveReward("event","other");assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_user_coupon WHERE user_openid='canonical'",Integer.class));assertEquals("original",db.queryForObject("SELECT inviter_openid FROM t_invite_record",String.class));}
 @Test void restartServiceKeepsCodeConsumptionAndCounter() throws Exception {assertTrue(ok(service.receiveCouponByRedeemCode("original","one-use")));wireServices();assertFalse(ok(service.receiveCouponByRedeemCode("original","one-use")));assertEquals(1,count());assertEquals(1,granted());}
 void actualMerge(){MemberMergeServiceImpl m=new MemberMergeServiceImpl();wire(m,"assetCoordinator",coordinator);wire(m,"userMapper",users);wire(m,"memberMergeLogMapper",ss.getMapper(MemberMergeLogMapper.class));wire(m,"shopMemberWalletMapper",ss.getMapper(ShopMemberWalletMapper.class));wire(m,"userCouponMapper",ss.getMapper(UserCouponMapper.class));wire(m,"orderMapper",ss.getMapper(OrderMapper.class));wire(m,"memberRechargeMapper",ss.getMapper(MemberRechargeMapper.class));m.mergeUsers(2,1,"synthetic-operator","coupon conservation race");}
 @Test void actualMergeBeforeTrustedGrantRoutesCanonical(){actualMerge();assertTrue(trusted("original",1));assertEquals("canonical",db.queryForObject("SELECT user_openid FROM t_user_coupon",String.class));assertEquals("original",db.queryForObject("SELECT source_user_openid FROM t_user_coupon",String.class));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_member_merge_log",Integer.class));}
 @Test void trustedGrantBeforeActualMergeTransfersOnlyCouponOwner(){assertTrue(trusted("original",1));actualMerge();assertEquals("canonical",db.queryForObject("SELECT user_openid FROM t_user_coupon",String.class));assertEquals("original",db.queryForObject("SELECT source_user_openid FROM t_user_coupon",String.class));assertEquals("original",db.queryForObject("SELECT openid FROM t_private_record",String.class));}
 @Test void actualMergeAndTrustedGrantConcurrentConserveOwner() throws Exception {ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch go=new CountDownLatch(1);try{Future<Boolean>a=pool.submit(()->{go.await();return trusted("original",1);});Future<?>b=pool.submit(()->{go.await();actualMerge();return null;});go.countDown();assertTrue(a.get(20,TimeUnit.SECONDS));b.get(20,TimeUnit.SECONDS);assertEquals(1,count());assertEquals("canonical",db.queryForObject("SELECT user_openid FROM t_user_coupon",String.class));assertEquals(1,granted());}finally{pool.shutdownNow();}}
 @Test void concurrentCodeReplayCommitsExactlyOneGrant() throws Exception {ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch go=new CountDownLatch(1);Callable<Boolean>claim=()->{go.await();try{return ok(service.receiveCouponByRedeemCode("original","one-use"));}catch(RuntimeException e){return false;}};try{Future<Boolean>a=pool.submit(claim),b=pool.submit(claim);go.countDown();assertNotEquals(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS));assertEquals(1,count());assertEquals(1,granted());}finally{pool.shutdownNow();}}
 @Test void issuedOriginalProvenanceIsNotSerialized() throws Exception {assertTrue(trusted("original",1));UserCoupon row=ss.getMapper(UserCouponMapper.class).selectById(db.queryForObject("SELECT id FROM t_user_coupon",Long.class));String json=new ObjectMapper().writeValueAsString(row);assertFalse(json.contains("source_user_id"));assertFalse(json.contains("source_user_openid"));}


 @Test void mergedCustomerVoucherRetainsRecipientAndRequiresOwnOrderAndCurrentGrant() throws Exception {
  try(java.sql.Connection c=ds.getConnection()) {
   MemberGrantMySqlTest.migrate(c,"V085__customer_identity_anchors.sql");
   MemberGrantMySqlTest.migrate(c,"V086__member_asset_grants.sql");
  }
  try {
   merged();
   db.update("UPDATE t_user SET official_verified_phone='13000000002',official_phone_verified_at=NOW() WHERE id=2");
   String gid=java.util.UUID.randomUUID().toString();
   db.update("INSERT INTO t_user_identity_grant(grant_id,physical_openid,source_user_id,owner_user_id,identity_epoch,owner_epoch,verified_phone,issued_at,expires_at) VALUES(?,'original',1,2,1,1,'13000000002',NOW(),DATE_ADD(NOW(),INTERVAL 1 HOUR))",gid);
   com.lanf.security.JwtTokenService signer=new com.lanf.security.JwtTokenService("wi131-test-only-key-length-32-or-more","");
   wire(signer,"memberGrants",new com.lanf.security.MemberGrantValidator(db));
   java.util.Map<String,Object> rights=new java.util.HashMap<>();
   rights.put("gid",gid);rights.put("ep",1);rights.put("aep",1);rights.put("uid",2);
   org.springframework.mock.web.MockHttpServletRequest request=new org.springframework.mock.web.MockHttpServletRequest();
   request.setAttribute(com.lanf.interceptor.UserIdentityInterceptor.ATTR_USER_OPENID,"original");
   request.setAttribute(com.lanf.security.MemberAssetAccess.VERIFIED_CLAIMS,signer.parseToken(signer.createToken("original","user",60000,rights)));
   org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(new org.springframework.web.context.request.ServletRequestAttributes(request));
   assertTrue(ok(service.receiveForCustomer("original",1L)));
   assertTrue(ok(service.redeemForCustomer("original","one-use")));
   assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM t_user_coupon WHERE user_openid='canonical' AND source_user_openid='original' AND source_user_id=1",Integer.class));
   assertEquals("original",db.queryForObject("SELECT used_openid FROM t_coupon_redeem_code",String.class));
   db.update("INSERT INTO t_order(openid,physical_openid,origin_user_id,provenance,order_no,transac_status,shop_id) VALUES('original','original',1,'PROVEN','own','pending',1),('other','other',3,'PROVEN','foreign','success',1)");
   Long id=db.queryForObject("SELECT MIN(id) FROM t_user_coupon",Long.class);
   db.update("UPDATE t_user_coupon SET order_no='own' WHERE id=?",id);
   assertFalse(ok(service.useCoupon("original",id,"foreign")));
   assertFalse(ok(service.useCoupon("original",id,"own")));
   assertTrue(ok(service.unbindUserCouponFromOrder("original","own")));
   assertNull(db.queryForObject("SELECT order_no FROM t_user_coupon WHERE id=?",String.class,id));
   db.update("UPDATE t_user_coupon SET order_no='own' WHERE id=?",id);
   db.update("UPDATE t_order SET transac_status='success' WHERE order_no='own'");
   assertTrue(ok(service.useCoupon("original",id,"own")));
   assertTrue(ok(service.useCoupon("original",id,"own")));
   assertFalse(ok(service.unbindUserCouponFromOrder("original","own")));
   db.update("UPDATE t_user_identity_grant SET revoked_at=NOW() WHERE grant_id=?",gid);
   assertThrows(com.lanf.common.ApiException.class,()->service.receiveForCustomer("original",1L));
   assertEquals(2,granted());assertEquals(8,stock());
  } finally {
   org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
   db.execute("DROP TRIGGER IF EXISTS trg_member_identity_epoch");
   db.execute("DROP TRIGGER IF EXISTS trg_member_merge_grant_revoke");
   db.execute("DROP TABLE t_user_identity_grant,t_user_identity_anchor,t_customer_identity_bootstrap");
   db.execute("ALTER TABLE t_user DROP COLUMN credential_epoch,DROP COLUMN official_verified_phone,DROP COLUMN official_phone_verified_at,DROP COLUMN member_access_protected");
  }
 }
}
