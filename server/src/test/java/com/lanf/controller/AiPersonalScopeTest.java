package com.lanf.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.common.ApiException;
import com.lanf.security.MemberAssetAccess;
import com.lanf.service.ICouponService;
import com.lanf.service.IOrderService;
import com.lanf.service.IUserService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.Collections;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiPersonalScopeTest {
    @Test void recommendationExcludesRestrictedAssetsAndUnprovenHistory() {
        OrderController controller = new OrderController();
        MemberAssetAccess access = mock(MemberAssetAccess.class);
        IOrderService orders = mock(IOrderService.class);
        ICouponService coupons = mock(ICouponService.class);
        IUserService users = mock(IUserService.class);
        ReflectionTestUtils.setField(controller, "memberAssets", access);
        ReflectionTestUtils.setField(controller, "orderService", orders);
        ReflectionTestUtils.setField(controller, "CouponService", coupons);
        ReflectionTestUtils.setField(controller, "userService", users);
        when(access.requireOwner("customer")).thenThrow(new ApiException(403,"MEMBER_ACCESS_REQUIRED","verify"));
        when(orders.list(any(QueryWrapper.class))).thenReturn(Collections.emptyList());
        Map<?,?> profile = ReflectionTestUtils.invokeMethod(controller, "buildUserProfileForAi","customer");
        assertNotNull(profile);
        assertFalse(profile.containsKey("points"));
        assertFalse(profile.containsKey("availableCouponCount"));
        assertFalse(profile.containsKey("openid"));
        ArgumentCaptor<QueryWrapper> scope = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(orders).list(scope.capture());
        assertTrue(scope.getValue().getSqlSegment().contains("physical_openid"));
        assertTrue(scope.getValue().getParamNameValuePairs().containsValue("PROVEN"));
        verifyNoInteractions(coupons, users);
    }
}
