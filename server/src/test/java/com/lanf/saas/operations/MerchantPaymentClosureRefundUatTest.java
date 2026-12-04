package com.lanf.saas.operations;

import com.lanf.access.service.ApprovalService;
import com.lanf.common.ApiException;
import com.lanf.entity.Order;
import com.lanf.entity.PaymentLedger;
import com.lanf.entity.R;
import com.lanf.payment.PaymentErrorCodes;
import com.lanf.payment.service.CashierWechatAdmission;
import com.lanf.payment.service.PaymentCapabilityService;
import com.lanf.payment.service.PaymentOnlineGuardService;
import com.lanf.payment.service.PaymentRefundLedger;
import com.lanf.payment.service.WechatRefundSettlementService;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import com.lanf.service.IOrderService;
import com.lanf.service.InviteService;
import com.lanf.service.PaymentLedgerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.lanf.saas.operations.OperationJson.fields;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * UAT-06 end-to-end verification:
 * Closing cashier online WeChat payment blocks new cashier WeChat admission & online guard,
 * while preserving historical order lookup, refund reservation, verified refund callback settlement,
 * ledger conservation, duplicate callback idempotency, and channel recovery.
 */
class MerchantPaymentClosureRefundUatTest {

    private static final int SHOP_ID = 3;
    private static final int ORDER_ID = 301;
    private static final String ORDER_NO = "ORD-UAT06-001";
    private static final String TX_ID = "WX-TX-UAT06-001";
    private static final String MCH_ID = "1900000109";
    private static final long MERCHANT_CONFIG_ID = 9L;
    private static final int MERCHANT_CONFIG_VERSION = 2;
    private static final long ORIGINAL_LEDGER_ID = 501L;

    private JdbcTemplate db;
    private TransactionTemplate tx;
    private CashierWechatAdmission admission;
    private PaymentCapabilityService capabilityService;
    private PaymentOnlineGuardService onlineGuardService;
    private MerchantCashierWechatClosure closure;
    private PaymentRefundLedger refundLedger;
    private PaymentLedgerService paymentLedgerService;
    private IOrderService orderService;
    private WechatRefundSettlementService refundSettlementService;
    private TenantContext owner;
    private Order historicalOrder;

    @BeforeEach
    void setup() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

