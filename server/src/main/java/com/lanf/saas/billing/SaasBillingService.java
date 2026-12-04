package com.lanf.saas.billing;

import com.fasterxml.jackson.databind.JsonNode;
import com.lanf.common.ApiException;
import com.lanf.saas.TenantAccess;
import com.lanf.saas.TenantLifecycleData;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static com.lanf.saas.billing.SaasBillingEntitlements.PAID_STATES;
import static com.lanf.saas.billing.SaasBillingEntitlements.number;
import static com.lanf.saas.billing.SaasBillingEntitlements.time;

@Service
public class SaasBillingService implements TenantLifecycleData {
    private static final long CHECKOUT_MILLIS = Duration.ofMinutes(15).toMillis();
    private static final long PROVIDER_BACKOFF = Duration.ofSeconds(15).toMillis();
    private static final long REFUND_BACKOFF = Duration.ofMinutes(1).toMillis();
    private static final String CURRENCY = "CNY";
    private static final String ORDER_TABLE = "saas_billing_order";
    private static final String PENDING = "PENDING_PAYMENT";
    private static final String PAID = "PAID";
    private static final String CANCELED = "CANCELED";
    private static final String REQUESTED = "REFUND_REQUESTED";
    private static final String REFUNDING = "REFUNDING";
    private static final String REFUNDED = "REFUNDED";
    private static final String REFUND_FAILED = "REFUND_FAILED";
    private static final String REFUND_REJECTED = "REFUND_REJECTED";

    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final SaasBillingEntitlements entitlements;
    private final TransactionTemplate tx;
    private final Supplier<SaasPaymentProvider> provider;
    private final Set<Integer> operators;
    private final Clock clock;

    @Autowired
    public SaasBillingService(JdbcTemplate jdbc, TenantAccess access, SaasBillingEntitlements entitlements,
                              PlatformTransactionManager transactions, ObjectProvider<SaasPaymentProvider> provider,
                              @Value("${opendine.saas.billing.operator-admin-ids:}") String operatorIds) {
        this(jdbc, access, entitlements, transactions, () -> optionalProvider(provider),
                parseOperators(operatorIds), Clock.systemUTC());
    }

    SaasBillingService(JdbcTemplate jdbc, TenantAccess access, SaasBillingEntitlements entitlements,
                       PlatformTransactionManager transactions, SaasPaymentProvider provider,
                       Set<Integer> operators, Clock clock) {
        this(jdbc, access, entitlements, transactions, () -> provider, operators, clock);
    }

    private SaasBillingService(JdbcTemplate jdbc, TenantAccess access, SaasBillingEntitlements entitlements,
                              PlatformTransactionManager transactions, Supplier<SaasPaymentProvider> provider,
                              Set<Integer> operators, Clock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.entitlements = entitlements;
        this.tx = new TransactionTemplate(transactions);
        this.provider = provider;
        this.operators = operators;
        this.clock = clock;
    }

    boolean paymentConfigured() { return provider.get() != null; }

    private static SaasPaymentProvider optionalProvider(ObjectProvider<SaasPaymentProvider> provider) {
        try {
            return provider.getIfAvailable();
        } catch (BeansException invalidConfiguration) {
            return null;
        }
    }

    private static Set<Integer> parseOperators(String value) {
        try {
            Set<Integer> ids = java.util.Arrays.stream(value.split(",")).map(String::trim)
                    .filter(id -> !id.isEmpty()).map(Integer::parseInt).collect(Collectors.toSet());
            return ids.stream().anyMatch(id -> id <= 0) ? Collections.emptySet() : ids;
        } catch (NumberFormatException invalidConfiguration) {
            return Collections.emptySet();
        }
    }

    List<Map<String, Object>> plans() {
        return jdbc.queryForList("SELECT * FROM saas_billing_plan WHERE status='PUBLISHED'"
                        + " ORDER BY plan_code,revision DESC LIMIT 200").stream()
                .map(SaasBillingService::planView).collect(Collectors.toList());
    }

