package com.lanf.service;

import com.lanf.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
public class OriginalParkingRecords {
    private static final String SCOPE = " FROM t_parking_plate p JOIN t_user_identity_anchor a"
            + " ON a.anchor_user_id=p.origin_user_id AND a.physical_openid=p.physical_openid"
            + " WHERE a.physical_openid=BINARY ? AND a.status='ACTIVE' AND p.provenance='PROVEN'"
            + " AND p.user_id=p.origin_user_id AND p.is_delete=0";
    private final JdbcTemplate jdbc;

    public OriginalParkingRecords(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Map<String,Object>> list(String actor) {
        return jdbc.queryForList("SELECT p.id,p.plate_number,p.plate_type,p.province,p.is_default,"
                + "p.create_time,p.update_time" + SCOPE + " ORDER BY p.is_default DESC,p.id DESC", actor);
    }

    public boolean matches(String actor, String plate) {
        return !jdbc.queryForList("SELECT p.id" + SCOPE + " AND p.plate_number=? LIMIT 1", Long.class, actor, plate).isEmpty();
    }

    @Transactional
    public void update(String actor, long target, boolean remove) {
        if (jdbc.queryForList("SELECT anchor_user_id FROM t_user_identity_anchor WHERE physical_openid=BINARY ?"
                + " AND status='ACTIVE' FOR UPDATE", Integer.class, actor).isEmpty()) {
            throw missing();
        }
        List<Long> ids = jdbc.queryForList("SELECT p.id" + SCOPE + " ORDER BY p.id FOR UPDATE", Long.class, actor);
        if (!ids.contains(target)) throw missing();
        if (remove) {
            jdbc.update("UPDATE t_parking_plate SET is_delete=1 WHERE id=?", target);
        } else {
            for (long id : ids) {
                jdbc.update("UPDATE t_parking_plate SET is_default=? WHERE id=?", id == target ? 1 : 0, id);
            }
        }
    }

    private ApiException missing() {
        return new ApiException(404, "RESOURCE_NOT_FOUND", "车牌不存在");
    }
}
