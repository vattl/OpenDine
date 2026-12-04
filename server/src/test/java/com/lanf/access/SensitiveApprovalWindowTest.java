package com.lanf.access;

import com.lanf.access.model.AccessContext;
import com.lanf.access.model.AccessDecision;
import com.lanf.access.service.AccessDecisionService;
import com.lanf.access.service.ApprovalService;
import com.lanf.access.service.SensitiveApprovalConfigService;
import com.lanf.common.ApiException;
import com.lanf.config.ApiPermissionMapping;
import com.lanf.entity.AccessApproval;
import com.lanf.entity.Admin;
import com.lanf.entity.SystemConfig;
import com.lanf.mapper.AccessApprovalMapper;
import com.lanf.mapper.AccessPolicyMapper;
import com.lanf.mapper.AdminMapper;
import com.lanf.mapper.AdminPermissionOverrideMapper;
import com.lanf.mapper.AdminRoleMapper;
import com.lanf.mapper.RoleMapper;
import com.lanf.mapper.RolePolicyMapper;
import com.lanf.mapper.SystemConfigMapper;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class SensitiveApprovalWindowTest {

    private SystemConfigMapper systemConfigMapper;
    private SensitiveApprovalConfigService configService;
    private AccessDecisionService decisionService;
    private ApprovalService approvalService;
    private AdminMapper adminMapper;
    private IAdminPermissionService permissionService;
    private IAdminShopAccessService shopAccessService;
    private AccessApprovalMapper approvalMapper;

    @BeforeEach
    void setUp() {
        systemConfigMapper = mock(SystemConfigMapper.class);
        configService = new SensitiveApprovalConfigService();
        ReflectionTestUtils.setField(configService, "systemConfigMapper", systemConfigMapper);

        adminMapper = mock(AdminMapper.class);
        permissionService = mock(IAdminPermissionService.class);
        shopAccessService = mock(IAdminShopAccessService.class);
        approvalService = mock(ApprovalService.class);
        approvalMapper = mock(AccessApprovalMapper.class);

        decisionService = new AccessDecisionService();
        ReflectionTestUtils.setField(decisionService, "adminMapper", adminMapper);
        ReflectionTestUtils.setField(decisionService, "adminRoleMapper", mock(AdminRoleMapper.class));
        ReflectionTestUtils.setField(decisionService, "roleMapper", mock(RoleMapper.class));
        ReflectionTestUtils.setField(decisionService, "adminPermissionService", permissionService);
        ReflectionTestUtils.setField(decisionService, "adminShopAccessService", shopAccessService);
        ReflectionTestUtils.setField(decisionService, "overrideMapper", mock(AdminPermissionOverrideMapper.class));
        ReflectionTestUtils.setField(decisionService, "accessPolicyMapper", mock(AccessPolicyMapper.class));
        ReflectionTestUtils.setField(decisionService, "rolePolicyMapper", mock(RolePolicyMapper.class));
        ReflectionTestUtils.setField(decisionService, "approvalService", approvalService);
        ReflectionTestUtils.setField(decisionService, "sensitiveApprovalConfigService", configService);

        Admin cashier = new Admin();
        cashier.setId(10);
        cashier.setAccountStatus(Admin.STATUS_ACTIVE);
        when(adminMapper.selectById(10)).thenReturn(cashier);
        when(shopAccessService.isSuperAdmin(10)).thenReturn(false);
        when(shopAccessService.listAccessibleShopIds(10)).thenReturn(Collections.singleton(1));
        when(permissionService.getPermissionCodesByAdminId(10))
                .thenReturn(Collections.singleton("order:operate:refund"));
    }

    @Test
    void defaultConfigAllowsOperatorWithPermissionWithoutSecondaryApproval() {
        when(systemConfigMapper.selectOne(any())).thenReturn(null);

        AccessDecision decision = decisionService.evaluate(AccessContext.builder()
                .adminId(10)
                .shopId(1)
                .permissionCode("order:operate:refund")
                .terminalId("POS-01")
                .build());

        assertEquals(AccessDecision.Outcome.ALLOW, decision.getOutcome());
        verifyNoInteractions(approvalService);
    }

    @Test
    void enabledSensitiveActionRequiresApprovalThenReuses60SecondWindow() {
        SystemConfig row = new SystemConfig();
        row.setShop_id(1);
        row.setConfig_key(SensitiveApprovalConfigService.CONFIG_KEY);
        row.setConfig_value("{\"windowSeconds\":60,\"exemptSuperAdmin\":false,\"sensitivePermissions\":{\"order:operate:refund\":true}}");
        when(systemConfigMapper.selectOne(any())).thenReturn(row);

        AccessContext ctx = AccessContext.builder()
                .adminId(10)
                .shopId(1)
                .permissionCode("order:operate:refund")
                .terminalId("POS-01")
                .build();

        // 1. First attempt without approval token or active window -> REQUIRE_APPROVAL
        when(approvalService.findActiveWindowApproval(10, 1, "order:operate:refund", "POS-01", 60))
                .thenReturn(null);
        AccessDecision first = decisionService.evaluate(ctx);
        assertEquals(AccessDecision.Outcome.REQUIRE_APPROVAL, first.getOutcome());
        assertTrue(first.getExplanation().contains("60 秒"));

        // 2. Retry with valid approval token -> ALLOW (APPROVED_OVERRIDE)
        AccessContext withToken = AccessContext.builder()
                .adminId(10)
                .shopId(1)
                .permissionCode("order:operate:refund")
                .terminalId("POS-01")
                .approvalToken("tok-abc")
                .build();
        when(approvalService.validateAndConsume(eq("tok-abc"), any())).thenReturn(true);
        AccessDecision approved = decisionService.evaluate(withToken);
        assertEquals(AccessDecision.Outcome.ALLOW, approved.getOutcome());
        assertEquals("APPROVED_OVERRIDE", approved.getReasonCode());

        // 3. Second operation within 60s window (no token needed) -> ALLOW (SENSITIVE_APPROVAL_WINDOW_ACTIVE)
        AccessApproval recent = new AccessApproval();
        recent.setId(55L);
        recent.setAuthorizer_id(99);
        recent.setConsumed_at(new Date());
        when(approvalService.findActiveWindowApproval(10, 1, "order:operate:refund", "POS-01", 60))
                .thenReturn(recent);
        AccessDecision repeated = decisionService.evaluate(ctx);
        assertEquals(AccessDecision.Outcome.ALLOW, repeated.getOutcome());
        assertEquals("SENSITIVE_APPROVAL_WINDOW_ACTIVE", repeated.getReasonCode());

        // 4. After 60s expires -> REQUIRE_APPROVAL again
        when(approvalService.findActiveWindowApproval(10, 1, "order:operate:refund", "POS-01", 60))
                .thenReturn(null);
        AccessDecision expired = decisionService.evaluate(ctx);
        assertEquals(AccessDecision.Outcome.REQUIRE_APPROVAL, expired.getOutcome());
    }

    @Test
    void superAdminExemptionToggleWorks() {
        when(shopAccessService.isSuperAdmin(10)).thenReturn(true);
        SystemConfig row = new SystemConfig();
        row.setShop_id(0);
        row.setConfig_key(SensitiveApprovalConfigService.CONFIG_KEY);
        row.setConfig_value("{\"windowSeconds\":60,\"exemptSuperAdmin\":true,\"sensitivePermissions\":{\"order:operate:refund\":true}}");
        when(systemConfigMapper.selectOne(any())).thenReturn(row);

        AccessDecision decision = decisionService.evaluate(AccessContext.builder()
                .adminId(10)
                .shopId(1)
                .permissionCode("order:operate:refund")
                .build());

        assertEquals(AccessDecision.Outcome.ALLOW, decision.getOutcome());
    }

    @Test
    void saveConfigValidatesWindowBoundsAndPermissionMappingIsRegistered() {
        Map<String, Object> invalid = new HashMap<>();
        invalid.put("windowSeconds", 9999);
        assertThrows(ApiException.class, () -> configService.saveConfig(1, invalid));

        assertEquals("access:view|access:manage|admin:manage|cashier:operate",
                ApiPermissionMapping.getRequiredPermission("/admin/access/sensitive-approval-config"));
    }

    @Test
    void approvalServiceFindActiveWindowQueriesDbOnlyWhenWindowPositive() {
        ApprovalService realApprovalService = new ApprovalService();
        ReflectionTestUtils.setField(realApprovalService, "approvalMapper", approvalMapper);

        assertNull(realApprovalService.findActiveWindowApproval(10, 1, "order:operate:refund", "POS-01", 0));
        verifyNoInteractions(approvalMapper);

        AccessApproval row = new AccessApproval();
        row.setId(77L);
        when(approvalMapper.selectOne(any())).thenReturn(row);
        AccessApproval found = realApprovalService.findActiveWindowApproval(10, 1, "order:operate:refund", "POS-01", 60);
        assertNotNull(found);
        assertEquals(77L, found.getId());
    }
}