    Map<String, Object> publish(int actor, JsonNode input) {
        requireOperator(actor);
        String code = planCode(requiredText(input, "planCode", 48));
        int version = bounded(input, "revision", 1, 1000000);
        String name = requiredText(input, "name", 120);
        int amount = bounded(input, "amountFen", 1, 100000000);
        int days = bounded(input, "periodDays", 1, 366);
        int imports = bounded(input, "importLimit", 0, 10000);
        int ai = bounded(input, "aiLimit", 0, 10000);
        int tokens = bounded(input, "outputTokenLimit", ai == 0 ? 0 : 1, ai == 0 ? 0 : 4096);
        String terms = requiredText(input, "refundTerms", 480);
        if (!input.path("history").isBoolean()) throw invalid("history 必须是布尔值");
        if (!input.path("history").asBoolean() && imports == 0 && ai == 0) throw invalid("套餐须包含增值权益");
        try {
            jdbc.update("INSERT INTO saas_billing_plan (plan_code,revision,plan_name,amount_fen,currency,"
                            + "period_days,history_enabled,import_limit,ai_limit,output_token_limit,refund_terms,"
                            + "status,published_by,published_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,'PUBLISHED',?,?)",
                    code, version, name, amount, CURRENCY, days, input.path("history").asBoolean() ? 1 : 0,
                    imports, ai, tokens, terms, actor, clock.millis());
        } catch (DuplicateKeyException repeatedVersion) {
            throw conflict("SAAS_PLAN_VERSION_EXISTS", "套餐版本已存在，请发布新版本");
        }
        return planView(findPlan(code, version, false));
    }

    Map<String, Object> retire(int actor, String code, int revision) {
        requireOperator(actor);
        return transact(() -> {
            Map<String, Object> row = findPlan(planCode(code), revision, true);
            if ("PUBLISHED".equals(row.get("status"))) {
                jdbc.update("UPDATE saas_billing_plan SET status='RETIRED',retired_by=?,retired_at=? WHERE id=?",
                        actor, clock.millis(), row.get("id"));
                row.put("status", "RETIRED");
            }
            return planView(row);
        });
    }

    List<Map<String, Object>> orders(int actor, long tenant, long store, long beforeId, int limit) {
        validatePage(beforeId, limit);
        return transact(() -> {
            scope(actor, tenant, store, false);
            return views(jdbc.queryForList("SELECT * FROM " + ORDER_TABLE
                            + " WHERE tenant_id=? AND store_id=? AND id<? ORDER BY id DESC LIMIT ?",
                    tenant, store, beforeId == 0 ? Long.MAX_VALUE : beforeId, limit), true);
        });
    }

    Map<String, Object> entitlement(int actor, long tenant, long store) {
        return transact(() -> {
            scope(actor, tenant, store, true);
            return entitlements.describe(tenant, store);
        });
    }

