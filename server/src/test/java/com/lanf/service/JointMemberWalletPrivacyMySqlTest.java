package com.lanf.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.R;
import com.lanf.entity.Order;
import com.lanf.entity.PaymentLedger;
import com.lanf.entity.User;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** R2 joint target: real public checkout precedes merge/refund; no manufactured payment provenance. */
public class JointMemberWalletPrivacyMySqlTest {
    @Test
    void originalIdentityAndSourceLiabilitySurviveMergedWalletRefund() throws Exception {
        try (JointMemberWalletPrivacyFixture f = new JointMemberWalletPrivacyFixture()) {
            User primary = f.user("joint-canonical", "100.00", "20.00");
            User original = f.user("joint-original", "50.00", "10.00");
            f.wallet(primary.getId(), 1, "100.00", "20.00");
            f.wallet(original.getId(), 2, "50.00", "10.00");
            Order order = f.order("WI124-JOINT", original.getOpenid());

            Map<String, Object> checkout = new LinkedHashMap<>();
            checkout.put("order_no", order.getOrder_no());
            checkout.put("payment_method", "balance");
            checkout.put("openid", original.getOpenid());
            checkout.put("request_id", "WI124-PAY-" + order.getId());
            R payment = f.cashier.checkout(1, checkout);
            assertEquals(0, payment.get("code"), "real public checkout must establish payment authority");

            f.merges.mergeUsers(primary.getId(), original.getId(), "wi124", "joint conservation");
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("refund_amount", 20.0);
            request.put("request_id", "WI124-REFUND-" + order.getId());
            R result = f.cashier.refundWalletComponent(order.getOrder_no(), request, 1);

            // Observe the entire real sequence before checking independent outcomes.
            List<Order> privateOrders = f.orders.selectList(new QueryWrapper<Order>()
                    .eq("openid", original.getOpenid()));
            Order persisted = f.orders.selectById(order.getId());
            User canonical = f.userMapper.selectById(primary.getId());
            List<PaymentLedger> projection = f.ledgers.listByOrder(1, order.getOrder_no());
            long signedFunds = projection.stream().mapToLong(PaymentLedger::getAmount_fen).sum();
            long negativeRefund = projection.stream()
                    .filter(x -> PaymentLedger.ENTRY_TYPE_REFUND.equals(x.getEntry_type()))
                    .mapToLong(PaymentLedger::getAmount_fen).sum();

            assertAll("JOINT_BUSINESS_CONSERVATION",
                    () -> assertEquals(0, result.get("code"), "refund must complete normally"),
                    () -> assertEquals(1, privateOrders.size(), "original owner retains private order history"),
                    () -> assertEquals(original.getOpenid(), persisted.getOpenid(), "merge transfers assets, not private history"),
                    () -> assertEquals(original.getOpenid(), persisted.getPay_openid(), "original payer is immutable"),
                    () -> assertEquals(new BigDecimal("180.00"), canonical.getBalance(), "canonical global balance restored"),
                    () -> assertEquals(new BigDecimal("50.00"), f.walletPrincipal(primary.getId(), 2), "refund restores original source-shop principal liability"),
                    () -> assertEquals(new BigDecimal("10.00"), f.walletGift(primary.getId(), 2), "original source-shop gift liability restored"),
                    () -> assertEquals(0L, signedFunds, "actual production ledger projection keeps signed refund"),
                    () -> assertEquals(-2000L, negativeRefund, "refund remains a negative financial fact"));
        }
    }
}
