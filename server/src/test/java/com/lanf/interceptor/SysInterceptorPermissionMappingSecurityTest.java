package com.lanf.interceptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.config.DbApiPermissionMapping;
import com.lanf.constant.AdminDataScope;
import com.lanf.entity.Admin;
import com.lanf.filter.CachedBodyHttpServletRequest;
import com.lanf.saas.SaasEndpoint;
import com.lanf.security.JwtTokenService;
import com.lanf.security.SecurityAuditService;
import com.lanf.service.IAdminService;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import com.lanf.service.IShopService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.method.HandlerMethod;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SysInterceptorPermissionMappingSecurityTest {

    private static final JwtTokenService TOKEN_SERVICE = new JwtTokenService(
            "test-current-secret-must-have-at-least-32-bytes", "");

    @Test
    void unknownAdminEndpointIsDeniedWhenNoPermissionMappingExists() throws Exception {
        SysInterceptor interceptor = interceptorWithoutDbMappings();
        SecurityAuditService auditService = mock(SecurityAuditService.class);
        ReflectionTestUtils.setField(interceptor, "securityAuditService", auditService);
        MockHttpServletRequest request = adminRequest("POST", "/admin/config/unmapped-danger");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handler());

        assertFalse(allowed, "未登记权限的后台接口必须失败关闭");
        assertEquals(403, responseBody(response).get("code"));
        verify(auditService).recordAccessDenied(eq(request), eq(7), isNull(), eq(403),
                eq("permission_mapping_missing"), isNull());
    }

    @Test
    void builtInInventoryCannotAuthorizeWhenDatabaseMappingIsMissing() throws Exception {
        SysInterceptor interceptor = interceptorWithoutDbMappings(Collections.singleton("cashier:operate"));
        SecurityAuditService auditService = mock(SecurityAuditService.class);
        ReflectionTestUtils.setField(interceptor, "securityAuditService", auditService);
        MockHttpServletRequest request = adminRequest("POST", "/cashier/order/updatePrice");
        request.addHeader("X-Shop-Id", "7");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(403, responseBody(response).get("code"));
        verify(auditService).recordAccessDenied(eq(request), eq(7), isNull(), eq(403),
                eq("permission_mapping_missing"), isNull());
    }

    @Test
    void authenticatedBootstrapEndpointRemainsAvailableWithoutBusinessPermission() throws Exception {
        SysInterceptor interceptor = interceptorWithoutDbMappings();
        MockHttpServletRequest request = adminRequest("GET", "/admin/me/permissions");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handler());

        assertTrue(allowed, "登录管理员必须能读取自己的权限，用于前端初始化");
        assertEquals(7, request.getAttribute(SysInterceptor.ATTR_ADMIN_ID));
    }

    @Test
    void analyticsTenantRoutesRequireJwtButUseNoLegacyShopContext() throws Exception {
        SysInterceptor interceptor = interceptorWithoutDbMappings();
        for (String action : new String[]{"POST /admin/me/saas/tenants", "GET /admin/me/saas/stores"}) {
            String[] route = action.split(" ", 2);
            MockHttpServletRequest anonymous = new MockHttpServletRequest(route[0], route[1]);
            MockHttpServletResponse denied = new MockHttpServletResponse();
            assertFalse(interceptor.preHandle(anonymous, denied, handler()));
            assertEquals(401, responseBody(denied).get("code"));

            MockHttpServletRequest authenticated = adminRequest(route[0], route[1]);
            authenticated.setParameter("adminId", "8");
            assertTrue(interceptor.preHandle(authenticated, new MockHttpServletResponse(), handler()));
            assertEquals(7, authenticated.getAttribute(SysInterceptor.ATTR_ADMIN_ID));
        }
    }

    @Test
    void saasTenantAuthorizationRequiresVerifiedAdminAndAnExplicitHandler() throws Exception {
        SysInterceptor interceptor = interceptorWithoutDbMappings();
        String path = "/admin/me/saas/lifecycle/members";
        HandlerMethod tenantHandler = new HandlerMethod(new TestSaasController(),
                TestSaasController.class.getDeclaredMethod("handle"));
        MockHttpServletRequest signed = adminRequest("GET", path);
        signed.setParameter("adminId", "777");
        signed.setParameter("shopId", "888");
        assertTrue(interceptor.preHandle(signed, new MockHttpServletResponse(), tenantHandler));
        assertEquals(7, signed.getAttribute(SysInterceptor.ATTR_ADMIN_ID));
        org.junit.jupiter.api.Assertions.assertNull(signed.getAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID));

        MockHttpServletResponse anonymous = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(new MockHttpServletRequest("GET", path), anonymous, tenantHandler));
        assertEquals(401, responseBody(anonymous).get("code"));
        MockHttpServletResponse unmarked = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(adminRequest("GET", path), unmarked, handler()));
        assertEquals(403, responseBody(unmarked).get("code"));
        MockHttpServletResponse wrongNamespace = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(adminRequest("GET", "/admin/manage"), wrongNamespace, tenantHandler));
        assertEquals(403, responseBody(wrongNamespace).get("code"));
    }

    @Test
    void apiAdminCashierCompatibilityRouteCannotBypassPermissionCheck() throws Exception {
        SysInterceptor interceptor = interceptorWithoutDbMappings();
        MockHttpServletRequest request = adminRequest("GET", "/api/admin/cashier/kds/bootstrap");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handler());

        assertFalse(allowed, "/api/admin/cashier/** 兼容路由必须执行管理员权限校验");
        assertEquals(403, responseBody(response).get("code"));
    }

    @Test
    void feieyunRouteIsInterceptedAndRequiresAuthentication() throws Exception {
        SysInterceptor interceptor = interceptorWithoutDbMappings();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/feieyun/print");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handler());

        assertFalse(allowed, "/api/feieyun/** 路由必须执行管理员/收银员鉴权拦截");
        assertEquals(401, responseBody(response).get("code"));
    }

    @Test
    void tokenIsRejectedAfterAdminTokenVersionChanges() throws Exception {
        SysInterceptor interceptor = interceptorWithoutDbMappings();
        IAdminService adminService = mock(IAdminService.class);
        Admin current = new Admin();
        current.setId(7);
        current.setTokenVersion(2);
        when(adminService.getById(7)).thenReturn(current);
        ReflectionTestUtils.setField(interceptor, "adminService", adminService);

        MockHttpServletRequest request = adminRequest("GET", "/admin/me/permissions", 1);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(401, responseBody(response).get("code"));
    }

    @Test
    void legacyOrderManagementRouteCannotUsePublicOrderWhitelist() throws Exception {
        SysInterceptor interceptor = interceptorWithoutDbMappings();
        MockHttpServletRequest request = adminRequest("POST", "/order/ChangeBusiness");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(403, responseBody(response).get("code"));
    }

    @Test
    void legacyActivityWriteCannotUsePublicActivityWhitelist() throws Exception {
        SysInterceptor interceptor = interceptorWithoutDbMappings();
        MockHttpServletRequest request = adminRequest("POST", "/activity/deletePopup");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(403, responseBody(response).get("code"));
    }

    @Test
    void invoiceWorkbenchEndpointsDoNotRequireShopContext() throws Exception {
        SysInterceptor interceptor = interceptorWithoutDbMappings(Collections.singleton("order:view"));
        DbApiPermissionMapping dbMapping = mock(DbApiPermissionMapping.class);
        when(dbMapping.getRequiredPermission("GET", "/admin/order/invoice/list")).thenReturn("order:view");
        ReflectionTestUtils.setField(interceptor, "dbApiPermissionMapping", dbMapping);

        MockHttpServletRequest request = adminRequest("GET", "/admin/order/invoice/list");
        // 显式不携带 X-Shop-Id 门店头
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handler());
        assertTrue(allowed, "财务开票工作台列表接口在未传 X-Shop-Id 时必须被放行以支持全店汇总");
        assertEquals(7, request.getAttribute(SysInterceptor.ATTR_ADMIN_ID));
    }

    @Test
    void camelCaseBodyShopIdCannotOverrideAuthenticatedShopHeader() throws Exception {
        SysInterceptor interceptor = interceptorWithRequiredPermission(
                "order:config", false, Collections.singleton("order:config"));
        MockHttpServletRequest raw = adminRequest("PUT", "/admin/config/zsq-auto-api");
        raw.addHeader("X-Shop-Id", "7");
        raw.setContentType("application/json");
        raw.setContent("{\"shopId\":8}".getBytes(StandardCharsets.UTF_8));
        CachedBodyHttpServletRequest request = new CachedBodyHttpServletRequest(raw);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(4001, responseBody(response).get("code"));
    }

    @Test
    void superAdminIsExemptedFromMissingPermissionCode() throws Exception {
        // 双保险：超级管理员即使角色权限表漏配某权限码，也拥有全部权限（docs/权限设计.md §5 步骤5）
        SysInterceptor interceptor = interceptorWithRequiredPermission(
                "order:operate:changePrice", true, Collections.emptySet());
        MockHttpServletRequest request = adminRequest("POST", "/cashier/order/updatePrice");
        request.addHeader("X-Shop-Id", "7");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handler());

        assertTrue(allowed, "super_admin 角色必须豁免缺失的权限码");
        assertEquals(7, request.getAttribute(SysInterceptor.ATTR_ADMIN_ID));
    }

    @Test
    void nonSuperAdminIsDeniedForMissingPermissionCode() throws Exception {
        // 对照：非超管缺权限码仍必须 403，豁免不得放宽普通员工
        SysInterceptor interceptor = interceptorWithRequiredPermission(
                "order:operate:changePrice", false, Collections.emptySet());
        SecurityAuditService auditService = mock(SecurityAuditService.class);
        ReflectionTestUtils.setField(interceptor, "securityAuditService", auditService);
        MockHttpServletRequest request = adminRequest("POST", "/cashier/order/updatePrice");
        request.addHeader("X-Shop-Id", "7");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handler());

        assertFalse(allowed, "非超管缺少权限码时必须 403");
        assertEquals(403, responseBody(response).get("code"));
        assertEquals("无权限：order:operate:changePrice", responseBody(response).get("msg"));
        verify(auditService).recordAccessDenied(eq(request), eq(7), isNull(), eq(403),
                eq("permission_denied"), eq("order:operate:changePrice"));
    }

    @Test
    void saasMeAndNoticesSubPathsAllowedWithoutExplicitDbMapping() throws Exception {
        SysInterceptor interceptor = interceptorWithoutDbMappings();
        // /api/saas/v1/me/stores 虽不在 DB 权限映射中，但属于前缀白名单，必须允许通过并设置 adminId
        MockHttpServletRequest request = adminRequest("GET", "/api/saas/v1/me/stores");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handler());

        assertTrue(allowed, "SaaS me 子路由在未配 DB 映射时仍应放行");
        assertEquals(7, request.getAttribute(SysInterceptor.ATTR_ADMIN_ID));

        // /api/saas/v1/notices/88/read 子路径也应放行
        MockHttpServletRequest noticeRequest = adminRequest("POST", "/api/saas/v1/notices/88/read");
        MockHttpServletResponse noticeResponse = new MockHttpServletResponse();

        boolean noticeAllowed = interceptor.preHandle(noticeRequest, noticeResponse, handler());

        assertTrue(noticeAllowed, "SaaS notices 子路由在未配 DB 映射时仍应放行");
        assertEquals(7, noticeRequest.getAttribute(SysInterceptor.ATTR_ADMIN_ID));
    }

    @Test
    void purchaseWritesRequireManageWithinShopAndReadSurvivesExactRule() throws Exception {
        String path="/admin/inventory/purchases";
        com.lanf.mapper.ApiPermissionMapper mapper=mock(com.lanf.mapper.ApiPermissionMapper.class);
        java.util.List<com.lanf.entity.ApiPermission> rules=new java.util.ArrayList<>();
        for(String[] row:new String[][]{{"GET",path+"$","inventory:view|inventory:manage"},{"*",path,"inventory:manage"},{"*",path+"/","inventory:manage"}}) {
            com.lanf.entity.ApiPermission rule=new com.lanf.entity.ApiPermission();
            rule.setMethod(row[0]);rule.setPath_pattern(row[1]);rule.setPermission_code(row[2]);rules.add(rule);
        }
        when(mapper.selectList(org.mockito.ArgumentMatchers.any())).thenReturn(rules);
        DbApiPermissionMapping mapping=new DbApiPermissionMapping();
        ReflectionTestUtils.setField(mapping,"apiPermissionMapper",mapper); mapping.reload();
        for(String method:new String[]{"GET","POST","PUT"}) {
            for(String role:new String[]{"inventory:view","inventory:manage"}) {
                SysInterceptor filter=interceptorWithRequiredPermission(null,false,Collections.singleton(role));
                ReflectionTestUtils.setField(filter,"dbApiPermissionMapping",mapping);
                for(int shop:new int[]{7,8}) {
                    com.lanf.controller.admin.AdminInventoryPurchaseController controller=new com.lanf.controller.admin.AdminInventoryPurchaseController();
                    com.lanf.inventory.service.InventoryService service=mock(com.lanf.inventory.service.InventoryService.class);
                    ReflectionTestUtils.setField(controller,"inventoryService",service);
                    com.lanf.inventory.web.InventoryWebSupport support=mock(com.lanf.inventory.web.InventoryWebSupport.class);
                    when(support.requireShopId(org.mockito.ArgumentMatchers.any())).thenReturn(shop);
                    when(support.currentAdminId(org.mockito.ArgumentMatchers.any())).thenReturn(7);
                    ReflectionTestUtils.setField(controller,"support",support);
                    org.springframework.test.web.servlet.MockMvc mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders
                            .standaloneSetup(controller).addInterceptors(filter).build();
                    MockHttpServletResponse res=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .request(org.springframework.http.HttpMethod.valueOf(method),path)
                            .header("Authorization",adminRequest(method,path).getHeader("Authorization"))
                            .header("X-Shop-Id",shop).contentType("application/json").content("{\"id\":2,\"action\":\"approve\"}"))
                            .andReturn().getResponse();
                    boolean allowed=shop==7 && ("GET".equals(method)||"inventory:manage".equals(role));
                    if(allowed) {
                        assertEquals(200,res.getStatus());
                        if("POST".equals(method)) verify(service).createPurchase(eq(7),org.mockito.ArgumentMatchers.any(),eq(7));
                        if("PUT".equals(method)) verify(service).updatePurchase(eq(7),eq(2L),org.mockito.ArgumentMatchers.any(),eq(7));
                        if("GET".equals(method)) verify(service).listPurchases(7,null,1,20);
                    } else {
                        assertEquals(shop==8 && ("GET".equals(method)||"inventory:manage".equals(role))?4003:403,responseBody(res).get("code"));
                        org.mockito.Mockito.verifyNoInteractions(service);
                    }
                }
            }
        }
        assertEquals("inventory:manage",mapping.getRequiredPermission("GET",path+"/future"));
        org.junit.jupiter.api.Assertions.assertNull(mapping.getRequiredPermission("POST",path+"-similar"));
    }
    @Test
    void selectedShopDoesNotEnrollUnrelatedAdminOrCashierRequestsInV2TenantResolution() throws Exception {
        SysInterceptor interceptor = interceptorWithRequiredPermission("report:view", false, Collections.singleton("report:view"));
        com.lanf.saas.tenant.service.TenantContextResolver resolver = mock(com.lanf.saas.tenant.service.TenantContextResolver.class);
        ReflectionTestUtils.setField(interceptor, "tenantIsolationEnabled", true);
        ReflectionTestUtils.setField(interceptor, "tenantContextResolver", resolver);
        for (String path : java.util.Arrays.asList("/admin/report/dashboard", "/cashier/report/overview")) {
            MockHttpServletRequest request = adminRequest("GET", path);
            request.addHeader("X-Shop-Id", "7");
            assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(), handler()));
        }
        org.mockito.Mockito.verifyNoInteractions(resolver);
        MockHttpServletRequest scoped = adminRequest("GET", "/api/saas/v1/plans");
        assertTrue(interceptor.preHandle(scoped, new MockHttpServletResponse(), handler()));
        verify(resolver).resolveForAdmin(eq(7), isNull(), isNull());
    }

    @Test
    void cashierDailyAliasAlsoRequiresTheCurrentAdminPermission() throws Exception {
        SysInterceptor interceptor = interceptorWithRequiredPermission("cashier:operate", false, Collections.singleton("cashier:operate"));
        DbApiPermissionMapping rules = mock(DbApiPermissionMapping.class);
        ReflectionTestUtils.setField(interceptor, "dbApiPermissionMapping", rules);
        when(rules.getRequiredPermission("POST", "/cashier/daily/settle")).thenReturn("cashier:operate");
        when(rules.getRequiredPermission("POST", "/admin/daily/settle")).thenReturn("daily:settle");
        MockHttpServletRequest request = adminRequest("POST", "/cashier/daily/settle");
        request.addHeader("X-Shop-Id", "7");
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(403, responseBody(response).get("code"));
    }

    private static SysInterceptor interceptorWithoutDbMappings() {
        return interceptorWithoutDbMappings(Collections.emptySet());
    }

    /** 构造带指定 required 权限码的拦截器：superAdmin=true 时 resolveScope 为 HQ（跳过门店集合校验）。 */
    private static SysInterceptor interceptorWithRequiredPermission(String requiredCode,
                                                                    boolean superAdmin,
                                                                    java.util.Set<String> permissions) {
        SysInterceptor interceptor = new SysInterceptor();
        IAdminPermissionService permissionService = mock(IAdminPermissionService.class);
        when(permissionService.getPermissionCodesByAdminId(7)).thenReturn(permissions);
        DbApiPermissionMapping dbMapping = mock(DbApiPermissionMapping.class);
        when(dbMapping.getRequiredPermission(anyString(), anyString())).thenReturn(requiredCode);
        ReflectionTestUtils.setField(interceptor, "adminPermissionService", permissionService);
        ReflectionTestUtils.setField(interceptor, "dbApiPermissionMapping", dbMapping);
        ReflectionTestUtils.setField(interceptor, "shopService", mock(IShopService.class));
        IAdminService adminService = mock(IAdminService.class);
        Admin current = new Admin();
        current.setId(7);
        current.setTokenVersion(0);
        when(adminService.getById(7)).thenReturn(current);
        ReflectionTestUtils.setField(interceptor, "adminService", adminService);
        ReflectionTestUtils.setField(interceptor, "jwtTokenService", TOKEN_SERVICE);
        IAdminShopAccessService shopAccess = mock(IAdminShopAccessService.class);
        when(shopAccess.isSuperAdmin(7)).thenReturn(superAdmin);
        when(shopAccess.resolveScope(7)).thenReturn(superAdmin ? AdminDataScope.HQ : AdminDataScope.SHOP);
        when(shopAccess.listAccessibleShopIds(7)).thenReturn(Collections.singleton(7));
        ReflectionTestUtils.setField(interceptor, "adminShopAccessService", shopAccess);
        ReflectionTestUtils.setField(interceptor, "securityAuditService", mock(SecurityAuditService.class));
        return interceptor;
    }

    private static SysInterceptor interceptorWithoutDbMappings(java.util.Set<String> permissions) {
        SysInterceptor interceptor = new SysInterceptor();
        IAdminPermissionService permissionService = mock(IAdminPermissionService.class);
        when(permissionService.getPermissionCodesByAdminId(7)).thenReturn(permissions);
        DbApiPermissionMapping dbMapping = mock(DbApiPermissionMapping.class);
        when(dbMapping.getRequiredPermission(anyString(), anyString())).thenReturn(null);
        ReflectionTestUtils.setField(interceptor, "adminPermissionService", permissionService);
        ReflectionTestUtils.setField(interceptor, "dbApiPermissionMapping", dbMapping);
        ReflectionTestUtils.setField(interceptor, "shopService", mock(IShopService.class));
        IAdminService adminService = mock(IAdminService.class);
        Admin current = new Admin();
        current.setId(7);
        current.setTokenVersion(0);
        when(adminService.getById(7)).thenReturn(current);
        ReflectionTestUtils.setField(interceptor, "adminService", adminService);
        ReflectionTestUtils.setField(interceptor, "jwtTokenService", TOKEN_SERVICE);
        IAdminShopAccessService shopAccess = mock(IAdminShopAccessService.class);
        when(shopAccess.resolveScope(7)).thenReturn(AdminDataScope.SHOP);
        when(shopAccess.listAccessibleShopIds(7)).thenReturn(Collections.singleton(7));
        ReflectionTestUtils.setField(interceptor, "adminShopAccessService", shopAccess);
        ReflectionTestUtils.setField(interceptor, "securityAuditService", mock(SecurityAuditService.class));
        return interceptor;
    }

    private static MockHttpServletRequest adminRequest(String method, String path) {
        return adminRequest(method, path, 0);
    }

    private static MockHttpServletRequest adminRequest(String method, String path, int tokenVersion) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRequestURI(path);
        Map<String, Object> claims = new HashMap<>();
        claims.put("tokenVersion", tokenVersion);
        request.addHeader("Authorization", "Bearer "
                + TOKEN_SERVICE.createToken("7", "admin", 60_000, claims));
        return request;
    }

    private static HandlerMethod handler() throws NoSuchMethodException {
        return new HandlerMethod(new TestController(), TestController.class.getDeclaredMethod("handle"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> responseBody(MockHttpServletResponse response) throws Exception {
        return new ObjectMapper().readValue(response.getContentAsString(), Map.class);
    }

    private static final class TestController {
        public void handle() {
        }
    }

    @SaasEndpoint
    private static final class TestSaasController {
        public void handle() {
        }
    }
}