    Map<String, Object> checkout(int actor, long tenant, long store, String requestedCode, int revision, String key) {
        String code = planCode(requestedCode);
        String requestKey = idempotencyKey(key);
        Dispatch dispatch = transact(() -> {
            scope(actor, tenant, store, true);
            Map<String, Object> row = one(jdbc.queryForList("SELECT * FROM " + ORDER_TABLE
                    + " WHERE tenant_id=? AND store_id=? AND request_key=?", tenant, store, requestKey));
            long now = clock.millis();
            if (row != null) {
                if (!code.equals(row.get("plan_code")) || revision != number(row, "plan_revision")) {
                    throw conflict("SAAS_BILLING_REPLAY_CONFLICT", "同一个开通键已绑定另一套餐版本");
                }
                boolean needsLink = is(row, PENDING) && row.get("code_url") == null && now < number(row, "payment_deadline");
                if (!needsLink || !readyToDispatch(row, now)) return new Dispatch(row, false);
                requireBoundProvider(row);
                delayDispatch(row, now, PROVIDER_BACKOFF);
                return new Dispatch(row, true);
            }
            Map<String, Object> plan = findPlan(code, revision, true);
            if (!"PUBLISHED".equals(plan.get("status"))) throw conflict("SAAS_PLAN_UNAVAILABLE", "套餐版本不可购买");
            int pending = jdbc.queryForObject("SELECT COUNT(*) FROM " + ORDER_TABLE
                            + " WHERE tenant_id=? AND store_id=? AND status=?",
                    Integer.class, tenant, store, PENDING);
            if (pending > 0) throw conflict("SAAS_CHECKOUT_ALREADY_PENDING", "本门店已有待支付账单，请先核对或关闭");
            int otherPlan = jdbc.queryForObject("SELECT COUNT(*) FROM " + ORDER_TABLE
                            + " WHERE tenant_id=? AND store_id=? AND status IN " + PAID_STATES
                            + " AND period_until>? AND plan_code<>?",
                    Integer.class, tenant, store, now, code);
            if (otherPlan > 0) throw conflict("SAAS_PLAN_SWITCH_AFTER_EXPIRY", "当前已付费，跨套餐切换须等订阅到期");
            SaasPaymentProvider.Identity identity = requireProvider().identity();
            String orderNo = newNumber("AS");
            jdbc.update("INSERT INTO " + ORDER_TABLE + " (tenant_id,store_id,order_no,request_key,plan_code,plan_revision,"
                            + "plan_name,amount_fen,currency,period_days,history_enabled,import_limit,ai_limit,output_token_limit,"
                            + "refund_terms,status,provider_mch,provider_app,created_by,created_at,payment_deadline,next_provider_at)"
                            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    tenant, store, orderNo, requestKey, code, revision, plan.get("plan_name"), plan.get("amount_fen"), CURRENCY,
                    plan.get("period_days"), plan.get("history_enabled"), plan.get("import_limit"), plan.get("ai_limit"),
                    plan.get("output_token_limit"), plan.get("refund_terms"), PENDING, identity.merchant, identity.app,
                    actor, now, now + CHECKOUT_MILLIS, now + PROVIDER_BACKOFF);
            return new Dispatch(order(tenant, store, orderNo), true);
        });
        if (!dispatch.send) return view(dispatch.order, true);
        String trade = text(dispatch.order, "order_no");
        try {
            String codeUrl = requireProvider().create(trade, amount(dispatch.order),
                    Instant.ofEpochMilli(number(dispatch.order, "payment_deadline")));
            if (codeUrl == null || codeUrl.length() > 512 || !codeUrl.startsWith("weixin://wxpay/bizpayurl?")) {
                throw new SaasPaymentProvider.Unconfirmed();
            }
            transact(() -> {
                access.lockTenant(tenant);
                jdbc.update("UPDATE " + ORDER_TABLE + " SET code_url=?"
                                + " WHERE tenant_id=? AND store_id=? AND order_no=? AND status=? AND code_url IS NULL",
                        codeUrl, tenant, store, trade, PENDING);
                return null;
            });
        } catch (SaasPaymentProvider.Unconfirmed uncertain) {
            // A failed response cannot create a new billing identity or make the local order payable.
        }
        return transact(() -> {
            scope(actor, tenant, store, false);
            return view(order(tenant, store, trade), true);
        });
    }

    Map<String, Object> reconcile(int actor, long tenant, long store, String trade) {
        Dispatch dispatch = schedule(actor, tenant, store, trade, false);
        if (!dispatch.send) return view(dispatch.order, true);
        try {
            if (is(dispatch.order, PENDING)) {
                SaasPaymentProvider.Payment proof = requireProvider().query(trade);
                if (!trade.equals(proof.tradeNo)) throw inconsistent();
                applyPayment(proof);
            } else {
                queryVerifiedRefund(dispatch.order);
            }
        } catch (SaasPaymentProvider.Unconfirmed uncertain) {
            if (uncertain.tradeAbsent && is(dispatch.order, PENDING)
                    && clock.millis() >= number(dispatch.order, "payment_deadline")) closeLocally(tenant, store, trade);
        }
        return refreshed(actor, tenant, store, trade);
    }

    Map<String, Object> cancel(int actor, long tenant, long store, String trade) {
        Dispatch dispatch = schedule(actor, tenant, store, trade, true);
        if (!dispatch.send) return view(dispatch.order, true);
        try {
            requireProvider().close(trade);
            closeLocally(tenant, store, trade);
        } catch (SaasPaymentProvider.Unconfirmed uncertain) {
            if (uncertain.tradeAbsent && clock.millis() >= number(dispatch.order, "payment_deadline")) {
                closeLocally(tenant, store, trade);
            }
        }
        return refreshed(actor, tenant, store, trade);
    }

