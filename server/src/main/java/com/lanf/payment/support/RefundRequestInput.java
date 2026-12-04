package com.lanf.payment.support;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/** Shared external refund input contract; never reads client-supplied internal context. */
public final class RefundRequestInput {
    private RefundRequestInput() {}

    public static Map<String, Object> canonical(Map<String, Object> raw) {
        Map<String, Object> copy = new LinkedHashMap<>();
        if (raw != null) copy.putAll(raw);
        alias(copy, "orderNo", "order_no");
        alias(copy, "transaction_id", "transactionId");
        alias(copy, "idempotency_key", "idempotencyKey", "out_refund_no");
        Integer amount = null;
        for (String key : new String[]{"refundAmount", "refund_amount"}) {
            if (raw == null || !raw.containsKey(key)) continue;
            int fen = positiveAmountFen(raw.get(key));
            if (amount != null && amount != fen) throw new IllegalArgumentException("退款金额别名冲突");
            amount = fen;
        }
        copy.remove("refund_amount");
        if (amount != null) copy.put("refundAmount", BigDecimal.valueOf(amount, 2));
        return copy;
    }

    private static int positiveAmountFen(Object value) {
        if (value == null || value.toString().trim().isEmpty()) {
            throw new IllegalArgumentException("退款金额不能为空");
        }
        final int fen;
        try {
            fen = new BigDecimal(value.toString().trim()).movePointRight(2).intValueExact();
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("退款金额必须为合法精确分金额，且不得溢出");
        }
        if (fen <= 0) throw new IllegalArgumentException("退款金额必须大于0");
        return fen;
    }

    private static void alias(Map<String, Object> copy, String primary, String... others) {
        String selected = text(copy.get(primary));
        for (String other : others) {
            String value = text(copy.remove(other));
            if (value == null) continue;
            if (selected != null && !selected.equals(value)) {
                throw new IllegalArgumentException(primary.equals("idempotency_key") ? "退款幂等标识冲突" : "退款资源标识别名冲突");
            }
            selected = value;
        }
        if (selected == null) copy.remove(primary); else copy.put(primary, selected);
    }

    private static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }
}
