package com.lanf.service;

import com.lanf.entity.TakeoutDelivery;
import com.lanf.integration.service.ZsqAuthService;
import com.lanf.integration.service.ZsqDeliveryService;
import com.lanf.integration.web.dto.ZsqRiderTrackingResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** A reused platform open order can contain multiple distinct dispatch batches. */
final class CourierDispatchIdentity {
    static final String JOIN_SOURCE = "x.shop_id=c.shop_id AND x.order_id=c.order_id AND x.delivery_id=c.delivery_id AND x.dispatch_attempt=c.dispatch_attempt";
    private static final String CURRENT = "d.id=x.delivery_id AND d.shop_id=x.shop_id AND d.order_id=x.order_id AND COALESCE(d.zsq_dispatch_attempts,0)=x.dispatch_attempt";
    static final String NO_ID = "原派单未返回可验证的平台编号，待运营核对";
    static final String NO_RECEIPT = "平台单号已知，但缺少本次派单的母单回执，待运营核对";
    private static final String MISMATCH = "本次派单回执与平台当前母单或派单日志不一致，待运营核对";
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ZsqDeliveryService provider;

    CourierDispatchIdentity(JdbcTemplate jdbc, TransactionTemplate tx, ZsqDeliveryService provider) {
        this.jdbc=jdbc; this.tx=tx; this.provider=provider;
    }

    void reserve(int shop, TakeoutDelivery d, int generation, String previousParent) {
        jdbc.update("INSERT INTO t_courier_dispatch_source(shop_id,order_id,delivery_id,dispatch_attempt,route_state,previous_parent) "
                + "VALUES(?,?,?,?,'NEW',?)",shop,d.getOrder_id(),d.getId(),generation,previousParent);
    }