    Map<String, Object> askRefund(int actor, long tenant, long store, String trade) {
        return transact(() -> {
            scope(actor, tenant, store, false);
            Map<String, Object> row = order(tenant, store, tradeNumber(trade));
            if (is(row, PAID)) {
                jdbc.update("UPDATE " + ORDER_TABLE + " SET status=?, refund_requested_by=?, refund_requested_at=? WHERE id=?",
                        REQUESTED, actor, clock.millis(), row.get("id"));
                row = order(tenant, store, trade);
            } else if (!is(row, REQUESTED) && !is(row, REFUNDING) && !is(row, REFUNDED)) {
                throw conflict("SAAS_REFUND_NOT_AVAILABLE", "该账单当前无法申请退款");
            }
            return view(row, false);
        });
    }

    List<Map<String, Object>> refundQueue(int actor, long beforeId, int limit) {
        requireOperator(actor);
        validatePage(beforeId, limit);
        return views(jdbc.queryForList("SELECT * FROM " + ORDER_TABLE
                        + " WHERE status IN (?,?,?) AND id<? ORDER BY id DESC LIMIT ?",
                REQUESTED, REFUNDING, REFUND_FAILED, beforeId == 0 ? Long.MAX_VALUE : beforeId, limit), false);
    }

    Map<String, Object> approveRefund(int actor, long tenant, long store, String trade) {
        requireOperator(actor);
        Dispatch dispatch = transact(() -> {
            operableTenant(tenant);
            Map<String, Object> row = order(tenant, store, tradeNumber(trade));
            if (is(row, REFUNDED) || is(row, REFUND_FAILED)) return new Dispatch(row, false);
            if (!is(row, REQUESTED) && !is(row, REFUNDING)) {
                throw conflict("SAAS_REFUND_NOT_REQUESTED", "未收到该订阅订单的退款申请");
            }
            long now = clock.millis();
            if (is(row, REFUNDING) && !readyToDispatch(row, now)) return new Dispatch(row, false);
            requireBoundProvider(row);
            if (is(row, REQUESTED)) {
                jdbc.update("UPDATE " + ORDER_TABLE + " SET status=?,refund_no=?,refund_approved_by=?,refund_approved_at=?,"
                                + "next_provider_at=? WHERE id=?",
                        REFUNDING, newNumber("AR"), actor, now, now + REFUND_BACKOFF, row.get("id"));
                return new Dispatch(order(tenant, store, trade), true);
            }
            delayDispatch(row, now, REFUND_BACKOFF);
            return new Dispatch(row, true);
        });
        if (!dispatch.send) return view(dispatch.order, false);
        try {
            // Replays use the same provider refund number and total, including after transport timeouts.
            requireProvider().initiateRefund(text(dispatch.order, "provider_txn"), text(dispatch.order, "refund_no"),
                    amount(dispatch.order));
        } catch (SaasPaymentProvider.Unconfirmed uncertain) {
            // Only a verified query or callback can determine the refund result.
        }
        return view(order(tenant, store, trade), false);
    }

    Map<String, Object> rejectRefund(int actor, long tenant, long store, String trade, String requestedReason) {
        requireOperator(actor);
        String reason = validatedText(requestedReason, "reason", 240);
        return transact(() -> {
            operableTenant(tenant);
            Map<String, Object> row = order(tenant, store, tradeNumber(trade));
            if (is(row, REFUND_REJECTED) && reason.equals(row.get("refund_reject_reason"))) return view(row, false);
            if (!is(row, REQUESTED)) {
                throw conflict("SAAS_REFUND_NOT_REJECTABLE", "仅可拒绝尚未提交支付平台的退款申请");
            }
            jdbc.update("UPDATE " + ORDER_TABLE
                            + " SET status=?,refund_rejected_by=?,refund_rejected_at=?,refund_reject_reason=? WHERE id=?",
                    REFUND_REJECTED, actor, clock.millis(), reason, row.get("id"));
            return view(order(tenant, store, trade), false);
        });
    }

