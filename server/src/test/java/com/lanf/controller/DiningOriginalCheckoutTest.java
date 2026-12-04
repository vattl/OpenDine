package com.lanf.controller;

import com.lanf.entity.R;
import com.lanf.interceptor.UserIdentityInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.HashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class DiningOriginalCheckoutTest {
    @Test void originalCredentialCannotStartRechargeOrUseCoupons() {
        OrderController controller = new OrderController();
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(UserIdentityInterceptor.ATTR_ORIGINAL_ONLY, true);
        req.setAttribute(UserIdentityInterceptor.ATTR_USER_OPENID, "owner");
        Map<String,String> args = new HashMap<>();
        args.put("orderNo"," RCH123 ");
        assertEquals(403,controller.getPrepayId(args,req).get("code"));
        args.put("orderNo","ORD123");
        args.put("coupon_id","12");
        assertEquals(403,controller.getPrepayId(args,req).get("code"));
    }

    @Test void originalCredentialRoutesAllowRegularOrdersButExcludeMemberSpending() {
        for (String path : new String[]{"/order/create","/order/getPrepayId","/order/dining/join","/order/addDishes"}) {
            assertEquals(Boolean.TRUE,ReflectionTestUtils.invokeMethod(UserIdentityInterceptor.class,"originalRoute","POST",path));
        }
        for (String path : new String[]{"/order/payByBalance","/order/recharge","/coupon/receive","/order/cancel"}) {
            assertEquals(Boolean.FALSE,ReflectionTestUtils.invokeMethod(UserIdentityInterceptor.class,"originalRoute","POST",path));
        }
    }
}
