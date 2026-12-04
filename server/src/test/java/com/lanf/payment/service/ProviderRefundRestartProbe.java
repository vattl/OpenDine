package com.lanf.payment.service;
import com.alibaba.druid.pool.DruidDataSource;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.lanf.mapper.*;
import com.lanf.service.*;
import com.lanf.service.impl.*;
import com.lanf.payment.channel.wechat.*;
import com.lanf.schedule.WechatRefundQueryScheduler;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import org.springframework.http.MediaType;
import java.security.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/** A genuinely new JVM resumes an existing durable request; it never recreates/seeds fixture tables. */
public class ProviderRefundRestartProbe extends ProviderRefundProtocolMySqlTest {
 public static void main(String[] args) throws Exception {
  ds=new DruidDataSource();ds.setUrl(System.getenv("WI126_MYSQL_URL").replace("/wi126_synthetic?","/wi126_protocol?"));ds.setUsername("root");ds.setPassword("");ds.init();
  try {
   db=new JdbcTemplate(ds);if(!"wi126_protocol".equals(db.queryForObject("SELECT DATABASE()",String.class)))throw new IllegalStateException("owned schema mismatch");
   tm=new DataSourceTransactionManager(ds);MybatisSqlSessionFactoryBean f=new MybatisSqlSessionFactoryBean();f.setDataSource(ds);MybatisConfiguration c=new MybatisConfiguration();c.setMapUnderscoreToCamelCase(false);c.addMapper(OrderMapper.class);c.addMapper(PaymentLedgerMapper.class);f.setConfiguration(c);GlobalConfig g=new GlobalConfig();g.setBanner(false);f.setGlobalConfig(g);ss=new SqlSessionTemplate(f.getObject());
   IOrderServiceImpl orders=new IOrderServiceImpl();field(orders,"baseMapper",ss.getMapper(OrderMapper.class));PaymentLedgerServiceImpl money=new PaymentLedgerServiceImpl();field(money,"baseMapper",ss.getMapper(PaymentLedgerMapper.class));PaymentRefundLedger ledger=proxy(new PaymentRefundLedger(db));
   PaymentRefundLedger.Entry persisted=ledger.findByIdempotencyKey(7,"process");if(persisted==null||!"REQUESTED".equals(persisted.status))throw new IllegalStateException("committed request missing at new JVM entry");
   WechatRefundSettlementService raw=new WechatRefundSettlementService(orders,ledger,mock(InviteService.class));field(raw,"paymentLedgerService",money);WechatRefundSettlementService settlement=proxy(raw);
   KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");gen.initialize(2048);keys=gen.generateKeyPair();ProviderRefundRestartProbe fixture=new ProviderRefundRestartProbe();
   WechatMerchantKeyStore.ResolvedMerchant m=new WechatMerchantKeyStore.ResolvedMerchant();m.dbConfigId=9L;m.dbConfigVersion=2;m.mchId="MCH-7";m.serialNo="SYNTHETIC_MERCHANT";m.platformPubKeyId="SYNTHETIC_PLATFORM";m.privateKey=keys.getPrivate();m.wechatPublicKey=keys.getPublic();m.refundNotifyUrl="https://invalid.example.test/refund";WechatMerchantKeyStore store=mock(WechatMerchantKeyStore.class);when(store.resolveBound(9L,2,7)).thenReturn(m);
   RestTemplate transport=new RestTemplate();MockRestServiceServer remote=MockRestServiceServer.bindTo(transport).build();WechatJsapiChannel channel=new WechatJsapiChannel();field(channel,"merchantKeyStore",store);field(channel,"paymentRefundLedger",ledger);field(channel,"objectMapper",json);field(channel,"restTemplate",transport);
   String body=json.writeValueAsString(fixture.evidence(persisted.outRefundNo,persisted.requestedFen,"SUCCESS"));remote.expect(requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds/"+persisted.outRefundNo)).andRespond(withSuccess(body,MediaType.APPLICATION_JSON).headers(fixture.signed(body,false)));
   new WechatRefundQueryScheduler(ledger,orders,channel,settlement).reconcilePendingWechatRefunds();remote.verify();if(!"SUCCESS".equals(ledger.findByIdempotencyKey(7,"process").status)||db.queryForObject("SELECT COUNT(*) FROM t_payment_ledger WHERE entry_type='REFUND'",Integer.class)!=1)throw new IllegalStateException("new JVM recovery did not settle exactly once");
   System.out.println("FRESH_JVM_PROVIDER_RECOVERY_PASS original=10 binding=9/2/MCH-7 transaction=TX-1 requested=400 controlled_signed_query=true");
  } finally {ds.close();}
 }
}