    void applyPayment(SaasPaymentProvider.Payment payment) {
        Map<String, Object> first = byTrade(tradeNumber(payment.tradeNo));
        transact(() -> {
            long tenant = number(first, "tenant_id");
            long store = number(first, "store_id");
            operableTenant(tenant);
            Map<String, Object> row = order(tenant, store, payment.tradeNo);
            if (!text(row, "provider_mch").equals(payment.identity.merchant)
                    || !text(row, "provider_app").equals(payment.identity.app)) throw inconsistent();
            if ("CLOSED".equals(payment.state)) {
                if (is(row, PENDING)) confirmClosed(row);
                return null;
            }
            if (!"SUCCESS".equals(payment.state)) return null;
            if (!"NATIVE".equals(payment.tradeType) || !Integer.valueOf(amount(row)).equals(payment.total)
                    || !CURRENCY.equals(payment.currency) || !providerNumber(payment.transactionId)
                    || payment.successAt == null
                    || payment.successAt.toEpochMilli() < number(row, "created_at") - 1000
                    || payment.successAt.toEpochMilli() > clock.millis() + 300000) throw inconsistent();
            if (row.get("provider_txn") != null) {
                if (!payment.transactionId.equals(row.get("provider_txn"))
                        || payment.successAt.toEpochMilli() != number(row, "paid_at")) throw inconsistent();
                return null;
            }
            if (!is(row, PENDING)) throw inconsistent();
            long successAt = payment.successAt.toEpochMilli();
            Long latest = jdbc.queryForObject("SELECT MAX(period_until) FROM " + ORDER_TABLE
                            + " WHERE tenant_id=? AND store_id=? AND status IN " + PAID_STATES,
                    Long.class, tenant, store);
            long from = Math.max(successAt, latest == null ? successAt : latest);
            long until = from + Duration.ofDays(number(row, "period_days")).toMillis();
            try {
                jdbc.update("UPDATE " + ORDER_TABLE
                                + " SET status=?,provider_txn=?,paid_at=?,period_from=?,period_until=?,code_url=NULL WHERE id=?",
                        PAID, payment.transactionId, successAt, from, until, row.get("id"));
            } catch (DuplicateKeyException duplicateProof) {
                throw inconsistent();
            }
            return null;
        });
    }

    void handleRefundNotice(String trade, String refund, String merchant, String transaction) {
        Map<String, Object> row = byTrade(tradeNumber(trade));
        requireRefundScope(row, refund, merchant, transaction);
        if (is(row, REFUNDED) || is(row, REFUND_FAILED)) return;
        requireBoundProvider(row);
        try {
            queryVerifiedRefund(row);
        } catch (SaasPaymentProvider.Unconfirmed uncertain) {
            throw new ApiException(503, "SAAS_REFUND_RESULT_PENDING", "退款结果待核实");
        }
    }

    private void queryVerifiedRefund(Map<String, Object> row) {
        String refund = text(row, "refund_no");
        SaasPaymentProvider.Refund proof = requireProvider().queryRefund(refund);
        if (!refund.equals(proof.refundNo) || !text(row, "order_no").equals(proof.tradeNo)) throw inconsistent();
        applyRefund(proof);
    }

    void applyRefund(SaasPaymentProvider.Refund proof) {
        Map<String, Object> first = byTrade(tradeNumber(proof.tradeNo));
        transact(() -> {
            long tenant = number(first, "tenant_id");
            operableTenant(tenant);
            Map<String, Object> row = order(tenant, number(first, "store_id"), proof.tradeNo);
            requireRefundScope(row, proof.refundNo, proof.merchant, proof.transactionId);
            if (!CURRENCY.equals(proof.currency) || !Integer.valueOf(amount(row)).equals(proof.total)
                    || !Integer.valueOf(amount(row)).equals(proof.amount) || !providerNumber(proof.providerRefundNo)
                    || (row.get("provider_refund") != null && !proof.providerRefundNo.equals(row.get("provider_refund")))) {
                throw inconsistent();
            }
            if (is(row, REFUNDED) || is(row, REFUND_FAILED)) return null;
            if (!is(row, REFUNDING)) throw inconsistent();
            if ("SUCCESS".equals(proof.state)) {
                if (proof.successAt == null || proof.successAt.toEpochMilli() < number(row, "refund_approved_at") - 1000
                        || proof.successAt.toEpochMilli() > clock.millis() + 300000) throw inconsistent();
                recordRefund(row, REFUNDED, proof.providerRefundNo, proof.successAt.toEpochMilli());
            } else if ("CLOSED".equals(proof.state)) {
                recordRefund(row, REFUND_FAILED, proof.providerRefundNo, clock.millis());
            }
            return null;
        });
    }