        db.execute("CREATE TABLE t_shop(id INT PRIMARY KEY)");
        db.execute("CREATE TABLE t_payment_capability("
                + "id BIGINT PRIMARY KEY, shop_id INT UNIQUE, "
                + "cashier_pay_enabled INT, cashier_wechat_enabled INT, cashier_balance_enabled INT, "
                + "ai_cashier_revision BIGINT DEFAULT 1)");
        db.execute("CREATE TABLE t_wechat_micropay_attempt("
                + "id BIGINT PRIMARY KEY, shop_id INT, order_id BIGINT, order_no VARCHAR(64), "
                + "transaction_id VARCHAR(64), merchant_config_id BIGINT, merchant_config_version INT, "
                + "amount_fen INT, status VARCHAR(24))");
        db.execute("CREATE TABLE t_wechat_native_payment_attempt("
                + "id BIGINT PRIMARY KEY, shop_id INT, order_id BIGINT, order_no VARCHAR(64), "
                + "transaction_id VARCHAR(64), merchant_config_id BIGINT, merchant_config_version INT, "
                + "amount_fen INT, status VARCHAR(24))");
        db.execute("CREATE TABLE t_wechat_jsapi_payment_attempt("
                + "id BIGINT PRIMARY KEY, shop_id INT, order_id BIGINT, order_no VARCHAR(64), "
                + "transaction_id VARCHAR(64), merchant_config_id BIGINT, merchant_config_version INT, "
                + "amount_fen INT, status VARCHAR(24))");
        db.execute("CREATE TABLE t_order("
                + "id INT PRIMARY KEY, shop_id INT, order_no VARCHAR(64), transac_status VARCHAR(24), "
                + "payment_method VARCHAR(40), pay_amount_wechat DECIMAL(12,2), refund_amount DECIMAL(12,2), "
                + "remark VARCHAR(512))");
        db.execute("CREATE TABLE t_payment_ledger("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY, shop_id INT, order_id BIGINT, order_no VARCHAR(64), "
                + "entry_type VARCHAR(24), channel VARCHAR(24), amount_fen INT, status VARCHAR(24), "
                + "source VARCHAR(24), trust_level VARCHAR(24), mch_id VARCHAR(64), "
                + "provider_transaction_id VARCHAR(64), original_ledger_id BIGINT, request_id VARCHAR(128))");
        db.execute("CREATE TABLE t_provider_refund_budget("
                + "original_ledger_id BIGINT PRIMARY KEY, shop_id INT, order_id BIGINT, order_no VARCHAR(64), "
                + "total_fen INT, merchant_config_id BIGINT, merchant_config_version INT, "
                + "expected_transaction_id VARCHAR(64), expected_mch_id VARCHAR(64))");
        db.execute("CREATE TABLE t_payment_refund_request("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY, shop_id INT, order_no VARCHAR(64), "
                + "idempotency_key VARCHAR(64), out_refund_no VARCHAR(64) UNIQUE, "
                + "requested_fen INT, applied_fen INT DEFAULT 0, status VARCHAR(24) DEFAULT 'REQUESTED', "
                + "merchant_config_id BIGINT, merchant_config_version INT, "
                + "expected_transaction_id VARCHAR(64), expected_mch_id VARCHAR(64), "
                + "original_ledger_id BIGINT, total_fen INT, provider_refund_id VARCHAR(64), "
                + "authenticated_closed_at TIMESTAMP NULL, authenticated_not_found_at TIMESTAMP NULL, "
                + "last_queried_at TIMESTAMP NULL)");
        db.execute("CREATE TABLE t_payment_refund_guard("
                + "shop_id INT, idempotency_key VARCHAR(64), PRIMARY KEY(shop_id, idempotency_key))");

        db.update("INSERT INTO t_shop VALUES(?)", SHOP_ID);
        db.update("INSERT INTO t_payment_capability VALUES(1, ?, 1, 1, 1, 1)", SHOP_ID);
        db.update("INSERT INTO t_order VALUES(?, ?, ?, 'settled', '微信支付', 100.00, 0.00, '')",
                ORDER_ID, SHOP_ID, ORDER_NO);
        db.update("INSERT INTO t_wechat_micropay_attempt VALUES(101, ?, ?, ?, ?, ?, ?, 10000, 'SUCCESS')",
                SHOP_ID, (long) ORDER_ID, ORDER_NO, TX_ID, MERCHANT_CONFIG_ID, MERCHANT_CONFIG_VERSION);
        db.update("INSERT INTO t_payment_ledger(id, shop_id, order_id, order_no, entry_type, channel, amount_fen, status, source, trust_level, mch_id, provider_transaction_id, original_ledger_id, request_id) "
                        + "VALUES(?, ?, ?, ?, 'PAYMENT', 'WECHAT', 10000, 'SUCCEEDED', 'NATIVE', 'TRUST_HIGH', ?, ?, NULL, 'PAY-UAT06-001')",
                ORIGINAL_LEDGER_ID, SHOP_ID, (long) ORDER_ID, ORDER_NO, MCH_ID, TX_ID);

        historicalOrder = new Order();
        historicalOrder.setId(ORDER_ID);
        historicalOrder.setShop_id(SHOP_ID);
        historicalOrder.setOrder_no(ORDER_NO);
        historicalOrder.setTransac_status("settled");
        historicalOrder.setPayment_method("微信支付");
        historicalOrder.setPay_amount_wechat(100.00);
        historicalOrder.setRefund_amount(0.00);
        historicalOrder.setRemark("");

        owner = MerchantProposalDatabaseTest.scope(1, 2, SHOP_ID);
        admission = new CashierWechatAdmission(db);

