package com.lanf.saas.operations.domains;

import com.lanf.saas.tenant.service.TenantContext;
import java.math.BigDecimal;
import java.util.Map;

final class OperationArguments {
    private OperationArguments() {}

    static int shop(TenantContext context) {
        Integer id = context.getLegacyShopId();
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("该操作需要绑定本店 POS");
        }
        return id;
    }

    static long integer(Map<String, Object> values, String key, long min, long max) {
        Object value = values.get(key);
        if (!(value instanceof Number)) throw new IllegalArgumentException("缺少整数参数 " + key);
        try {
            long n = new BigDecimal(value.toString()).longValueExact();
            if (n >= min && n <= max) return n;
        } catch (NumberFormatException | ArithmeticException ignored) {
            // Fractional and out-of-range amounts cannot be used for financial or stock writes.
        }
        throw new IllegalArgumentException("整数参数超出允许范围 " + key);
    }

    static String text(Map<String, Object> values, String key, int limit) {
        Object raw = values.get(key);
        if (raw instanceof String) {
            String value = ((String) raw).trim();
            if (!value.isEmpty() && value.length() <= limit) return value;
        }
        throw new IllegalArgumentException("文字参数缺失或过长 " + key);
    }
}
