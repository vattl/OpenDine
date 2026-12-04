package com.lanf.security;

import com.lanf.common.ApiException;
import com.lanf.interceptor.UserIdentityInterceptor;
import io.jsonwebtoken.Claims;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import javax.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;

@Service
public class MemberAssetAccess {
    public static final String VERIFIED_CLAIMS = MemberAssetAccess.class.getName() + ".claims";
    private final JdbcTemplate jdbc;
    private final MemberGrantValidator grants;

    public MemberAssetAccess(JdbcTemplate jdbc, MemberGrantValidator grants) {
        this.jdbc = jdbc;
        this.grants = grants;
    }
    public int requireOwner(String physical) {
        boolean lock = org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                && !org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly();
        ServletRequestAttributes attributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        HttpServletRequest request = attributes == null ? null : attributes.getRequest();
        if (request == null || physical == null || !physical.equals(request.getAttribute(UserIdentityInterceptor.ATTR_USER_OPENID)))
            throw new ApiException(401, "LOGIN_REQUIRED", "请重新登录");
        Object value = request.getAttribute(VERIFIED_CLAIMS);
        if (!(value instanceof Claims)) throw new ApiException(401, "LOGIN_REQUIRED", "请重新登录");
        Claims claims = (Claims) value;
        if (!physical.equals(claims.getId())) throw new ApiException(403, "IDENTITY_MISMATCH", "身份不一致");
        if (MemberGrantValidator.containsGrantClaims(claims)) {
            try {
                grants.validate(claims, lock);
            } catch (IllegalArgumentException e) {
                throw new ApiException(401, "INVALID_IDENTITY_GRANT", "请重新验证");
            }
            return Math.toIntExact(((Number) claims.get("uid")).longValue());
        }
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT u.id FROM t_user_identity_anchor a "
                + "JOIN t_user u ON u.id=a.anchor_user_id AND BINARY u.openid=a.physical_openid "
                + "WHERE a.physical_openid=BINARY ? AND a.status='ACTIVE' AND a.identity_epoch=? "
                + "AND u.merged_into_user_id IS NULL AND u.member_access_protected=0 "
                + "AND NOT EXISTS (SELECT 1 FROM t_user alias WHERE alias.merged_into_user_id=u.id)" + (lock ? " LOCK IN SHARE MODE" : ""),
                physical, claims.getOrDefault("aep", 1));
        if (rows.size() != 1) throw new ApiException(403, "MEMBER_ACCESS_REQUIRED", "请验证手机号");
        return ((Number) rows.get(0).get("id")).intValue();
    }
}
