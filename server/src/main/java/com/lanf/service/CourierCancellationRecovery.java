package com.lanf.service;

import com.lanf.entity.TakeoutDelivery;
import com.lanf.integration.remote.dto.ZsqCancelResult;
import com.lanf.integration.service.ZsqAuthService;
import com.lanf.integration.service.ZsqDeliveryService;
import com.lanf.integration.web.dto.ZsqRiderTrackingResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Collection;
import java.util.Collections;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import java.util.UUID;
import java.util.Objects;
import java.util.function.BooleanSupplier;

@Service
public class CourierCancellationRecovery {
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();
    private static final Logger log = LoggerFactory.getLogger(CourierCancellationRecovery.class);
    private static final String ORIGINAL = "d.id=c.delivery_id AND d.order_id=c.order_id AND d.shop_id=c.shop_id "
            + "AND d.zsq_open_order_id=c.open_order_id AND COALESCE(d.zsq_dispatch_attempts,0)=c.dispatch_attempt "
            + "AND BINARY COALESCE(d.zsq_parent_order_no,'')=BINARY c.parent_order_no";
    private static final String GENERATION = "d.id=c.delivery_id AND d.order_id=c.order_id AND d.shop_id=c.shop_id "
            + "AND COALESCE(d.zsq_dispatch_attempts,0)=c.dispatch_attempt";
    private static final String MATCHED = "(" + ORIGINAL + " OR (" + GENERATION
            + " AND c.open_order_id IS NULL AND c.state IN ('WAIT_DISPATCH','LOOKUP_DISPATCH')))";
    private final CourierDispatchIdentity identities;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate claimTransaction;
    private final TransactionTemplate outcomeTransaction;
    private final ZsqDeliveryService provider;
    private final TakeoutDeliveryStatusNotifier notifier;

    public CourierCancellationRecovery(JdbcTemplate jdbc, PlatformTransactionManager manager, ZsqDeliveryService provider,
                                     TakeoutDeliveryStatusNotifier notifier) {
        this.notifier = notifier;
        this.jdbc = jdbc;
        this.provider = provider;
        this.claimTransaction = new TransactionTemplate(manager);
        this.outcomeTransaction = new TransactionTemplate(manager);
        outcomeTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        identities = new CourierDispatchIdentity(jdbc,outcomeTransaction,provider);
    }

