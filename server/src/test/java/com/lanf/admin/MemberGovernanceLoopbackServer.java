package com.lanf.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.config.DbApiPermissionMapping;
import com.lanf.constant.AdminDataScope;
import com.lanf.controller.admin.AdminMemberController;
import com.lanf.dto.DuplicateMemberGroupDTO;
import com.lanf.dto.MemberMergeResultDTO;
import com.lanf.entity.Admin;
import com.lanf.entity.User;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.security.AdminShopScopeGuard;
import com.lanf.security.JwtTokenService;
import com.lanf.security.SecurityAuditService;
import com.lanf.service.*;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpExchange;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.method.HandlerMethod;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.mockito.Mockito.*;

/** TEST-ONLY loopback TCP adapter. Production auth/controller/client are real;
 * role/permission/database mapping and member services are synthetic fixtures.
 * No production Spring endpoint, database, credentials or money mutation. */
public final class MemberGovernanceLoopbackServer {
 private static final ObjectMapper JSON=new ObjectMapper();
 private static final AtomicInteger READS=new AtomicInteger(),WRITES=new AtomicInteger();
 private static volatile boolean headquarters=true;
 private static final JwtTokenService JWT=new JwtTokenService("local-synthetic-only-member-governance-secret-32-bytes","");
 private static final IAdminShopAccessService ACCESS=mock(IAdminShopAccessService.class);
 private static final IMemberMergeService MERGES=mock(IMemberMergeService.class);
 private static SysInterceptor interceptor;
 private static String token(int id){Map<String,Object> c=new HashMap<>();c.put("tokenVersion",0);return JWT.createToken(String.valueOf(id),"admin",3600000,c);}
 private static User account(int id,String balance,String principal,String gift,int points){User u=new User();u.setId(id);u.setPhone("13800138000");u.setName("Synthetic "+id);u.setBalance(new BigDecimal(balance));u.setPrincipal_balance(new BigDecimal(principal));u.setGift_balance(new BigDecimal(gift));u.setPoints(points);return u;}
 public static void main(String[] args)throws Exception {
  when(ACCESS.isSuperAdmin(anyInt())).thenAnswer(i->((Integer)i.getArgument(0))==7&&headquarters);
  when(ACCESS.resolveScope(anyInt())).thenAnswer(i->((Integer)i.getArgument(0))==7&&headquarters?AdminDataScope.HQ:AdminDataScope.SHOP);
  when(ACCESS.listAccessibleShopIds(anyInt())).thenReturn(Collections.singleton(7));
  DuplicateMemberGroupDTO group=DuplicateMemberGroupDTO.builder().phone("13800138000").duplicateCount(2).totalBalance(new BigDecimal("280")).totalPoints(340).accounts(Arrays.asList(account(101,"180","160","20",240),account(102,"100","80","20",100))).build();
  when(MERGES.getDuplicateMembers()).thenAnswer(i->{READS.incrementAndGet();return Collections.singletonList(group);});
  when(MERGES.mergeUsers(anyInt(),anyInt(),anyString(),anyString())).thenAnswer(i->{WRITES.incrementAndGet();return MemberMergeResultDTO.builder().primaryUserId(i.getArgument(0)).secondaryUserId(i.getArgument(1)).phone("13800138000").mergedTotalBalance(new BigDecimal("280")).mergedPrincipalBalance(new BigDecimal("240")).mergedGiftBalance(new BigDecimal("40")).mergedPoints(340).transferredCouponsCount(0).transferredOrdersCount(0).message("synthetic service result; no real asset transfer").build();});
  when(MERGES.mergeAllDuplicates(anyString())).thenAnswer(i->{WRITES.incrementAndGet();return 1;});
  IAdminPermissionService permissions=mock(IAdminPermissionService.class);
  when(permissions.getPermissionCodesByAdminId(anyInt())).thenAnswer(i->((Integer)i.getArgument(0))==8?new HashSet<>(Arrays.asList("member:view","member:operate")):Collections.emptySet());
  DbApiPermissionMapping mappings=mock(DbApiPermissionMapping.class);
  when(mappings.getRequiredPermission(anyString(),anyString())).thenAnswer(i->"GET".equals(i.getArgument(0))?"member:view|member:operate":"member:operate");
  IAdminService admins=mock(IAdminService.class);when(admins.getById(anyInt())).thenAnswer(i->{Admin a=new Admin();a.setId(i.getArgument(0));a.setTokenVersion(0);return a;});
  interceptor=new SysInterceptor();ReflectionTestUtils.setField(interceptor,"jwtTokenService",JWT);ReflectionTestUtils.setField(interceptor,"adminService",admins);ReflectionTestUtils.setField(interceptor,"adminPermissionService",permissions);ReflectionTestUtils.setField(interceptor,"dbApiPermissionMapping",mappings);ReflectionTestUtils.setField(interceptor,"adminShopAccessService",ACCESS);ReflectionTestUtils.setField(interceptor,"shopService",mock(IShopService.class));ReflectionTestUtils.setField(interceptor,"securityAuditService",mock(SecurityAuditService.class));
  HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.createContext("/",MemberGovernanceLoopbackServer::handle);server.start();
  Map<String,Object> ready=new LinkedHashMap<>();ready.put("baseUrl","http://127.0.0.1:"+server.getAddress().getPort());ready.put("hqToken",token(7));ready.put("shopToken",token(8));ready.put("fixture","TEST_ONLY_SYNTHETIC_AUTHORITY_AND_MEMBER_SERVICE");
  Files.write(Paths.get(args[0]),JSON.writeValueAsBytes(ready));System.out.println("LOCAL_SYNTHETIC_HTTP_READY port="+server.getAddress().getPort());
 }
 private static void handle(HttpExchange exchange){
  try {
   String path=exchange.getRequestURI().getPath();Map<String,Object> output=new LinkedHashMap<>();output.put("code",0);
   if(path.equals("/__test/reset")){headquarters=true;READS.set(0);WRITES.set(0);}
   else if(path.equals("/__test/revoke")){headquarters=false;}
   else if(path.equals("/__test/session")){output.put("isSuperAdmin",headquarters);}
   else if(path.equals("/__test/metrics")){output.put("globalReads",READS.get());output.put("mergeWrites",WRITES.get());}
   else if(path.equals("/admin/member/stats")){output.put("memberCount",0);}
   else if(path.equals("/admin/order/getUserInfo")){output.put("user",Collections.emptyList());output.put("total",0);}
   else if(path.equals("/admin/member/duplicates")||path.equals("/admin/member/merge")||path.equals("/admin/member/merge-all-duplicates")){
    byte[] body=readBody(exchange);MockHttpServletRequest request=new MockHttpServletRequest(exchange.getRequestMethod(),path);request.setContent(body);request.setContentType("application/json");
    exchange.getRequestHeaders().forEach((key,values)->values.forEach(value->request.addHeader(key,value)));
    AdminMemberController controller=new AdminMemberController();ReflectionTestUtils.setField(controller,"adminShopScopeGuard",new AdminShopScopeGuard(request,ACCESS));ReflectionTestUtils.setField(controller,"memberMergeService",MERGES);
    boolean read=path.endsWith("/duplicates"),single=path.endsWith("/merge");
    HandlerMethod handler=new HandlerMethod(controller,read?AdminMemberController.class.getMethod("getDuplicateMembers"):single?AdminMemberController.class.getMethod("mergeMember",Map.class):AdminMemberController.class.getMethod("mergeAllDuplicates"));
    MockHttpServletResponse response=new MockHttpServletResponse();
    if(interceptor.preHandle(request,response,handler)){Object result=read?controller.getDuplicateMembers():single?controller.mergeMember(JSON.readValue(body,Map.class)):controller.mergeAllDuplicates();respond(exchange,JSON.writeValueAsBytes(result));}
    else respond(exchange,response.getContentAsByteArray());return;
   }else{output.put("code",404);output.put("msg","test-only route unavailable");}
   respond(exchange,JSON.writeValueAsBytes(output));
  }catch(Exception e){try{Map<String,Object> error=new HashMap<>();error.put("code",500);error.put("msg",e.getClass().getSimpleName());respond(exchange,JSON.writeValueAsBytes(error));}catch(Exception ignored){exchange.close();}}
 }
 private static byte[] readBody(HttpExchange e)throws Exception {java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();byte[] b=new byte[1024];for(int n;(n=e.getRequestBody().read(b))!=-1;)out.write(b,0,n);return out.toByteArray();}
 private static void respond(HttpExchange exchange,byte[] bytes)throws Exception{exchange.getResponseHeaders().set("Content-Type","application/json; charset=UTF-8");exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();}
}