    private void recordRefund(Map<String, Object> row, String status, String providerId, long at) {
        try {
            jdbc.update("UPDATE " + ORDER_TABLE + " SET status=?,provider_refund=?,refund_finished_at=? WHERE id=?",
                    status, providerId, at, row.get("id"));
        } catch (DuplicateKeyException duplicateProof) {
            throw inconsistent();
        }
    }

    private Dispatch schedule(int actor, long tenant, long store, String trade, boolean closing) {
        return transact(() -> {
            scope(actor, tenant, store, false);
            Map<String, Object> row = order(tenant, store, tradeNumber(trade));
            boolean payment = is(row, PENDING);
            if (closing && !payment && !is(row, CANCELED)) {
                throw conflict("SAAS_CHECKOUT_NOT_CLOSABLE", "已付款账单请通过退款申请处理");
            }
            long now = clock.millis();
            if ((!payment && (closing || !is(row, REFUNDING))) || !readyToDispatch(row, now)) {
                return new Dispatch(row, false);
            }
            requireBoundProvider(row);
            delayDispatch(row, now, payment ? PROVIDER_BACKOFF : REFUND_BACKOFF);
            return new Dispatch(row, true);
        });
    }

    private void closeLocally(long tenant, long store, String trade) {
        transact(() -> {
            operableTenant(tenant);
            Map<String, Object> row = order(tenant, store, trade);
            if (is(row, PENDING)) confirmClosed(row);
            return null;
        });
    }

    private void confirmClosed(Map<String, Object> row) {
        jdbc.update("UPDATE " + ORDER_TABLE + " SET status=?,closed_at=?,code_url=NULL WHERE id=?",
                CANCELED, clock.millis(), row.get("id"));
    }

    private Map<String, Object> refreshed(int actor, long tenant, long store, String trade) {
        return transact(() -> {
            scope(actor, tenant, store, false);
            return view(order(tenant, store, trade), true);
        });
    }

    private void scope(int actor, long tenant, long store, boolean active) {
        if (active) {
            access.requireActiveTenant(tenant);
            access.requireStore(actor, tenant, store, TenantAccess.Permission.BILLING);
        } else {
            operableTenant(tenant);
            access.requireOwner(actor, tenant, true);
            int count = jdbc.queryForObject("SELECT COUNT(*) FROM saas_store WHERE id=? AND tenant_id=? AND status<>'DELETED'",
                    Integer.class, store, tenant);
            if (count != 1) throw notFound();
        }
    }

    private void operableTenant(long tenant) {
        String status = access.lockTenant(tenant);
        if (!"ACTIVE".equals(status) && !"SUSPENDED".equals(status)) throw notFound();
    }

    private Map<String, Object> findPlan(String code, int revision, boolean lock) {
        Map<String, Object> row = one(jdbc.queryForList("SELECT * FROM saas_billing_plan WHERE plan_code=? AND revision=?"
                + (lock ? " FOR UPDATE" : ""), code, revision));
        if (row == null) throw new ApiException(404, "SAAS_PLAN_NOT_FOUND", "套餐版本不存在");
        return row;
    }

    private Map<String, Object> order(long tenant, long store, String trade) {
        Map<String, Object> row = one(jdbc.queryForList("SELECT * FROM " + ORDER_TABLE
                + " WHERE tenant_id=? AND store_id=? AND order_no=?", tenant, store, trade));
        if (row == null) throw notFound();
        return row;
    }

