package com.lanf.ai;
import com.lanf.ai.service.McpStrategyCommandService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.core.io.FileSystemResource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
/** Explicit local-only opt in. Executes actual V075 against an isolated MySQL database. */
@EnabledIfEnvironmentVariable(named="WI114_MYSQL_URL",matches="jdbc:mysql://127[.]0[.]0[.]1:34114/wi114.*")
class McpStrategyMySqlIntegrationTest extends McpStrategyTransactionTest {
 McpStrategyCommandService proxied;
 @Override javax.sql.DataSource createDataSource(){return new DriverManagerDataSource(System.getenv("WI114_MYSQL_URL"),System.getenv("WI114_MYSQL_USER"),System.getenv("WI114_MYSQL_PASSWORD"));}
 @Override void createSchema(){
  for(String table:Arrays.asList("t_mcp_strategy_command","t_store_solver_strategy_config","t_access_approval","t_api_permission","t_permission"))jdbc.execute("DROP TABLE IF EXISTS "+table);
  try {
   String historical=new String(Files.readAllBytes(Paths.get("src/main/resources/db/migration/V056__add_restaurant_ops_and_factory_bom.sql")),StandardCharsets.UTF_8);
   int start=historical.indexOf("CREATE TABLE IF NOT EXISTS `t_store_solver_strategy_config`");
   jdbc.execute(historical.substring(start,historical.indexOf(';',start)+1));
   jdbc.execute("CREATE TABLE t_permission (permission_code VARCHAR(128) PRIMARY KEY,permission_name VARCHAR(128),module VARCHAR(64),remark VARCHAR(255),sort_order INT) ENGINE=InnoDB");
   jdbc.execute("CREATE TABLE t_api_permission (method VARCHAR(16),path_pattern VARCHAR(255),permission_code VARCHAR(128),remark VARCHAR(255),UNIQUE KEY(method,path_pattern)) ENGINE=InnoDB");
   try(Connection connection=ds.getConnection()){ScriptUtils.executeSqlScript(connection,new FileSystemResource("src/main/resources/db/migration/V075__mcp_strategy_commands.sql"));}
   jdbc.execute("CREATE TABLE t_access_approval (id INT AUTO_INCREMENT PRIMARY KEY,approval_no VARCHAR(64),permission_code VARCHAR(64),operator_id INT,authorizer_id INT,shop_id INT,biz_type VARCHAR(64),biz_id VARCHAR(128),amount DECIMAL(10,2),reason VARCHAR(100),auth_method VARCHAR(20),status VARCHAR(20),token_hash VARCHAR(64),token_value VARCHAR(512),binding_version INT,max_amount DECIMAL(10,2),expires_at TIMESTAMP NULL,request_id VARCHAR(64),terminal_id VARCHAR(64),created_at TIMESTAMP NULL,consumed_at TIMESTAMP NULL,approval_code VARCHAR(64)) ENGINE=InnoDB");
  }catch(Exception e){throw new IllegalStateException(e);}
 }
 @Override @BeforeEach void setup(){
  super.setup();ProxyFactory factory=new ProxyFactory(commands);factory.setProxyTargetClass(true);
  factory.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(ds),new AnnotationTransactionAttributeSource()));
  proxied=(McpStrategyCommandService)factory.getProxy();
 }
 @Override Map<String,Object> apply(Map<String,Object>a){return proxied.apply(a);}
 @Test void actualMigrationUsesInnoDbBinaryKeysAndExactPermissions(){
  assertTrue(org.springframework.aop.support.AopUtils.isAopProxy(proxied));
  assertEquals("InnoDB",jdbc.queryForObject("SELECT ENGINE FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='t_mcp_strategy_command'",String.class));
  assertEquals("ascii_bin",jdbc.queryForObject("SELECT COLLATION_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='t_mcp_strategy_command' AND COLUMN_NAME='idempotency_key'",String.class));
  assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM t_api_permission",Integer.class));
  assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM t_permission",Integer.class));
 }
 @Test void repeatableReadSnapshotStillFindsCommittedReceipt() throws Exception {
  Map<String,Object>a=args("current-read",0);token(a,2);
  java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newSingleThreadExecutor();
  java.util.concurrent.CountDownLatch snapshot=new java.util.concurrent.CountDownLatch(1),written=new java.util.concurrent.CountDownLatch(1);
  java.util.concurrent.Future<Map<String,Object>> retry=pool.submit(()->{context(7);try{return tx.execute(status->{
   jdbc.queryForObject("SELECT COUNT(*) FROM t_mcp_strategy_command",Long.class);snapshot.countDown();
   try{assertTrue(written.await(10,java.util.concurrent.TimeUnit.SECONDS));}catch(InterruptedException e){throw new RuntimeException(e);}
   return proxied.apply(a);
  });}finally{org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();}});
  try{assertTrue(snapshot.await(10,java.util.concurrent.TimeUnit.SECONDS));Map<String,Object>first=apply(a);written.countDown();assertEquals(first,retry.get(15,java.util.concurrent.TimeUnit.SECONDS));assertEquals(1L,version());}
  finally{written.countDown();pool.shutdownNow();}
 }
 @Test void binaryIdempotencyKeysRemainDistinct() {
  Map<String,Object>lower=args("case-key",0);token(lower,2);apply(lower);
  Map<String,Object>upper=args("CASE-KEY",1);token(upper,2);apply(upper);
  assertEquals(2,count("t_mcp_strategy_command"));assertEquals(2L,version());
 }
 @Test void forwardMigrationPreservesExistingStrategy() throws Exception {
  jdbc.execute("DROP TABLE t_mcp_strategy_command");jdbc.execute("ALTER TABLE t_store_solver_strategy_config DROP COLUMN version");
  jdbc.update("INSERT INTO t_store_solver_strategy_config(shop_id,solver_mode,last_idempotency_key,cold_drink_weight) VALUES(3,'PROFIT_MAX','historical-key',2.25)");
  try(Connection connection=ds.getConnection()){ScriptUtils.executeSqlScript(connection,new FileSystemResource("src/main/resources/db/migration/V075__mcp_strategy_commands.sql"));}
  assertEquals(0L,version());assertEquals("historical-key",jdbc.queryForObject("SELECT last_idempotency_key FROM t_store_solver_strategy_config WHERE shop_id=3",String.class));
  assertEquals(0,new java.math.BigDecimal("2.25").compareTo(jdbc.queryForObject("SELECT cold_drink_weight FROM t_store_solver_strategy_config WHERE shop_id=3",java.math.BigDecimal.class)));
 }

}
