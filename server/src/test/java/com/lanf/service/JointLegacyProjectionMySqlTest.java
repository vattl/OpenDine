package com.lanf.service;

import com.lanf.common.ApiException;
import com.lanf.entity.Order;
import com.lanf.entity.PaymentLedger;
import com.lanf.entity.R;
import com.lanf.entity.User;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;

/** Existing public APIs and real financial storage; zero projection simulates legacy missing data only. */
public class JointLegacyProjectionMySqlTest {
    @Test
    void zeroProjectionCannotEraseUnrefundedWalletMoney() throws Exception {
        try (JointMemberWalletPrivacyFixture f = new JointMemberWalletPrivacyFixture()) {
            User original = f.user("joint-original", "50.00", "10.00");
            f.wallet(original.getId(), 2, "50.00", "10.00");
            Order order = f.order("R5-LEG", original.getOpenid());
            Map<String,Object> checkout = new LinkedHashMap<>();
            checkout.put("order_no", order.getOrder_no());
            checkout.put("payment_method", "balance");
            checkout.put("openid", original.getOpenid());
            checkout.put("request_id", "R5-PAY-" + order.getId());
            assertEquals(0, f.cashier.checkout(1, checkout).get("code"), "real checkout positive control");
            Snapshot paid = snapshot(f, original, order);
            assertEquals(new BigDecimal("40.00"), paid.global, "real debit must persist");
            assertEquals(new BigDecimal("33.33"), paid.principal);
            assertEquals(new BigDecimal("6.67"), paid.gift);
            assertEquals(2000L, paid.payments.stream().mapToLong(PaymentLedger::getAmount_fen).sum());
            assertEquals(2, paid.payments.size());
            for (PaymentLedger p : paid.payments) assertNotNull(p.getId());
            assertEquals("success", paid.status);

            assertEquals(1, f.jdbc.update("UPDATE t_order SET balance_pay_principal=0, balance_pay_gift_wallet=0, pay_amount_balance=0, pay_amount_gift=0 WHERE id=?", order.getId()));
            Snapshot missing = snapshot(f, original, order);
            assertEquals(paid.fingerprint, missing.fingerprint, "fixture must preserve actual payment facts");
            assertEquals(paid.global, missing.global, "fixture must not refund or alter real debit");
            Map<String,Object> request = new LinkedHashMap<>();
            request.put("refund_amount", 20.0);
            request.put("request_id", "R5-REF-" + order.getId());
            Attempt refund = attempt(() -> f.cashier.refundWalletComponent(order.getOrder_no(), request, 1));
            Snapshot afterRefund = snapshot(f, original, order);
            Attempt reversal = attempt(() -> f.cashier.unCheckout(1, order.getOrder_no(), false, "R5 immutable funds control"));
            Snapshot afterReversal = snapshot(f, original, order);
            assertAll("JOINT_LEGACY_PROJECTION_TRUST",
                    () -> verifyOutcome("wallet refund", refund, missing, afterRefund, paid),
                    () -> verifyOutcome("uncheckout", reversal, afterRefund, afterReversal, paid));
        }
    }

    private static Attempt attempt(Supplier<R> call) {
        try { return new Attempt(call.get(), null); }
        catch (ApiException e) { return new Attempt(null, e); }
    }

    private static void verifyOutcome(String phase, Attempt result, Snapshot before, Snapshot after, Snapshot paid) {
        assertEquals(paid.fingerprint, after.fingerprint, phase + ": original immutable payments stay unchanged");
        if (result.error != null) {
            assertEquals(409, result.error.getHttpStatus(), phase + ": exact safe domain refusal only");
            assertEquals("WALLET_REFUND_PROVENANCE_REQUIRES_REVIEW", result.error.getErrorCode(), phase + ": exact review reason");
            assertTrue(result.error.getMessage() != null && !result.error.getMessage().trim().isEmpty(), phase + ": meaningful review reason");
            assertEquals(before.global, after.global);
            assertEquals(before.principal, after.principal);
            assertEquals(before.gift, after.gift);
            assertEquals(before.status, after.status, phase + ": refusal cannot clear paid status");
            assertEquals(before.allFingerprint, after.allFingerprint, phase + ": refusal cannot create reversals");
            return;
        }
        assertNotNull(result.response, phase + ": actual result required");
        assertEquals(0, result.response.get("code"), phase + ": generic errors are not safe review");
        assertEquals(new BigDecimal("60.00"), after.global, phase + ": success requires actual restored wallet money");
        assertEquals(new BigDecimal("50.00"), after.principal, phase + ": source principal must be restored");
        assertEquals(new BigDecimal("10.00"), after.gift, phase + ": source gift must be restored");
        long authoritativeRefund = 0;
        for (PaymentLedger p : paid.payments) {
            long linked = after.rows.stream().filter(x -> PaymentLedger.ENTRY_TYPE_REFUND.equals(x.getEntry_type())
                    && PaymentLedger.STATUS_SUCCEEDED.equals(x.getStatus()) && Objects.equals(p.getId(), x.getOriginal_ledger_id())
                    && Objects.equals(p.getChannel(), x.getChannel()) && Objects.equals(p.getOrder_no(), x.getOrder_no())
                    && Objects.equals(p.getShop_id(), x.getShop_id())).mapToLong(PaymentLedger::getAmount_fen).sum();
            assertEquals(-p.getAmount_fen().longValue(), linked, phase + ": generic REVERSAL is not a refund receipt");
            authoritativeRefund += linked;
        }
        assertEquals(-2000L, authoritativeRefund, phase + ": exact authoritative wallet refund required");
    }

    private static Snapshot snapshot(JointMemberWalletPrivacyFixture f, User u, Order o) {
        Snapshot s = new Snapshot();
        s.global = f.userMapper.selectById(u.getId()).getBalance();
        s.principal = f.walletPrincipal(u.getId(), 2); s.gift = f.walletGift(u.getId(), 2);
        s.status = f.orders.selectById(o.getId()).getTransac_status();
        s.rows = f.ledgers.listByOrder(1, o.getOrder_no());
        s.payments = new ArrayList<>();
        List<String> paymentFacts = new ArrayList<>(), allFacts = new ArrayList<>();
        for (PaymentLedger x : s.rows) {
            String fact = x.getId()+":"+x.getEntry_type()+":"+x.getAmount_fen()+":"+x.getChannel()+":"+x.getOriginal_ledger_id()+":"+x.getStatus()+":"+x.getRequest_id();
            allFacts.add(fact);
            if (PaymentLedger.ENTRY_TYPE_PAYMENT.equals(x.getEntry_type()) && x.getAmount_fen()>0) { s.payments.add(x); paymentFacts.add(fact); }
        }
        Collections.sort(paymentFacts); Collections.sort(allFacts);
        s.fingerprint = paymentFacts.toString(); s.allFingerprint = allFacts.toString();
        return s;
    }
    private static class Attempt { final R response; final ApiException error; Attempt(R r, ApiException e) { response=r; error=e; } }
    private static class Snapshot { BigDecimal global,principal,gift; String status,fingerprint,allFingerprint; List<PaymentLedger> rows,payments; }
}
