package com.lanf.admin;

import com.lanf.config.ApiPermissionMapping;
import com.lanf.dto.DuplicateMemberGroupDTO;
import com.lanf.entity.User;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.mapper.UserMapper;
import com.lanf.service.impl.MemberMergeServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MemberGovernanceNullPointsAndScopeTest {

    @Test
    void getDuplicateMembersNormalizesNullPointsAndBalances() {
        UserMapper userMapper = mock(UserMapper.class);

        User u1 = new User();
        u1.setId(101);
        u1.setPhone("13800138000");
        u1.setPoints(null);
        u1.setBalance(null);
        u1.setPrincipal_balance(null);
        u1.setGift_balance(null);

        User u2 = new User();
        u2.setId(102);
        u2.setPhone("13800138000");
        u2.setPoints(25);
        u2.setBalance(new BigDecimal("100.00"));
        u2.setPrincipal_balance(new BigDecimal("80.00"));
        u2.setGift_balance(new BigDecimal("20.00"));

        when(userMapper.selectList(any())).thenReturn(Arrays.asList(u1, u2));

        MemberMergeServiceImpl service = new MemberMergeServiceImpl();
        ReflectionTestUtils.setField(service, "userMapper", userMapper);

        List<DuplicateMemberGroupDTO> groups = service.getDuplicateMembers();
        assertEquals(1, groups.size());
        DuplicateMemberGroupDTO group = groups.get(0);
        assertEquals(2, group.getDuplicateCount());
        assertEquals(25, group.getTotalPoints());
        assertEquals(0, new BigDecimal("100.00").compareTo(group.getTotalBalance()));

        User normalizedFirst = group.getAccounts().get(0);
        assertNotNull(normalizedFirst.getPoints(), "points must be normalized to 0, never null");
        assertEquals(Integer.valueOf(0), normalizedFirst.getPoints());
        assertNotNull(normalizedFirst.getBalance(), "balance must be normalized to 0, never null");
        assertEquals(0, BigDecimal.ZERO.compareTo(normalizedFirst.getBalance()));
        assertNotNull(normalizedFirst.getPrincipal_balance(), "principal_balance must be normalized to 0");
        assertEquals(0, BigDecimal.ZERO.compareTo(normalizedFirst.getPrincipal_balance()));
        assertNotNull(normalizedFirst.getGift_balance(), "gift_balance must be normalized to 0");
        assertEquals(0, BigDecimal.ZERO.compareTo(normalizedFirst.getGift_balance()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void sysInterceptorExemptsMemberGovernanceEndpointsFromShopContext() {
        List<String> exemptPrefixes = (List<String>) ReflectionTestUtils.getField(
                SysInterceptor.class,
                "ADMIN_SHOP_CONTEXT_EXEMPT_PREFIXES"
        );
        assertNotNull(exemptPrefixes);
        assertTrue(exemptPrefixes.contains("/admin/member/duplicates"),
                "ADMIN_SHOP_CONTEXT_EXEMPT_PREFIXES must contain /admin/member/duplicates");
        assertTrue(exemptPrefixes.contains("/admin/member/merge"),
                "ADMIN_SHOP_CONTEXT_EXEMPT_PREFIXES must contain /admin/member/merge");
        assertTrue(exemptPrefixes.contains("/admin/member/merge-all-duplicates"),
                "ADMIN_SHOP_CONTEXT_EXEMPT_PREFIXES must contain /admin/member/merge-all-duplicates");
    }

    @Test
    void apiPermissionMappingIncludesMemberGovernanceRoutes() {
        Map<String, String> inventory = ApiPermissionMapping.inventory();
        assertEquals("member:view|member:operate", inventory.get("/admin/member/duplicates"));
        assertEquals("member:operate", inventory.get("/admin/member/merge"));
        assertEquals("member:operate", inventory.get("/admin/member/merge-all-duplicates"));
    }
}
