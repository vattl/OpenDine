package com.lanf.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;


/** Retired settings retained for binding old deployments; they cannot grant identity. */
@Deprecated
@Component
@ConfigurationProperties(prefix = "auth.c-user-identity")
public class UserIdentityCompatibilityProperties {


    /** Historical configured value only; does not enable authentication */
    private boolean compatibilityEnabled = false;

    /** Historical deadline retained for configuration binding only */
    private String compatibilityDeadline = "2026-12-31T23:59:59+08:00";

    /** Historical mode retained for configuration binding only */
    private String compatibilityMode = "legacy-openid";

    public boolean isCompatibilityEnabled() {
        return compatibilityEnabled;
    }

    public void setCompatibilityEnabled(boolean compatibilityEnabled) {
        this.compatibilityEnabled = compatibilityEnabled;
    }

    public String getCompatibilityDeadline() {
        return compatibilityDeadline;
    }

    public void setCompatibilityDeadline(String compatibilityDeadline) {
        this.compatibilityDeadline = compatibilityDeadline;
    }

    public String getCompatibilityMode() {
        return compatibilityMode;
    }

    public void setCompatibilityMode(String compatibilityMode) {
        this.compatibilityMode = compatibilityMode;
    }

    /** Legacy tokenless authentication is permanently retired, regardless of supplied settings. */
    public boolean isEffective() {
        return false;
    }
}
