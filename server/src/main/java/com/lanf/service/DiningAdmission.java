package com.lanf.service;

import com.lanf.common.ApiException;
import com.lanf.entity.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class DiningAdmission {
    private final JdbcTemplate jdbc;
    private final SecureRandom random = new SecureRandom();

    public DiningAdmission(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private ApiException missing() {
        return new ApiException(404, "DINING_SESSION_UNAVAILABLE", "当前餐次不可用，请向同桌顾客或员工索取加入码");
    }

    private boolean creator(int id, String actor) {
        if (actor == null) return false;
        return jdbc.queryForObject("SELECT COUNT(*) FROM t_order o JOIN t_user_identity_anchor a "
            + "ON a.physical_openid=o.physical_openid AND a.anchor_user_id=o.origin_user_id "
            + "WHERE o.id=? AND o.provenance='PROVEN' AND a.status='ACTIVE' AND a.physical_openid=BINARY ?",
            Integer.class,id,actor) == 1;
    }

    public boolean admitted(int id, String actor) {
        if (actor == null) return false;
        return creator(id, actor) || jdbc.queryForObject("SELECT COUNT(*) FROM t_dining_participant p "
            + "JOIN t_user_identity_anchor a ON a.physical_openid=p.physical_openid AND a.anchor_user_id=p.anchor_user_id AND a.status='ACTIVE' "
            + "WHERE p.order_id=? AND p.physical_openid=BINARY ?", Integer.class,id,actor) == 1;
    }

    private Map<String,Object> active(String orderNo, int shop) {
        List<Map<String,Object>> orders = jdbc.queryForList("SELECT id,order_no,table_number FROM t_order "
            + "WHERE shop_id=? AND order_no=? AND transac_status='unsettled' AND dineInOrTakeOut='堂食' FOR UPDATE", shop, orderNo);
        if (orders.size()!=1) throw missing();
        return orders.get(0);
    }

    @Transactional
    public String issue(String orderNo, int shop, String actor, boolean staff) {
        int id=((Number)active(orderNo,shop).get("id")).intValue();
        if (!staff && !creator(id,actor)) throw missing();
        byte[] bytes=new byte[12];
        random.nextBytes(bytes);
        String code=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("DELETE FROM t_dining_invitation WHERE order_id=?", id);
        jdbc.update("INSERT INTO t_dining_invitation(code_hash,order_id,expires_at,remaining_uses) "
            + "VALUES(UNHEX(SHA2(?,256)),?,DATE_ADD(CURRENT_TIMESTAMP(6),INTERVAL 5 MINUTE),4)", code,id);
        return code;
    }

    @Transactional
    public Map<String,Object> join(String code, int shop, String actor) {
        if (actor==null || code==null || !code.matches("[A-Za-z0-9_-]{16}")) throw missing();
        List<String> matches=jdbc.queryForList("SELECT o.order_no FROM t_dining_invitation i JOIN t_order o "
            + "ON o.id=i.order_id WHERE i.code_hash=UNHEX(SHA2(?,256)) AND o.shop_id=?",String.class,code,shop);
        if(matches.size()!=1) throw missing();
        Map<String,Object> order=active(matches.get(0),shop);
        int id=((Number)order.get("id")).intValue();
        List<Integer> remaining = jdbc.queryForList("SELECT remaining_uses FROM t_dining_invitation "
            + "WHERE order_id=? AND code_hash=UNHEX(SHA2(?,256)) AND expires_at>CURRENT_TIMESTAMP(6) FOR UPDATE",
            Integer.class,id,code);
        if (remaining.size()!=1) throw missing();
        List<Integer> identities=jdbc.queryForList("SELECT anchor_user_id FROM t_user_identity_anchor "
            + "WHERE physical_openid=BINARY ? AND status='ACTIVE' AND anchor_user_id IS NOT NULL FOR UPDATE",Integer.class,actor);
        if (identities.size()!=1) throw missing();
        if (!creator(id,actor)) {
            jdbc.update("DELETE FROM t_dining_participant WHERE order_id=? AND physical_openid=BINARY ? AND anchor_user_id<>?",
                id,actor,identities.get(0));
            int added=jdbc.update("INSERT IGNORE INTO t_dining_participant(order_id,physical_openid,anchor_user_id) VALUES(?,?,?)",
                id,actor,identities.get(0));
            if (added==1 && jdbc.update("UPDATE t_dining_invitation SET remaining_uses=remaining_uses-1 "
                + "WHERE order_id=? AND code_hash=UNHEX(SHA2(?,256)) AND remaining_uses>0",id,code)!=1) throw missing();
        }
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("order_no",order.get("order_no"));
        result.put("table_number",order.get("table_number"));
        return result;
    }

    /**
     * 统一桌台码扫码登记：若该桌当前存在未结账堂食单，自动将已登录扫码顾客加入本餐次参与者，
     * 使其可直接跳转订单详情页查看菜品、加菜或结账，无需额外输入加入码。
     */
    @Transactional
    public Map<String, Object> admitByTableScan(int shop, String tableNumber, String actor) {
        if (tableNumber == null || tableNumber.trim().isEmpty()) {
            return null;
        }
        String tn = tableNumber.trim();
        List<Map<String, Object>> orders = jdbc.queryForList(
                "SELECT id, order_no, table_number, sett_amount, orderNumber, shop_id FROM t_order "
                        + "WHERE shop_id=? AND table_number=? AND transac_status='unsettled' AND dineInOrTakeOut='堂食' "
                        + "ORDER BY order_time DESC LIMIT 1",
                shop, tn);
        if (orders.isEmpty()) {
            return null;
        }
        Map<String, Object> order = orders.get(0);
        int orderId = ((Number) order.get("id")).intValue();
        if (actor != null && !actor.trim().isEmpty() && !admitted(orderId, actor)) {
            Integer anchorUserId = resolveOrEnsureActiveAnchor(actor);
            if (anchorUserId != null) {
                jdbc.update("DELETE FROM t_dining_participant WHERE order_id=? AND physical_openid=BINARY ? AND anchor_user_id<>?",
                        orderId, actor, anchorUserId);
                jdbc.update("INSERT IGNORE INTO t_dining_participant(order_id,physical_openid,anchor_user_id) VALUES(?,?,?)",
                        orderId, actor, anchorUserId);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("order_id", orderId);
        out.put("order_no", order.get("order_no"));
        out.put("table_number", order.get("table_number"));
        out.put("sett_amount", order.get("sett_amount"));
        out.put("orderNumber", order.get("orderNumber"));
        out.put("shop_id", order.get("shop_id"));
        return out;
    }

    private Integer resolveOrEnsureActiveAnchor(String actor) {
        List<Integer> anchors = jdbc.queryForList(
                "SELECT anchor_user_id FROM t_user_identity_anchor "
                        + "WHERE physical_openid=BINARY ? AND status='ACTIVE' AND anchor_user_id IS NOT NULL LIMIT 1",
                Integer.class, actor);
        if (!anchors.isEmpty()) {
            return anchors.get(0);
        }
        List<Integer> users = jdbc.queryForList(
                "SELECT id FROM t_user WHERE openid=BINARY ? ORDER BY id ASC LIMIT 1",
                Integer.class, actor);
        if (users.isEmpty()) {
            return null;
        }
        Integer uid = users.get(0);
        jdbc.update(
                "INSERT INTO t_user_identity_anchor(physical_openid, anchor_user_id, status) VALUES(?, ?, 'ACTIVE') "
                        + "ON DUPLICATE KEY UPDATE anchor_user_id=COALESCE(anchor_user_id, VALUES(anchor_user_id)), status='ACTIVE'",
                actor, uid);
        return uid;
    }

    public Map<String,Object> menu(Order order, String actor) {
        Map<String,Object> m=new LinkedHashMap<>();
        m.put("can_issue_dining_invite", creator(order.getId(),actor));
        m.put("id",order.getId());
        m.put("order_no",order.getOrder_no());
        m.put("table_number",order.getTable_number());
        m.put("shop_id",order.getShop_id());
        m.put("dineInOrTakeOut",order.getDineInOrTakeOut());
        m.put("transac_status",order.getTransac_status());
        m.put("order_time",order.getOrder_time());
        m.put("orderNumber",order.getOrderNumber());
        m.put("sett_amount",order.getSett_amount());
        m.put("discount_amount",order.getDiscount_amount());
        m.put("service_fee",order.getService_fee());
        m.put("number_of_diners",order.getNumber_of_diners());
        m.put("order_receiving",order.getOrder_receiving());
        m.put("remark",order.getRemark());
        m.put("revision",order.getRevision());
        return m;
    }
}
