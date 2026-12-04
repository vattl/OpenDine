package com.lanf.payment.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.util.StringUtils;


import java.util.List;
import java.util.Map;

/**
 * Durable provider refund history and original-payment budget authority.
 */
@Component
@org.springframework.context.annotation.DependsOn("paymentSchemaReadiness")
public class PaymentRefundLedger {

    private final JdbcTemplate jdbc;

    public PaymentRefundLedger(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }



    /** Commits before provider transport; never locks the caller-held order. */
    @Transactional(propagation=Propagation.REQUIRES_NEW,isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public Entry reserve(int shopId,String orderNo,String key,String outRefundNo,int requestedFen) {
        throw new IllegalStateException("原支付商户及交易凭证缺失，禁止退款");
    }

    @Transactional(propagation=Propagation.REQUIRES_NEW,isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public Entry reserve(int shopId,String orderNo,String key,String outRefundNo,int requestedFen,
                         Long configId,Integer version,String transactionId,String mchId) {
        validate(shopId,orderNo,key,outRefundNo,requestedFen);
        OriginalPayment p=originalPayment(shopId,orderNo,transactionId);
        if(!p.configId.equals(configId)||!p.version.equals(version)||!p.mchId.equals(trimToNull(mchId)))
            throw new IllegalStateException("商户绑定与已成功原支付凭证不一致");
        // Acquire the existing budget row exclusively in one statement. INSERT IGNORE takes a shared
        // duplicate-key lock that two independent callers cannot both upgrade to FOR UPDATE.
        jdbc.update("INSERT INTO t_provider_refund_budget "
                + "(original_ledger_id,shop_id,order_id,order_no,total_fen,merchant_config_id,merchant_config_version,expected_transaction_id,expected_mch_id) VALUES(?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE original_ledger_id=original_ledger_id",
                p.id,shopId,p.orderId,orderNo.trim(),p.totalFen,configId,version,p.transactionId,p.mchId);
        List<Map<String,Object>> budgets=jdbc.queryForList("SELECT * FROM t_provider_refund_budget WHERE original_ledger_id=? FOR UPDATE",p.id);
        if(budgets.size()!=1)throw new IllegalStateException("原支付退款预算冲突");
        Map<String,Object> budget=budgets.get(0);
        if(number(budget.get("shop_id"))!=shopId || !orderNo.trim().equals(budget.get("order_no"))
                || !p.orderId.equals(longNumber(budget.get("order_id"))) || number(budget.get("total_fen"))!=p.totalFen
                || !configId.equals(longNumber(budget.get("merchant_config_id"))) || !version.equals(integer(budget.get("merchant_config_version")))
                || !p.transactionId.equals(budget.get("expected_transaction_id")) || !p.mchId.equals(budget.get("expected_mch_id")))
            throw new IllegalStateException("不可变原支付退款预算凭证冲突");
        Entry prior=findByIdempotencyKeyForUpdate(shopId,key);
        if(prior!=null) {
            if(!orderNo.trim().equals(prior.orderNo)||!outRefundNo.trim().equals(prior.outRefundNo)||requestedFen!=prior.requestedFen
                    || (prior.merchantConfigId!=null&&!configId.equals(prior.merchantConfigId))
                    || (prior.merchantConfigVersion!=null&&!version.equals(prior.merchantConfigVersion))
                    || !p.transactionId.equals(prior.expectedTransactionId)||(prior.expectedMchId!=null&&!p.mchId.equals(prior.expectedMchId))
                    || (prior.originalLedgerId!=null&&(!p.id.equals(prior.originalLedgerId)||(prior.totalFen!=0&&prior.totalFen!=p.totalFen))))
                throw new IllegalStateException("退款幂等键已被其他退款请求占用");
            // One replay invariant applies before every legacy-proof upgrade or successful return.
            if(prior.isSuccessful()&&prior.appliedFen!=prior.requestedFen)
                throw new IllegalStateException("历史退款成功记录实入账金额不足，保留完整预约及差异待核实");
            if(prior.originalLedgerId==null||prior.totalFen==0||prior.merchantConfigId==null||prior.merchantConfigVersion==null||prior.expectedMchId==null) {
                if(jdbc.update("UPDATE t_payment_refund_request SET original_ledger_id=COALESCE(original_ledger_id,?),total_fen=COALESCE(total_fen,?), "
                        + "merchant_config_id=COALESCE(merchant_config_id,?),merchant_config_version=COALESCE(merchant_config_version,?),expected_mch_id=COALESCE(expected_mch_id,?) "
                        + "WHERE shop_id=? AND idempotency_key=? AND (original_ledger_id IS NULL OR original_ledger_id=?) AND (total_fen IS NULL OR total_fen=?)",
                        p.id,p.totalFen,p.configId,p.version,p.mchId,shopId,key.trim(),p.id,p.totalFen)!=1)
                    throw new IllegalStateException("原支付凭证关联失败");
                return findByIdempotencyKeyForUpdate(shopId,key);
            }
            return prior; // Terminal history is never resurrected.
        }
        long occupied = occupiedOriginalPayment(p, shopId, orderNo.trim());
        if(Math.addExact(occupied,requestedFen)>p.totalFen)throw new IllegalStateException("原微信支付累计退款及待确认预约超过可退额度");
        if(jdbc.update("INSERT INTO t_payment_refund_request "
                + "(shop_id,order_no,idempotency_key,out_refund_no,requested_fen,merchant_config_id,merchant_config_version,expected_transaction_id,expected_mch_id,original_ledger_id,total_fen) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                shopId,orderNo.trim(),key.trim(),outRefundNo.trim(),requestedFen,configId,version,p.transactionId,p.mchId,p.id,p.totalFen)!=1)
            throw new IllegalStateException("退款预约写入失败");
        return findByIdempotencyKeyForUpdate(shopId,key);
    }

    /** No order/void locks: this independently committed check protects every actual POST. */
    @Transactional(propagation=Propagation.REQUIRES_NEW,isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public void requireTransportBudget(Entry entry) {
        OriginalPayment original = originalPayment(entry.shopId, entry.orderNo, entry.expectedTransactionId);
        List<Map<String,Object>> lock = jdbc.queryForList("SELECT original_ledger_id FROM t_provider_refund_budget WHERE original_ledger_id=? FOR UPDATE", original.id);
        Entry current=findByIdempotencyKeyForUpdate(entry.shopId,entry.idempotencyKey);
        if(current==null||current.isRejected()||current.isSuccessful()
                ||current.needsAuthenticatedReplay())
            throw new IllegalStateException("退款申请终态或重放凭证已变更，禁止新增渠道请求");
        if(lock.size()!=1 || occupiedOriginalPayment(original,entry.shopId,entry.orderNo)>original.totalFen)
            throw new IllegalStateException("原支付退款预算存在差异，禁止新增渠道请求");
    }

    private static int positiveFen(Object value) {
        int fen=exactFen(value);
        if(fen<=0)throw new IllegalStateException("历史退款预约金额不是正整数分，保留差异待核实");
        return fen;
    }
    private static int appliedFen(Object value) {
        int fen=exactFen(value);
        if(fen<0)throw new IllegalStateException("历史退款实入账金额无效，保留差异待核实");
        return fen;
    }

    /** Budget/request locks serialize capacity; committed money reads never wait on caller-held cash rows. */
    private long occupiedOriginalPayment(OriginalPayment original,int shopId,String orderNo) {
        List<Map<String,Object>> requests=jdbc.queryForList("SELECT requested_fen,applied_fen,out_refund_no,status,original_ledger_id,authenticated_closed_at,provider_refund_id,total_fen, "
                + "merchant_config_id,merchant_config_version,expected_transaction_id,expected_mch_id FROM t_payment_refund_request "
                + "WHERE shop_id=? AND order_no=? AND (original_ledger_id=? OR original_ledger_id IS NULL OR expected_transaction_id=?) FOR UPDATE",shopId,orderNo,original.id,original.transactionId);
        long occupied=0;java.util.Set<String> covered=new java.util.HashSet<>();
        for(Map<String,Object> request:requests) {
            int requested=positiveFen(request.get("requested_fen")),applied=appliedFen(request.get("applied_fen"));
            if(requested>original.totalFen||applied>requested)throw new IllegalStateException("历史退款预约或实入账金额超过原支付，须核实");
            String out=nullableText(request.get("out_refund_no"));
            if(out==null)throw new IllegalStateException("历史退款预约缺少原请求号，须核实");
            Long claimedOriginal=longNumber(request.get("original_ledger_id"));
            if(claimedOriginal!=null&&!original.id.equals(claimedOriginal))throw new IllegalStateException("历史退款原支付来源冲突，须核实");
            long returned=committedRequestMoney(out,shopId,orderNo,original.id);
            if(returned>requested)throw new IllegalStateException("同源已退金额超过预约，须核实");
            covered.add(out);
            if(request.get("authenticated_closed_at")!=null) {
                if(applied!=0||returned!=0||"SUCCESS".equals(request.get("status"))
                        || !original.id.equals(claimedOriginal)||nullableText(request.get("provider_refund_id"))==null
                        ||safeReadFen(request.get("total_fen"),0)!=original.totalFen
                        ||!original.configId.equals(longNumber(request.get("merchant_config_id")))
                        ||!original.version.equals(integer(request.get("merchant_config_version")))
                        ||!original.transactionId.equals(request.get("expected_transaction_id"))||!original.mchId.equals(request.get("expected_mch_id")))
                    throw new IllegalStateException("已核实关闭凭证与实入账或原来源矛盾，禁止释放预算");
            } else occupied=Math.addExact(occupied,requested); // FAILED/REJECTED/NULL origin remain fully held.
        }
        for(Map<String,Object> fact:jdbc.queryForList("SELECT amount_fen,provider_transaction_id FROM t_payment_ledger WHERE shop_id=? AND order_no=? "
                + "AND (original_ledger_id=? OR original_ledger_id IS NULL) AND channel='WECHAT' AND status='SUCCEEDED' AND entry_type IN ('REFUND','REVERSAL')",shopId,orderNo,original.id)) {
            int signed=exactFen(fact.get("amount_fen"));
            if(signed>=0)throw new IllegalStateException("历史退款分录符号无效，须核实");
            if(!covered.contains(nullableText(fact.get("provider_transaction_id"))))occupied=Math.addExact(occupied,Math.negateExact((long)signed));
        }
        return occupied;
    }

    /** Actual succeeded money with this exact refund number cannot be hidden by a provider CLOSED label. */
    private long confirmedRequestMoney(String out,int shopId,String orderNo,Long originalId) {
        return confirmedRequestMoney(out,shopId,orderNo,originalId,true);
    }

    /** Independent READ_COMMITTED authority checks hold the request mutex, not unrelated money-row locks. */
    private long committedRequestMoney(String out,int shopId,String orderNo,Long originalId) {
        return confirmedRequestMoney(out,shopId,orderNo,originalId,false);
    }

    private long confirmedRequestMoney(String out,int shopId,String orderNo,Long originalId,boolean lockMoney) {
        long returned=0;
        for(Map<String,Object> row:jdbc.queryForList("SELECT shop_id,order_no,original_ledger_id,channel,amount_fen FROM t_payment_ledger "
                + "WHERE provider_transaction_id=? AND status='SUCCEEDED' AND entry_type IN ('REFUND','REVERSAL')"+(lockMoney?" FOR UPDATE":""),out)) {
            int signed=exactFen(row.get("amount_fen"));Long ledgerOriginal=longNumber(row.get("original_ledger_id"));
            if(number(row.get("shop_id"))!=shopId||!orderNo.equals(row.get("order_no"))||!"WECHAT".equals(row.get("channel"))
                    ||signed>=0||(ledgerOriginal!=null&&!ledgerOriginal.equals(originalId)))
                throw new IllegalStateException("退款实入账分录来源或符号矛盾，须核实");
            returned=Math.addExact(returned,Math.negateExact((long)signed));
        }
        return returned;
    }

    /** Committed successful native ledger plus persisted payment attempt; no mutable order/config fallback. */
    public OriginalPayment originalPayment(int shopId,String orderNo,String transactionId) {
        if(shopId<=0||!StringUtils.hasText(orderNo)||!StringUtils.hasText(transactionId))throw new IllegalStateException("原支付身份缺失，须核实");
        List<Map<String,Object>> payments=jdbc.queryForList("SELECT id,order_id,amount_fen,mch_id FROM t_payment_ledger WHERE shop_id=? AND order_no=? "
                + "AND provider_transaction_id=? AND entry_type='PAYMENT' AND channel='WECHAT' AND status='SUCCEEDED' AND source='NATIVE' AND trust_level='TRUST_HIGH'",shopId,orderNo.trim(),transactionId.trim());
        if(payments.size()!=1)throw new IllegalStateException("原微信支付成功流水缺失或冲突，须核实");
        Map<String,Object> payment=payments.get(0);
        int total=exactFen(payment.get("amount_fen"));Long id=longNumber(payment.get("id")),orderId=longNumber(payment.get("order_id"));String mch=nullableText(payment.get("mch_id"));
        if(total<=0||id==null||orderId==null||mch==null)throw new IllegalStateException("原微信支付金额或商户凭证缺失，须核实");
        Long configId=null;Integer version=null;boolean found=false;
        for(String table:new String[]{"t_wechat_jsapi_payment_attempt","t_wechat_native_payment_attempt","t_wechat_micropay_attempt"}) {
            List<Map<String,Object>> attempts=jdbc.queryForList("SELECT merchant_config_id,merchant_config_version,amount_fen FROM "+table
                    + " WHERE shop_id=? AND order_no=? AND order_id=? AND transaction_id=? AND status='SUCCESS'",shopId,orderNo.trim(),orderId,transactionId.trim());
            for(Map<String,Object> attempt:attempts) {
                Long next=longNumber(attempt.get("merchant_config_id"));Integer nextVersion=integer(attempt.get("merchant_config_version"));
                if(next==null||next<=0||nextVersion==null||nextVersion<=0||exactFen(attempt.get("amount_fen"))!=total
                        || (found&&(!next.equals(configId)||!nextVersion.equals(version))))throw new IllegalStateException("原微信支付商户版本或金额冲突，须核实");
                found=true;configId=next;version=nextVersion;
            }
        }
        if(!found)throw new IllegalStateException("原微信支付成功尝试凭证缺失，须核实");
        return new OriginalPayment(id,orderId,total,configId,version,transactionId.trim(),mch);
    }
    /** Order-owning callers must distinguish verified returned funds from generic accounting reversal. */
    public int verifiedRemainingForUncheckout(int shopId, String orderNo, String transactionId) {
        OriginalPayment original = originalPayment(shopId, orderNo, transactionId);
        List<Map<String,Object>> returns = jdbc.queryForList("SELECT entry_type,amount_fen,original_ledger_id,request_id,provider_transaction_id FROM t_payment_ledger WHERE shop_id=? AND order_no=? AND channel='WECHAT' AND status='SUCCEEDED' AND entry_type IN ('REFUND','REVERSAL') AND (original_ledger_id=? OR original_ledger_id IS NULL)",shopId,orderNo,original.id);
        long returned = 0;
        java.util.Set<String> requests = new java.util.HashSet<>();
        for (Map<String,Object> row : returns) {
            if (!"REFUND".equals(row.get("entry_type")) || !original.id.equals(longNumber(row.get("original_ledger_id")))
                    || exactFen(row.get("amount_fen")) >= 0) throw new IllegalStateException("原微信退款流水缺少可信原支付关联，须核实");
            String request = nullableText(row.get("provider_transaction_id"));
            if(request==null || nullableText(row.get("request_id"))==null) throw new IllegalStateException("原微信退款流水请求身份缺失，须核实");
            // The caller owns the order money lock. Do not retain a request lock while its subsequent
            // REQUIRES_NEW reservation acquires that same request; committed immutable receipts suffice here.
            List<Map<String,Object>> proof = jdbc.queryForList(selectColumns()+"FROM t_payment_refund_request WHERE out_refund_no=?",request);
            if(proof.size()!=1) throw new IllegalStateException("原微信退款请求凭证缺失，须核实");
            Entry entry = map(proof.get(0));
            if(!entry.isSuccessful() || entry.shopId!=shopId || !orderNo.equals(entry.orderNo)
                    || !original.id.equals(entry.originalLedgerId) || !original.configId.equals(entry.merchantConfigId)
                    || !original.version.equals(entry.merchantConfigVersion) || !original.transactionId.equals(entry.expectedTransactionId)
                    || !original.mchId.equals(entry.expectedMchId) || entry.providerRefundId==null
                    || !entry.outRefundNo.equals(request) || entry.totalFen!=original.totalFen
                    || entry.appliedFen<=0 || entry.appliedFen!=entry.requestedFen)
                throw new IllegalStateException("原微信退款成功事实与请求不一致，须核实");
            if(requests.add(request)) {
                long money=committedRequestMoney(request,shopId,orderNo,original.id);
                if(money!=entry.appliedFen) throw new IllegalStateException("原微信退款请求与实际到账凭证不一致，须核实");
                returned=Math.addExact(returned,money);
            }
        }
        if(returned>original.totalFen) throw new IllegalStateException("原微信退款超过原支付，须核实");
        return Math.toIntExact(original.totalFen-returned);
    }

    public static int exactFen(Object value) {
        if(!(value instanceof Number))throw new IllegalArgumentException("金额必须是整数分");
        try{return new java.math.BigDecimal(value.toString()).intValueExact();}
        catch(RuntimeException ex){throw new IllegalArgumentException("金额必须是合法整数分且不得溢出",ex);}
    }
    public Entry findByOutRefundNo(String outRefundNo) {
        List<Map<String,Object>> rows=jdbc.queryForList(selectColumns()+"FROM t_payment_refund_request WHERE out_refund_no=?",outRefundNo);
        return rows.size()==1?map(rows.get(0)):null;
    }
    /** Persist provider identity independently, keeping local settlement pending until the atomic money commit. */
    @Transactional(propagation=Propagation.REQUIRES_NEW,isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public Entry observeProvider(String outRefundNo,Map<String,Object> response,String verifiedMchId) {
        upgradeOriginalProofIfMissing(outRefundNo);
        List<Map<String,Object>> rows=jdbc.queryForList(selectColumns()+"FROM t_payment_refund_request WHERE out_refund_no=? FOR UPDATE",outRefundNo);
        if(rows.size()!=1)throw new IllegalStateException("退款单未登记");Entry e=map(rows.get(0));
        if(!(response.get("amount") instanceof Map))throw new IllegalStateException("退款响应缺少金额");
        Map<?,?> amount=(Map<?,?>)response.get("amount");
        String status=nullableText(response.get("status")!=null?response.get("status"):response.get("refund_status")),refundId=nullableText(response.get("refund_id"));
        if(e.originalLedgerId==null||e.totalFen<=0||!e.outRefundNo.equals(response.get("out_refund_no"))
                || !e.expectedTransactionId.equals(response.get("transaction_id"))||!e.expectedMchId.equals(verifiedMchId)
                || (response.containsKey("mchid")&&!e.expectedMchId.equals(response.get("mchid")))
                || !"CNY".equals(amount.get("currency"))||exactFen(amount.get("refund"))!=e.requestedFen||exactFen(amount.get("total"))!=e.totalFen
                || refundId==null||refundId.length()>64||(e.providerRefundId!=null&&!e.providerRefundId.equals(refundId))
                || !("SUCCESS".equals(status)||"PROCESSING".equals(status)||"CLOSED".equals(status)||"ABNORMAL".equals(status)))
            throw new IllegalStateException("退款响应身份、币种、金额或状态与不可变预约不一致，保持待核实");
        if(e.isSuccessful()&&e.appliedFen!=e.requestedFen)
            throw new IllegalStateException("历史退款成功金额与预约不一致，禁止自动伪造完成");
        if(e.isRejected()&&!"CLOSED".equals(status))throw new IllegalStateException("终态退款记录与远端结果冲突，须核实");
        if("CLOSED".equals(status) && (e.appliedFen!=0 || "SUCCESS".equals(e.status)
                || committedRequestMoney(e.outRefundNo,e.shopId,e.orderNo,e.originalLedgerId)!=0))
            throw new IllegalStateException("渠道关闭与已入账资金矛盾，保留预约及差异，禁止释放预算");
        if(jdbc.update("UPDATE t_payment_refund_request SET provider_refund_id=?,authenticated_not_found_at=NULL "
                + "WHERE out_refund_no=? AND (provider_refund_id IS NULL OR provider_refund_id=?)",refundId,e.outRefundNo,refundId)!=1)
            throw new IllegalStateException("退款渠道单号登记失败");
        if("CLOSED".equals(status)) {
            if(jdbc.update("UPDATE t_payment_refund_request SET status='FAILED',authenticated_closed_at=COALESCE(authenticated_closed_at,CURRENT_TIMESTAMP(6)) WHERE out_refund_no=?",e.outRefundNo)!=1)
                throw new IllegalStateException("已验签关闭凭证写入失败");
        }
        return findByOutRefundNo(outRefundNo);
    }
    private void upgradeOriginalProofIfMissing(String outRefundNo) {
        Entry legacy=findByOutRefundNo(outRefundNo);
        if(legacy!=null&&(legacy.originalLedgerId==null||legacy.totalFen==0||legacy.merchantConfigId==null||legacy.merchantConfigVersion==null||legacy.expectedMchId==null)) {
            OriginalPayment proof=originalPayment(legacy.shopId,legacy.orderNo,legacy.expectedTransactionId);
            reserve(legacy.shopId,legacy.orderNo,legacy.idempotencyKey,legacy.outRefundNo,legacy.requestedFen,proof.configId,proof.version,proof.transactionId,proof.mchId);
        }
    }

    @Transactional(propagation=Propagation.REQUIRES_NEW,isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public void observeAuthenticatedNotFound(String outRefundNo) {
        List<Map<String,Object>> rows=jdbc.queryForList(selectColumns()+"FROM t_payment_refund_request WHERE out_refund_no=? FOR UPDATE",outRefundNo);
        if(rows.size()!=1)throw new IllegalStateException("退款原申请缺失");
        Entry e=map(rows.get(0));
        if(e.isRejected()||e.isSuccessful()||e.providerRefundId!=null||e.appliedFen!=0||e.originalLedgerId==null
                ||committedRequestMoney(e.outRefundNo,e.shopId,e.orderNo,e.originalLedgerId)!=0)
            throw new IllegalStateException("渠道未找到与既有终态或已入账事实矛盾，禁止重放");
        if(jdbc.update("UPDATE t_payment_refund_request SET authenticated_not_found_at=CURRENT_TIMESTAMP(6) WHERE out_refund_no=?",e.outRefundNo)!=1)
            throw new IllegalStateException("已验签未找到凭证写入失败");
    }

    /** Joins the caller financial transaction, after its order/void locks; later money counterevidence blocks failure. */
    @Transactional(propagation=Propagation.MANDATORY,rollbackFor=Exception.class)
    public Entry lockAuthenticatedClosedForFinalization(String outRefundNo) {
        List<Map<String,Object>> rows=jdbc.queryForList(selectColumns()+"FROM t_payment_refund_request WHERE out_refund_no=? FOR UPDATE",outRefundNo);
        if(rows.size()!=1)return null;
        Entry e=map(rows.get(0));
        if(!e.authenticatedClosed)return null;
        if(e.appliedFen!=0||"SUCCESS".equals(e.status)||e.providerRefundId==null||e.originalLedgerId==null||e.requestedFen<=0||e.totalFen<=0
                ||confirmedRequestMoney(e.outRefundNo,e.shopId,e.orderNo,e.originalLedgerId)!=0)
            throw new IllegalStateException("已验签关闭与后续实入账或原来源矛盾，保留差异禁止失败收尾");
        return e;
    }

    public static final class OriginalPayment {
        public final Long id,orderId,configId;public final Integer version;public final int totalFen;public final String transactionId,mchId;
        OriginalPayment(Long id,Long orderId,int total,Long configId,Integer version,String transactionId,String mchId){this.id=id;this.orderId=orderId;this.totalFen=total;this.configId=configId;this.version=version;this.transactionId=transactionId;this.mchId=mchId;}
    }

    public Entry findByIdempotencyKeyForUpdate(
            int shopId, String idempotencyKey) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                selectColumns()
                        + "FROM t_payment_refund_request "
                        + "WHERE shop_id = ? AND idempotency_key = ? "
                        + "LIMIT 1 FOR UPDATE",
                shopId, idempotencyKey.trim());
        return rows.isEmpty() ? null : map(rows.get(0));
    }

    public Entry findByIdempotencyKey(int shopId, String idempotencyKey) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                selectColumns()
                        + "FROM t_payment_refund_request "
                        + "WHERE shop_id = ? AND idempotency_key = ? LIMIT 1",
                shopId, idempotencyKey.trim());
        return rows.isEmpty() ? null : map(rows.get(0));
    }

    /**
     * Claims a bounded fair batch in its own short transaction. Persisted watermarks survive restart.
     * Completed/closed requests with unfinished financial void steps remain visible for finalization.
     */
    @Transactional(propagation=Propagation.REQUIRES_NEW,rollbackFor=Exception.class)
    public List<Entry> findPending(int limit) {
        String terminal=terminalVoidSelection();
        List<Map<String,Object>> rows=jdbc.queryForList(selectColumns()+"FROM t_payment_refund_request r WHERE ((r.authenticated_closed_at IS NULL AND (r.status IS NULL OR r.status<>'SUCCESS')) "
                + "OR (r.status='SUCCESS' AND r.applied_fen<>r.requested_fen) OR ("+terminal+")) "
                + "ORDER BY last_queried_at IS NOT NULL,last_queried_at,id LIMIT ? FOR UPDATE",Math.max(1,Math.min(limit,500)));
        java.util.ArrayList<Entry> entries=new java.util.ArrayList<>();
        for(Map<String,Object> row:rows) {
            Entry e=map(row);
            if(jdbc.update("UPDATE t_payment_refund_request SET last_queried_at=CURRENT_TIMESTAMP(6) WHERE out_refund_no=?",e.outRefundNo)!=1)
                throw new IllegalStateException("退款查单游标更新失败");
            entries.add(e);
        }
        return entries;
    }

    private String terminalVoidSelection() {
        // Older schemas without origin fields cannot safely associate a terminal request with a void.
        Integer originColumns=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() "
                + "AND table_name='t_order_void_step' AND column_name IN ('idempotency_key','out_refund_no','amount_fen','target_channel')",Integer.class);
        String terminal="0=1";
        if(originColumns!=null&&originColumns==4) {
            terminal="(r.status='SUCCESS' OR r.authenticated_closed_at IS NOT NULL) AND EXISTS "
                    + "(SELECT 1 FROM t_order_void v JOIN t_order_void_step s ON s.void_id=v.id "
                    + "WHERE v.shop_id=r.shop_id AND v.order_no=r.order_no AND v.status='PROCESSING' "
                    + "AND s.step_type='WECHAT_REFUND' AND s.target_channel='wechat' AND s.amount_fen=r.requested_fen "
                    + "AND s.idempotency_key=r.idempotency_key AND s.out_refund_no=r.out_refund_no "
                    + "AND ((r.status='SUCCESS' AND s.status='PROCESSING') OR (r.authenticated_closed_at IS NOT NULL AND s.status IN ('PROCESSING','FAILED'))))";
        } else {
            org.slf4j.LoggerFactory.getLogger(PaymentRefundLedger.class).warn("退款作废来源关联字段缺失，历史终态自动收尾已阻止，须核实");
        }
        return terminal;
    }

    /**
     * Locks the callback ledger entry. Returns false when already applied.
     */
    public boolean beginCallback(
            int shopId,
            String orderNo,
            String outRefundNo,
            int requestedFen) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                selectColumns()
                        + "FROM t_payment_refund_request "
                        + "WHERE out_refund_no = ? LIMIT 1 FOR UPDATE",
                outRefundNo.trim());
        if (rows.isEmpty()) {
            throw new IllegalStateException("退款单未在本系统登记，禁止自动入账");
        }
        Entry entry = map(rows.get(0));
        if (number(rows.get(0).get("shop_id")) != shopId) {
            throw new IllegalStateException("退款单号与门店不匹配");
        }
        if (!orderNo.trim().equals(entry.orderNo)) {
            throw new IllegalStateException("退款单号与订单不匹配");
        }
        if (requestedFen != entry.requestedFen) {
            throw new IllegalStateException("退款回调金额与申请金额不匹配");
        }
        if(entry.isRejected())throw new IllegalStateException("已验签关闭的退款申请禁止入账");
        return !"SUCCESS".equals(entry.status);
    }

