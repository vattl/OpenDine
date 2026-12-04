package com.lanf.saas;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Produces the public field projection without modifying stored report evidence. */
public final class SaasReadProjection {
    private static final Set<String> COST_FIELDS = new HashSet<>(Arrays.asList(
            "cost", "costFen", "costCoverage", "ordersWithKnownCost", "grossMargin", "grossMarginFen",
            "grossMarginChangeFen", "grossMarginPercent", "grossMarginChangePercent", "costs", "evidenceSha256"));

    private SaasReadProjection() { }

    public static Map<String, Object> withoutCosts(Map<String, Object> record) {
        return projectMap(record);
    }

    private static Map<String, Object> projectMap(Map<?, ?> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((key, value) -> {
            String field = String.valueOf(key);
            if (!COST_FIELDS.contains(field)) {
                result.put(field, projectValue(value));
            }
        });
        return result;
    }

    private static Object projectValue(Object value) {
        if (value instanceof Map) {
            return projectMap((Map<?, ?>) value);
        }
        if (value instanceof List) {
            return ((List<?>) value).stream().map(SaasReadProjection::projectValue).collect(Collectors.toList());
        }
        return value;
    }
}
