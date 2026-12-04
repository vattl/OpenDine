package com.lanf.interceptor;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.filter.CachedBodyHttpServletRequest;
import com.lanf.security.JwtTokenService;
import com.lanf.security.SecurityAuditService;
import io.jsonwebtoken.Claims;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.Collection;

/** Enforces server-issued C-side identity tokens on user-owned data and writes. */
@Component
public class UserIdentityInterceptor implements HandlerInterceptor {

    public static final String ATTR_USER_OPENID = "authenticatedUserOpenid";
    public static final String ATTR_TOKEN_USER_OPENID = "verifiedTokenUserOpenid";
    public static final String ATTR_ORIGINAL_ONLY = "authenticatedOriginalOnly";
    @Autowired
    private com.lanf.mapper.UserMapper loginOrigins;
    private static final String SUBJECT_USER = "user";
    private static final Logger log = LoggerFactory.getLogger(UserIdentityInterceptor.class);

    private static final Set<String> PUBLIC_PATHS = new HashSet<>(Arrays.asList(
            "/order/calculateFinishTime",
            "/order/Business",
            "/order/table_verify",
            "/order/table_status",
            "/order/banners",
            "/order/getOpenid",
            "/order/pay/notify",
            "/order/refund/notify",
            "/order/ai/tools",
            "/order/takeout/config",
            "/coupon/getAvailable",
            "/coupon/getAvailablePage",
            "/coupon/getTemplate",
            "/queue/config",
            "/invite/poster",
            "/invite/poster/alt"
    ));

    private static final Set<String> ADMIN_MANAGED_PATHS = new HashSet<>(Arrays.asList(
            "/order/ChangeBusiness",
            "/order/ChangeIsReview",
            "/order/notice",
            "/order/printContent",
            "/order/autoAcceptAndPrint"
    ));

    @Autowired
    private JwtTokenService jwtTokenService;
    @Autowired
    private SecurityAuditService securityAuditService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        String path = normalize(request.getRequestURI());
        if (ADMIN_MANAGED_PATHS.contains(path) || path.startsWith("/order/delete/")) {
            return true;
        }
        // The multiplexed MCP endpoint also serves public menu tools. Private tools require a bound actor in their services.
        if ("/mcp/v1/tools/execute".equals(path) && request.getHeader("X-User-Token") == null) return true;
        Set<String> suppliedOpenids = resolveSuppliedOpenids(request);
        if (isPublicPath(path) && suppliedOpenids.isEmpty()) {
            return true;
        }

        String token = request.getHeader("X-User-Token");
        if (token != null && !token.trim().isEmpty()) {
            String authenticatedOpenid;
            try {
                Claims claims = jwtTokenService.parseToken(token.trim());
                boolean originalOnly = "user_original".equals(claims.getSubject());
                if (originalOnly) {
                    if (!originalRoute(request.getMethod(), path) || claims.getId() == null
                            || !com.lanf.security.MemberGrantValidator.currentOriginalOrigin(loginOrigins, claims)) {
                        deny(response, 403, "Original identity access denied");
                        return false;
                    }
                    request.setAttribute(ATTR_ORIGINAL_ONLY, Boolean.TRUE);
                }
                if ((!originalOnly && !SUBJECT_USER.equals(claims.getSubject())) || claims.getId() == null || claims.getId().trim().isEmpty()) {
                    throw new IllegalArgumentException("invalid user token subject");
                }
                authenticatedOpenid = claims.getId();
                if (!authenticatedOpenid.equals(authenticatedOpenid.trim())) {
                    throw new IllegalArgumentException("Invalid physical identity");
                }
                if (!originalOnly && !com.lanf.security.MemberGrantValidator.containsGrantClaims(claims)
                        && !com.lanf.security.MemberGrantValidator.currentRawOrigin(loginOrigins, claims)) {
                    deny(response, 401, "Customer identity changed; sign in again");
                    return false;
                }
                request.setAttribute(com.lanf.security.MemberAssetAccess.VERIFIED_CLAIMS, claims);
            } catch (RuntimeException e) {
                deny(response, 401, "用户登录已过期，请重新登录");
                log.warn("C端鉴权失败: path={}, method={}, reason=invalid_user_token", path, request.getMethod());
                auditDenied(request, 401, "invalid_user_token");
                return false;
            }

            for (String suppliedOpenid : suppliedOpenids) {
                if (!authenticatedOpenid.equals(suppliedOpenid)) {
                    deny(response, 403, "用户身份与请求数据不一致");
                    log.warn("C端越权拒绝: path={}, method={}, reason=openid_mismatch", path, request.getMethod());
                    auditDenied(request, 403, "openid_mismatch");
                    return false;
                }
            }
            request.setAttribute(ATTR_USER_OPENID, authenticatedOpenid);
            request.setAttribute(ATTR_TOKEN_USER_OPENID, authenticatedOpenid);
            return true;
        }

