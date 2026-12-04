package com.lanf.service;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.receivable.entity.ReceivableLedger;
import com.lanf.receivable.mapper.*;
import com.lanf.receivable.service.ReceivableService;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class ReceivableCollectionMySqlTest {
 @Test void realCollectionAndReplayAppendOnlyArOnceAndDoNotDuplicatePaymentLedger() throws Exception {
  Map<?,?> cfg=new ObjectMapper().readValue(Files.readAllBytes(Paths.get(System.getenv("WI121_MYSQL_RUNTIME"),"private-connection.json")),Map.class);
  String prefix="jdbc:mysql://127.0.0.1:"+cfg.get("port")+"/";
  String suffix="?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
  DriverManagerDataSource admin=new DriverManagerDataSource(prefix+"wi121_synthetic"+suffix,(String)cfg.get("user"),(String)cfg.get("password"));JdbcTemplate a=new JdbcTemplate(admin);
  assertEquals(Paths.get((String)cfg.get("datadir")).toRealPath(),Paths.get(a.queryForObject("SELECT @@datadir",String.class)).toRealPath());a.execute("CREATE DATABASE IF NOT EXISTS wi121_ar");
  DriverManagerDataSource ds=new DriverManagerDataSource(prefix+"wi121_ar"+suffix,(String)cfg.get("user"),(String)cfg.get("password"));JdbcTemplate j=new JdbcTemplate(ds);
  String ddl=new String(Files.readAllBytes(Paths.get("src/main/resources/db/migration/V028__receivables_system.sql")),java.nio.charset.StandardCharsets.UTF_8).split("SET @dbname")[0];
  for(String stmt:ddl.split(";"))if(!stmt.trim().isEmpty())j.execute(stmt);
  j.update("DELETE FROM t_receivable_ledger");j.update("DELETE FROM t_receivable_claim");j.update("DELETE FROM t_receivable_account");
  j.execute("CREATE TABLE IF NOT EXISTS t_payment_ledger(id BIGINT PRIMARY KEY,amount_fen INT)");j.update("DELETE FROM t_payment_ledger");j.update("INSERT INTO t_payment_ledger VALUES(1,123)");
  j.update("INSERT INTO t_receivable_account(id,account_no,merchant_id,scope_type,shop_id,customer_name,credit_limit_fen,outstanding_fen,status) VALUES(1,'AR','1','SHOP',1,'synthetic',100000,10000,'ACTIVE')");
  j.update("INSERT INTO t_receivable_claim(id,claim_no,request_id,merchant_id,shop_id,account_id,order_no,original_amount_fen,outstanding_fen,due_date,status,charged_at) VALUES(1,'CLAIM','charge','1',1,1,'AR-ORDER',10000,10000,'2026-10-31','OPEN','2026-10-01 08:00:00')");
  j.update("INSERT INTO t_receivable_ledger(ledger_no,request_id,merchant_id,shop_id,account_id,claim_id,order_no,entry_type,amount_fen,business_day,occurred_at) VALUES('CHARGE','charge','1',1,1,1,'AR-ORDER','CHARGE',10000,'2026-10-01','2026-10-01 08:00:00')");
  MybatisSqlSessionFactoryBean factory=new MybatisSqlSessionFactoryBean();factory.setDataSource(ds);MybatisConfiguration config=new MybatisConfiguration();GlobalConfig global=new GlobalConfig();global.setBanner(false);global.setDbConfig(new GlobalConfig.DbConfig());config.setGlobalConfig(global);config.setMapUnderscoreToCamelCase(false);config.addMapper(ReceivableAccountMapper.class);config.addMapper(ReceivableClaimMapper.class);config.addMapper(ReceivableLedgerMapper.class);factory.setConfiguration(config);factory.setGlobalConfig(global);
  SqlSessionTemplate sql=new SqlSessionTemplate(factory.getObject());ReceivableService service=new ReceivableService();ReflectionTestUtils.setField(service,"accountMapper",sql.getMapper(ReceivableAccountMapper.class));ReflectionTestUtils.setField(service,"claimMapper",sql.getMapper(ReceivableClaimMapper.class));ReflectionTestUtils.setField(service,"ledgerMapper",sql.getMapper(ReceivableLedgerMapper.class));ReflectionTestUtils.setField(service,"clock",Clock.fixed(Instant.parse("2026-10-01T04:00:00Z"),ZoneId.of("Asia/Shanghai")));
  ProxyFactory pf=new ProxyFactory(service);pf.setProxyTargetClass(true);pf.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(ds),new AnnotationTransactionAttributeSource()));ReceivableService proxy=(ReceivableService)pf.getProxy();
  ReceivableLedger first=proxy.collect(1,7,"1",1L,4000L,"WECHAT","collection-once","synthetic",null);
  ReceivableLedger replay=proxy.collect(1,7,"1",1L,4000L,"WECHAT","collection-once","synthetic",null);assertEquals(first.getId(),replay.getId());
  assertEquals(2,j.queryForObject("SELECT COUNT(*) FROM t_receivable_ledger",Integer.class));assertEquals(1,j.queryForObject("SELECT COUNT(*) FROM t_payment_ledger",Integer.class));assertEquals(123,j.queryForObject("SELECT amount_fen FROM t_payment_ledger WHERE id=1",Integer.class));assertEquals(6000L,j.queryForObject("SELECT outstanding_fen FROM t_receivable_claim WHERE id=1",Long.class));
  com.lanf.receivable.model.ReceivableWindowSummary summary=proxy.summarizeWindow("1",1,java.sql.Timestamp.valueOf("2026-10-01 04:00:00"),java.sql.Timestamp.valueOf("2026-10-02 04:00:00"));assertEquals(4000L,summary.getCollectedFen());assertEquals(6000L,summary.getOutstandingFen());
 }
}
