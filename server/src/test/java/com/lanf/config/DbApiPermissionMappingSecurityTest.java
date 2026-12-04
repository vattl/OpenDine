package com.lanf.config;

import com.lanf.entity.ApiPermission;
import com.lanf.mapper.ApiPermissionMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DbApiPermissionMappingSecurityTest {

    @Test
    void wildcardMethodAndSinglePathSegmentFollowDatabaseContract() {
        DbApiPermissionMapping mapping = mapping(
                entry("*", "/admin/order/list", "order:view"),
                entry("GET", "/cashier/orders/*/details", "cashier:operate"));

        assertEquals("order:view", mapping.getRequiredPermission("GET", "/admin/order/list"));
        assertEquals("order:view", mapping.getRequiredPermission("POST", "/admin/order/list"));
        assertEquals("cashier:operate", mapping.getRequiredPermission("GET", "/cashier/orders/123/details"));
        assertNull(mapping.getRequiredPermission("POST", "/cashier/orders/123/details"));
        assertNull(mapping.getRequiredPermission("GET", "/cashier/orders/123/extra/details"));
    }

    @Test
    void exactDatabasePathDoesNotAuthorizeSimilarPrefix() {
        DbApiPermissionMapping mapping = mapping(
                entry("*", "/admin/config/feieyun", "admin:manage"),
                entry("*", "/admin/administrator/", "admin:manage"));

        assertNull(mapping.getRequiredPermission("GET", "/admin/config/feieyun-legacy"));
        assertEquals("admin:manage", mapping.getRequiredPermission("PUT", "/admin/administrator/7/roles"));
    }

    @Test
    void shopNotificationConfigWildcardMethodAuthorizesBothGetAndPut() {
        DbApiPermissionMapping mapping = mapping(
                entry("*", "/admin/shop/notification-config", "shop:manage|order:config|settings:manage|cashier:operate"));

        assertEquals("shop:manage|order:config|settings:manage|cashier:operate",
                mapping.getRequiredPermission("GET", "/admin/shop/notification-config"));
        assertEquals("shop:manage|order:config|settings:manage|cashier:operate",
                mapping.getRequiredPermission("PUT", "/admin/shop/notification-config"));
        assertEquals("shop:manage|order:config|settings:manage|cashier:operate",
                mapping.getRequiredPermission("PUT", "/admin/shop/notification-config?shop_id=1"));
    }

    @Test
    void cashierReportReadsRequireReportPermissionEvenWithLegacyMapping() {
        DbApiPermissionMapping mapping = mapping(
                entry("GET", "/cashier/report/overview", "report:view|cashier:operate"),
                entry("*", "/cashier/report/daily-dashboard", "cashier:operate"));

        assertEquals("report:view", mapping.getRequiredPermission("GET", "/cashier/report/overview"));
        assertEquals("report:view", mapping.getRequiredPermission("GET", "/cashier/report/daily-dashboard"));
        assertNull(mapping.getRequiredPermission("GET", "/admin/report/daily-dashboard"));
        assertNull(mapping.getRequiredPermission("POST", "/cashier/report/overview"));
        assertNull(mapping.getRequiredPermission("POST", "/cashier/report/daily-dashboard"));
        assertNull(mapping.getRequiredPermission("GET", "/cashier/report/overview/deeper"));
    }

    @Test
    void anchoredWorkflowRuleSupportsOneDynamicIdAndSeparateMethods() {
        String workflow = "/api/saas/v1/operations/tasks/";
        DbApiPermissionMapping mapping = mapping(
                entry("GET", workflow + "*/workflow$", "workflow:view"),
                entry("POST", workflow + "*/workflow", "workflow:manage"));
        assertEquals("workflow:view", mapping.getRequiredPermission("GET", workflow + "17/workflow"));
        assertEquals("workflow:manage", mapping.getRequiredPermission("POST", workflow + "17/workflow"));
        assertNull(mapping.getRequiredPermission("GET", workflow + "17/x/workflow"));
        assertNull(mapping.getRequiredPermission("GET", workflow + "/workflow"));
        assertNull(mapping.getRequiredPermission("PUT", workflow + "17/workflow"));
    }

    @Test
    void failedReloadPreservesLastSuccessfulAuthoritativeSnapshot() {
        ApiPermissionMapper mapper = mock(ApiPermissionMapper.class);
        when(mapper.selectList(any()))
                .thenReturn(Arrays.asList(entry("*", "/admin/order/list", "order:view")))
                .thenThrow(new IllegalStateException("database unavailable"));
        DbApiPermissionMapping mapping = new DbApiPermissionMapping();
        ReflectionTestUtils.setField(mapping, "apiPermissionMapper", mapper);

        mapping.reload();
        mapping.reload();

        assertEquals("order:view", mapping.getRequiredPermission("GET", "/admin/order/list"));
    }

    private static DbApiPermissionMapping mapping(ApiPermission... entries) {
        ApiPermissionMapper mapper = mock(ApiPermissionMapper.class);
        when(mapper.selectList(any())).thenReturn(Arrays.asList(entries));
        DbApiPermissionMapping mapping = new DbApiPermissionMapping();
        ReflectionTestUtils.setField(mapping, "apiPermissionMapper", mapper);
        mapping.reload();
        return mapping;
    }

    private static ApiPermission entry(String method, String path, String permission) {
        ApiPermission entry = new ApiPermission();
        entry.setMethod(method);
        entry.setPath_pattern(path);
        entry.setPermission_code(permission);
        return entry;
    }
}