    public ZsqCancelResult request(int shop, TakeoutDelivery original, boolean dispatched) {
        Claim claim = claimTransaction.execute(tx -> claim(shop, original, dispatched));
        if (claim == null) {
            ZsqCancelResult local = new ZsqCancelResult();
            local.setSuccess(true);
            local.setMessage("未关联真省钱订单");
            return local;
        }
        if (claim.firstSend) {
            Runnable sendOriginal = () -> send(claim.id,shop,claim.open,claim.parent,claim.dispatched);
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCommit() {
                        try { sendOriginal.run(); }
                        catch (RuntimeException failure) { log.warn("配送取消未记录结果，保留查询任务 id={}",claim.id,failure); }
                    }
                });
            } else {
                sendOriginal.run();
            }
        }
        return result(claim.id);
    }

    private static final class Claim {
        final String id;
        final Long open;
        final String parent;
        final boolean dispatched;
        final boolean firstSend;

        Claim(String id, Long open, String parent, boolean dispatched, boolean firstSend) {
            this.id=id; this.open=open; this.parent=parent; this.dispatched=dispatched; this.firstSend=firstSend;
        }
    }

    private Claim claim(int shop, TakeoutDelivery original, boolean dispatched) {
        List<Map<String,Object>> locked = jdbc.queryForList("SELECT d.zsq_open_order_id,d.zsq_parent_order_no,d.zsq_dispatch_status "
                + "FROM t_takeout_delivery d JOIN t_order o ON o.id=d.order_id AND o.shop_id=d.shop_id "
                + "WHERE d.id=? AND d.shop_id=? AND d.order_id=? AND COALESCE(d.zsq_dispatch_attempts,0)=? FOR UPDATE",
                original.getId(),shop,original.getOrder_id(),attempt(original));
        if (locked.isEmpty()) throw new IllegalStateException("配送关联已变更，请刷新");
        Map<String,Object> source = locked.get(0);
        Long open = (Long)source.get("zsq_open_order_id");
        String parent = (String)source.get("zsq_parent_order_no");
        String status = (String)source.get("zsq_dispatch_status");
        Map<String,Object> route = identities.locked(original);
        boolean unpublished = route != null && !"PUBLISHED".equals(route.get("route_state"));
        boolean pending = "pending".equals(status) || unpublished;
        if (!pending && !"pending".equals(original.getZsq_dispatch_status())
                && (!Objects.equals(original.getZsq_open_order_id(),open) || !Objects.equals(original.getZsq_parent_order_no(),parent))) {
            throw new IllegalStateException("配送关联已变更，请刷新");
        }
        List<String> existing = jdbc.queryForList("SELECT c.id FROM t_courier_cancellation c "
                + "JOIN t_takeout_delivery d ON "+MATCHED+" WHERE d.id=? FOR UPDATE",String.class,original.getId());
        if (!existing.isEmpty()) return new Claim(existing.get(0),null,null,false,false);
        if (!pending && open == null) return null;
        String id = UUID.randomUUID().toString();
        boolean uncertain = unpublished && "failed".equals(status);
        boolean knownReuse = unpublished && "REUSE".equals(route.get("route_state"));
        String note = uncertain ? (knownReuse ? CourierDispatchIdentity.NO_RECEIPT : CourierDispatchIdentity.NO_ID) : null;
        String initialState = uncertain && knownReuse ? "LOOKUP_DISPATCH" : pending ? "WAIT_DISPATCH" : "REQUESTED";
        jdbc.update("INSERT INTO t_courier_cancellation(id,shop_id,order_id,delivery_id,open_order_id,"
                + "dispatch_attempt,parent_order_no,state,last_error,reconciliation_note,requested_at,next_query_at) VALUES(?,?,?,?,?,?,?,?,?,?,NOW(6),NOW(6)+INTERVAL 60 SECOND)",
                id,shop,original.getOrder_id(),original.getId(),pending ? null : open,attempt(original),
                pending || parent==null ? "" : parent,initialState,note,note);
        return new Claim(id,open,parent,dispatched || "dispatched".equals(status),!pending);
    }

    public void recordReusedTarget(TakeoutDelivery d) { identities.reuse(d); }
    public void invalidateMissingTarget(TakeoutDelivery d) { identities.forgetMissing(d); }
    public void recordReusedReceipt(TakeoutDelivery d,String parent) { identities.receipt(d,parent); }

    /** Commit the provider identity and the waiting generation's cancellation in the same transaction. */
    public void publishDispatch(TakeoutDelivery delivery, boolean identified, BooleanSupplier persist) {
        claimTransaction.executeWithoutResult(tx -> {
            List<Long> current = jdbc.queryForList("SELECT id FROM t_takeout_delivery WHERE id=? AND order_id=? AND shop_id=? "
                    + "AND COALESCE(zsq_dispatch_attempts,0)=? AND zsq_dispatch_status='pending' FOR UPDATE",
                    Long.class,delivery.getId(),delivery.getOrder_id(),delivery.getShop_id(),attempt(delivery));
            Map<String,Object> route = identities.locked(delivery);
            if (current.isEmpty()) {
                if (route != null && "PUBLISHED".equals(route.get("route_state"))
                        && delivery.getZsq_open_order_id() != null && delivery.getZsq_open_order_id().equals(route.get("target_open_id"))
                        && parent(delivery).equals(route.get("receipt_parent"))) return;
                throw new IllegalStateException("配送批次已变更");
            }
            if (!persist.getAsBoolean()) throw new IllegalStateException("配送批次已变更");
            boolean reused = route != null && "REUSE".equals(route.get("route_state"));
            boolean proven = !reused || (Objects.equals(route.get("target_open_id"),delivery.getZsq_open_order_id())
                    && parent(delivery).equals(route.get("receipt_parent")));
            if (identified && proven && delivery.getZsq_open_order_id() != null) {
                identities.published(delivery);
                jdbc.update("UPDATE t_courier_cancellation SET open_order_id=?,parent_order_no=?,state='READY_TO_SEND',"
                        + "next_query_at=NOW(6),last_error=NULL,reconciliation_note=NULL,lease_token=NULL WHERE shop_id=? AND order_id=? AND delivery_id=? "
                        + "AND dispatch_attempt=? AND open_order_id IS NULL AND state IN ('WAIT_DISPATCH','LOOKUP_DISPATCH')",
                        delivery.getZsq_open_order_id(),parent(delivery),delivery.getShop_id(),delivery.getOrder_id(),
                        delivery.getId(),attempt(delivery));
            } else {
                identities.hold(delivery,reused);
            }
        });
    }

    /** Only this unsent state may issue a first cancellation after a dispatch result has been committed. */
    private void sendReady(String id) {
        final int[] shopRef = new int[]{ZsqAuthService.DEFAULT_SHOP_ID};
        Claim claimed = outcomeTransaction.execute(tx -> {
            List<Claim> source = jdbc.query("SELECT c.open_order_id,c.parent_order_no,d.zsq_dispatch_status,c.shop_id FROM t_courier_cancellation c "
                    + "JOIN t_takeout_delivery d ON "+ORIGINAL+" WHERE c.id=? AND c.state='READY_TO_SEND' FOR UPDATE",
                    (rs,n) -> {
                        shopRef[0] = rs.getInt(4);
                        return new Claim(id,rs.getLong(1),rs.getString(2),"dispatched".equals(rs.getString(3))
                                || !rs.getString(2).isEmpty(),true);
                    },id);
            if (source.isEmpty()) {
                jdbc.update("UPDATE t_courier_cancellation SET state='UNKNOWN',last_error='配送关联已变更，保留原单查询',"
                        + "next_query_at=NOW(6) WHERE id=? AND state='READY_TO_SEND'",id);
                return null;
            }
            jdbc.update("UPDATE t_courier_cancellation SET state='REQUESTED',next_query_at=NOW(6)+INTERVAL 60 SECOND WHERE id=?",id);
            return source.get(0);
        });
        if (claimed != null) send(id,shopRef[0],claimed.open,claimed.parent,claimed.dispatched);
    }

    private void send(String id, int shopId, long openOrderId, String parentOrder, boolean dispatched) {
        ZsqCancelResult response;
        try {
            response = ZsqAuthService.withShopContext(shopId, () ->
                    provider.cancelTakeawayOrderWithConfig(openOrderId, parentOrder, dispatched));
        } catch (RuntimeException failure) {
            unknown(id, null, failure.getMessage());
            return;
        }
        if (response == null || !response.isSuccess()) {
            unknown(id, null, response == null ? "平台未返回取消结果" : response.getMessage());
            return;
        }
        confirm(id, null, response);
    }

    private void confirm(String id, String lease, ZsqCancelResult response) {
        String raw = null;
        if (response != null && response.getRawCancel() != null) {
            try { raw = JSON.writeValueAsString(response.getRawCancel()); }
            catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalArgumentException("Invalid provider response", e); }
        }
        final String rawResponse = raw;
        outcomeTransaction.executeWithoutResult(tx -> {
            int changed = jdbc.update("UPDATE t_courier_cancellation SET state='CONFIRMED',"
                    + "confirmed_at=NOW(6),confirmation_source=?,last_error=NULL,lease_token=NULL,"
                    + "liability_fee=COALESCE(?,liability_fee),raw_cancel=COALESCE(?,raw_cancel) WHERE id=? AND "
                    + "(? IS NULL OR lease_token=?) AND state IN ('REQUESTED','UNKNOWN')",
                    response == null ? "QUERY" : "CANCEL_RESPONSE", response == null ? null : response.getLiabilityFeeYuan(),
                    rawResponse, id, lease, lease);
            if (changed == 0) {
                if (response == null) return;
                // A query may have confirmed first. Only the original send can supply its receipt/fee.
                changed = jdbc.update("UPDATE t_courier_cancellation SET liability_fee=COALESCE(?,liability_fee),"
                        + "raw_cancel=COALESCE(?,raw_cancel) WHERE id=? AND state='CONFIRMED' AND confirmation_source='QUERY'",
                        response.getLiabilityFeeYuan(), rawResponse, id);
                if (changed == 0) return;
            }
            int projected = jdbc.update("UPDATE t_takeout_delivery d JOIN t_courier_cancellation c ON " + ORIGINAL
                    + " SET d.dispatch_status='cancelled',d.zsq_dispatch_status='cancelled',d.zsq_phase='CANCELLED',"
                    + "d.zsq_liability_fee=COALESCE(c.liability_fee,d.zsq_liability_fee),"
                    + "d.zsq_cancel_prompt=COALESCE(?,d.zsq_cancel_prompt),d.zsq_cancel_json=COALESCE(c.raw_cancel,d.zsq_cancel_json),d.zsq_last_error=NULL WHERE c.id=? AND d.zsq_dispatch_status<>'pending'",
                    response == null ? null : response.getCancelPrompt(), id);
            if (projected > 0) {
                TakeoutDelivery snapshot = jdbc.queryForObject("SELECT d.order_id,d.shop_id,d.order_no "
                        + "FROM t_takeout_delivery d JOIN t_courier_cancellation c ON "+ ORIGINAL +" WHERE c.id=?",
                        (rs,row) -> {
                            TakeoutDelivery delivery = new TakeoutDelivery();
                            delivery.setOrder_id(rs.getInt(1)); delivery.setShop_id(rs.getInt(2));
                            delivery.setOrder_no(rs.getString(3)); delivery.setDispatch_status("cancelled");
                            delivery.setZsq_dispatch_status("cancelled"); delivery.setZsq_phase("CANCELLED");
                            return delivery;
                        }, id);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCommit() { notifier.notifyChanged(snapshot); }
                });
            }
        });
    }

    private void unknown(String id, String lease, String reason) {
        String error = reason == null || reason.trim().isEmpty() ? "平台未确认取消" : reason;
        String limited = error.substring(0, Math.min(512,error.length()));
        if (lease == null) {
            // Sender evidence belongs to this operation even if a query already owns it or confirmed it.
            outcomeTransaction.executeWithoutResult(tx -> jdbc.update("UPDATE t_courier_cancellation SET send_error=?,"
                    + "last_error=CASE WHEN state='REQUESTED' AND query_attempts=0 THEN ? ELSE last_error END,"
                    + "next_query_at=CASE WHEN state='REQUESTED' AND query_attempts=0 THEN NOW(6)+INTERVAL 30 SECOND ELSE next_query_at END,"
                    + "state=CASE WHEN state='REQUESTED' THEN 'UNKNOWN' ELSE state END WHERE id=?",limited,limited,id));
            return;
        }
        outcomeTransaction.executeWithoutResult(tx -> jdbc.update("UPDATE t_courier_cancellation SET state='UNKNOWN',last_error=?,"
                + "next_query_at=TIMESTAMPADD(SECOND,LEAST(1800,30*(1+query_attempts)),NOW(6)),lease_token=NULL "
                + "WHERE id=? AND lease_token=? AND state IN ('REQUESTED','UNKNOWN')",limited,id,lease));
    }

    @Scheduled(fixedDelayString = "${opendine.courier-cancel-poll-ms:30000}")
    public void recover() {
        identities.explainExpiredInitialDispatches();
        for (String id : identities.due()) {
            try {
                String confirmedLease = identities.resolve(id);
                if (confirmedLease != null) confirm(id,confirmedLease,null);
            } catch (RuntimeException failure) {
                log.warn("复用派单身份核对失败 id={}",id,failure);
            }
        }
        List<String> unsent = jdbc.queryForList("SELECT id FROM t_courier_cancellation WHERE state='READY_TO_SEND' "
                + "ORDER BY next_query_at,id LIMIT 50",String.class);
        for (String id : unsent) {
            try { sendReady(id); }
            catch (RuntimeException failure) { log.warn("原配送单取消任务失败 id={}",id,failure); }
        }
        List<String> due = jdbc.queryForList("SELECT id FROM t_courier_cancellation WHERE state IN ('REQUESTED','UNKNOWN') "
                + "AND next_query_at<=NOW(6) ORDER BY next_query_at,id LIMIT 50", String.class);
        for (String id : due) {
            try { recover(id); }
            catch (RuntimeException failure) { log.warn("配送取消查询任务失败 id={}", id, failure); }
        }
    }

    private void recover(String id) {
        String lease = UUID.randomUUID().toString();
        if (jdbc.update("UPDATE t_courier_cancellation SET lease_token=?,query_attempts=query_attempts+1,last_query_at=NOW(6),"
                + "next_query_at=NOW(6)+INTERVAL 120 SECOND WHERE id=? AND next_query_at<=NOW(6) "
                + "AND state IN ('REQUESTED','UNKNOWN')", lease, id) == 0) return;
        Map<String,Object> source = jdbc.queryForMap(
                "SELECT shop_id,open_order_id,parent_order_no FROM t_courier_cancellation WHERE id=?", id);
        int shopId = source.get("shop_id") instanceof Number ? ((Number)source.get("shop_id")).intValue() : ZsqAuthService.DEFAULT_SHOP_ID;
        long open = ((Number)source.get("open_order_id")).longValue();
        String parent = (String)source.get("parent_order_no");
        ZsqRiderTrackingResponse tracking;
        try {
            tracking = ZsqAuthService.withShopContext(shopId, () -> provider.getRiderTrackingWithConfig(open));
        } catch (RuntimeException failure) {
            unknown(id, lease, failure.getMessage());
            return;
        }
        ZsqRiderTrackingResponse.EffectiveState state = tracking == null ? null : tracking.getEffectiveState();
        if (tracking != null && Long.valueOf(open).equals(tracking.getOpenOrderId()) && state != null
                && "CANCELLED".equals(state.getPhase()) && parent.equals(state.getParentOrderNo() == null ? "" : state.getParentOrderNo())) {
            confirm(id, lease, null);
        } else {
            unknown(id, lease, "平台查询尚未证实原配送单已取消");
        }
    }

    public boolean updateMerchantStatus(int shop, TakeoutDelivery expected, String status) {
        return Boolean.TRUE.equals(claimTransaction.execute(tx -> {
            int changed = jdbc.update("UPDATE t_takeout_delivery d JOIN t_order o ON o.id=d.order_id AND o.shop_id=d.shop_id "
                    + "SET d.dispatch_status=? WHERE d.id=? AND d.order_id=? AND d.shop_id=? AND o.dineInOrTakeOut='外卖' "
                    + "AND o.transac_status<>'cancelled' AND d.dispatch_status <=> ? AND d.zsq_dispatch_status <=> ? "
                    + "AND d.zsq_dispatch_status<>'pending' AND d.zsq_open_order_id <=> ? AND COALESCE(d.zsq_dispatch_attempts,0)=? "
                    + "AND BINARY COALESCE(d.zsq_parent_order_no,'')=BINARY ? AND NOT EXISTS "
                    + "(SELECT 1 FROM t_courier_cancellation c WHERE "+MATCHED+")",
                    status,expected.getId(),expected.getOrder_id(),shop,expected.getDispatch_status(),expected.getZsq_dispatch_status(),
                    expected.getZsq_open_order_id(),attempt(expected),parent(expected));
            if (changed == 0) return false;
            if ("completed".equals(status)) {
                jdbc.update("UPDATE t_order SET order_receiving='off_order',off_time=COALESCE(off_time,NOW()) "
                        + "WHERE id=? AND shop_id=? AND transac_status<>'cancelled' AND NOT (order_receiving <=> 'off_order')",
                        expected.getOrder_id(),shop);
            }
            TakeoutDelivery event = new TakeoutDelivery();
            event.setOrder_id(expected.getOrder_id()); event.setOrder_no(expected.getOrder_no()); event.setShop_id(shop);
            event.setDispatch_status(status); event.setZsq_dispatch_status(expected.getZsq_dispatch_status()); event.setZsq_phase(expected.getZsq_phase());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { notifier.notifyIfChanged(expected,event); }
            });
            return true;
        }));
    }

    public void reserveDispatch(int shop, TakeoutDelivery d) {
        claimTransaction.executeWithoutResult(tx -> {
            int changed = jdbc.update("UPDATE t_takeout_delivery SET zsq_dispatch_status='pending' WHERE id=? "
                    + "AND shop_id=? AND order_id=? AND zsq_open_order_id <=> ? AND zsq_dispatch_status <=> ? "
                    + "AND COALESCE(zsq_dispatch_attempts,0)=? AND BINARY COALESCE(zsq_parent_order_no,'')=BINARY ? AND dispatch_status <=> ? "
                    + "AND EXISTS (SELECT 1 FROM t_order o WHERE o.id=t_takeout_delivery.order_id AND o.shop_id=t_takeout_delivery.shop_id AND o.transac_status<>'cancelled')",
                    d.getId(), shop, d.getOrder_id(), d.getZsq_open_order_id(), d.getZsq_dispatch_status(), attempt(d), parent(d), d.getDispatch_status());
            if (changed == 0 || unresolved(d)) throw new IllegalStateException("配送状态已变更或取消待平台确认");
            identities.reserve(shop,d,attempt(d)+1,parent(d));
            // Allocate the new batch while the row is still locked, even if the provider send later fails.
            jdbc.update("UPDATE t_takeout_delivery SET zsq_dispatch_attempts=COALESCE(zsq_dispatch_attempts,0)+1,"
                    + "zsq_liability_fee=NULL,zsq_cancel_json=NULL,zsq_cancel_prompt=NULL WHERE id=?",d.getId());
        });
        d.setZsq_dispatch_attempts(attempt(d)+1);
        d.setCancellation(null);
        d.setZsq_cancel_prompt(null);
        d.setZsq_cancel_json(null);
        d.setZsq_liability_fee(null);
    }

    public boolean unresolved(TakeoutDelivery delivery) {
        return !jdbc.queryForList("SELECT c.id FROM t_courier_cancellation c JOIN t_takeout_delivery d ON "
                + MATCHED + " WHERE d.id=? AND c.state IN ('WAIT_DISPATCH','LOOKUP_DISPATCH','READY_TO_SEND','REQUESTED','UNKNOWN') FOR UPDATE",
                String.class,delivery.getId()).isEmpty();
    }

    /** Populate only rows that still represent the same delivery batch as the original read. */
    public void attach(Collection<TakeoutDelivery> deliveries) {
        Map<Long, TakeoutDelivery> byId = new HashMap<>();
        for (TakeoutDelivery d : deliveries) {
            if (d == null) continue;
            d.setCancellation(null);
            if (d.getId() != null) byId.put(d.getId(), d);
        }
        if (byId.isEmpty()) return;
        new NamedParameterJdbcTemplate(jdbc).query("SELECT c.* FROM t_courier_cancellation c "
                + "JOIN t_takeout_delivery d ON " + MATCHED + " WHERE d.id IN (:ids)",
                Collections.singletonMap("ids", byId.keySet()), rs -> {
                    TakeoutDelivery d = byId.get(rs.getLong("delivery_id"));
                    if (d.getOrder_id().equals(rs.getInt("order_id")) && java.util.Objects.equals(d.getShop_id(),rs.getInt("shop_id"))
                            && attempt(d)==rs.getInt("dispatch_attempt") && ("WAIT_DISPATCH".equals(rs.getString("state")) || "LOOKUP_DISPATCH".equals(rs.getString("state"))
                            || (Objects.equals(d.getZsq_open_order_id(),(Long)rs.getObject("open_order_id")) && parent(d).equals(rs.getString("parent_order_no"))))) {
                        d.setCancellation(new com.lanf.entity.CourierCancellationView(rs.getString("id"), publicState(rs.getString("state")),
                                rs.getTimestamp("last_query_at"), rs.getBigDecimal("liability_fee"), rs.getString("reconciliation_note"),
                                "CONFIRMED".equals(rs.getString("state")) && !"pending".equals(d.getZsq_dispatch_status())
                                        && !"dispatched".equals(d.getZsq_dispatch_status()) && !"delivering".equals(d.getDispatch_status())));
                    }
                });
    }

    private ZsqCancelResult result(String id) {
        return jdbc.queryForObject("SELECT state,last_error,liability_fee,last_query_at FROM t_courier_cancellation WHERE id=? FOR UPDATE",
                (rs, row) -> {
                    ZsqCancelResult result = new ZsqCancelResult();
                    result.setOperationId(id);
                    result.setCancellationState(publicState(rs.getString(1)));
                    result.setSuccess("CONFIRMED".equals(result.getCancellationState()));
                    String error = rs.getString(2);
                    result.setMessage(error != null ? error : result.isSuccess() ? "平台已确认取消" : "等待平台确认");
                    result.setLiabilityFeeYuan(rs.getBigDecimal(3));
                    result.setLastQueryAt(rs.getTimestamp(4));
                    return result;
                }, id);
    }

    private static String publicState(String state) {
        if ("LOOKUP_DISPATCH".equals(state)) return "UNKNOWN";
        return "WAIT_DISPATCH".equals(state) || "READY_TO_SEND".equals(state) ? "REQUESTED" : state;
    }

    private static int attempt(TakeoutDelivery source) {
        return source.getZsq_dispatch_attempts() == null ? 0 : source.getZsq_dispatch_attempts();
    }

    private static String parent(TakeoutDelivery source) {
        return source.getZsq_parent_order_no() == null ? "" : source.getZsq_parent_order_no();
    }
}
