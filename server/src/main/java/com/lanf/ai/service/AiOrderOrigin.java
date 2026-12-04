package com.lanf.ai.service;

import com.lanf.common.ApiException;
import com.lanf.service.OrderRecordOrigin;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AiOrderOrigin {
    private final JdbcTemplate jdbc;
    public AiOrderOrigin(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public String actor(String supplied) {
        String actor = OrderRecordOrigin.actor(OrderRecordOrigin.currentRequest());
        if (actor == null) throw new ApiException(401,"LOGIN_REQUIRED","请重新登录");
        if (supplied != null && !supplied.isEmpty() && !actor.equals(supplied))
            throw new ApiException(403,"IDENTITY_MISMATCH","账号不匹配");
        return actor;
    }

    public void record(String kind, String id) {
        int rows = jdbc.update("INSERT INTO t_ai_order_origin(resource_kind,resource_id,physical_openid,origin_user_id) "
                + "SELECT ?,?,physical_openid,anchor_user_id FROM t_user_identity_anchor WHERE physical_openid=BINARY ? "
                + "AND status='ACTIVE' AND anchor_user_id IS NOT NULL",kind,id,actor(null));
        if (rows != 1) throw new ApiException(403,"IDENTITY_CHANGED","请重新登录");
    }

    public void require(String kind, String id) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM t_ai_order_origin o JOIN t_user_identity_anchor a "
                + "ON a.physical_openid=o.physical_openid AND a.anchor_user_id=o.origin_user_id AND a.status='ACTIVE' "
                + "WHERE o.resource_kind=? AND o.resource_id=? AND o.physical_openid=BINARY ?",Integer.class,kind,id,actor(null));
        if (!Integer.valueOf(1).equals(count)) throw new ApiException(404,"RESOURCE_NOT_FOUND","未找到相应记录");
    }
}