    Map<String,Object> locked(TakeoutDelivery d) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM t_courier_dispatch_source WHERE shop_id=? AND order_id=? "
                + "AND delivery_id=? AND dispatch_attempt=? FOR UPDATE",d.getShop_id(),d.getOrder_id(),d.getId(),d.getZsq_dispatch_attempts());
        return rows.isEmpty() ? null : rows.get(0);
    }

    void reuse(TakeoutDelivery d) {
        int changed=jdbc.update("UPDATE t_courier_dispatch_source x JOIN t_takeout_delivery d ON "+CURRENT
                +" SET x.route_state='REUSE',x.target_open_id=d.zsq_open_order_id WHERE d.id=? AND d.shop_id=? AND d.order_id=? "
                +"AND x.dispatch_attempt=? AND x.route_state='NEW' AND d.zsq_dispatch_status='pending' AND d.zsq_open_order_id=?",
                d.getId(),d.getShop_id(),d.getOrder_id(),d.getZsq_dispatch_attempts(),d.getZsq_open_order_id());
        if (changed!=1) throw new IllegalStateException("复用派单来源已变更");
    }

    void forgetMissing(TakeoutDelivery d) {
        tx.executeWithoutResult(status->{
            int changed=jdbc.update("UPDATE t_courier_dispatch_source x JOIN t_takeout_delivery d ON "+CURRENT
                    +" SET x.route_state='NEW',x.target_open_id=NULL,x.receipt_parent=NULL,d.zsq_open_order_id=NULL,"
                    +"d.zsq_parent_order_no=NULL WHERE d.id=? AND d.shop_id=? AND d.order_id=? AND x.dispatch_attempt=? "
                    +"AND x.route_state='REUSE' AND x.target_open_id=? AND d.zsq_dispatch_status='pending'",
                    d.getId(),d.getShop_id(),d.getOrder_id(),d.getZsq_dispatch_attempts(),d.getZsq_open_order_id());
            if (changed==0) throw new IllegalStateException("派单来源已变更，不能改为重新创单");
            jdbc.update("UPDATE t_courier_cancellation SET state='WAIT_DISPATCH',lease_token=NULL,last_error=?,reconciliation_note=? "
                    +"WHERE shop_id=? AND order_id=? AND delivery_id=? AND dispatch_attempt=? AND open_order_id IS NULL "
                    +"AND state IN ('WAIT_DISPATCH','LOOKUP_DISPATCH')",NO_ID,NO_ID,d.getShop_id(),d.getOrder_id(),d.getId(),d.getZsq_dispatch_attempts());
        });
    }

    void receipt(TakeoutDelivery d, String parent) {
        if(parent==null || parent.trim().isEmpty()) return;
        jdbc.update("UPDATE t_courier_dispatch_source SET receipt_parent=?,receipt_at=NOW(6) WHERE shop_id=? AND order_id=? "
                +"AND delivery_id=? AND dispatch_attempt=? AND route_state='REUSE' AND target_open_id=? AND BINARY previous_parent<>BINARY ?",
                parent,d.getShop_id(),d.getOrder_id(),d.getId(),d.getZsq_dispatch_attempts(),d.getZsq_open_order_id(),parent);
    }

    void published(TakeoutDelivery d) {
        jdbc.update("UPDATE t_courier_dispatch_source SET route_state='PUBLISHED' WHERE shop_id=? AND order_id=? AND delivery_id=? AND dispatch_attempt=?",
                d.getShop_id(),d.getOrder_id(),d.getId(),d.getZsq_dispatch_attempts());
    }

    void hold(TakeoutDelivery d, boolean reuse) {
        String note=reuse ? NO_RECEIPT : NO_ID;
        jdbc.update("UPDATE t_courier_cancellation SET state=?,last_error=?,reconciliation_note=?,next_query_at=NOW(6) "
                +"WHERE shop_id=? AND order_id=? AND delivery_id=? AND dispatch_attempt=? AND open_order_id IS NULL "
                +"AND state IN ('WAIT_DISPATCH','LOOKUP_DISPATCH') AND lease_token IS NULL",
                reuse?"LOOKUP_DISPATCH":"WAIT_DISPATCH",note,note,d.getShop_id(),d.getOrder_id(),d.getId(),d.getZsq_dispatch_attempts());
    }

    void explainExpiredInitialDispatches() {
        jdbc.update("UPDATE t_courier_cancellation c JOIN t_courier_dispatch_source x ON " + JOIN_SOURCE
                + " JOIN t_takeout_delivery d ON " + CURRENT
                + " SET c.reconciliation_note=?,c.last_error=? WHERE c.state='WAIT_DISPATCH' AND c.next_query_at<=NOW(6)"
                + " AND c.reconciliation_note IS NULL AND c.open_order_id IS NULL AND c.lease_token IS NULL"
                + " AND x.route_state='NEW' AND x.target_open_id IS NULL AND d.zsq_open_order_id IS NULL", NO_ID, NO_ID);
    }

    List<String> due() {
        return jdbc.queryForList("SELECT c.id FROM t_courier_cancellation c JOIN t_courier_dispatch_source x ON "+JOIN_SOURCE
                +" JOIN t_takeout_delivery d ON "+CURRENT+" WHERE c.state IN ('WAIT_DISPATCH','LOOKUP_DISPATCH') "
                +"AND c.next_query_at<=NOW(6) AND x.route_state='REUSE' AND x.target_open_id IS NOT NULL ORDER BY c.next_query_at,c.id LIMIT 50",String.class);
    }

    /** Returns a lease only for independently verified evidence that this exact batch already ceased. */
    String resolve(String id) {
        String lease=UUID.randomUUID().toString();
        int taken=jdbc.update("UPDATE t_courier_cancellation c JOIN t_courier_dispatch_source x ON "+JOIN_SOURCE
                +" JOIN t_takeout_delivery d ON "+CURRENT+" SET c.state='LOOKUP_DISPATCH',c.lease_token=?,c.last_query_at=NOW(6),"
                +"c.query_attempts=c.query_attempts+1,c.next_query_at=NOW(6)+INTERVAL 120 SECOND WHERE c.id=? AND c.next_query_at<=NOW(6) "
                +"AND c.state IN ('WAIT_DISPATCH','LOOKUP_DISPATCH') AND x.route_state='REUSE' AND x.target_open_id IS NOT NULL",lease,id);
        if(taken!=1) return null;
        List<Map<String,Object>> sources=jdbc.queryForList("SELECT x.shop_id,x.target_open_id,x.receipt_parent FROM t_courier_cancellation c "
                +"JOIN t_courier_dispatch_source x ON "+JOIN_SOURCE+" WHERE c.id=? AND c.lease_token=? AND x.route_state='REUSE'",id,lease);
        if(sources.isEmpty()) return null;
        int shopId=sources.get(0).get("shop_id") instanceof Number ? ((Number)sources.get(0).get("shop_id")).intValue() : ZsqAuthService.DEFAULT_SHOP_ID;
        long open=((Number)sources.get(0).get("target_open_id")).longValue();
        String parent=(String)sources.get(0).get("receipt_parent");
        ZsqRiderTrackingResponse tracking;
        try {tracking=ZsqAuthService.withShopContext(shopId, () -> provider.getRiderTrackingWithConfig(open));}
        catch(RuntimeException failure){defer(id,lease,"平台查询未成功，原派单仍待核对");return null;}
        if(parent==null || !matches(tracking,open,parent)){defer(id,lease,parent==null?NO_RECEIPT:MISMATCH);return null;}
        String phase=tracking.getEffectiveState().getPhase();
        boolean ended="CANCELLED".equals(phase);
        if(!ended && !("WAITING_RIDER".equals(phase)||"TO_SHOP".equals(phase)||"TO_USER".equals(phase))) {
            defer(id,lease,"平台当前履约阶段无法执行取消，待运营核对");return null;
        }
        int bound=jdbc.update("UPDATE t_courier_cancellation c JOIN t_courier_dispatch_source x ON "+JOIN_SOURCE
                +" JOIN t_takeout_delivery d ON "+CURRENT+" SET c.open_order_id=x.target_open_id,c.parent_order_no=x.receipt_parent,"
                +"c.state=?,c.lease_token=?,c.next_query_at=NOW(6),c.last_error=NULL,c.reconciliation_note=NULL,x.route_state='PUBLISHED',"
                +"d.zsq_parent_order_no=x.receipt_parent,d.zsq_dispatch_status='dispatched' WHERE c.id=? AND c.state='LOOKUP_DISPATCH' "
                +"AND c.lease_token=? AND x.route_state='REUSE' AND x.target_open_id=? AND BINARY x.receipt_parent=BINARY ? "
                +"AND d.zsq_open_order_id=x.target_open_id AND d.zsq_dispatch_status IN ('pending','failed','dispatched') "
                +"AND (COALESCE(d.zsq_parent_order_no,'')='' OR BINARY d.zsq_parent_order_no=BINARY x.previous_parent OR BINARY d.zsq_parent_order_no=BINARY x.receipt_parent)",
                ended?"UNKNOWN":"READY_TO_SEND",ended?lease:null,id,lease,open,parent);
        if(bound==0){defer(id,lease,MISMATCH);return null;}
        return ended ? lease : null;
    }

    private void defer(String id,String lease,String message) {
        jdbc.update("UPDATE t_courier_cancellation SET reconciliation_note=?,last_error=?,lease_token=NULL,"
                +"next_query_at=TIMESTAMPADD(SECOND,LEAST(1800,30*(1+query_attempts)),NOW(6)) WHERE id=? AND state='LOOKUP_DISPATCH' AND lease_token=?",
                message,message,id,lease);
    }

    private static boolean matches(ZsqRiderTrackingResponse tracking,long open,String parent) {
        if(tracking==null || !Objects.equals(tracking.getOpenOrderId(),open) || tracking.getEffectiveState()==null
                || !"ORDER_LOG".equals(tracking.getEffectiveState().getSource()) || !parent.equals(tracking.getEffectiveState().getParentOrderNo())
                || tracking.getOrderLogs()==null) return false;
        long newest=-1; String newestParent=null;
        for(Map<String,Object> log:tracking.getOrderLogs()) {
            if(log==null || !"配送下单".equals(log.get("title"))) continue;
            if(!(log.get("id") instanceof Number) || !(log.get("openOrderId") instanceof Number)
                    || ((Number)log.get("openOrderId")).longValue()!=open || !(log.get("deliveryParentOrderNo") instanceof String)) return false;
            long event=((Number)log.get("id")).longValue();String recorded=(String)log.get("deliveryParentOrderNo");
            if(event<=0 || (event==newest && !Objects.equals(newestParent,recorded))) return false;
            if(event>newest){newest=event;newestParent=recorded;}
        }
        return parent.equals(newestParent);
    }
}
