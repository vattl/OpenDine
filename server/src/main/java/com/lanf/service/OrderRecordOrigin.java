package com.lanf.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.Order;
import com.lanf.interceptor.UserIdentityInterceptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.servlet.http.HttpServletRequest;

@Service
public class OrderRecordOrigin {
    private final JdbcTemplate jdbc;
    public OrderRecordOrigin(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public static String actor(HttpServletRequest request) {
        Object attr = request == null ? null : request.getAttribute(UserIdentityInterceptor.ATTR_USER_OPENID);
        return attr instanceof String && !((String) attr).isEmpty() ? (String) attr : null;
    }

    public static HttpServletRequest currentRequest() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        return attrs instanceof ServletRequestAttributes ? ((ServletRequestAttributes) attrs).getRequest() : null;
    }

    public void record(Integer id, String actor) {
        if (actor == null) return;
        int updated = jdbc.update("UPDATE t_order o JOIN t_user_identity_anchor a ON a.physical_openid=BINARY ?"
                + " AND a.status='ACTIVE' SET o.origin_user_id=a.anchor_user_id, o.physical_openid=?,"
                + " o.provenance='PROVEN' WHERE o.id=? AND BINARY o.openid=BINARY ?"
                + " AND o.provenance='LEGACY_UNPROVEN'",actor,actor,id,actor);
        if (updated != 1) throw new com.lanf.common.ApiException(409, "ORDER_ORIGIN_CHANGED", "账号状态已变化，请重新提交");
    }

    public static java.util.Map<String,Object> coverage() {
        java.util.Map<String,Object> out = new java.util.LinkedHashMap<>();
        out.put("state", "PROVEN_ONLY");
        out.put("legacyReviewRequired", true);
        return out;
    }

    public static QueryWrapper<Order> scoped(String actor) {
        return new QueryWrapper<Order>().eq("provenance", "PROVEN")
                .apply("BINARY physical_openid=BINARY {0}", actor)
                .apply("origin_user_id=(SELECT anchor_user_id FROM t_user_identity_anchor"
                        + " WHERE physical_openid=BINARY {0} AND status='ACTIVE')", actor);
    }
}
