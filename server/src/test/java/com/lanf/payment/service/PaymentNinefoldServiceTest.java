package com.lanf.payment.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.Date;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentNinefoldServiceTest {

    @Test
    void publicClockUsesTheSameInstantForBothRepresentations() {
        PaymentNinefoldService.ResolvedNinefold rules = new PaymentNinefoldService.ResolvedNinefold();
        rules.windowStart = LocalTime.of(21, 0);
        rules.windowEnd = LocalTime.MIDNIGHT;
        rules.zone = ZoneId.of("Asia/Shanghai");
        rules.eligibleDiningTypes = Collections.singletonList("堂食");

        Map<String, Object> view = rules.toPublicMap();

        assertTrue(view.get("serverTime") instanceof String);
        assertEquals(Instant.parse((String) view.get("serverTime")).toEpochMilli(), view.get("serverTimestamp"));
    }

    @Test
    void resolvedQualifiesRequiresEnabled() {
        PaymentNinefoldService.ResolvedNinefold r = new PaymentNinefoldService.ResolvedNinefold();
        r.enabled = false;
        r.payRate = 0.9;
        r.minBaseYuan = 60d;
        r.windowStart = java.time.LocalTime.MIDNIGHT;
        r.windowEnd = java.time.LocalTime.of(23, 59, 59);
        r.zone = java.time.ZoneId.of("Asia/Shanghai");
        r.eligibleDiningTypes = Collections.singletonList("堂食");

        assertFalse(r.qualifiesForNineFold(false, new Date(), 100d, "堂食"));

        r.enabled = true;
        assertTrue(r.qualifiesForNineFold(false, new Date(), 100d, "堂食"));
        assertFalse(r.qualifiesForNineFold(false, new Date(), 100d, "外卖"));
    }
}
