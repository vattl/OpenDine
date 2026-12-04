package com.lanf.ai;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.lanf.access.service.ApprovalService;
import com.lanf.ai.service.*;
import com.lanf.common.ApiException;
import com.lanf.entity.AccessApproval;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.mapper.AccessApprovalMapper;
import com.lanf.constant.AdminDataScope;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import org.apache.ibatis.mapping.Environment;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class McpStrategyTransactionTest {
 JdbcTemplate jdbc; TransactionTemplate tx; ApprovalService approval; McpMerchantGuard guard; IAdminPermissionService perms;
 McpStrategyCommandService commands; javax.sql.DataSource ds;
 @BeforeEach void setup() {
  ds=createDataSource();
  jdbc=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
  createSchema();
  MybatisConfiguration config=new MybatisConfiguration();config.setMapUnderscoreToCamelCase(false);
  config.setEnvironment(new Environment("mcp-test",new SpringManagedTransactionFactory(),ds));config.addMapper(AccessApprovalMapper.class);
  SqlSessionTemplate session=new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
  approval=new ApprovalService();ReflectionTestUtils.setField(approval,"approvalMapper",session.getMapper(AccessApprovalMapper.class));
  perms=mock(IAdminPermissionService.class);when(perms.getPermissionCodesByAdminId(anyInt())).thenReturn(new HashSet<>(Arrays.asList(McpMerchantGuard.VIEW,McpMerchantGuard.MANAGE)));
  IAdminShopAccessService shops=mock(IAdminShopAccessService.class);when(shops.resolveScope(anyInt())).thenReturn(AdminDataScope.SHOP);when(shops.listAccessibleShopIds(anyInt())).thenReturn(Collections.singleton(3));
  com.lanf.mapper.AdminMapper admins=mock(com.lanf.mapper.AdminMapper.class);
  com.lanf.entity.Admin manager=new com.lanf.entity.Admin();manager.setId(9);manager.setAccountStatus(com.lanf.entity.Admin.STATUS_ACTIVE);manager.setPassword(com.lanf.util.AdminPasswordUtil.encode("synthetic-test-password"));
  when(admins.selectOne(any())).thenReturn(manager);
  when(perms.getPermissionCodesByAdminId(9)).thenReturn(Collections.singleton("ai:strategy:manage:approve"));
  ReflectionTestUtils.setField(approval,"adminMapper",admins);ReflectionTestUtils.setField(approval,"adminPermissionService",perms);ReflectionTestUtils.setField(approval,"adminShopAccessService",shops);
  ReflectionTestUtils.setField(approval,"rateLimitService",mock(com.lanf.access.service.ApprovalRateLimitService.class));
  guard=new McpMerchantGuard(perms,shops);commands=new McpStrategyCommandService(jdbc,approval,guard);context(7);
 }
 javax.sql.DataSource createDataSource(){JdbcDataSource source=new JdbcDataSource();source.setURL("jdbc:h2:mem:mcp"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");return source;}
 void createSchema(){
  jdbc.execute("CREATE TABLE t_store_solver_strategy_config (shop_id INT PRIMARY KEY,solver_mode VARCHAR(32),cold_drink_weight DECIMAL(5,2),foil_pot_weight DECIMAL(5,2),grill_fast_weight DECIMAL(5,2),grill_slow_weight DECIMAL(5,2),last_idempotency_key VARCHAR(128),version BIGINT NOT NULL DEFAULT 0,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
  jdbc.execute("CREATE TABLE t_mcp_strategy_command (shop_id INT,idempotency_key VARCHAR(128),operator_id INT,terminal_id VARCHAR(64),request_id VARCHAR(64),command_hash VARCHAR(64),expected_version BIGINT,result_version BIGINT,solver_mode VARCHAR(32),PRIMARY KEY(shop_id,idempotency_key))");
  jdbc.execute("CREATE TABLE t_access_approval (id INT AUTO_INCREMENT PRIMARY KEY,approval_no VARCHAR(64),permission_code VARCHAR(64),operator_id INT,authorizer_id INT,shop_id INT,biz_type VARCHAR(64),biz_id VARCHAR(128),amount DECIMAL(10,2),reason VARCHAR(100),auth_method VARCHAR(20),status VARCHAR(20),token_hash VARCHAR(64),token_value VARCHAR(512),binding_version INT,max_amount DECIMAL(10,2),expires_at TIMESTAMP,request_id VARCHAR(64),terminal_id VARCHAR(64),created_at TIMESTAMP,consumed_at TIMESTAMP,approval_code VARCHAR(64))");
 }
 @AfterEach void cleanup(){RequestContextHolder.resetRequestAttributes();}
 void context(int actor){MockHttpServletRequest r=new MockHttpServletRequest("POST","/admin/mcp/v1/tools/execute");r.setAttribute(SysInterceptor.ATTR_ADMIN_ID,actor);r.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID,3);RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(r));}
 Map<String,Object> args(String key,long expected){Map<String,Object>a=new LinkedHashMap<>();a.put("shop_id",3);a.put("solver_mode","RELIEVE_GRILL");a.put("expected_version",expected);a.put("idempotency_key",key);a.put("terminal_id","term-1");a.put("request_id","request-"+key);return a;}
 @SuppressWarnings("unchecked") String token(Map<String,Object>a,int binding){
  Map<String,Object> ctx=(Map<String,Object>)commands.preview(a).get("approval_context");
  Map<String,Object> issued=tx.execute(status->approval.authorizeAndCreateToken(guard.actor(),3,McpMerchantGuard.MANAGE,
    "MCP_STRATEGY",(String)ctx.get("bizId"),null,"synthetic test","manager","synthetic-test-password","PASSWORD",
    (String)a.get("request_id"),(String)a.get("terminal_id"),binding));
  String raw=(String)issued.get("approvalToken");a.put("approval_token",raw);return raw;
 }
 @Test void exactApprovalPermissionIsEnforced(){
  Map<String,Object>a=args("denied-approver",0);
  when(perms.getPermissionCodesByAdminId(9)).thenReturn(Collections.singleton("access:approve"));
  assertThrows(ApiException.class,()->token(a,2));assertEquals(0,count("t_access_approval"));
 }

 Map<String,Object> apply(Map<String,Object>a){return tx.execute(s -> commands.apply(a));}
 long count(String table){return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Long.class);}
 long version(){return jdbc.queryForObject("SELECT version FROM t_store_solver_strategy_config WHERE shop_id=3",Long.class);}
 @Test void durableRetryAfterLaterWriteAndFreshInstance(){
  Map<String,Object>a=args("a",0);token(a,2);Map<String,Object> first=apply(a);assertEquals(1L,version());assertEquals("SAVED",first.get("persistence"));assertEquals("NOT_EXECUTED",first.get("solver_execution"));
  Map<String,Object>b=args("b",1);b.put("solver_mode","PROFIT_MAX");token(b,2);apply(b);assertEquals(2L,version());
  commands=new McpStrategyCommandService(new JdbcTemplate(ds),approval,guard);
  assertEquals(first,apply(a));assertEquals(2L,version());assertEquals(2,count("t_mcp_strategy_command"));
  a.put("solver_mode","BALANCED");assertThrows(ApiException.class,()->apply(a));a.put("solver_mode","RELIEVE_GRILL");context(8);assertThrows(ApiException.class,()->apply(a));
 }
 @Test void strictApprovalRejectsLegacyWrongBindingsAndReplay(){
  Map<String,Object>a=args("a",0);token(a,1);assertThrows(ApiException.class,()->apply(a));assertEquals(0,count("t_store_solver_strategy_config"));
  token(a,2);String raw=(String)a.get("approval_token");
  for(String field:Arrays.asList("request_id","terminal_id","solver_mode","expected_version")){
   Object old=a.get(field);a.put(field,"expected_version".equals(field)?1L:"solver_mode".equals(field)?"BALANCED":"other");
   assertThrows(ApiException.class,()->apply(a));a.put(field,old);
  }
  apply(a);Map<String,Object>b=args("b",1);b.put("approval_token",raw);assertThrows(ApiException.class,()->apply(b));assertEquals(1L,version());
 }
 @Test void receiptFailureRollsBackRealApprovalAndStrategy(){
  Map<String,Object>a=args("rollback",0);String raw=token(a,2);
  jdbc.execute("ALTER TABLE t_mcp_strategy_command ADD CONSTRAINT reject_receipts CHECK (result_version < 0)");
  assertThrows(RuntimeException.class,()->apply(a));assertEquals(0,count("t_store_solver_strategy_config"));assertEquals(0,count("t_mcp_strategy_command"));
  assertEquals("APPROVED",jdbc.queryForObject("SELECT status FROM t_access_approval WHERE token_hash=?",String.class,ApprovalService.sha256(raw)));
  jdbc.execute("ALTER TABLE t_mcp_strategy_command DROP CONSTRAINT reject_receipts");apply(a);assertEquals(1L,version());
 }
 @Test void failedUpdateRollsBackApprovalWithoutMemoryFallback(){
  Map<String,Object>a=args("reject",0);String raw=token(a,2);
  jdbc.execute("ALTER TABLE t_store_solver_strategy_config ADD CONSTRAINT reject_mode CHECK(solver_mode<>'RELIEVE_GRILL')");
  assertThrows(RuntimeException.class,()->apply(a));assertEquals(0,count("t_store_solver_strategy_config"));
  assertEquals("APPROVED",jdbc.queryForObject("SELECT status FROM t_access_approval WHERE token_hash=?",String.class,ApprovalService.sha256(raw)));
 }
 @Test void concurrentSameKeyEmptyRowAndDifferentKeysSameVersion() throws Exception {
  Map<String,Object>a=args("same",0);token(a,2);race(a,a,true);assertEquals(1L,version());assertEquals(1,count("t_mcp_strategy_command"));
  Map<String,Object>b=args("b",1),c=args("c",1);token(b,2);token(c,2);race(b,c,false);assertEquals(2L,version());assertEquals(2,count("t_mcp_strategy_command"));
 }
 void race(Map<String,Object>a,Map<String,Object>b,boolean both) throws Exception {
  ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);List<Future<Boolean>> futures=new ArrayList<>();
  for(Map<String,Object> arg:Arrays.asList(a,b)) futures.add(pool.submit(()->{context(7);try{start.await();McpStrategyCommandService instance=new McpStrategyCommandService(new JdbcTemplate(ds),approval,guard);tx.execute(s->instance.apply(arg));return true;}catch(ApiException e){return false;}finally{RequestContextHolder.resetRequestAttributes();}}));
  start.countDown();int ok=0;try{for(Future<Boolean> f:futures)if(f.get(20,TimeUnit.SECONDS))ok++;}finally{pool.shutdownNow();}assertEquals(both?2:1,ok);
 }
 @Test void invalidArgumentsAndScopeDeniedBeforePersistence(){
  Map<String,Object>a=args("a",0);a.put("store_id",4);assertThrows(ApiException.class,()->apply(a));a.remove("store_id");
  for(String field:Arrays.asList("idempotency_key","expected_version","request_id","terminal_id")){Object old=a.remove(field);assertThrows(ApiException.class,()->apply(a));a.put(field,old);}
  a.put("solver_mode","invented");assertThrows(ApiException.class,()->apply(a));assertEquals(0,count("t_store_solver_strategy_config"));
 }
}
