package com.lanf.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.entity.DrawerSession;
import com.lanf.entity.Order;
import com.lanf.entity.PaymentLedger;
import com.lanf.mapper.DrawerSessionMapper;
import com.lanf.service.impl.DailyCloseServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;

class FinanceProjectionMySqlTest {
 @Test void drawerRowMutationWithoutNewIdsInvalidatesToken() {
  FinanceBridgeScopeTest f=new FinanceBridgeScopeTest();f.setup();
  DrawerSessionMapper m=(DrawerSessionMapper)ReflectionTestUtils.getField(f.s,"drawerSessionMapper");
  DrawerSession drawer=new DrawerSession();drawer.setId(1L);drawer.setVariance_fen(0);
  when(m.selectList(any())).thenAnswer(i->((Wrapper<?>)i.getArgument(0)).getSqlSegment().contains("state")?Collections.emptyList():Collections.singletonList(drawer));
  String token=(String)f.s.precheck(1,7,"2026-10-01").get("precheck_token");assertNotNull(token);drawer.setVariance_fen(500);
  java.util.Date[] win=com.lanf.util.ShopBusinessWindowResolver.settlementWindowFor(f.shop(),java.time.LocalDate.parse("2026-10-01"));
  assertThrows(ApiException.class,()->ReflectionTestUtils.invokeMethod(f.s,"validatePrecheckToken",token,1,7,"2026-10-01",win),"drawer facts belong to the sealed financial read set");
 }
 @Test void realMySqlProxyMaintainsOneReadPointInsideReadCommittedCallerAndRejectsUpdatedOrder() throws Exception {
  Path privateConfig=Paths.get(System.getenv("WI121_MYSQL_RUNTIME"),"private-connection.json");
  Map<?,?> cfg=new ObjectMapper().readValue(Files.readAllBytes(privateConfig),Map.class);
  String url="jdbc:mysql://127.0.0.1:"+cfg.get("port")+"/wi121_synthetic?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
  DriverManagerDataSource ds=new DriverManagerDataSource(url,(String)cfg.get("user"),(String)cfg.get("password"));JdbcTemplate j=new JdbcTemplate(ds);
  String actual=j.queryForObject("SELECT @@datadir",String.class);assertEquals(Paths.get((String)cfg.get("datadir")).toRealPath(),Paths.get(actual).toRealPath());
  assertEquals("wi121_synthetic",j.queryForObject("SELECT DATABASE()",String.class));
  j.execute("CREATE TABLE IF NOT EXISTS t_order(id INT PRIMARY KEY,shop_id INT,merchantId VARCHAR(20),merchant_key VARCHAR(30),transac_status VARCHAR(20),order_receiving VARCHAR(20),is_test INT,order_no VARCHAR(30),pay_time DATETIME,order_time DATETIME,sett_amount DOUBLE,discount_amount DOUBLE,service_fee DOUBLE,refund_amount DOUBLE,pay_amount_gift DOUBLE,payment_method VARCHAR(30)) ENGINE=InnoDB");
  j.execute("CREATE TABLE IF NOT EXISTS t_payment_ledger(id BIGINT PRIMARY KEY,shop_id INT,status VARCHAR(20),order_no VARCHAR(30),channel VARCHAR(30),merchant_key VARCHAR(30),entry_type VARCHAR(20),amount_fen INT,occurred_at DATETIME) ENGINE=InnoDB");
  j.update("DELETE FROM t_payment_ledger");j.update("DELETE FROM t_order");
  j.update("INSERT INTO t_order VALUES(1,1,'1','default','success','rec_order',0,'A','2026-10-01 12:00:00','2026-10-01 10:00:00',100,0,0,0,0,'CASH')");
  j.update("INSERT INTO t_payment_ledger VALUES(1,1,'SUCCEEDED','A','CASH','default','PAYMENT',10000,'2026-10-01 12:00:00')");
  FinanceBridgeScopeTest f=new FinanceBridgeScopeTest();f.setup();AtomicBoolean late=new AtomicBoolean(true);
  when(f.orders.list(any(Wrapper.class))).thenAnswer(i->{
   List<Order> rows=query(j,(QueryWrapper<?>)i.getArgument(0),"t_order",Order.class);
   if(late.compareAndSet(true,false)) {
    CompletableFuture.runAsync(()->j.update("INSERT INTO t_payment_ledger VALUES(2,1,'SUCCEEDED','LATE','CASH','default','PAYMENT',700,'2026-10-01 13:00:00')")).get(5,TimeUnit.SECONDS);
   }
   return rows;
  });
  when(f.funds.selectList(any())).thenAnswer(i->query(j,(QueryWrapper<?>)i.getArgument(0),"t_payment_ledger",PaymentLedger.class));
  DataSourceTransactionManager manager=new DataSourceTransactionManager(ds);
  ProxyFactory pf=new ProxyFactory(f.s);pf.setProxyTargetClass(true);pf.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));
  DailyCloseServiceImpl proxy=(DailyCloseServiceImpl)pf.getProxy();
  TransactionTemplate outer=new TransactionTemplate(manager);outer.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
  Map<?,?> result=outer.execute(status->proxy.generateZReport(1,"2026-10-01"));
  Map<?,?> bridge=(Map<?,?>)result.get("financial_bridge");
  assertEquals(10000L,bridge.get("payment_ledger_net_fen"),"late committed event must not leak into an already established read point");
  assertEquals(10700L,((Map<?,?>)proxy.generateZReport(1,"2026-10-01").get("financial_bridge")).get("payment_ledger_net_fen"));
  String token=(String)proxy.precheck(1,7,"2026-10-01").get("precheck_token");assertNotNull(token);
  j.update("UPDATE t_order SET sett_amount=110 WHERE id=1");
  ApiException failure=assertThrows(ApiException.class,()->proxy.settle(1,7,"2026-10-01",token,null,false,"row-drift","ALL"));
  assertEquals("WATERMARK_CHANGED",failure.getErrorCode());
 }
 private <T> List<T> query(JdbcTemplate j,QueryWrapper<?> q,String table,Class<T> type) {
  String segment=q.getSqlSegment();Matcher matcher=Pattern.compile(Pattern.quote("#{ew.paramNameValuePairs.")+"([^}]+)}").matcher(segment);List<Object> args=new ArrayList<>();StringBuffer sql=new StringBuffer();
  while(matcher.find()){args.add(q.getParamNameValuePairs().get(matcher.group(1)));matcher.appendReplacement(sql,"?");}matcher.appendTail(sql);
  return j.query("SELECT * FROM "+table+" WHERE "+sql.toString(),new BeanPropertyRowMapper<>(type),args.toArray());
 }
}
