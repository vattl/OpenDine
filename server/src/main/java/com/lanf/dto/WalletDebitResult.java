package com.lanf.dto;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Objects;

public class WalletDebitResult implements Serializable {
    private static final long serialVersionUID = 1L;

    private final Integer userId;
    private final BigDecimal principalAmount;
    private final BigDecimal giftAmount;
    private final BigDecimal totalAmount;

    public WalletDebitResult(Integer userId, BigDecimal principalAmount, BigDecimal giftAmount) {
        this.userId = Objects.requireNonNull(userId, "userId is required");
        this.principalAmount = Objects.requireNonNull(principalAmount, "principalAmount is required");
        this.giftAmount = Objects.requireNonNull(giftAmount, "giftAmount is required");
        this.totalAmount = this.principalAmount.add(this.giftAmount);
    }

    public Integer getUserId() {
        return userId;
    }

    public BigDecimal getPrincipalAmount() {
        return principalAmount;
    }

    public BigDecimal getGiftAmount() {
        return giftAmount;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }
}
