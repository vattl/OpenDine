package com.lanf.saas.billing;

import java.time.Instant;

/** Only the independently configured SaaS payment channel can produce financial evidence here. */
interface SaasPaymentProvider {
    Identity identity();
    String create(String tradeNo, int amountFen, Instant deadline);
    Payment query(String tradeNo);
    void close(String tradeNo);
    Refund initiateRefund(String transactionId, String refundNo, int amountFen);
    Refund queryRefund(String refundNo);

    final class Identity {
        final String merchant;
        final String app;
        Identity(String merchant, String app) {
            this.merchant = merchant;
            this.app = app;
        }
    }

    final class Payment {
        final Identity identity;
        final String tradeNo;
        final String transactionId;
        final String state;
        final String tradeType;
        final Integer total;
        final String currency;
        final Instant successAt;

        Payment(Identity identity, String tradeNo, String transactionId, String state,
                String tradeType, Integer total, String currency, Instant successAt) {
            this.identity = identity;
            this.tradeNo = tradeNo;
            this.transactionId = transactionId;
            this.state = state;
            this.tradeType = tradeType;
            this.total = total;
            this.currency = currency;
            this.successAt = successAt;
        }
    }

    final class Refund {
        final String merchant;
        final String tradeNo;
        final String transactionId;
        final String refundNo;
        final String providerRefundNo;
        final String state;
        final Integer total;
        final Integer amount;
        final String currency;
        final Instant successAt;

        Refund(String merchant, String tradeNo, String transactionId, String refundNo, String providerRefundNo,
               String state, Integer total, Integer amount, String currency, Instant successAt) {
            this.merchant = merchant;
            this.tradeNo = tradeNo;
            this.transactionId = transactionId;
            this.refundNo = refundNo;
            this.providerRefundNo = providerRefundNo;
            this.state = state;
            this.total = total;
            this.amount = amount;
            this.currency = currency;
            this.successAt = successAt;
        }
    }

    final class Unconfirmed extends RuntimeException {
        final boolean tradeAbsent;
        Unconfirmed() { this(false); }
        Unconfirmed(boolean tradeAbsent) { this.tradeAbsent = tradeAbsent; }
    }
}