        deny(response, 401, "用户登录已过期，请重新登录");
        log.warn("C端鉴权失败: path={}, method={}, reason=missing_user_token", path, request.getMethod());
        auditDenied(request, 401, "missing_user_token");
        return false;
    }

    private static boolean originalRoute(String method, String path) {
        if ("POST".equals(method) && ("/api/v1/ai/dining-sessions".equals(path)
                || "/api/v1/ai/meal-plans:solve".equals(path) || path.matches("/api/v1/ai/meal-plans/[^/]+:adjust")
                || "/api/v1/ai/order-drafts".equals(path) || path.matches("/api/v1/ai/order-drafts/[^/]+:validate")
                || "/api/v1/ai/orders".equals(path) || path.matches("/mcp/v1/tools/(execute|create_dining_session|solve_meal_plan|adjust_meal_plan|validate_order_draft|submit_order)")))
            return true;
        if (("GET".equals(method) || "PATCH".equals(method)) && path.matches("/api/v1/ai/dining-sessions/[^/]+")) return true;
        switch (method) {
            case "GET":
                return "/parking/list".equals(path) || "/order/getOrder".equals(path)
                        || "/order/get".equals(path) || "/order/table_status".equals(path);
            case "POST":
                return "/order/getUserInfo".equals(path) || "/order/history".equals(path) || "/order/getOrder".equals(path)
                        || "/coupon/getAvailable".equals(path) || "/coupon/getAvailablePage".equals(path)
                        || "/parking/receive".equals(path) || "/invite/getRecords".equals(path)
                        || "/order/getOfficialPhoneNumber".equals(path) || "/order/dining/join".equals(path)
                        || "/order/dining/invitations".equals(path) || "/order/table/checkin".equals(path)
                        || "/order/addDishes".equals(path)
                        || "/order/create".equals(path) || "/order/getPrepayId".equals(path);
            case "PUT":
                return path.matches("/parking/[0-9]+/default");
            case "DELETE":
                return path.matches("/parking/[0-9]+");
            default:
                return false;
        }
    }

    private void auditDenied(HttpServletRequest request, int resultCode, String reason) {
        if (securityAuditService != null) {
            securityAuditService.recordAccessDenied(request, null, null, resultCode, reason, "user:owned-resource");
        }
    }

    private boolean isPublicPath(String path) {
        return PUBLIC_PATHS.contains(path);
    }

    private Set<String> resolveSuppliedOpenids(HttpServletRequest request) {
        Set<String> values = new HashSet<>();
        String queryOpenid = trimToNull(request.getParameter("openid"));
        if (queryOpenid == null) {
            queryOpenid = trimToNull(request.getParameter("openId"));
        }
        if (queryOpenid != null) {
            values.add(queryOpenid);
        }
        if (!(request instanceof CachedBodyHttpServletRequest)) {
            return values;
        }
        try {
            Map<String, Object> body = new ObjectMapper().readValue(request.getInputStream(),
                    new TypeReference<Map<String, Object>>() { });
            collectOpenids(body, values);
        } catch (Exception e) {
            // Malformed JSON is rejected by MVC; identity enforcement remains token-based.
        }
        return values;
    }

    private void collectOpenids(Object value, Set<String> output) {
        if (value instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                String key = String.valueOf(entry.getKey());
                if ("openid".equals(key) || "openId".equals(key)) {
                    String openid = entry.getValue() == null ? null : trimToNull(entry.getValue().toString());
                    if (openid != null) {
                        output.add(openid);
                    }
                } else {
                    collectOpenids(entry.getValue(), output);
                }
            }
        } else if (value instanceof Collection) {
            for (Object item : (Collection<?>) value) {
                collectOpenids(item, output);
            }
        }
    }

    private static String normalize(String path) {
        if (path != null && path.length() > 1 && path.endsWith("/")) {
            return path.substring(0, path.length() - 1);
        }
        return path == null ? "" : path;
    }

    private static String trimToNull(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return value;
    }

    private static void deny(HttpServletResponse response, int code, String message) throws Exception {
        response.setStatus(code);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"code\":" + code + ",\"msg\":\"" + message + "\"}");
    }
}
