package com.lanf.ai;
import com.lanf.ai.controller.*;
import com.lanf.ai.service.*;
import com.lanf.ai.service.impl.AiMcpToolServiceImpl;
import com.lanf.config.DbApiPermissionMapping;
import com.lanf.constant.AdminDataScope;
import com.lanf.entity.Admin;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.security.*;
import com.lanf.service.*;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import com.lanf.common.ApiException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class McpAdminMvcSecurityTest {
 MockMvc mvc; IAdminService admins; IAdminPermissionService permissions; IAiLlmBridgeService llm;
 Admin admin; JwtTokenService jwt=new JwtTokenService("test-current-secret-must-have-at-least-32-bytes","");
 @RestControllerAdvice static class Errors {
  @ExceptionHandler(ApiException.class) @ResponseBody Map<String,Object> error(ApiException ex){return Collections.singletonMap("error",ex.getErrorCode());}
 }
 @BeforeEach void setup(){
  permissions=mock(IAdminPermissionService.class);when(permissions.getPermissionCodesByAdminId(7)).thenReturn(new HashSet<>(Arrays.asList(McpMerchantGuard.VIEW,McpMerchantGuard.MANAGE)));
  IAdminShopAccessService shops=mock(IAdminShopAccessService.class);when(shops.resolveScope(7)).thenReturn(AdminDataScope.SHOP);when(shops.listAccessibleShopIds(7)).thenReturn(Collections.singleton(3));
  admins=mock(IAdminService.class);admin=new Admin();admin.setId(7);admin.setTokenVersion(0);when(admins.getById(7)).thenReturn(admin);
  SysInterceptor sys=new SysInterceptor();ReflectionTestUtils.setField(sys,"adminPermissionService",permissions);ReflectionTestUtils.setField(sys,"adminShopAccessService",shops);
  ReflectionTestUtils.setField(sys,"adminService",admins);ReflectionTestUtils.setField(sys,"jwtTokenService",jwt);ReflectionTestUtils.setField(sys,"shopService",mock(IShopService.class));ReflectionTestUtils.setField(sys,"securityAuditService",mock(SecurityAuditService.class));
  DbApiPermissionMapping mappings=mock(DbApiPermissionMapping.class);when(mappings.getRequiredPermission(anyString(),anyString())).thenReturn(McpMerchantGuard.VIEW);ReflectionTestUtils.setField(sys,"dbApiPermissionMapping",mappings);
  McpMerchantGuard guard=new McpMerchantGuard(permissions,shops);AiMcpToolServiceImpl service=new AiMcpToolServiceImpl();ReflectionTestUtils.setField(service,"merchantGuard",guard);
  AiMcpController publicController=new AiMcpController();ReflectionTestUtils.setField(publicController,"mcpToolService",service);ReflectionTestUtils.setField(publicController,"merchantGuard",guard);llm=mock(IAiLlmBridgeService.class);ReflectionTestUtils.setField(publicController,"llmBridgeService",llm);
  mvc=MockMvcBuilders.standaloneSetup(publicController,new AdminAiMcpController(publicController,guard,new McpStrategyCommandService(mock(org.springframework.jdbc.core.JdbcTemplate.class),mock(com.lanf.access.service.ApprovalService.class),guard)))
   .addMappedInterceptors(new String[]{"/admin/**"},sys).setControllerAdvice(new Errors()).build();
 }
 String token(String subject,int version){Map<String,Object> c=new HashMap<>();c.put("tokenVersion",version);return "Bearer "+jwt.createToken("7",subject,60000,c);}
 @Test void publicMerchantToolsAliasesConfigChatAlwaysDeny() throws Exception {
  for(String tool:McpMerchantGuard.TOOLS){
   mvc.perform(post("/mcp/v1/tools/"+tool).contentType("application/json").content("{\"shop_id\":3,\"manager_confirmed\":true}")).andExpect(jsonPath("$.error").value("MCP_ADMIN_REQUIRED"));
   mvc.perform(post("/mcp/v1/tools/execute").header("Authorization",token("admin",0)).contentType("application/json").content("{\"name\":\""+tool+"\",\"arguments\":{\"shop_id\":3}}")).andExpect(jsonPath("$.error").value("MCP_ADMIN_REQUIRED"));
  }
  mvc.perform(get("/mcp/v1/config")).andExpect(jsonPath("$.error").value("MCP_ADMIN_REQUIRED"));
  mvc.perform(post("/mcp/v1/chat").contentType("application/json").content("{\"mode\":\"merchant\",\"shop_id\":3,\"prompt\":\"test\"}")).andExpect(jsonPath("$.error").value("MCP_ADMIN_REQUIRED"));
  verifyNoInteractions(llm);
 }
 @Test void sysRejectsAnonymousCustomerRevokedDisabledMissingPermissionsAndWrongShop() throws Exception {
  mvc.perform(get("/admin/mcp/v1/tools")).andExpect(jsonPath("$.code").value(401));
  mvc.perform(get("/admin/mcp/v1/tools").header("Authorization",token("user",0))).andExpect(jsonPath("$.code").value(401));
  mvc.perform(get("/admin/mcp/v1/tools").header("Authorization",token("admin",1))).andExpect(jsonPath("$.code").value(401));
  admin.setAccountStatus(Admin.STATUS_DISABLED);
  mvc.perform(get("/admin/mcp/v1/tools").header("Authorization",token("admin",0))).andExpect(jsonPath("$.code").value(403));admin.setAccountStatus(Admin.STATUS_ACTIVE);
  when(permissions.getPermissionCodesByAdminId(7)).thenReturn(Collections.emptySet());
  mvc.perform(get("/admin/mcp/v1/tools").header("Authorization",token("admin",0)).header("X-Shop-Id","3")).andExpect(jsonPath("$.code").value(403));
  when(permissions.getPermissionCodesByAdminId(7)).thenReturn(Collections.singleton(McpMerchantGuard.VIEW));
  mvc.perform(get("/admin/mcp/v1/tools").header("Authorization",token("admin",0)).header("X-Shop-Id","4")).andExpect(jsonPath("$.code").value(4003));
  mvc.perform(get("/admin/mcp/v1/tools").header("Authorization",token("admin",0))).andExpect(jsonPath("$.code").value(4001));
 }
 @Test void authenticatedReadWorksButWritesRequireAdditionalPermissionAndMatchingShop() throws Exception {
  mvc.perform(post("/admin/mcp/v1/tools/get_store_operation_metrics").header("Authorization",token("admin",0)).header("X-Shop-Id","3").contentType("application/json").content("{\"shop_id\":3}")).andExpect(jsonPath("$.result.status").value("UNKNOWN"));
  mvc.perform(post("/admin/mcp/v1/tools/get_store_operation_metrics").header("Authorization",token("admin",0)).header("X-Shop-Id","3").contentType("application/json").content("{\"shop_id\":3,\"store_id\":4}")).andExpect(jsonPath("$.error").value("MCP_SHOP_MISMATCH"));
  when(permissions.getPermissionCodesByAdminId(7)).thenReturn(Collections.singleton(McpMerchantGuard.VIEW));
  mvc.perform(post("/admin/mcp/v1/tools/apply_profit_boost_strategy").header("Authorization",token("admin",0)).header("X-Shop-Id","3").contentType("application/json").content("{\"shop_id\":3}")).andExpect(jsonPath("$.error").value("MCP_PERMISSION_DENIED"));
 }
 @Test void authenticatedPreviewReturnsUsableExactApprovalContext() throws Exception {
  mvc.perform(post("/admin/mcp/v1/strategy/preview").header("Authorization",token("admin",0)).header("X-Shop-Id","3").contentType("application/json")
    .content("{\"solver_mode\":\"RELIEVE_GRILL\",\"expected_version\":0,\"idempotency_key\":\"http-command\",\"request_id\":\"http-request\",\"terminal_id\":\"http-terminal\"}"))
    .andExpect(jsonPath("$.data.approval_context.operatorId").value(7))
    .andExpect(jsonPath("$.data.approval_context.permission").value("ai:strategy:manage"))
    .andExpect(jsonPath("$.data.approval_context.requestId").value("http-request"))
    .andExpect(jsonPath("$.data.approval_context.bindingVersion").value(2))
    .andExpect(jsonPath("$.data.command_fingerprint").isString());
 }
 @Test void publicCatalogStillListsCustomerToolsOnly() throws Exception {
  String body = mvc.perform(get("/mcp/v1/tools"))
      .andExpect(jsonPath("$.tools[0].name").value("get_store_menu"))
      .andReturn().getResponse().getContentAsString();
  Set<String> publicTools = new TreeSet<>();
  new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).path("tools")
      .forEach(tool -> publicTools.add(tool.path("name").asText()));
  assertTrue(Collections.disjoint(publicTools, McpMerchantGuard.TOOLS));

  String primaryCatalog = java.nio.file.Files.readAllLines(java.nio.file.Paths.get("docs/API.md"))
      .stream().filter(line -> line.startsWith("- **`GET /mcp/v1/tools`**"))
      .findFirst().orElseThrow(() -> new AssertionError("Public tool catalog missing"));
  Set<String> documentedTools = new TreeSet<>();
  java.util.regex.Matcher names = java.util.regex.Pattern.compile("`([a-z_]+)`").matcher(primaryCatalog);
  while (names.find()) {
   documentedTools.add(names.group(1));
  }
  assertEquals(publicTools, documentedTools);
 }
}
