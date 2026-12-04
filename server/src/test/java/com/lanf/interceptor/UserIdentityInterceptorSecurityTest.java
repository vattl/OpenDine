package com.lanf.interceptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.filter.CachedBodyHttpServletRequest;
import com.lanf.security.JwtTokenService;
import com.lanf.config.properties.UserIdentityCompatibilityProperties;
import com.lanf.interceptor.legacy.LegacyUserIdentityCompatibilityResolver;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.method.HandlerMethod;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserIdentityInterceptorSecurityTest {

    private static final JwtTokenService TOKENS = new JwtTokenService(
            "test-user-secret-must-have-at-least-32-bytes", "");

    @Test
    void originalOnlyRequiresCurrentEpochOnProfileAndPayment() throws Exception {
        UserIdentityInterceptor interceptor = interceptorWithCompatibility(false, "2099-12-31T23:59:59+08:00");
        com.lanf.mapper.UserMapper origins = (com.lanf.mapper.UserMapper)
                ReflectionTestUtils.getField(interceptor, "loginOrigins");
        org.mockito.Mockito.when(origins.originalIdentityEpoch("owner")).thenReturn(2L);
        for (String path : new String[]{"/order/getUserInfo", "/order/getPrepayId"}) {
            for (Object epoch : new Object[]{null, 0, 1, "2", 2}) {
                MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
                request.addHeader("X-User-Token", TOKENS.createToken("owner", "user_original", 60000,
                        epoch == null ? Collections.emptyMap() : Collections.singletonMap("aep", epoch)));
                assertEquals(Integer.valueOf(2).equals(epoch),
                        interceptor.preHandle(request, new MockHttpServletResponse(), handler()));
            }
        }
    }

    @Test
    void privateUserRouteRequiresTokenWhenNotWhitelisted() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/takeout/address/list");
        request.setRequestURI("/takeout/address/list");
        request.addParameter("openid", "victim");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00").preHandle(request, response, handler()));
        assertEquals(401, responseBody(response).get("code"));
    }

    @Test
    void legacyWhitelistedRouteRejectsOpenidWithoutToken() throws Exception {
        MockHttpServletRequest raw = new MockHttpServletRequest("POST", "/order/create");
        raw.setRequestURI("/order/create");
        raw.setContentType("application/json");
        raw.setContent("{\"openid\":\"legacy-user\",\"shop_id\":1}".getBytes(StandardCharsets.UTF_8));
        CachedBodyHttpServletRequest request = new CachedBodyHttpServletRequest(raw);
        MockHttpServletResponse response = new MockHttpServletResponse();

        UserIdentityInterceptor interceptor = interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00");
        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(401, response.getStatus());
    }

    @Test
    void legacyPhoneBindingDeniedWhenCompatibilityEnabled() throws Exception {
        MockHttpServletRequest raw = new MockHttpServletRequest("POST", "/order/getOfficialPhoneNumber");
        raw.setRequestURI("/order/getOfficialPhoneNumber");
        raw.setContentType("application/json");
        raw.setContent("{\"openid\":\"legacy-user\",\"code\":\"phone-code\"}"
                .getBytes(StandardCharsets.UTF_8));
        CachedBodyHttpServletRequest request = new CachedBodyHttpServletRequest(raw);

        assertFalse(interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00").preHandle(request, new MockHttpServletResponse(), handler()));
    }

    @Test
    void legacyWhitelistedRouteDeniedWhenCompatibilitySwitchDisabled() throws Exception {
        MockHttpServletRequest raw = new MockHttpServletRequest("POST", "/order/create");
        raw.setRequestURI("/order/create");
        raw.setContentType("application/json");
        raw.setContent("{\"openid\":\"legacy-user\"}".getBytes(StandardCharsets.UTF_8));
        CachedBodyHttpServletRequest request = new CachedBodyHttpServletRequest(raw);
        MockHttpServletResponse response = new MockHttpServletResponse();

        UserIdentityInterceptor interceptor = interceptorWithCompatibility(false, "2099-12-31T23:59:59+08:00");
        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(401, responseBody(response).get("code"));
    }

    @Test
    void legacyWhitelistedRouteDeniedWhenCompatibilityDeadlineExpired() throws Exception {
        MockHttpServletRequest raw = new MockHttpServletRequest("POST", "/order/create");
        raw.setRequestURI("/order/create");
        raw.setContentType("application/json");
        raw.setContent("{\"openid\":\"legacy-user\"}".getBytes(StandardCharsets.UTF_8));
        CachedBodyHttpServletRequest request = new CachedBodyHttpServletRequest(raw);
        MockHttpServletResponse response = new MockHttpServletResponse();

        // 截止时间设为过去时间
        UserIdentityInterceptor interceptor = interceptorWithCompatibility(true, "2020-01-01T00:00:00+08:00");
        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(401, responseBody(response).get("code"));
    }

    @Test
    void legacyNonWhitelistedRouteDeniedEvenIfOpenidProvided() throws Exception {
        // /order/refund/apply 不在白名单，旧版兼容不生效
        MockHttpServletRequest raw = new MockHttpServletRequest("POST", "/order/refund/apply");
        raw.setRequestURI("/order/refund/apply");
        raw.setContentType("application/json");
        raw.setContent("{\"openid\":\"legacy-user\",\"order_no\":\"ORD-1\"}".getBytes(StandardCharsets.UTF_8));
        CachedBodyHttpServletRequest request = new CachedBodyHttpServletRequest(raw);
        MockHttpServletResponse response = new MockHttpServletResponse();

        UserIdentityInterceptor interceptor = interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00");
        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(401, responseBody(response).get("code"));
    }

    @Test
    void legacyPayByBalanceDeniedWhenOpenidProvided() throws Exception {
        // Balance payment requires credentials even when historical compatibility settings remain.
        MockHttpServletRequest raw = new MockHttpServletRequest("POST", "/order/payByBalance");
        raw.setRequestURI("/order/payByBalance");
        raw.setContentType("application/json");
        raw.setContent("{\"openid\":\"legacy-user\",\"order_no\":\"ORD-1\"}".getBytes(StandardCharsets.UTF_8));
        CachedBodyHttpServletRequest request = new CachedBodyHttpServletRequest(raw);

        UserIdentityInterceptor interceptor = interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00");
        assertFalse(interceptor.preHandle(request, new MockHttpServletResponse(), handler()));
    }

    @Test
    void mismatchedBodyOpenidIsDeniedWhenTokenProvided() throws Exception {
        MockHttpServletRequest raw = new MockHttpServletRequest("POST", "/order/history");
        raw.setRequestURI("/order/history");
        raw.setContentType("application/json");
        raw.setContent("{\"openid\":\"victim\"}".getBytes(StandardCharsets.UTF_8));
        raw.addHeader("X-User-Token", userToken("attacker"));
        CachedBodyHttpServletRequest request = new CachedBodyHttpServletRequest(raw);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00").preHandle(request, response, handler()));
        assertEquals(403, responseBody(response).get("code"));
    }

    @Test
    void matchingIdentityIsAttachedToRequest() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/takeout/address/list");
        request.setRequestURI("/takeout/address/list");
        request.addParameter("openid", "owner");
        request.addHeader("X-User-Token", userToken("owner"));

        assertTrue(interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00").preHandle(request, new MockHttpServletResponse(), handler()));
        assertEquals("owner", request.getAttribute(UserIdentityInterceptor.ATTR_USER_OPENID));
        assertEquals("owner", request.getAttribute(UserIdentityInterceptor.ATTR_TOKEN_USER_OPENID));
    }

    @Test
    void publicCatalogRouteDoesNotRequireUserToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/queue/config");
        request.setRequestURI("/queue/config");

        assertTrue(interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00").preHandle(request, new MockHttpServletResponse(), handler()));
    }

    @Test
    void publicTakeoutConfigRouteDoesNotRequireUserToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/order/takeout/config");
        request.setRequestURI("/order/takeout/config");

        assertTrue(interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00").preHandle(request, new MockHttpServletResponse(), handler()));
    }

    @Test
    void legacyGetOrderDoesNotResolveOpenidFromDatabaseResource() throws Exception {
        org.springframework.jdbc.core.JdbcTemplate mockJdbc = org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.mockito.Mockito.when(mockJdbc.query(
                org.mockito.ArgumentMatchers.eq("SELECT openid FROM t_order WHERE order_no = ? ORDER BY id DESC LIMIT 1"),
                org.mockito.ArgumentMatchers.any(org.springframework.jdbc.core.RowMapper.class),
                org.mockito.ArgumentMatchers.eq("ORD-888")
        )).thenReturn(Collections.singletonList("resolved-order-owner"));

        UserIdentityInterceptor interceptor = interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00", mockJdbc);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/order/getOrder");
        request.setRequestURI("/order/getOrder");
        request.addParameter("order_no", "ORD-888");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(401, response.getStatus());
        org.mockito.Mockito.verifyNoInteractions(mockJdbc);
    }

    @Test
    void legacyTakeoutAddressSaveDeniedWithoutToken() throws Exception {
        MockHttpServletRequest raw = new MockHttpServletRequest("POST", "/order/takeout/address/save");
        raw.setRequestURI("/order/takeout/address/save");
        raw.setContentType("application/json");
        raw.setContent("{\"openid\":\"legacy-user\",\"contact_name\":\"张三\",\"contact_phone\":\"13800000000\"}".getBytes(StandardCharsets.UTF_8));
        CachedBodyHttpServletRequest request = new CachedBodyHttpServletRequest(raw);
        MockHttpServletResponse response = new MockHttpServletResponse();

        UserIdentityInterceptor interceptor = interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00");
        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(401, response.getStatus());
    }

    @Test
    void legacyTakeoutAddressListDeniedWithoutToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/order/takeout/address/list");
        request.setRequestURI("/order/takeout/address/list");
        request.addParameter("openid", "legacy-user");
        MockHttpServletResponse response = new MockHttpServletResponse();

        UserIdentityInterceptor interceptor = interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00");
        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(401, response.getStatus());
    }

    @Test
    void legacyTakeoutAddressDeleteDoesNotResolveOpenidFromResource() throws Exception {
        org.springframework.jdbc.core.JdbcTemplate mockJdbc = org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.mockito.Mockito.when(mockJdbc.query(
                org.mockito.ArgumentMatchers.eq("SELECT openid FROM t_user_address WHERE id = ? ORDER BY id DESC LIMIT 1"),
                org.mockito.ArgumentMatchers.any(org.springframework.jdbc.core.RowMapper.class),
                org.mockito.ArgumentMatchers.eq("88")
        )).thenReturn(Collections.singletonList("address-owner-openid"));

        UserIdentityInterceptor interceptor = interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00", mockJdbc);

        MockHttpServletRequest raw = new MockHttpServletRequest("POST", "/order/takeout/address/delete");
        raw.setRequestURI("/order/takeout/address/delete");
        raw.setContentType("application/json");
        raw.setContent("{\"id\":88}".getBytes(StandardCharsets.UTF_8));
        CachedBodyHttpServletRequest request = new CachedBodyHttpServletRequest(raw);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(401, response.getStatus());
        org.mockito.Mockito.verifyNoInteractions(mockJdbc);
    }

    @Test
    void legacyGetOrderByTableDoesNotResolveOpenidFromDatabaseResource() throws Exception {
        org.springframework.jdbc.core.JdbcTemplate mockJdbc = org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.mockito.Mockito.when(mockJdbc.query(
                org.mockito.ArgumentMatchers.eq("SELECT openid FROM t_order WHERE table_number = ? AND transac_status = ? ORDER BY id DESC LIMIT 1"),
                org.mockito.ArgumentMatchers.any(org.springframework.jdbc.core.RowMapper.class),
                org.mockito.ArgumentMatchers.eq("A01"),
                org.mockito.ArgumentMatchers.eq("unsettled")
        )).thenReturn(Collections.singletonList("table-owner-openid"));

        UserIdentityInterceptor interceptor = interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00", mockJdbc);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/order/get");
        request.setRequestURI("/order/get");
        request.addParameter("table_number", "A01");
        request.addParameter("transac_status", "unsettled");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, handler()));
        assertEquals(401, response.getStatus());
        org.mockito.Mockito.verifyNoInteractions(mockJdbc);
    }

    @Test
    void everyFormerLegacyRouteRequiresCredentialEvenWhenEnabled() throws Exception {
        String[] routes = {"POST /order/create",
                "POST /order/addDishes",
                "POST /order/cancel",
                "GET /order/get",
                "POST /order/get",
                "GET /order/getOrder",
                "POST /order/getOrder",
                "POST /order/history",
                "POST /order/sendSubscribe",
                "POST /api/v1/ai/dining-sessions",
                "POST /api/v1/ai/meal-plans:solve",
                "POST /api/v1/ai/order-drafts",
                "POST /api/v1/ai/orders",
                "POST /order/getUserInfo",
                "POST /order/updateUser",
                "POST /order/updateAvatar",
                "POST /order/getOfficialPhoneNumber",
                "POST /order/getPrepayId",
                "POST /order/payByBalance",
                "POST /order/recharge",
                "POST /order/rechargeHistory",
                "POST /coupon/getAvailable",
                "POST /coupon/getUserAvailableCoupons",
                "POST /coupon/getUserCoupons",
                "POST /coupon/receive",
                "GET /coupon/redeem",
                "POST /invite/getCode",
                "POST /invite/getRecords",
                "POST /invite/getReward",
                "POST /queue/ticket/create",
                "GET /queue/ticket/status",
                "POST /queue/ticket/cancel",
                "GET /order/takeout/address/list",
                "POST /order/takeout/address/save",
                "POST /order/takeout/address/delete",
                "POST /order/takeout/address/setDefault",
                "POST /order/takeout/preview",
                "POST /order/takeout/create",
                "POST /order/takeout/order/list",
                "GET /order/takeout/order/detail",
                "GET /order/takeout/order/tracking"};
        for (String route : routes) {
            String[] parts = route.split(" ");
            for (boolean withOpenid : new boolean[] {false, true}) {
                MockHttpServletRequest request = new MockHttpServletRequest(parts[0], parts[1]);
                request.setRequestURI(parts[1]);
                request.addParameter("order_no", "ORD-888");
                request.addParameter("table_number", "A01");
                request.addParameter("id", "88");
                if (withOpenid) request.addParameter("openid", "victim");
                MockHttpServletResponse response = new MockHttpServletResponse();
                assertFalse(interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00")
                        .preHandle(request, response, handler()), route);
                assertEquals(401, response.getStatus(), route);
                org.junit.jupiter.api.Assertions.assertNull(request.getAttribute(UserIdentityInterceptor.ATTR_USER_OPENID));
            }
        }
    }

    @Test
    void directLegacyResolverNeverBindsOrQueriesResources() {
        UserIdentityCompatibilityProperties props = new UserIdentityCompatibilityProperties();
        props.setCompatibilityEnabled(true);
        props.setCompatibilityDeadline("2099-12-31T23:59:59+08:00");
        org.springframework.jdbc.core.JdbcTemplate jdbc = org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        LegacyUserIdentityCompatibilityResolver resolver = new LegacyUserIdentityCompatibilityResolver(props, jdbc);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/order/getOrder");
        request.addParameter("order_no", "ORD-888");
        assertFalse(resolver.tryResolveAndBind(request, "/order/getOrder", Collections.emptySet()));
        assertFalse(resolver.tryResolveAndBind(request, "/order/create", Collections.singleton("victim")));
        org.junit.jupiter.api.Assertions.assertNull(request.getAttribute(UserIdentityInterceptor.ATTR_USER_OPENID));
        org.mockito.Mockito.verifyNoInteractions(jdbc);
    }

    @Test
    void priorRawEpochCannotReadSubscriptionQuota() throws Exception {
        UserIdentityInterceptor interceptor = interceptorWithCompatibility(false, null);
        com.lanf.mapper.UserMapper origins = (com.lanf.mapper.UserMapper)
                ReflectionTestUtils.getField(interceptor, "loginOrigins");
        org.mockito.Mockito.when(origins.activeIdentityEpoch("owner")).thenReturn(2L);
        for (Map<String,Object> claims : java.util.Arrays.asList(Collections.<String,Object>emptyMap(),
                Collections.<String,Object>singletonMap("aep", 1))) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/subscribe/quota");
            req.addHeader("X-User-Token", TOKENS.createToken("owner", "user", 60000, claims));
            MockHttpServletResponse res = new MockHttpServletResponse();
            assertFalse(interceptor.preHandle(req, res, handler()));
            assertEquals(401, res.getStatus());
        }
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/subscribe/quota");
        req.addHeader("X-User-Token", TOKENS.createToken("owner", "user", 60000,
                Collections.singletonMap("aep", 2)));
        assertTrue(interceptor.preHandle(req, new MockHttpServletResponse(), handler()));
    }

    @Test
    void invalidExpiredWrongSubjectAndMissingIdTokensAreRejected() throws Exception {
        String[] tokens = {"invalid", io.jsonwebtoken.Jwts.builder().setId("owner").setSubject("user").setIssuer("diancan-server")
                .setExpiration(new java.util.Date(System.currentTimeMillis() - 60000))
                .signWith(io.jsonwebtoken.SignatureAlgorithm.HS256, new javax.crypto.spec.SecretKeySpec(
                        "test-user-secret-must-have-at-least-32-bytes".getBytes(StandardCharsets.UTF_8), "HmacSHA256")).compact(),
                TOKENS.createToken("owner", "admin", 60000, Collections.emptyMap()),
                TOKENS.createToken(" ", "user", 60000, Collections.emptyMap())};
        for (String token : tokens) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/order/history");
            request.addHeader("X-User-Token", token);
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertFalse(interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00").preHandle(request, response, handler()));
            assertEquals(401, response.getStatus());
            org.junit.jupiter.api.Assertions.assertNull(request.getAttribute(UserIdentityInterceptor.ATTR_USER_OPENID));
        }
    }

    @Test
    void publicLoginCallbacksAndCatalogStillPassWithoutIdentity() throws Exception {
        for (String path : new String[] {"/order/getOpenid", "/order/pay/notify", "/order/refund/notify",
                "/order/Business", "/order/banners", "/coupon/getTemplate", "/queue/config", "/order/takeout/config"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
            assertTrue(interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00").preHandle(request, new MockHttpServletResponse(), handler()), path);
        }
    }

    @Test
    void actualMvcInterceptorReturns401WithoutTokenAndAllowsValidToken() throws Exception {
        org.springframework.test.web.servlet.MockMvc mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders
                .standaloneSetup(new HttpBoundaryController())
                .addInterceptors(interceptorWithCompatibility(true, "2099-12-31T23:59:59+08:00")).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/order/getOrder").param("order_no", "ORD-888"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/order/getOrder").header("X-User-Token", userToken("owner")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string("owner"));
    }

    @org.springframework.web.bind.annotation.RestController
    private static class HttpBoundaryController {
        @org.springframework.web.bind.annotation.GetMapping("/order/getOrder")
        public String detail(javax.servlet.http.HttpServletRequest request) {
            return String.valueOf(request.getAttribute(UserIdentityInterceptor.ATTR_USER_OPENID));
        }
    }

    private static UserIdentityInterceptor interceptorWithCompatibility(boolean enabled, String deadline) {
        return interceptorWithCompatibility(enabled, deadline, null);
    }

    private static UserIdentityInterceptor interceptorWithCompatibility(boolean enabled, String deadline,
                                                                        org.springframework.jdbc.core.JdbcTemplate jdbcTemplate) {
        UserIdentityCompatibilityProperties props = new UserIdentityCompatibilityProperties();
        props.setCompatibilityEnabled(enabled);
        props.setCompatibilityDeadline(deadline);


        UserIdentityInterceptor interceptor = new UserIdentityInterceptor();
        ReflectionTestUtils.setField(interceptor, "jwtTokenService", TOKENS);
        com.lanf.mapper.UserMapper loginOrigins = org.mockito.Mockito.mock(com.lanf.mapper.UserMapper.class);
        org.mockito.Mockito.when(loginOrigins.validRawLogin(org.mockito.ArgumentMatchers.anyString())).thenReturn(1);
        org.mockito.Mockito.when(loginOrigins.activeIdentityEpoch(org.mockito.ArgumentMatchers.anyString())).thenReturn(1L);
        org.springframework.test.util.ReflectionTestUtils.setField(interceptor, "loginOrigins", loginOrigins);
        return interceptor;
    }

    private static String userToken(String openid) {
        return TOKENS.createToken(openid, "user", 60_000, Collections.emptyMap());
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
}
