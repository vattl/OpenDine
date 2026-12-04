package com.lanf.saas.entitlement.service;

import lombok.Data;

@Data
public class EntitlementDecision {
    private boolean allowed;
    private String featureKey;
    private String planCode;
    private String subscriptionStatus;
    private String reasonCode;
    private String message;
    private Integer quotaLimit;
    private Integer usedCount;
    private Integer remainingCount;
    private String upgradePlanCode;

    public static EntitlementDecision allow(String featureKey, String planCode, String subscriptionStatus, String reasonCode) {
        EntitlementDecision d = new EntitlementDecision();
        d.setAllowed(true);
        d.setFeatureKey(featureKey);
        d.setPlanCode(planCode);
        d.setSubscriptionStatus(subscriptionStatus);
        d.setReasonCode(reasonCode);
        return d;
    }

    public static EntitlementDecision deny(
            String featureKey,
            String planCode,
            String subscriptionStatus,
            String reasonCode,
            String message,
            String upgradePlanCode) {
        EntitlementDecision d = new EntitlementDecision();
        d.setAllowed(false);
        d.setFeatureKey(featureKey);
        d.setPlanCode(planCode);
        d.setSubscriptionStatus(subscriptionStatus);
        d.setReasonCode(reasonCode);
        d.setMessage(message);
        d.setUpgradePlanCode(upgradePlanCode);
        return d;
    }
}
