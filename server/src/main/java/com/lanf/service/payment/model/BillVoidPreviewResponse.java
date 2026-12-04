package com.lanf.service.payment.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * 账单作废预检查与预览响应 DTO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BillVoidPreviewResponse implements Serializable {

    private static final long serialVersionUID = 1L;

    private String orderNo;
    private Integer orderId;
    private Integer shopId;
    private Integer orderVersion;
    private String tableNumber;
    private String transacStatus;

    /** 原单成功实收总额(元) */
    private Double originalPaidAmount;
    /** 原单已退款总额(元) */
    private Double alreadyRefundedAmount;
    /** 本次作废应退总额(元) = 原实收 - 已退款 - 已冲正 */
    private Double remainingRefundAmount;

    /** 是否允许直接作废（不阻断） */
    private Boolean canVoid;
    /** 是否属于零退款直接取消（如未支付单、或已全额退款单） */
    private Boolean directVoidWithoutRefund;

    /** 当前是否有活跃钱箱会话（现金退款依赖） */
    private Boolean hasActiveDrawer;
    private Long currentDrawerSessionId;

    /** 所属营业日是否已完成日结封账 */
    private Boolean isDailyClosed;
    private String statDate;

    /** 阻断原因列表 */
    private List<String> blockers;

    /** 是否需要明确确认线下现金退款 */
    private Boolean requireOfflineConfirm;

    /** 各渠道资金退回明细 */
    private List<ChannelRefundPreview> channelRefunds;

    /** 挂账与应收处置明细（若有） */
    private ReceivableVoidPreview receivableDetail;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ChannelRefundPreview implements Serializable {
        private static final long serialVersionUID = 1L;

        private String channel;
        private String channelName;
        private Double originalPaidAmount;
        private Double alreadyRefundedAmount;
        private Double remainingRefundAmount;
        /** 是否为异步线上退款 (如微信/支付宝) */
        private Boolean isOnline;
        /** 会员余额拆分退还（元） */
        private Double principalAmount;
        private Double giftAmount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ReceivableVoidPreview implements Serializable {
        private static final long serialVersionUID = 1L;

        private Double chargedAmount;
        private Double collectedAmount;
        private Double outstandingAmount;
        private Double refundFromCollectedAmount;
        private Double revokeOutstandingAmount;
    }
}
