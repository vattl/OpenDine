package com.lanf.saas.billing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lanf.common.ApiException;
import com.lanf.saas.TenantAccess;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.lanf.saas.billing.SaasBillingEntitlements.AI;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SaasBillingServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private final MutableClock clock = new MutableClock();
    private SaasPaymentProvider provider;
    private SaasBillingService service;
    private SaasBillingEntitlements entitlements;
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;

    @BeforeEach
    void database() {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:saasbilling" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V096__saas_tenant_foundation.sql"),
                new ClassPathResource(SaasBillingMigrationTest.MIGRATION),
                new ClassPathResource("db/migration/V102__saas_custom_roles.sql")).execute(source);
        jdbc = new JdbcTemplate(source);
        jdbc.update("INSERT INTO saas_tenant(id,name,created_by_admin,registration_key) VALUES(1,'T1',11,'first'),(2,'T2',22,'second')");
        jdbc.update("INSERT INTO saas_member(tenant_id,admin_id,role_code) VALUES(1,11,'OWNER'),(2,22,'OWNER'),(1,12,'CASHIER')");
        jdbc.update("INSERT INTO saas_store(id,tenant_id,name) VALUES(1,1,'S1'),(2,2,'S2')");
        jdbc.update("INSERT INTO saas_store_grant(tenant_id,store_id,admin_id) VALUES(1,1,12)");
        provider = mock(SaasPaymentProvider.class);
        when(provider.identity()).thenReturn(merchant());
        when(provider.create(anyString(), anyInt(), any())).thenReturn("weixin://wxpay/bizpayurl?pr=billing-test");
        DataSourceTransactionManager transactions = new DataSourceTransactionManager(source);
        tx = new TransactionTemplate(transactions);
        entitlements = new SaasBillingEntitlements(jdbc, clock);
        service = new SaasBillingService(jdbc, new TenantAccess(jdbc), entitlements, transactions, provider,
                Collections.singleton(99), clock);
        service.publish(99, plan("AI", 1, 1900));
    }

    @Test
    void ordersRequireExplicitPlatformPlanAndOwnerAndSnapshotPrice() {
        assertEquals(403, assertThrows(ApiException.class, () -> service.publish(11, plan("AI", 2, 1))).getHttpStatus());
        assertEquals(404, assertThrows(ApiException.class, () -> service.checkout(22, 1, 1, "AI", 1, "x")).getHttpStatus());
        assertEquals(404, assertThrows(ApiException.class, () -> service.checkout(12, 1, 1, "AI", 1, "x")).getHttpStatus());
        assertEquals(400, assertThrows(ApiException.class,
                () -> service.publish(99, plan("BAD", 1, 2).put("amountFen", 2.9))).getHttpStatus());
        Map<String, Object> order = service.checkout(11, 1, 1, "AI", 1, "FIRST");
        service.publish(99, plan("AI", 2, 2000));
        service.retire(99, "AI", 1);
        assertEquals(order, service.checkout(11, 1, 1, "AI", 1, "first"));
        assertEquals(1900, order.get("amountFen"));
        assertEquals("CNY", order.get("currency"));
        assertEquals("SAAS_BILLING_REPLAY_CONFLICT", assertThrows(ApiException.class,
                () -> service.checkout(11, 1, 1, "AI", 2, "FIRST")).getErrorCode());
        assertEquals("SAAS_CHECKOUT_ALREADY_PENDING", assertThrows(ApiException.class,
                () -> service.checkout(11, 1, 1, "AI", 2, "new")).getErrorCode());
        assertEquals(Collections.emptyList(), service.orders(22, 2, 2, 0, 25));
        verify(provider, times(1)).create(anyString(), eq(1900), any());
    }

    @Test
    void paymentEvidenceMustMatchAndRenewalStartsAfterExistingPeriod() {
        String first = newOrder("first");
        assertThrows(ApiException.class,
                () -> service.applyPayment(payment(first, "101", 1899, merchant())));
        assertThrows(ApiException.class,
                () -> service.applyPayment(payment(first, "101", 1900, new SaasPaymentProvider.Identity("9999999999", "wx-test"))));
        assertEquals("FREE", service.entitlement(11, 1, 1).get("state"));
        SaasPaymentProvider.Payment accepted = payment(first, "101", 1900, merchant());
        service.applyPayment(accepted);
        service.applyPayment(accepted);
        assertThrows(ApiException.class, () -> service.applyPayment(payment(first, "102", 1900, merchant())));
        assertEquals("ACTIVE", service.entitlement(11, 1, 1).get("state"));
        SaasBillingEntitlements.Grant granted = tx.execute(status -> entitlements.reserve(1, 1, AI));
        assertEquals(1, granted.getRemaining());
        tx.execute(status -> entitlements.reserve(1, 1, AI));
        assertEquals("SAAS_QUOTA_EXHAUSTED",
                assertThrows(ApiException.class, () -> tx.execute(status -> entitlements.reserve(1, 1, AI))).getErrorCode());
        assertThrows(ApiException.class, () -> entitlements.requireFeature(2, 2, AI));

        service.publish(99, plan("OTHER", 1, 1900));
        assertEquals("SAAS_PLAN_SWITCH_AFTER_EXPIRY", assertThrows(ApiException.class,
                () -> service.checkout(11, 1, 1, "OTHER", 1, "switch")).getErrorCode());
        clock.advance(Duration.ofDays(5));
        String renewal = newOrder("renew");
        service.applyPayment(payment(renewal, "202", 1900, merchant()));
        assertEquals(first, entitlements.requireFeature(1, 1, AI).getOrderNo());
        clock.advance(Duration.ofDays(25));
        assertEquals(renewal, entitlements.requireFeature(1, 1, AI).getOrderNo());
        assertEquals(2, entitlements.requireFeature(1, 1, AI).getRemaining());
        clock.advance(Duration.ofDays(30));
        assertEquals("EXPIRED", service.entitlement(11, 1, 1).get("state"));
        assertEquals(true, service.entitlement(11, 1, 1).get("basicExport"));
    }

    @Test
    void pendingUnknownAndRefundLeaveEntitlementUntilVerifiedResult() {
        when(provider.create(anyString(), anyInt(), any())).thenThrow(new SaasPaymentProvider.Unconfirmed());
        Map<String, Object> waiting = service.checkout(11, 1, 1, "AI", 1, "timeout");
        String trade = (String) waiting.get("orderNo");
        assertEquals("PENDING_PAYMENT", waiting.get("status"));
        assertNull(waiting.get("codeUrl"));
        assertThrows(ApiException.class, () -> service.beforeDelete(1));
        clock.advance(Duration.ofSeconds(16));
        doThrow(new SaasPaymentProvider.Unconfirmed()).when(provider).close(trade);
        assertEquals("PENDING_PAYMENT", service.cancel(11, 1, 1, trade).get("status"));
        service.applyPayment(payment(trade, "401", 1900, merchant()));
        assertThrows(ApiException.class, () -> service.beforeDelete(1));
        jdbc.update("UPDATE saas_tenant SET status='SUSPENDED' WHERE id=1");
        assertThrows(ApiException.class, () -> service.checkout(11, 1, 1, "AI", 1, "new"));
        assertEquals("REFUND_REQUESTED", service.askRefund(11, 1, 1, trade).get("status"));
        assertThrows(ApiException.class, () -> service.approveRefund(11, 1, 1, trade));
        when(provider.initiateRefund(anyString(), anyString(), anyInt())).thenThrow(new SaasPaymentProvider.Unconfirmed());
        Map<String, Object> refund = service.approveRefund(99, 1, 1, trade);
        String refundNo = (String) refund.get("refundNo");
        assertEquals("REFUNDING", refund.get("status"));
        assertThrows(ApiException.class, () -> service.beforeDelete(1));
        assertEquals("REFUNDING", service.approveRefund(99, 1, 1, trade).get("status"));
        verify(provider, times(1)).initiateRefund("401", refundNo, 1900);
        jdbc.update("UPDATE saas_tenant SET status='ACTIVE' WHERE id=1");
        assertEquals("ACTIVE", service.entitlement(11, 1, 1).get("state"));
        assertThrows(ApiException.class, () -> service.applyRefund(refund(trade, refundNo, 1899)));
        assertEquals("ACTIVE", service.entitlement(11, 1, 1).get("state"));
        SaasPaymentProvider.Refund paid = refund(trade, refundNo, 1900);
        service.applyRefund(paid);
        service.applyRefund(paid);
        assertEquals("FREE", service.entitlement(11, 1, 1).get("state"));
        assertDoesNotThrow(() -> service.beforeDelete(1));
        assertEquals("REFUNDED", service.export(1, "billing-orders", 0, 10).get(0).get("status"));
        assertTrue(service.export(2, "billing-orders", 0, 10).isEmpty());
    }

    @Test
    void concurrentDistinctCheckoutKeysNeverDispatchTwoPayableOrders() throws Exception {
        CountDownLatch enteredProvider = new CountDownLatch(1);
        CountDownLatch finishProvider = new CountDownLatch(1);
        when(provider.create(anyString(), anyInt(), any())).thenAnswer(call -> {
            enteredProvider.countDown();
            assertTrue(finishProvider.await(5, TimeUnit.SECONDS));
            return "weixin://wxpay/bizpayurl?pr=one_charge";
        });
        java.util.concurrent.ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> first = pool.submit(() -> newOrder("first"));
            assertTrue(enteredProvider.await(5, TimeUnit.SECONDS));
            Callable<String> competing = () -> assertThrows(ApiException.class,
                    () -> newOrder("second")).getErrorCode();
            assertEquals("SAAS_CHECKOUT_ALREADY_PENDING", pool.submit(competing).get(5, TimeUnit.SECONDS));
            finishProvider.countDown();
            assertNotNull(first.get(5, TimeUnit.SECONDS));
        } finally {
            finishProvider.countDown();
            pool.shutdownNow();
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM saas_billing_order", Integer.class));
        verify(provider, times(1)).create(anyString(), anyInt(), any());
    }

    @Test
    void signedAbsentOrderCannotCloseBeforeDeadline() {
        String trade = newOrder("missing-order");
        when(provider.query(trade)).thenThrow(new SaasPaymentProvider.Unconfirmed(true));
        clock.advance(Duration.ofSeconds(16));
        assertEquals("PENDING_PAYMENT", service.reconcile(11, 1, 1, trade).get("status"));
        clock.advance(Duration.ofMinutes(15));
        assertEquals("CANCELED", service.reconcile(11, 1, 1, trade).get("status"));
        assertDoesNotThrow(() -> service.beforeDelete(1));
    }

    @Test
    void operatorRejectionPersistsOneReasonAndKeepsEntitlementWithoutProviderRefund() {
        String trade = newOrder("reject");
        service.applyPayment(payment(trade, "420", 1900, merchant()));
        service.askRefund(11, 1, 1, trade);
        assertEquals(403, assertThrows(ApiException.class,
                () -> service.rejectRefund(11, 1, 1, trade, "not eligible")).getHttpStatus());
        assertEquals(400, assertThrows(ApiException.class,
                () -> service.rejectRefund(99, 1, 1, trade, " ")).getHttpStatus());
        Map<String, Object> result = service.rejectRefund(99, 1, 1, trade, " Outside published terms ");
        assertEquals("REFUND_REJECTED", result.get("status"));
        assertEquals("Outside published terms", result.get("refundRejectReason"));
        assertEquals(clock.instant().toString(), result.get("refundRejectedAt"));
        assertEquals(99, jdbc.queryForObject("SELECT refund_rejected_by FROM saas_billing_order WHERE order_no=?", Integer.class, trade));
        clock.advance(Duration.ofSeconds(15));
        assertEquals(result, service.rejectRefund(99, 1, 1, trade, "Outside published terms"));
        assertThrows(ApiException.class, () -> service.rejectRefund(99, 1, 1, trade, "different reason"));
        assertThrows(ApiException.class, () -> service.approveRefund(99, 1, 1, trade));
        assertEquals("ACTIVE", service.entitlement(11, 1, 1).get("state"));
        verify(provider, never()).initiateRefund(anyString(), anyString(), anyInt());
        clock.advance(Duration.ofDays(30));
        assertDoesNotThrow(() -> service.beforeDelete(1));
    }

    private String newOrder(String key) {
        return (String) service.checkout(11, 1, 1, "AI", 1, key).get("orderNo");
    }

    private ObjectNode plan(String code, int revision, int amount) {
        return json.createObjectNode().put("planCode", code).put("revision", revision).put("name", "Test plan")
                .put("amountFen", amount).put("periodDays", 30).put("history", true).put("importLimit", 5)
                .put("aiLimit", 2).put("outputTokenLimit", 256).put("refundTerms", "Operator reviewed full refunds");
    }

    private SaasPaymentProvider.Payment payment(String trade, String providerNo, int amount, SaasPaymentProvider.Identity identity) {
        return new SaasPaymentProvider.Payment(identity, trade, providerNo, "SUCCESS", "NATIVE", amount, "CNY", clock.instant());
    }

    private SaasPaymentProvider.Refund refund(String order, String refund, int amount) {
        return new SaasPaymentProvider.Refund(merchant().merchant, order, "401", refund, "9000", "SUCCESS",
                1900, amount, "CNY", clock.instant());
    }

    private static SaasPaymentProvider.Identity merchant() {
        return new SaasPaymentProvider.Identity("1234567890", "wx-test");
    }

    private static final class MutableClock extends Clock {
        private Instant instant = Instant.parse("2026-11-21T12:00:00Z");
        void advance(Duration advance) { instant = instant.plus(advance); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }
}
