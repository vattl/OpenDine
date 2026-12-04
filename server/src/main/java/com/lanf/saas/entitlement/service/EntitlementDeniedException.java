package com.lanf.saas.entitlement.service;

public class EntitlementDeniedException extends RuntimeException {
    private final EntitlementDecision decision;

    public EntitlementDeniedException(EntitlementDecision decision) {
        super(decision != null && decision.getMessage() != null ? decision.getMessage() : "当前订阅套餐不支持该功能");
        this.decision = decision;
    }

    public EntitlementDecision getDecision() {
        return decision;
    }
}
