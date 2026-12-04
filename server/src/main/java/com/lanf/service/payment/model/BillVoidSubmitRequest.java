package com.lanf.service.payment.model;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 账单作废/全单退单提交请求 DTO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BillVoidSubmitRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 目标订单号 (必填) */
    @JsonAlias("order_no")
    private String orderNo;

    /** 订单乐观锁版本号 (可选，用于防并发修改) */
    @JsonAlias("order_version")
    private Integer orderVersion;

    /** 作废/退单原因 (必填) */
    private String reason;

    /** 菜品库存处理策略 (可选: RESTORE 回退库存 / NO_RESTORE 损耗不回退 / OUT_OF_STOCK 退单并估清) */
    @JsonAlias("stock_action")
    private String stockAction;

    /** 线下退款人工确认标记（若涉及现金/个人码退款，须明确确认已线下退款） */
    private Boolean offlineConfirmed;

    /** 审批令牌/校验码 (若触发风控审批) */
    @JsonAlias("approval_token")
    private String approvalToken;

    /** 兼容现场授权账号密码/PIN */
    @JsonAlias("auth_username")
    private String authUsername;

    @JsonAlias("auth_password")
    private String authPassword;

    @JsonAlias("auth_pin")
    private String authPin;

    /** 幂等防重键 (可选) */
    @JsonAlias("idempotency_key")
    private String idempotencyKey;

    public void setOfflineConfirmed(Boolean confirmation) {
        if (confirmation == null) return;
        if (offlineConfirmed != null && !offlineConfirmed.equals(confirmation)) {
            throw new IllegalArgumentException("线下退款确认字段不一致");
        }
        offlineConfirmed = confirmation;
    }

    @JsonSetter("offlineRefundConfirmed")
    private void readLegacyOfflineConfirmation(JsonNode confirmation) {
        if (confirmation == null || confirmation.isNull()) return;
        if (!confirmation.isBoolean()) {
            throw new IllegalArgumentException("线下退款确认必须为布尔值");
        }
        setOfflineConfirmed(confirmation.booleanValue());
    }
}
