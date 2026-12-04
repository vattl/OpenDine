package com.lanf.ai;
import com.lanf.ai.service.impl.AiMcpToolServiceImpl;
import com.lanf.common.ApiException;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class McpTruthIntegrationBoundaryTest {
 @Test void callerShopAndConfirmationCannotAuthorizeMerchantTools() {
  AiMcpToolServiceImpl service=new AiMcpToolServiceImpl();
  Map<String,Object> args=new LinkedHashMap<>();args.put("shop_id",3);args.put("manager_confirmed",true);
  for(String tool:Arrays.asList("get_store_operation_metrics","analyze_menu_profit_matrix","get_kds_load_and_bottleneck","calc_factory_supply_plan","apply_profit_boost_strategy")) {
   ApiException denied=assertThrows(ApiException.class,()->service.executeTool(tool,args),"public merchant authority must fail closed: "+tool);
   assertEquals("MCP_ADMIN_REQUIRED",denied.getErrorCode());
  }
 }
}