    private Map<String, Object> byTrade(String trade) {
        Map<String, Object> row = one(jdbc.queryForList("SELECT * FROM " + ORDER_TABLE + " WHERE order_no=?", trade));
        if (row == null) throw notFound();
        return row;
    }

    private void requireRefundScope(Map<String, Object> row, String refund, String merchant, String transaction) {
        if (refund == null || !refund.matches("AR[a-f0-9]{30}") || !refund.equals(row.get("refund_no"))
                || !text(row, "provider_mch").equals(merchant) || transaction == null
                || !transaction.equals(row.get("provider_txn"))) throw inconsistent();
    }

    private SaasPaymentProvider requireProvider() {
        SaasPaymentProvider configured = provider.get();
        if (configured == null) throw new ApiException(503, "SAAS_PAYMENT_NOT_CONFIGURED", "订阅支付暂不可用");
        return configured;
    }

    private void requireBoundProvider(Map<String, Object> row) {
        SaasPaymentProvider.Identity identity = requireProvider().identity();
        if (!identity.merchant.equals(row.get("provider_mch")) || !identity.app.equals(row.get("provider_app"))) {
            throw new ApiException(503, "SAAS_PAYMENT_BINDING_UNAVAILABLE", "原支付商户暂不可用");
        }
    }

    private void requireOperator(int actor) {
        if (actor <= 0 || !operators.contains(actor)) {
            throw new ApiException(403, "SAAS_BILLING_OPERATOR_REQUIRED", "需要订阅运营权限");
        }
    }

    private void delayDispatch(Map<String, Object> row, long now, long delay) {
        jdbc.update("UPDATE " + ORDER_TABLE + " SET next_provider_at=? WHERE id=?", now + delay, row.get("id"));
    }

    private static boolean readyToDispatch(Map<String, Object> row, long now) {
        return number(row, "next_provider_at") <= now;
    }

    private <T> T transact(Supplier<T> command) {
        return tx.execute(status -> command.get());
    }

    @Override
    public Set<String> collections() { return Collections.singleton("billing-orders"); }

    @Override
    public List<Map<String, Object>> export(long tenantId, String collection, long afterId, int limit) {
        if (!collections().contains(collection)) throw invalid("未知账单导出集合");
        return views(jdbc.queryForList("SELECT * FROM " + ORDER_TABLE + " WHERE tenant_id=? AND id>? ORDER BY id LIMIT ?",
                tenantId, afterId, limit), false);
    }

    @Override
    public void beforeDelete(long tenantId) {
        int unresolved = jdbc.queryForObject("SELECT COUNT(*) FROM " + ORDER_TABLE
                        + " WHERE tenant_id=? AND (status IN (?,?,?) OR (status IN " + PAID_STATES + " AND period_until>?))",
                Integer.class, tenantId, PENDING, REQUESTED, REFUNDING, clock.millis());
        if (unresolved > 0) throw conflict("SAAS_BILLING_BLOCKS_DELETE", "请先处理待支付、退款中或仍有效的订阅");
    }

    private List<Map<String, Object>> views(List<Map<String, Object>> rows, boolean checkoutLink) {
        return rows.stream().map(row -> view(row, checkoutLink)).collect(Collectors.toList());
    }

    private Map<String, Object> view(Map<String, Object> row, boolean checkoutLink) {
        Map<String, Object> result = planView(row);
        result.put("id", row.get("id"));
        result.put("revision", row.get("plan_revision"));
        result.put("tenantId", row.get("tenant_id"));
        result.put("storeId", row.get("store_id"));
        result.put("orderNo", row.get("order_no"));
        result.put("createdAt", time(number(row, "created_at")));
        result.put("paymentDeadline", time(number(row, "payment_deadline")));
        result.put("paidAt", nullableTime(row, "paid_at"));
        result.put("startsAt", nullableTime(row, "period_from"));
        result.put("expiresAt", nullableTime(row, "period_until"));
        result.put("refundRequestedAt", nullableTime(row, "refund_requested_at"));
        result.put("refundFinishedAt", nullableTime(row, "refund_finished_at"));
        result.put("refundRejectedAt", nullableTime(row, "refund_rejected_at"));
        result.put("refundRejectReason", row.get("refund_reject_reason"));
        result.put("refundNo", row.get("refund_no"));
        result.put("importUsed", row.get("import_used"));
        result.put("aiUsed", row.get("ai_used"));
        if (checkoutLink && is(row, PENDING) && clock.millis() < number(row, "payment_deadline")
                && canShowCheckout(number(row, "tenant_id"), number(row, "store_id"))) {
            result.put("codeUrl", row.get("code_url"));
        }
        return result;
    }

