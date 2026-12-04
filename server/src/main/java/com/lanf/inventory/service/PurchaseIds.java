package com.lanf.inventory.service;

import com.lanf.common.ApiException;
import java.util.Map;

/** Purchase identifiers are positive decimal integers. Never narrow an unvalidated JSON number. */
public final class PurchaseIds {
    private PurchaseIds() {}

    public static long require(Map<String, Object> input, long maximum, String... names) {
        Long result = null;
        for (String name : names) {
            if (input == null || !input.containsKey(name)) continue;
            Object value = input.get(name);
            if (!(value instanceof String || value instanceof Integer || value instanceof Long
                    || value instanceof java.math.BigInteger || value instanceof Short || value instanceof Byte)) {
                throw invalid(name);
            }
            String text = value.toString().trim();
            if (!text.matches("[0-9]{1,19}")) throw invalid(name);
            long parsed;
            try {
                parsed = Long.parseLong(text);
            } catch (NumberFormatException overflow) {
                throw invalid(name);
            }
            if (parsed <= 0 || parsed > maximum || (result != null && result != parsed)) throw invalid(name);
            result = parsed;
        }
        if (result == null) throw invalid(names[0]);
        return result;
    }

    private static ApiException invalid(String field) {
        return new ApiException(400, InventoryService.CODE_VALIDATION, field + " must be a positive integer within range");
    }
}
