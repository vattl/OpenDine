package com.lanf.admin;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.config.DbApiPermissionMapping;
import com.lanf.constant.AdminDataScope;
import com.lanf.controller.admin.AdminMemberController;
import com.lanf.entity.Admin;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.security.AdminShopScopeGuard;
import com.lanf.security.JwtTokenService;
import com.lanf.security.SecurityAuditService;
import com.lanf.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.method.HandlerMethod;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Actual signed request -> production interceptor -> production controller/guard. Synthetic services only. */
public class MemberGovernanceRequestTest {
 private void request(boolean superAdmin, Set<String> permissions, String mapping, boolean serviceAvailable, int expected) throws Exception {
  for(int endpoint=0;endpoint<3;endpoint++) {
   String path=endpoint==0?"/admin/member/duplicates":endpoint==1?"/admin/member/merge":"/admin/member/merge-all-duplicates";
   String method=endpoint==0?"GET":"POST";
   MockHttpServletRequest request=new MockHttpServletRequest(method,path);
   request.addHeader("X-Shop-Id","7");request.setParameter("shopId","7");request.setParameter("allShops","true");request.setParameter("isSuperAdmin","true");
   JwtTokenService jwt=new JwtTokenService("synthetic-member-governance-secret-at-least-32-bytes","");
   Map<String,Object> claims=new HashMap<>();claims.put("tokenVersion",0);
   request.addHeader("Authorization","Bearer "+jwt.createToken("7","admin",60000,claims));
   IAdminShopAccessService access=mock(IAdminShopAccessService.class);
   when(access.isSuperAdmin(7)).thenReturn(superAdmin);when(access.resolveScope(7)).thenReturn(superAdmin?AdminDataScope.HQ:AdminDataScope.SHOP);
   when(access.listAccessibleShopIds(7)).thenReturn(Collections.singleton(7));
   IAdminPermissionService perms=mock(IAdminPermissionService.class);when(perms.getPermissionCodesByAdminId(7)).thenReturn(permissions);
   DbApiPermissionMapping db=mock(DbApiPermissionMapping.class);when(db.getRequiredPermission(method,path)).thenReturn(mapping);
   IAdminService admins=mock(IAdminService.class);Admin admin=new Admin();admin.setId(7);admin.setTokenVersion(0);when(admins.getById(7)).thenReturn(admin);
   SysInterceptor interceptor=new SysInterceptor();
   ReflectionTestUtils.setField(interceptor,"jwtTokenService",jwt);ReflectionTestUtils.setField(interceptor,"adminService",admins);
   ReflectionTestUtils.setField(interceptor,"adminPermissionService",perms);ReflectionTestUtils.setField(interceptor,"dbApiPermissionMapping",db);
   ReflectionTestUtils.setField(interceptor,"adminShopAccessService",access);ReflectionTestUtils.setField(interceptor,"shopService",mock(IShopService.class));
   ReflectionTestUtils.setField(interceptor,"securityAuditService",mock(SecurityAuditService.class));
   AdminMemberController controller=new AdminMemberController();IMemberMergeService merge=mock(IMemberMergeService.class);
   ReflectionTestUtils.setField(controller,"adminShopScopeGuard",new AdminShopScopeGuard(request,access));
   if(serviceAvailable)ReflectionTestUtils.setField(controller,"memberMergeService",merge);
   HandlerMethod handler=new HandlerMethod(controller,endpoint==0?AdminMemberController.class.getMethod("getDuplicateMembers"):endpoint==1?AdminMemberController.class.getMethod("mergeMember",Map.class):AdminMemberController.class.getMethod("mergeAllDuplicates"));
   MockHttpServletResponse response=new MockHttpServletResponse();
   if(interceptor.preHandle(request,response,handler)) {
    Map<String,Object> body=new HashMap<>();body.put("primaryUserId",1);body.put("secondaryUserId",2);
    R result=endpoint==0?controller.getDuplicateMembers():endpoint==1?controller.mergeMember(body):controller.mergeAllDuplicates();
    assertEquals(expected,result.get("code"));
   } else assertEquals(expected,new ObjectMapper().readValue(response.getContentAsString(),Map.class).get("code"));
   if(expected!=0)verifyNoInteractions(merge);
  }
 }
 @Test void fullPermissionShopStillFailsHeadquartersBoundary() throws Exception {request(false,new HashSet<>(Arrays.asList("member:view","member:operate")),"member:view|member:operate",true,4003);}
 @Test void ordinaryAccountMissingPermissionFailsInterceptor() throws Exception {request(false,Collections.emptySet(),"member:operate",true,403);}
 @Test void superAdminEffectiveExemptionRemains() throws Exception {request(true,Collections.emptySet(),"member:operate",true,0);}
 @Test void headquartersMissingRuntimeMappingFailsClosed() throws Exception {request(true,Collections.emptySet(),null,true,403);}
 @Test void headquartersServiceUnavailableIsErrorNotEmpty() throws Exception {request(true,Collections.emptySet(),"member:operate",false,500);}
 @Test void shopServiceUnavailableStillDeniedBeforeCapability() throws Exception {request(false,Collections.singleton("member:operate"),"member:operate",false,4003);}
}
