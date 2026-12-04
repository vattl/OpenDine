package com.lanf.controller;

import com.lanf.constant.MiniProgramAuthCodes;
import com.lanf.entity.R;
import com.lanf.interceptor.UserIdentityInterceptor;
import com.lanf.payment.facade.PaymentFacadeService;
import com.lanf.service.IShopService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderControllerBalanceAuthorityTest {
    private final OrderController controller = new OrderController();
    private final PaymentFacadeService payments = mock(PaymentFacadeService.class);
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/order/payByBalance");
    private final Map<String, String> params = new HashMap<>();

    @BeforeEach
    void configure() {
        ReflectionTestUtils.setField(controller, "paymentFacadeService", payments);
        ReflectionTestUtils.setField(controller, "shopService", mock(IShopService.class));
        when(payments.isBalanceOriginalPriceEnabled()).thenReturn(true);
        params.put("orderNo", "ORD-PRICE");
        params.put("expectedBalanceFen", "1030");
        params.put("openid", "unverified-value");
        request.setAttribute(UserIdentityInterceptor.ATTR_USER_OPENID, "unverified-value");
    }

    @Test
    void legacyResolvedIdentityCannotAuthorizeOriginalPriceTender() {
        request.addHeader("X-Shop-Id", "7");

        assertEquals(MiniProgramAuthCodes.LOGIN_EXPIRED, controller.payByBalance(params, request).get("code"));
        verify(payments, never()).payByBalance(anyMap(), any());
    }

    @Test
    void forwardsOnlyTokenIdentityAndExplicitShopWithoutLegacyShopFallback() {
        request.setAttribute(UserIdentityInterceptor.ATTR_TOKEN_USER_OPENID, "owner");
        Map<String, String> expected = new HashMap<>(params);
        expected.put("openid", "owner");
        when(payments.payByBalance(anyMap(), isNull())).thenReturn(R.error(403, "shop required"));

        assertEquals(403, controller.payByBalance(params, request).get("code"));
        verify(payments).payByBalance(expected, null);

        request.addHeader("X-Shop-Id", "7");
        when(payments.payByBalance(anyMap(), eq(7))).thenReturn(R.ok());
        assertEquals(0, controller.payByBalance(params, request).get("code"));
        verify(payments).payByBalance(expected, 7);
    }
}