    /** 锁定并验证微信退款通知所对应的既有申请；未知退款不得由回调补建。 */
    public Entry beginVerifiedCallback(
            String outRefundNo,
            int refundFen,
            String transactionId,
            String mchId) {
        if (!StringUtils.hasText(outRefundNo) || refundFen <= 0) {
            throw new IllegalArgumentException("退款回调参数无效");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                selectColumns() + "FROM t_payment_refund_request "
                        + "WHERE out_refund_no = ? LIMIT 1 FOR UPDATE",
                outRefundNo.trim());
        if (rows.isEmpty()) {
            throw new IllegalStateException("退款单未在本系统登记，禁止自动入账");
        }
        Entry entry = map(rows.get(0));
        if (refundFen != entry.requestedFen) {
            throw new IllegalStateException("退款回调金额与申请金额不匹配");
        }
        if (!StringUtils.hasText(entry.expectedTransactionId)
                || !entry.expectedTransactionId.equals(trimToNull(transactionId))) {
            throw new IllegalStateException("退款回调微信交易号与申请不匹配");
        }
        if (!StringUtils.hasText(entry.expectedMchId)
                || !entry.expectedMchId.equals(trimToNull(mchId))) {
            throw new IllegalStateException("退款回调商户号与申请不匹配");
        }
        if (entry.shopId <= 0 || entry.merchantConfigId == null
                || entry.merchantConfigVersion == null || entry.merchantConfigVersion <= 0) {
            throw new IllegalStateException("退款申请缺少门店或商户凭据绑定");
        }
        if(!entry.isSuccessful() && (entry.appliedFen!=0
                ||confirmedRequestMoney(entry.outRefundNo,entry.shopId,entry.orderNo,entry.originalLedgerId)!=0))
            throw new IllegalStateException("退款原申请已有实入账或金额差异，禁止重复全额入账");
        return entry;
    }