    private boolean canShowCheckout(long tenantId, long storeId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM saas_store s JOIN saas_tenant t ON t.id=s.tenant_id"
                        + " WHERE s.id=? AND s.tenant_id=? AND s.status='ACTIVE' AND t.status='ACTIVE'",
                Integer.class, storeId, tenantId) == 1;
    }

    private static Map<String, Object> planView(Map<String, Object> row) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("planCode", row.get("plan_code"));
        result.put("revision", row.get("revision"));
        result.put("name", row.get("plan_name"));
        result.put("amountFen", row.get("amount_fen"));
        result.put("currency", row.get("currency"));
        result.put("periodDays", row.get("period_days"));
        result.put("history", number(row, "history_enabled") == 1);
        result.put("importLimit", row.get("import_limit"));
        result.put("aiLimit", row.get("ai_limit"));
        result.put("outputTokenLimit", row.get("output_token_limit"));
        result.put("refundTerms", row.get("refund_terms"));
        result.put("status", row.get("status"));
        return result;
    }

    private static String nullableTime(Map<String, Object> row, String field) {
        return row.get(field) == null ? null : time(number(row, field));
    }
    private static Map<String, Object> one(List<Map<String, Object>> rows) { return rows.isEmpty() ? null : rows.get(0); }
    private static String text(Map<String, Object> row, String field) { return (String) row.get(field); }
    private static boolean is(Map<String, Object> row, String status) { return status.equals(row.get("status")); }
    private static int amount(Map<String, Object> row) { return Math.toIntExact(number(row, "amount_fen")); }
    private static boolean providerNumber(String value) { return value != null && value.matches("[0-9]{1,64}"); }
    private static String newNumber(String prefix) { return prefix + UUID.randomUUID().toString().replace("-", "").substring(2); }

    private static String tradeNumber(String value) {
        if (value == null || !value.matches("AS[a-f0-9]{30}")) throw invalid("订阅订单编号无效");
        return value;
    }

    private static String idempotencyKey(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{1,80}")) throw invalid("Idempotency-Key 无效");
        return value.toLowerCase(Locale.ROOT);
    }

    private static String planCode(String value) {
        if (value == null || !value.matches("[A-Z0-9_-]{1,48}")) throw invalid("套餐编码无效");
        return value;
    }

    private static void validatePage(long beforeId, int limit) {
        if (beforeId < 0 || limit <= 0 || limit > 100) throw invalid("分页参数无效");
    }

    private static int bounded(JsonNode input, String field, int min, int max) {
        JsonNode value = input.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < min || value.intValue() > max) {
            throw invalid(field + " 参数无效");
        }
        return value.intValue();
    }

    private static String requiredText(JsonNode input, String field, int max) {
        return validatedText(input.path(field).textValue(), field, max);
    }

    private static String validatedText(String value, String field, int max) {
        String val = value == null ? "" : value.trim();
        if (val.isEmpty() || val.length() > max || val.chars().anyMatch(Character::isISOControl)) {
            throw invalid(field + " 参数无效");
        }
        return val;
    }

    private static ApiException invalid(String message) { return new ApiException(400, "SAAS_BILLING_INPUT_INVALID", message); }
    private static ApiException notFound() { return new ApiException(404, "SAAS_BILLING_NOT_FOUND", "账单或门店不存在"); }
    private static ApiException conflict(String code, String msg) { return new ApiException(409, code, msg); }
    private static ApiException inconsistent() {
        return conflict("SAAS_PROVIDER_EVIDENCE_MISMATCH", "支付平台结果与订阅账单不一致");
    }

    private static final class Dispatch {
        final Map<String, Object> order;
        final boolean send;
        Dispatch(Map<String, Object> order, boolean send) { this.order = order; this.send = send; }
    }
}
