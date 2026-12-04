package com.lanf.saas.analytics;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.entity.PaymentLedger;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Cash-equivalent native receipts through a fixed POS close watermark, shared by both analytics APIs. */
public final class ClosedPosReceipts {
    private static final int MAX_LEDGER_ROWS_PER_DAY = 10_000;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> MONEY_CHANNELS = new HashSet<>(Arrays.asList(PaymentLedger.CHANNEL_CASH,
            PaymentLedger.CHANNEL_WECHAT, PaymentLedger.CHANNEL_WECHAT_QR, PaymentLedger.CHANNEL_ALIPAY,
            PaymentLedger.CHANNEL_ALIPAY_QR, PaymentLedger.CHANNEL_BALANCE_PRINCIPAL));

    private ClosedPosReceipts() {}

    public static final class Amounts {
        public final long paid;
        public final long refunded;

        private Amounts(long paid, long refunded) {
            this.paid = paid;
            this.refunded = refunded;
        }
    }

    public static Amounts read(JdbcTemplate jdbc, int legacyShopId, long cutoff, LocalDateTime start,
                               LocalDateTime end, String bridge) {
        List<LedgerTender> tenders = jdbc.query("SELECT p.entry_type,p.channel,p.amount_fen,p.source,p.trust_level,"
                        + "o.id AS linked_order_id FROM t_payment_ledger p LEFT JOIN t_order o"
                        + " ON o.id = p.order_id AND o.shop_id = p.shop_id AND o.order_no = p.order_no"
                        + " AND (o.is_test = 0 OR o.is_test IS NULL)"
                        + " WHERE p.shop_id = ? AND p.status = 'SUCCEEDED' AND p.id <= ?"
                        + " AND p.occurred_at >= ? AND p.occurred_at < ? AND (p.is_test = 0 OR p.is_test IS NULL)"
                        + " ORDER BY p.id LIMIT ?",
                (row, index) -> new LedgerTender(row.getString("entry_type"), row.getString("channel"),
                        row.getLong("amount_fen"), row.getString("source"), row.getString("trust_level"),
                        row.getObject("linked_order_id", Long.class) != null),
                legacyShopId, cutoff, start, end, MAX_LEDGER_ROWS_PER_DAY + 1);
        if (tenders.size() > MAX_LEDGER_ROWS_PER_DAY) {
            throw new ApiException(409, "SAAS_POS_DAY_TOO_LARGE", "该营业日流水超出本次导入上限");
        }
        long paid = 0;
        long refunded = 0;
        for (LedgerTender tender : tenders) {
            String channel = tender.channel.trim().toUpperCase(Locale.ROOT);
            if (tender.amount == 0 || PaymentLedger.CHANNEL_GIFT.equals(channel)) {
                continue;
            }
            if (!MONEY_CHANNELS.contains(channel) || !tender.linkedOrder
                    || !PaymentLedger.SOURCE_NATIVE.equals(tender.source)
                    || !PaymentLedger.TRUST_HIGH.equals(tender.trust)) {
                throw incompleteEvidence();
            }
            if (PaymentLedger.ENTRY_TYPE_PAYMENT.equals(tender.type) && tender.amount > 0) {
                paid += tender.amount;
            } else if ((PaymentLedger.ENTRY_TYPE_REFUND.equals(tender.type)
                    || PaymentLedger.ENTRY_TYPE_REVERSAL.equals(tender.type)) && tender.amount < 0) {
                refunded -= tender.amount;
            } else {
                throw incompleteEvidence();
            }
        }
        verifyRecordedBridge(bridge, paid - refunded);
        return new Amounts(paid, refunded);
    }

    private static void verifyRecordedBridge(String recorded, long knownNet) {
        if (recorded == null || recorded.trim().isEmpty()) {
            return;
        }
        try {
            JsonNode bridge = JSON.readTree(recorded);
            if (bridge == null || !"OBSERVED".equals(bridge.path("status").asText())) {
                throw incompleteEvidence();
            }
            JsonNode external = bridge.path("external_tender_net_fen");
            JsonNode principal = bridge.path("wallet_principal_tender_fen");
            if (!external.isIntegralNumber() || !external.canConvertToLong()
                    || !principal.isIntegralNumber() || !principal.canConvertToLong()
                    || Math.addExact(external.longValue(), principal.longValue()) != knownNet) {
                throw incompleteEvidence();
            }
        } catch (JsonProcessingException | ArithmeticException e) {
            throw incompleteEvidence();
        }
    }

    private static ApiException incompleteEvidence() {
        return new ApiException(409, "SAAS_POS_EVIDENCE_INCOMPLETE", "关账快照与可核对的实收退款流水不完整");
    }

    private static final class LedgerTender {
        final String type;
        final String channel;
        final long amount;
        final String source;
        final String trust;
        final boolean linkedOrder;

        LedgerTender(String type, String channel, long amount, String source, String trust, boolean linkedOrder) {
            this.type = type;
            this.channel = channel;
            this.amount = amount;
            this.source = source;
            this.trust = trust;
            this.linkedOrder = linkedOrder;
        }
    }

}