    /** Legacy local label only: this does not attest CLOSED and never releases the original budget. */
    @Deprecated
    @Transactional(propagation=Propagation.REQUIRES_NEW,rollbackFor=Exception.class)
    public void markRequestFailed(int shopId, String idempotencyKey) {
        jdbc.update("UPDATE t_payment_refund_request SET status = 'FAILED' "
                        + "WHERE shop_id = ? AND idempotency_key = ? "
                        + "AND status = 'REQUESTED'",
                shopId, idempotencyKey.trim());
        jdbc.update("DELETE FROM t_payment_refund_guard "
                        + "WHERE shop_id = ? AND idempotency_key = ?",
                shopId, idempotencyKey.trim());
    }

    public void markSuccess(String outRefundNo, int appliedFen) {
        Entry e=findByOutRefundNo(outRefundNo);
        if(e==null||appliedFen!=e.requestedFen||e.isRejected())throw new IllegalStateException("退款入账必须等于预约金额");
        int updated = jdbc.update(
                "UPDATE t_payment_refund_request "
                        + "SET status = 'SUCCESS', applied_fen = ? "
                        + "WHERE out_refund_no = ?",
                appliedFen, outRefundNo.trim());
        if (updated != 1) {
            throw new IllegalStateException("退款幂等记录更新失败");
        }
        jdbc.update("DELETE g FROM t_payment_refund_guard g "
                        + "JOIN t_payment_refund_request r "
                        + "ON r.shop_id = g.shop_id "
                        + "AND r.idempotency_key = g.idempotency_key "
                        + "WHERE r.out_refund_no = ?",
                outRefundNo.trim());
    }

