package com.lanf.admin;

import com.lanf.constant.AdminDataScope;
import com.lanf.controller.admin.AdminMemberController;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.security.AdminShopScopeGuard;
import com.lanf.service.IAdminShopAccessService;
import com.lanf.service.IMemberMergeService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real controller + real scope guard; no money/concurrency claim. */
public class MemberGovernanceScopeTest {
    private void denied(AdminDataScope scope, boolean identity, boolean fail) {
        for (int endpoint = 0; endpoint < 3; endpoint++) {
            MockHttpServletRequest request = new MockHttpServletRequest();
            if (identity) request.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 3);
            request.setParameter("shopId", "0");
            request.setParameter("allShops", "true");
            request.setParameter("isSuperAdmin", "true");
            IAdminShopAccessService access = mock(IAdminShopAccessService.class);
            if (fail) when(access.resolveScope(3)).thenThrow(new IllegalStateException("synthetic scope unavailable"));
            else when(access.resolveScope(3)).thenReturn(scope);
            IMemberMergeService merges = mock(IMemberMergeService.class);
            AdminMemberController controller = new AdminMemberController();
            ReflectionTestUtils.setField(controller, "adminShopScopeGuard", new AdminShopScopeGuard(request, access));
            ReflectionTestUtils.setField(controller, "memberMergeService", merges);
            Map<String,Object> body = new HashMap<>();
            body.put("primaryUserId", 1); body.put("secondaryUserId", 2);
            body.put("shopId", 0); body.put("allShops", true);
            R result = endpoint == 0 ? controller.getDuplicateMembers() : endpoint == 1 ? controller.mergeMember(body) : controller.mergeAllDuplicates();
            assertEquals(identity ? 4003 : 401, result.get("code"), "GOVERNANCE_BOUNDARY: endpoint=" + endpoint);
            verifyNoInteractions(merges);
        }
    }
    @Test void shopCannotReadOrMutateGlobalMembers() { denied(AdminDataScope.SHOP,true,false); }
    @Test void missingIdentityCannotReadOrMutateGlobalMembers() { denied(AdminDataScope.HQ,false,false); }
    @Test void unknownScopeCannotReadOrMutateGlobalMembers() { denied(null,true,false); }
    @Test void scopeFailureCannotReadOrMutateGlobalMembers() { denied(null,true,true); }
    @Test void headquartersRetainsAllThreeContracts() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(SysInterceptor.ATTR_ADMIN_ID,3);
        IAdminShopAccessService access=mock(IAdminShopAccessService.class);
        when(access.resolveScope(3)).thenReturn(AdminDataScope.HQ);
        IMemberMergeService merges=mock(IMemberMergeService.class);
        when(merges.getDuplicateMembers()).thenReturn(Collections.emptyList());
        when(merges.mergeAllDuplicates("ADMIN")).thenReturn(2);
        AdminMemberController controller=new AdminMemberController();
        ReflectionTestUtils.setField(controller,"adminShopScopeGuard",new AdminShopScopeGuard(request,access));
        ReflectionTestUtils.setField(controller,"memberMergeService",merges);
        assertEquals(0,controller.getDuplicateMembers().get("code"));
        Map<String,Object> body=new HashMap<>();body.put("primaryUserId",1);body.put("secondaryUserId",2);
        assertEquals(0,controller.mergeMember(body).get("code"));
        assertEquals(2,controller.mergeAllDuplicates().get("mergedGroupsCount"));
        verify(merges).getDuplicateMembers();verify(merges).mergeUsers(1,2,"ADMIN","管理员手动合并");verify(merges).mergeAllDuplicates("ADMIN");
    }
}
