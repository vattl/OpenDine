package com.lanf.ai;
import com.lanf.ai.service.McpMerchantGuard;
import com.lanf.constant.AdminDataScope;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.service.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.*;
import java.util.*;
import static org.mockito.Mockito.*;
final class McpTestAuthority {
 static McpMerchantGuard open() {
  IAdminPermissionService permissions=mock(IAdminPermissionService.class);
  when(permissions.getPermissionCodesByAdminId(7)).thenReturn(new HashSet<>(Arrays.asList(McpMerchantGuard.VIEW,McpMerchantGuard.MANAGE)));
  IAdminShopAccessService shops=mock(IAdminShopAccessService.class);
  when(shops.resolveScope(7)).thenReturn(AdminDataScope.SHOP);when(shops.listAccessibleShopIds(7)).thenReturn(Collections.singleton(3));
  MockHttpServletRequest r=new MockHttpServletRequest("POST","/admin/mcp/v1/tools/execute");
  r.setAttribute(SysInterceptor.ATTR_ADMIN_ID,7);r.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID,3);
  RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(r));return new McpMerchantGuard(permissions,shops);
 }
 static void close(){RequestContextHolder.resetRequestAttributes();}
}