    private static Entry map(Map<String, Object> row) {
        return new Entry(
                String.valueOf(row.get("order_no")),
                String.valueOf(row.get("idempotency_key")),
                String.valueOf(row.get("out_refund_no")),
                safeReadFen(row.get("requested_fen"),0),
                safeReadFen(row.get("applied_fen"),-1),
                String.valueOf(row.get("status")),
                number(row.get("shop_id")),
                longNumber(row.get("merchant_config_id")),
                integer(row.get("merchant_config_version")),
                nullableText(row.get("expected_transaction_id")),
                nullableText(row.get("expected_mch_id")),longNumber(row.get("original_ledger_id")),
                safeReadFen(row.get("total_fen"),0),nullableText(row.get("provider_refund_id")),
                row.get("authenticated_closed_at")!=null,row.get("authenticated_not_found_at")!=null);
    }

    private static String selectColumns() {
        return "SELECT shop_id, order_no, idempotency_key, out_refund_no, requested_fen, "
                + "applied_fen, status, merchant_config_id, merchant_config_version, "
                + "expected_transaction_id, expected_mch_id, original_ledger_id, total_fen, provider_refund_id, authenticated_closed_at, authenticated_not_found_at ";
    }

    private static int safeReadFen(Object value,int invalid) {
        try { return exactFen(value); } catch(RuntimeException corrupt) { return invalid; }
    }

