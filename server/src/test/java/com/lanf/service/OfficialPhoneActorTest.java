package com.lanf.service;

import com.lanf.common.ApiException;
import com.lanf.controller.OrderController;
import com.lanf.interceptor.UserIdentityInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;

class OfficialPhoneActorTest {
    @Test void bodyCannotSupplyMissingActorOrSubstituteAnotherActor() {
        OrderController controller = new OrderController();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Openid", "other");
        assertEquals(401, assertThrows(ApiException.class, () -> controller.getOfficialPhoneNumber(
                Collections.singletonMap("openid", "other"), request)).getHttpStatus());
        request.setAttribute(UserIdentityInterceptor.ATTR_USER_OPENID, "Other");
        assertEquals(403, assertThrows(ApiException.class, () -> controller.getOfficialPhoneNumber(
                Collections.singletonMap("openid", "other"), request)).getHttpStatus());
    }
}
