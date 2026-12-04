package com.lanf.ai;
import com.lanf.ai.service.impl.AiMcpToolServiceImpl;
import com.lanf.ai.mapper.StoreSolverStrategyConfigMapper;
import com.lanf.ai.entity.StoreSolverStrategyConfig;
import com.lanf.common.ApiException;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
public class AiMcpTruthBoundaryTest {
 private com.lanf.ai.service.McpMerchantGuard guard;
 @org.junit.Before public void openAuthority(){guard=McpTestAuthority.open();}
 @org.junit.After public void closeAuthority(){McpTestAuthority.close();}
 private AiMcpToolServiceImpl service(){AiMcpToolServiceImpl s=new AiMcpToolServiceImpl();ReflectionTestUtils.setField(s,"merchantGuard",guard);return s;}
 private Map<String,Object> args(){Map<String,Object>a=new HashMap<>();a.put("shop_id",3);a.put("solver_mode","RELIEVE_GRILL");a.put("manager_confirmed",true);a.put("idempotency_key","truth-1");return a;}
 @Test public void unavailableReadsNeverInventObservations(){
  AiMcpToolServiceImpl s=service();
  for(String tool:Arrays.asList("get_store_operation_metrics","analyze_menu_profit_matrix","get_kds_load_and_bottleneck","calc_factory_supply_plan")){
   Map<String,Object>r=s.executeTool(tool,args()); assertEquals("WI110_AI_TRUTH_BOUNDARY "+tool,"UNKNOWN",r.get("status"));
   assertEquals("UNAVAILABLE",r.get("source"));assertEquals("NONE",r.get("completeness"));assertTrue(r.containsKey("period"));
   assertFalse(r.containsKey("daily_avg_revenue_fen"));assertFalse(r.containsKey("current_grill_backlog_skewers"));assertFalse(r.containsKey("skewer_bom_plans"));assertFalse(r.containsKey("apriori_checkout_upsell_strategy"));
  }
 }
 @Test public void readFailureCannotBecomeMemoryAuthority(){AiMcpToolServiceImpl s=service();StoreSolverStrategyConfigMapper m=mock(StoreSolverStrategyConfigMapper.class);ReflectionTestUtils.setField(s,"strategyConfigMapper",m);when(m.selectById(3)).thenThrow(new RuntimeException("db unavailable"));assertThrows(ApiException.class,()->s.getStoreSolverStrategy(3));}
 private com.lanf.ai.service.McpStrategyCommandService command(org.springframework.jdbc.core.JdbcTemplate jdbc){return new com.lanf.ai.service.McpStrategyCommandService(jdbc,mock(com.lanf.access.service.ApprovalService.class),guard);}
 private Map<String,Object> commandArgs(){Map<String,Object>a=args();a.put("expected_version",0);a.put("request_id","truth-request");a.put("terminal_id","truth-terminal");a.put("approval_token","truth-token");return a;}
 @Test public void missingKeyRejectedBeforePersistence(){org.springframework.jdbc.core.JdbcTemplate j=mock(org.springframework.jdbc.core.JdbcTemplate.class);Map<String,Object>a=commandArgs();a.remove("idempotency_key");assertThrows(ApiException.class,()->command(j).apply(a));verifyNoInteractions(j);}
 @Test public void unsupportedModeRejectedBeforePersistence(){org.springframework.jdbc.core.JdbcTemplate j=mock(org.springframework.jdbc.core.JdbcTemplate.class);Map<String,Object>a=commandArgs();a.put("solver_mode","ARBITRARY");assertThrows(ApiException.class,()->command(j).apply(a));verifyNoInteractions(j);}
 @Test public void storageFailureCannotBecomeMemorySuccess(){org.springframework.jdbc.core.JdbcTemplate j=mock(org.springframework.jdbc.core.JdbcTemplate.class);when(j.update(anyString(),any(Object[].class))).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("db unavailable"));assertThrows(RuntimeException.class,()->command(j).apply(commandArgs()));}
}