    private static int number(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    private static Long longNumber(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : null;
    }

    private static Integer integer(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : null;
    }

    private static String nullableText(Object value) {
        return value == null ? null : trimToNull(String.valueOf(value));
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static boolean sameNullable(Object left, Object right) {
        return left == null ? right == null : left.equals(right);
    }

    private static void validate(
            int shopId,
            String orderNo,
            String idempotencyKey,
            String outRefundNo,
            int requestedFen) {
        if (shopId <= 0
                || !StringUtils.hasText(orderNo)
                || !StringUtils.hasText(idempotencyKey)
                || !StringUtils.hasText(outRefundNo)
                || requestedFen <= 0) {
            throw new IllegalArgumentException("退款幂等参数无效");
        }
        if (idempotencyKey.trim().length() > 64
                || outRefundNo.trim().length() > 64) {
            throw new IllegalArgumentException("退款幂等键长度不能超过64");
        }
    }

    public static final class Entry {
        public final String orderNo;
        public final String idempotencyKey;
        public final String outRefundNo;
        public final int requestedFen;
        public final int appliedFen;
        public final String status;
        public final int shopId;
        public final Long merchantConfigId;
        public final Integer merchantConfigVersion;
        public final String expectedTransactionId;
        public final String expectedMchId;
        public final Long originalLedgerId;
        public final int totalFen;
        public final String providerRefundId;
        public final boolean authenticatedClosed;
        public final boolean authenticatedNotFound;

        Entry(
                String orderNo,
                String idempotencyKey,
                String outRefundNo,
                int requestedFen,
                int appliedFen,
                String status) {
            this(orderNo, idempotencyKey, outRefundNo, requestedFen, appliedFen, status,
                    0, null, null, null, null);
        }

        Entry(
                String orderNo,
                String idempotencyKey,
                String outRefundNo,
                int requestedFen,
                int appliedFen,
                String status,
                int shopId,
                Long merchantConfigId,
                Integer merchantConfigVersion,
                String expectedTransactionId,
                String expectedMchId) {
            this(orderNo,idempotencyKey,outRefundNo,requestedFen,appliedFen,status,shopId,merchantConfigId,merchantConfigVersion,expectedTransactionId,expectedMchId,null,0,null);
        }
        Entry(String orderNo,String idempotencyKey,String outRefundNo,int requestedFen,int appliedFen,String status,int shopId,
              Long merchantConfigId,Integer merchantConfigVersion,String expectedTransactionId,String expectedMchId,Long originalLedgerId,int totalFen,String providerRefundId) {
            this(orderNo,idempotencyKey,outRefundNo,requestedFen,appliedFen,status,shopId,merchantConfigId,merchantConfigVersion,expectedTransactionId,expectedMchId,originalLedgerId,totalFen,providerRefundId,false,false);
        }
        Entry(String orderNo,String idempotencyKey,String outRefundNo,int requestedFen,int appliedFen,String status,int shopId,
              Long merchantConfigId,Integer merchantConfigVersion,String expectedTransactionId,String expectedMchId,Long originalLedgerId,int totalFen,String providerRefundId,
              boolean authenticatedClosed,boolean authenticatedNotFound) {
            this.authenticatedClosed=authenticatedClosed;this.authenticatedNotFound=authenticatedNotFound;
            this.originalLedgerId=originalLedgerId;this.totalFen=totalFen;this.providerRefundId=providerRefundId;
            this.orderNo = orderNo;
            this.idempotencyKey = idempotencyKey;
            this.outRefundNo = outRefundNo;
            this.requestedFen = requestedFen;
            this.appliedFen = appliedFen;
            this.status = status;
            this.shopId = shopId;
            this.merchantConfigId = merchantConfigId;
            this.merchantConfigVersion = merchantConfigVersion;
            this.expectedTransactionId = expectedTransactionId;
            this.expectedMchId = expectedMchId;
        }

        public boolean isSuccessful() {
            return "SUCCESS".equals(status);
        }

        public boolean isRejected() {
            return authenticatedClosed;
        }
        public boolean needsAuthenticatedReplay() {
            return !"REQUESTED".equals(status)&&!"SUCCESS".equals(status)&&!authenticatedNotFound;
        }
    }
}
