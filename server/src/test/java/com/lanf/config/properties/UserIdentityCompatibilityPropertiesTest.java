package com.lanf.config.properties;

import org.junit.jupiter.api.Test;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserIdentityCompatibilityPropertiesTest {

    @Test
    void defaultConfigurationIsDisabled() {
        UserIdentityCompatibilityProperties props = new UserIdentityCompatibilityProperties();
        assertFalse(props.isCompatibilityEnabled());
        assertTrue(props.getCompatibilityDeadline().startsWith("2026-12-31"));
        assertFalse(props.isEffective());
    }

    @Test
    void disabledCompatibilityIsNotEffective() {
        UserIdentityCompatibilityProperties props = new UserIdentityCompatibilityProperties();
        props.setCompatibilityEnabled(false);
        assertFalse(props.isEffective());
    }

    @Test
    void expiredDeadlineIsNotEffective() {
        UserIdentityCompatibilityProperties props = new UserIdentityCompatibilityProperties();
        props.setCompatibilityDeadline("2020-01-01T00:00:00+08:00");
        assertFalse(props.isEffective());
    }

    @Test
    void futureDeadlineCannotRestoreCompatibility() {
        UserIdentityCompatibilityProperties props = new UserIdentityCompatibilityProperties();
        props.setCompatibilityEnabled(true);
        String future = ZonedDateTime.now().plusDays(10).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        props.setCompatibilityDeadline(future);
        assertFalse(props.isEffective());
    }
}