        capabilityService = mock(PaymentCapabilityService.class);
        when(capabilityService.resolve(SHOP_ID)).thenAnswer(inv -> {
            Map<String, Object> row = db.queryForMap(
                    "SELECT cashier_pay_enabled, cashier_wechat_enabled, cashier_balance_enabled "
                            + "FROM t_payment_capability WHERE shop_id=?", SHOP_ID);
            PaymentCapabilityService.ResolvedCapability cap = new PaymentCapabilityService.ResolvedCapability();
            cap.cashierPayEnabled = ((Number) row.get("cashier_pay_enabled")).intValue() == 1;
            cap.cashierWechatEnabledConfigured = ((Number) row.get("cashier_wechat_enabled")).intValue() == 1;
            cap.wechatMerchantReady = true;
            cap.cashierWechatEnabled = cap.wechatMerchantReady && cap.cashierWechatEnabledConfigured;
            return cap;
        });
        when(capabilityService.getDisabledMessage(SHOP_ID)).thenReturn("门店已停用收银微信支付");
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = inv.getArgument(1, Map.class);
            @SuppressWarnings("unchecked")
            Map<String, Object> clients = (Map<String, Object>) payload.get("clients");
            @SuppressWarnings("unchecked")
            Map<String, Object> cashier = (Map<String, Object>) clients.get("cashier");
            @SuppressWarnings("unchecked")
            Map<String, Object> states = (Map<String, Object>) cashier.get("channelStates");
            @SuppressWarnings("unchecked")
            Map<String, Object> wechat = (Map<String, Object>) states.get("wechat");
            boolean enabled = Boolean.TRUE.equals(wechat.get("enabled"));
            db.update("UPDATE t_payment_capability SET cashier_wechat_enabled=?, ai_cashier_revision=ai_cashier_revision+1 WHERE shop_id=?",
                    enabled ? 1 : 0, SHOP_ID);
            return null;
        }).when(capabilityService).upsert(eq(SHOP_ID), any());

        onlineGuardService = new PaymentOnlineGuardService();
        ReflectionTestUtils.setField(onlineGuardService, "capabilityService", capabilityService);

        IAdminShopAccessService grants = mock(IAdminShopAccessService.class);
        when(grants.listAccessibleShopIds(anyInt())).thenReturn(Collections.singleton(SHOP_ID));
        IAdminPermissionService permissions = mock(IAdminPermissionService.class);
        TenantContextResolver tenants = mock(TenantContextResolver.class);
        closure = new MerchantCashierWechatClosure(
                db, admission, capabilityService, mock(ApprovalService.class), grants, permissions, tenants);

        refundLedger = new PaymentRefundLedger(new JdbcTemplate(ds) {
            @Override
            public int update(String sql, Object... args) {
                if (sql != null && sql.startsWith("DELETE g FROM t_payment_refund_guard g")) {
                    return super.update(
                            "DELETE FROM t_payment_refund_guard WHERE EXISTS ("
                                    + "SELECT 1 FROM t_payment_refund_request r "
                                    + "WHERE r.shop_id = t_payment_refund_guard.shop_id "
                                    + "AND r.idempotency_key = t_payment_refund_guard.idempotency_key "
                                    + "AND r.out_refund_no = ?)",
                            args);
                }
                return super.update(sql, args);
            }
        });

        orderService = mock(IOrderService.class);
        when(orderService.getOne(any())).thenAnswer(inv -> historicalOrder);
        when(orderService.updateById(any(Order.class))).thenAnswer(inv -> {
            Order updated = inv.getArgument(0);
            db.update("UPDATE t_order SET pay_amount_wechat=?, refund_amount=?, remark=? WHERE id=?",
                    updated.getPay_amount_wechat(), updated.getRefund_amount(), updated.getRemark(), updated.getId());
            return true;
        });

        paymentLedgerService = mock(PaymentLedgerService.class);
        when(paymentLedgerService.listByOrder(SHOP_ID, ORDER_NO)).thenAnswer(inv ->
                db.query("SELECT id, shop_id, order_id, order_no, entry_type, channel, amount_fen, status, original_ledger_id, provider_transaction_id, request_id "
                                + "FROM t_payment_ledger WHERE shop_id=? AND order_no=? ORDER BY id",
                        (rs, n) -> PaymentLedger.builder()
                                .id(rs.getLong("id"))
                                .shop_id(rs.getInt("shop_id"))
                                .order_id(rs.getLong("order_id"))
                                .order_no(rs.getString("order_no"))
                                .entry_type(rs.getString("entry_type"))
                                .channel(rs.getString("channel"))
                                .amount_fen(rs.getInt("amount_fen"))
                                .status(rs.getString("status"))
                                .original_ledger_id(rs.getObject("original_ledger_id") == null ? null : rs.getLong("original_ledger_id"))
                                .provider_transaction_id(rs.getString("provider_transaction_id"))
                                .request_id(rs.getString("request_id"))
                                .build(),
                        SHOP_ID, ORDER_NO));
        when(paymentLedgerService.recordRefund(any(Order.class), eq(PaymentLedger.CHANNEL_WECHAT), anyInt(),
                any(), anyString(), any(), any(), anyString())).thenAnswer(inv -> {
            Order ord = inv.getArgument(0);
            int refundFen = inv.getArgument(2);
            String requestId = inv.getArgument(4);
            Long origId = inv.getArgument(6);
            String outRefundNo = inv.getArgument(7);
            db.update("INSERT INTO t_payment_ledger(shop_id, order_id, order_no, entry_type, channel, amount_fen, status, source, trust_level, mch_id, provider_transaction_id, original_ledger_id, request_id) "
                            + "VALUES(?, ?, ?, 'REFUND', 'WECHAT', ?, 'SUCCEEDED', 'NATIVE', 'TRUST_HIGH', ?, ?, ?, ?)",
                    ord.getShop_id(), ord.getId().longValue(), ord.getOrder_no(),
                    -refundFen, MCH_ID, outRefundNo, origId, requestId);
            return null;
        });

        refundSettlementService = new WechatRefundSettlementService(orderService, refundLedger, mock(InviteService.class));
        ReflectionTestUtils.setField(refundSettlementService, "paymentLedgerService", paymentLedgerService);
    }

    @Test
    void closingCashierWechatBlocksNewPaymentButPreservesHistoricalQueryRefundCallbackAndRecovery() {
        Map<String, Object> closeArgs = fields("terminal", "CASHIER", "channel", "WECHAT", "enabled", false);

        // 1. Pre-closure sanity: new cashier WeChat payment is allowed.
        assertNull(onlineGuardService.checkCashierWechatPay(SHOP_ID));

        // 2. Owner closes cashier online WeChat channel via MerchantCashierWechatClosure.
        Map<String, Object> outcome = tx.execute(status -> {
            closure.validate(owner, closeArgs);
            return closure.execute(owner, "prop-uat06-1", closeArgs);
        });
        assertNotNull(outcome);
        assertEquals(Boolean.FALSE, outcome.get("enabled"));
        assertEquals("BALANCE", outcome.get("alternativeChannel"));
        assertEquals(0, db.queryForObject("SELECT cashier_wechat_enabled FROM t_payment_capability WHERE shop_id=?", Integer.class, SHOP_ID));

        // 3. New cashier WeChat admission & online guard are blocked immediately.
        ApiException admissionBlocked = assertThrows(ApiException.class,
                () -> tx.execute(status -> {
                    admission.reserve(SHOP_ID, () -> {
                        throw new AssertionError("should not reach new WeChat payment execution");
                    });
                    return null;
                }));
        assertEquals(409, admissionBlocked.getHttpStatus());

        R guardResult = onlineGuardService.checkCashierWechatPay(SHOP_ID);
        assertNotNull(guardResult);
        assertEquals(PaymentErrorCodes.CHANNEL_DISABLED, guardResult.get("code"));

        // 4. Historical WeChat order and original payment ledger remain readable.
        PaymentRefundLedger.OriginalPayment original = refundLedger.originalPayment(SHOP_ID, ORDER_NO, TX_ID);
        assertEquals(ORIGINAL_LEDGER_ID, original.id);
        assertEquals(10000, original.totalFen);
        assertEquals(MCH_ID, original.mchId);

        // 5. Partial refund reservation & verified callback succeed after closure.
        String outRefundNo = "RF-UAT06-001";
        PaymentRefundLedger.Entry reserved = refundLedger.reserve(
                SHOP_ID, ORDER_NO, "idem-uat06-001", outRefundNo, 4000,
                MERCHANT_CONFIG_ID, MERCHANT_CONFIG_VERSION, TX_ID, MCH_ID);
        assertEquals("REQUESTED", reserved.status);
        assertEquals(4000, reserved.requestedFen);

        Map<String, Object> verifiedNotify = new HashMap<>();
        verifiedNotify.put("out_refund_no", outRefundNo);
        verifiedNotify.put("refund_id", "WX-RF-UAT06-001");
        verifiedNotify.put("transaction_id", TX_ID);
        verifiedNotify.put("mchid", MCH_ID);
        verifiedNotify.put("status", "SUCCESS");
        Map<String, Object> amount = new HashMap<>();
        amount.put("currency", "CNY");
        amount.put("refund", 4000);
        amount.put("total", 10000);
        verifiedNotify.put("amount", amount);

        boolean settled = Boolean.TRUE.equals(tx.execute(status -> refundSettlementService.settleNotification(verifiedNotify)));
        assertTrue(settled);

        // Verify order projection, refund request state, and immutable payment ledger.
        assertEquals(40.00, historicalOrder.getRefund_amount(), 0.001);
        assertEquals(60.00, historicalOrder.getPay_amount_wechat(), 0.001);
        assertEquals(40.00, db.queryForObject("SELECT refund_amount FROM t_order WHERE id=?", Double.class, ORDER_ID), 0.001);
        assertEquals(60.00, db.queryForObject("SELECT pay_amount_wechat FROM t_order WHERE id=?", Double.class, ORDER_ID), 0.001);

        PaymentRefundLedger.Entry afterSettle = refundLedger.findByOutRefundNo(outRefundNo);
        assertNotNull(afterSettle);
        assertTrue(afterSettle.isSuccessful());
        assertEquals(4000, afterSettle.appliedFen);

        List<PaymentLedger> ledgerRows = paymentLedgerService.listByOrder(SHOP_ID, ORDER_NO);
        assertEquals(2, ledgerRows.size());
        assertEquals(PaymentLedger.ENTRY_TYPE_PAYMENT, ledgerRows.get(0).getEntry_type());
        assertEquals(10000, ledgerRows.get(0).getAmount_fen());
        assertEquals(PaymentLedger.ENTRY_TYPE_REFUND, ledgerRows.get(1).getEntry_type());
        assertEquals(-4000, ledgerRows.get(1).getAmount_fen());
        assertEquals(ORIGINAL_LEDGER_ID, ledgerRows.get(1).getOriginal_ledger_id());
        assertEquals(outRefundNo, ledgerRows.get(1).getProvider_transaction_id());

        // 6. Duplicate verified callback is strictly idempotent.
        boolean replayed = Boolean.TRUE.equals(tx.execute(status -> refundSettlementService.settleNotification(verifiedNotify)));
        assertFalse(replayed);
        assertEquals(2, paymentLedgerService.listByOrder(SHOP_ID, ORDER_NO).size());
        assertEquals(40.00, historicalOrder.getRefund_amount(), 0.001);
        assertEquals(60.00, historicalOrder.getPay_amount_wechat(), 0.001);

        // 7. Channel recovery restores new cashier WeChat admission without disturbing historical ledgers.
        capabilityService.upsert(SHOP_ID, fields("clients", fields("cashier", fields("channelStates", fields("wechat", fields("enabled", true))))));
        assertNull(onlineGuardService.checkCashierWechatPay(SHOP_ID));
        boolean[] admitted = {false};
        tx.execute(status -> {
            admission.reserve(SHOP_ID, () -> admitted[0] = true);
            return null;
        });
        assertTrue(admitted[0]);
        assertEquals(2, paymentLedgerService.listByOrder(SHOP_ID, ORDER_NO).size());
        assertEquals(6000, refundLedger.verifiedRemainingForUncheckout(SHOP_ID, ORDER_NO, TX_ID));
    }
}
