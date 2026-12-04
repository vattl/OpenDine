package com.lanf.payment.notify;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.payment.channel.wechat.WechatMerchantKeyStore;
import com.lanf.payment.support.PaymentNotifyState;
import com.lanf.payment.entity.WechatNativePaymentAttemptEntity;
import com.lanf.payment.entity.WechatJsapiPaymentAttemptEntity;
import com.lanf.payment.mapper.WechatNativePaymentAttemptMapper;
import com.lanf.payment.mapper.WechatJsapiPaymentAttemptMapper;
import com.lanf.payment.service.WechatJsapiPaymentService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import com.lanf.service.*;
import com.lanf.service.impl.*;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import java.io.*;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.lang.reflect.Proxy;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real production services, MyBatis SQL and Spring datasource transactions; merchant boundary only is mocked. */
class WechatRechargeAtomicityTest {
    JdbcTemplate db;
    IMemberRechargeService recharge;
    IUserService users;
    IShopMemberWalletService wallets;
    WechatMerchantKeyStore merchants;
    DataSourceTransactionManager tx;
    SqlSessionTemplate sql;
    volatile String zeroWrite="";
    volatile boolean failCommit;

    @BeforeEach void setup() throws Exception {
        DriverManagerDataSource actual = new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=4000", "sa", "");
        DelegatingDataSource ds=new DelegatingDataSource(actual){@Override public Connection getConnection() throws SQLException {
            Connection connection=super.getConnection();
            return (Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,args)->{
                if(method.getName().equals("commit")&&failCommit){failCommit=false;throw new SQLException("synthetic commit transport failure");}
                try{return method.invoke(connection,args);}catch(java.lang.reflect.InvocationTargetException e){throw e.getCause();}
            });
        }};
        db = new JdbcTemplate(ds);
        schema(User.class); schema(MemberRecharge.class); schema(ShopMemberWallet.class);
        schema(WechatNativePaymentAttemptEntity.class);schema(WechatJsapiPaymentAttemptEntity.class);
        MybatisConfiguration config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(false);
        
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds); factory.setConfiguration(config);
        factory.setMapperLocations(new ClassPathResource("mybatis/mapper/UserMapper.xml"));
        SqlSessionFactory sf = factory.getObject();
        sf.getConfiguration().addMapper(MemberRechargeMapper.class);
        sf.getConfiguration().addMapper(ShopMemberWalletMapper.class);
        sf.getConfiguration().addMapper(WechatNativePaymentAttemptMapper.class);
        sf.getConfiguration().addMapper(WechatJsapiPaymentAttemptMapper.class);
        sql = new SqlSessionTemplate(sf);
        tx = new DataSourceTransactionManager(ds);
        IUserServiceImpl u = new IUserServiceImpl();
        ReflectionTestUtils.setField(u,"baseMapper",sql.getMapper(UserMapper.class));
        ReflectionTestUtils.setField(u,"UserMapper",sql.getMapper(UserMapper.class));
        ReflectionTestUtils.setField(u,"assetCoordinator",new com.lanf.service.support.MemberAssetCoordinator(tx));
        users = proxy(u,IUserService.class);
        ShopMemberWalletServiceImpl w = new ShopMemberWalletServiceImpl();
        ReflectionTestUtils.setField(w,"baseMapper",sql.getMapper(ShopMemberWalletMapper.class));
        ReflectionTestUtils.setField(w,"userMapper",sql.getMapper(UserMapper.class));
        ReflectionTestUtils.setField(w,"assetCoordinator",new com.lanf.service.support.MemberAssetCoordinator(tx));
        wallets = proxy(w,IShopMemberWalletService.class);
        MemberRechargeServiceImpl r = new MemberRechargeServiceImpl();
        ReflectionTestUtils.setField(r,"baseMapper",sql.getMapper(MemberRechargeMapper.class));
        ReflectionTestUtils.setField(r,"userMapper",sql.getMapper(UserMapper.class));
        ReflectionTestUtils.setField(r,"assetCoordinator",new com.lanf.service.support.MemberAssetCoordinator(tx));
        ReflectionTestUtils.setField(r,"shopMemberWalletMapper",sql.getMapper(ShopMemberWalletMapper.class));
        ReflectionTestUtils.setField(r,"userService",users);
        ReflectionTestUtils.setField(r,"shopMemberWalletService",wallets);
        recharge = proxy(r,IMemberRechargeService.class);
        merchants = mock(WechatMerchantKeyStore.class);
        WechatMerchantKeyStore.ResolvedMerchant m = new WechatMerchantKeyStore.ResolvedMerchant();
        m.dbShopId=7; m.mchId="synthetic-mch"; m.appId="synthetic-app";
        when(merchants.resolveForPay(7,"1",null)).thenReturn(m);
        ReflectionTestUtils.setField(r,"merchantKeyStore",merchants);
        db.update("insert into t_user(id,openid,balance,principal_balance,gift_balance) values(12,'synthetic-user',0,0,0)");
        db.update("insert into t_shop_member_wallet(id,user_id,shop_id,principal_balance,gift_balance,total_recharge_principal,total_recharge_gift) values(1,12,7,0,0,0,0)");
        db.update("insert into t_member_recharge(id,user_id,openid,order_no,shop_id,channel,status,recharge_amount,gift_amount,total_amount) values(101,12,'synthetic-user','RCH103',7,'wechat','pending',100,20,120)");
    }
    <T> T proxy(Object target,Class<T> api) {
        ProxyFactory p = new ProxyFactory(target); p.setInterfaces(api);
        p.addAdvice(new TransactionInterceptor(tx,new AnnotationTransactionAttributeSource()));
        return api.cast(p.getProxy());
    }
    void schema(Class<?> entity) {
        List<String> columns = new ArrayList<>();
        for(Field f:entity.getDeclaredFields()) {
            TableField a=f.getAnnotation(TableField.class);
            if(java.lang.reflect.Modifier.isStatic(f.getModifiers()) || (a!=null&&!a.exist())) continue;
            Class<?> t=f.getType();
            String type=t==BigDecimal.class?"decimal(18,4)":t==Integer.class?"int":t==Long.class?"bigint":t==Date.class?"timestamp":"varchar(255)";
            columns.add(f.getName()+" "+type+(f.getName().equals("id")?" auto_increment primary key":""));
        }
        db.execute("create table "+entity.getAnnotation(TableName.class).value()+"("+String.join(",",columns)+")");
    }
    WechatMemberRechargeNotifyHandler handler(PaymentNotifyState state) {
        WechatMemberRechargeNotifyHandler h=new WechatMemberRechargeNotifyHandler();
        ReflectionTestUtils.setField(h,"paymentNotifyState",state);
        ReflectionTestUtils.setField(h,"memberRechargeService",recharge);
        return h;
    }
    Map<String,Object> payload() {
        Map<String,Object> p=new HashMap<>();
        p.put("trade_state","SUCCESS");p.put("transaction_id","synthetic-transaction");
        p.put("success_time","2026-11-10T09:00:00+08:00");p.put("mchid","synthetic-mch");p.put("appid","synthetic-app");
        p.put("out_trade_no","RCH103");p.put("amount",Collections.singletonMap("total",10000));
        return p;
    }
    String invoke(WechatMemberRechargeNotifyHandler h,String id) throws Exception {
        return invoke(h,id,payload());
    }
    String invoke(WechatMemberRechargeNotifyHandler h,String id,Map<String,Object> payment) throws Exception {
        StringWriter out=new StringWriter();h.handle(new PrintWriter(out),id,"RCH103","RCH103",payment);return out.toString();
    }
    BigDecimal money(String table,String column) {return db.queryForObject("select coalesce(sum("+column+"),0) from "+table,BigDecimal.class);}
    MockHttpServletResponse servletCallback(Map<String,Object> payment, PaymentNotifyState state, boolean signatureValid, boolean validKey) throws Exception {
        ObjectMapper json=new ObjectMapper();
        String key="01234567890123456789012345678901", nonce="012345678901", aad="synthetic";
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8),"AES"),new GCMParameterSpec(128,nonce.getBytes(StandardCharsets.UTF_8)));
        cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
        Map<String,Object> resource=new HashMap<>();resource.put("algorithm","AEAD_AES_256_GCM");resource.put("nonce",nonce);resource.put("associated_data",aad);
        resource.put("ciphertext",Base64.getEncoder().encodeToString(cipher.doFinal(json.writeValueAsBytes(payment))));
        Map<String,Object> body=new HashMap<>();body.put("id","http-1");body.put("event_type","TRANSACTION.SUCCESS");body.put("resource_type","encrypt-resource");body.put("resource",resource);
        WechatMerchantKeyStore.NotifyContext context=new WechatMerchantKeyStore.NotifyContext();context.signatureValid=signatureValid;context.apiV3KeyCandidates.add(validKey ? key : "11234567890123456789012345678901");
        // Signature/key resolution is the controlled external merchant boundary. Actual AES decryption/routing/financial services run below.
        when(merchants.resolveNotifyContext(any(),any())).thenReturn(context);
        WechatJsapiPaymentService jsapi=new WechatJsapiPaymentService();ReflectionTestUtils.setField(jsapi,"attemptMapper",sql.getMapper(WechatJsapiPaymentAttemptMapper.class));
        WechatPaymentNotifyHandler outer=new WechatPaymentNotifyHandler();
        ReflectionTestUtils.setField(outer,"merchantKeyStore",merchants);ReflectionTestUtils.setField(outer,"objectMapper",json);
        ReflectionTestUtils.setField(outer,"memberRechargeNotifyHandler",handler(state));
        ReflectionTestUtils.setField(outer,"nativeAttemptMapper",sql.getMapper(WechatNativePaymentAttemptMapper.class));ReflectionTestUtils.setField(outer,"jsapiPaymentService",jsapi);
        MockHttpServletRequest request=new MockHttpServletRequest();request.setContent(json.writeValueAsBytes(body));
        MockHttpServletResponse response=new MockHttpServletResponse();outer.handle(request,response);return response;
    }

    MockHttpServletResponse callback(PaymentNotifyState state) throws Exception {return servletCallback(payload(),state,true,true);}
    void noGrant(){
        assertEquals(0,money("t_user","balance").compareTo(BigDecimal.ZERO));
        assertEquals(0,money("t_shop_member_wallet","principal_balance").compareTo(BigDecimal.ZERO));
        assertEquals("pending",db.queryForObject("select status from t_member_recharge",String.class));
    }
    void grantOnce(){
        assertEquals(0,money("t_user","balance").compareTo(new BigDecimal("120")));
        assertEquals(0,money("t_shop_member_wallet","principal_balance").compareTo(new BigDecimal("100")));
        assertEquals(0,money("t_shop_member_wallet","gift_balance").compareTo(new BigDecimal("20")));
        assertEquals(0,money("t_shop_member_wallet","total_recharge_principal").compareTo(new BigDecimal("100")));
        assertEquals(0,money("t_shop_member_wallet","total_recharge_gift").compareTo(new BigDecimal("20")));
        assertEquals("success",db.queryForObject("select status from t_member_recharge",String.class));
    }
    void retryable(MockHttpServletResponse response) throws Exception {
        assertEquals(500,response.getStatus(),"uncommitted recharge must return HTTP500 for retry");
        String body=response.getContentAsString();assertTrue(body.contains("FAIL"));assertFalse(body.contains("SUCCESS"));
        assertFalse(body.contains("synthetic"));assertFalse(body.contains("Exception"));
    }
    @Test void sqlFailureIsHttp500NoCacheThenRetryCommitsExactlyOnce() throws Exception {
        PaymentNotifyState state=new PaymentNotifyState();
        db.execute("alter table t_shop_member_wallet add constraint synthetic_http_failure check(principal_balance=0)");
        retryable(callback(state));noGrant();assertNull(state.getProcessed("http-1"));
        db.execute("alter table t_shop_member_wallet drop constraint synthetic_http_failure");
        assertEquals(200,callback(state).getStatus());grantOnce();assertTrue(state.getProcessed("http-1"));
        assertEquals(200,callback(state).getStatus());grantOnce();
    }
    @Test void commitFailureIsHttp500WithoutSuccessOrCache() throws Exception {
        PaymentNotifyState state=new PaymentNotifyState();failCommit=true;
        retryable(callback(state));assertNull(state.getProcessed("http-1"));
        // A commit transport exception is an unknown outcome in general; durable retry resolves it.
        assertEquals(200,callback(state).getStatus());grantOnce();
    }
    @Test void finalStatusWriteFailureRollsBackBothWalletsAndCanBeRetried() throws Exception {
        PaymentNotifyState state = new PaymentNotifyState();
        db.execute("alter table t_member_recharge add constraint synthetic_status_failure check(status='pending')");
        retryable(callback(state));
        noGrant();
        assertNull(state.getProcessed("http-1"));
        db.execute("alter table t_member_recharge drop constraint synthetic_status_failure");
        assertEquals(200, callback(state).getStatus());
        grantOnce();
    }
    @Test void replayAfterSpendingRetainsRemainingBalanceAndOriginalTotals() throws Exception {
        assertEquals(200, callback(new PaymentNotifyState()).getStatus());
        db.update("update t_user set principal_balance=10,gift_balance=2,balance=12");
        db.update("update t_shop_member_wallet set principal_balance=10,gift_balance=2");
        assertEquals(200, callback(new PaymentNotifyState()).getStatus());
        assertEquals(0, money("t_user", "balance").compareTo(new BigDecimal("12")));
        assertEquals(0, money("t_shop_member_wallet", "principal_balance").compareTo(new BigDecimal("10")));
        assertEquals(0, money("t_shop_member_wallet", "gift_balance").compareTo(new BigDecimal("2")));
        assertEquals(0, money("t_shop_member_wallet", "total_recharge_principal").compareTo(new BigDecimal("100")));
        assertEquals(0, money("t_shop_member_wallet", "total_recharge_gift").compareTo(new BigDecimal("20")));
    }
    @Test void settledRechargeRejectsAnotherProviderTransaction() throws Exception {
        assertEquals(200, callback(new PaymentNotifyState()).getStatus());
        Map<String, Object> conflicting = payload();
        conflicting.put("transaction_id", "different-synthetic-transaction");
        PaymentNotifyState state = new PaymentNotifyState();
        retryable(servletCallback(conflicting, state, true, true));
        assertNull(state.getProcessed("http-1"));
        assertEquals("synthetic-transaction",
                db.queryForObject("select transaction_id from t_member_recharge", String.class));
        grantOnce();
    }
    @Test void lostAcknowledgementAfterCommitDoesNotDuplicateWalletCredits() throws Exception {
        PrintWriter lost = new PrintWriter(new StringWriter()) {
            @Override public void write(String response) {
                throw new IllegalStateException("synthetic response loss");
            }
        };
        assertThrows(IllegalStateException.class,
                () -> handler(new PaymentNotifyState()).handle(lost, "lost", "RCH103", "RCH103", payload()));
        grantOnce();
        assertEquals(200, callback(new PaymentNotifyState()).getStatus());
        grantOnce();
    }
    @Test void committedSuccessCacheAndAckFollowActualCommit() throws Exception {
        PaymentNotifyState state=new PaymentNotifyState(){@Override public void markProcessed(String id){
            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            grantOnce();super.markProcessed(id);
        }};
        MockHttpServletResponse result=callback(state);assertEquals(200,result.getStatus());
        assertEquals("{\"code\":\"SUCCESS\",\"message\":\"OK\"}",result.getContentAsString());grantOnce();
    }
    @Test void advisoryCacheOutageDoesNotReverseCommittedSuccessOrDoubleCredit() throws Exception {
        PaymentNotifyState broken=new PaymentNotifyState(){@Override public void markProcessed(String id){throw new IllegalStateException("synthetic cache outage");}};
        MockHttpServletResponse result=callback(broken);assertEquals(200,result.getStatus());assertTrue(result.getContentAsString().contains("SUCCESS"));grantOnce();
        assertEquals(200,callback(new PaymentNotifyState()).getStatus());grantOnce();
    }
    @Test void independentHandlersCachesCannotDoubleCredit() throws Exception {
        ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);
        try{
            Future<String> a=pool.submit(()->{start.await();return invoke(handler(new PaymentNotifyState()),"a");});
            Future<String> b=pool.submit(()->{start.await();return invoke(handler(new PaymentNotifyState()),"b");});
            start.countDown();assertTrue(a.get(15,TimeUnit.SECONDS).contains("SUCCESS"));assertTrue(b.get(15,TimeUnit.SECONDS).contains("SUCCESS"));grantOnce();
        }finally{pool.shutdownNow();}
    }
    @ParameterizedTest @ValueSource(strings={"USERPAYING","CLOSED","NOTPAY"})
    void nonSuccessReceiptDoesNotSetCacheOrGrant(String status) throws Exception {
        PaymentNotifyState state=new PaymentNotifyState();Map<String,Object> p=payload();p.put("trade_state",status);
        MockHttpServletResponse result=servletCallback(p,state,true,true);assertEquals(200,result.getStatus());assertTrue(result.getContentAsString().contains("SUCCESS"));
        assertNull(state.getProcessed("http-1"));noGrant();
    }
    @ParameterizedTest @ValueSource(strings={"amount","mchid","appid","shop","channel","transaction","payer","currency"})
    void verifiedFinancialMismatchFailsClosedWithHttp500(String mismatch) throws Exception {
        PaymentNotifyState state=new PaymentNotifyState();state.markProcessed("http-1");Map<String,Object> p=payload();
        switch(mismatch){
            case "amount":p.put("amount",Collections.singletonMap("total",1));break;
            case "mchid":p.put("mchid","wrong");break;
            case "appid":p.put("appid","wrong");break;
            case "shop":db.update("update t_member_recharge set shop_id=8");break;
            case "channel":db.update("update t_member_recharge set channel='cash'");break;
            case "transaction":p.put("transaction_id","");break;
            case "payer":p.put("payer",Collections.singletonMap("openid","wrong"));break;
            case "currency":Map<String,Object> amount=new HashMap<>();amount.put("total",10000);amount.put("currency","USD");p.put("amount",amount);break;
            default:fail("unknown mismatch");
        }
        retryable(servletCallback(p,state,true,true));noGrant();
    }
    @Test void invalidSignatureCannotEnterSettlement() throws Exception {
        MockHttpServletResponse result=servletCallback(payload(),new PaymentNotifyState(),false,true);assertTrue(result.getContentAsString().contains("FAIL"));noGrant();
    }
    @Test void invalidCipherCannotEnterSettlement() throws Exception {
        MockHttpServletResponse result=servletCallback(payload(),new PaymentNotifyState(),true,false);assertTrue(result.getContentAsString().contains("FAIL"));noGrant();
    }
    @Test void existingOuterTransactionRejectedWithoutGrant() {
        new org.springframework.transaction.support.TransactionTemplate(tx).execute(status->{
            assertThrows(IllegalStateException.class,()->recharge.settleWechatRecharge("RCH103","RCH103",payload()));return null;
        });noGrant();
    }
}
