package com.lanf.service.payment;

import com.lanf.entity.Order;
import com.lanf.entity.PaymentLedger;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.util.StringUtils;

import java.io.Serializable;
import java.util.*;

/**
 * 账单作废与关联数据一致性计算器
 * 核心法则：剩余可退金额 = 原成功收款 − 已成功退款 − 已成功资金冲正
 * 保证资金守恒，彻底消除部分退款重复冲正漏洞
 */
public class BillVoidCalculator {

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ChannelVoidPlan implements Serializable {
        private static final long serialVersionUID = 1L;

        private String channel;
        private Long originalPaidFen;
        private Long alreadyRefundedFen;
        private Long alreadyReversedFen;
        private Long remainingRefundableFen;

        /** 会员余额拆分：本金返还(分) */
        private Long principalFen;
        /** 会员余额拆分：赠送金返还(分) */
        private Long giftFen;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ReceivableVoidPlan implements Serializable {
        private static final long serialVersionUID = 1L;

        /** 原挂账应收总额(分) */
        private Long chargedFen;
        /** 已实际回款总额(分) -> 需作为已收资金退回 */
        private Long collectedFen;
        /** 剩余未回款应收(分) -> 直接撤销应收与授信 */
        private Long outstandingFen;
        /** 需退回的回款资金(分) */
        private Long refundFromCollectedFen;
        /** 需撤销的授信与应收(分) */
        private Long revokeOutstandingFen;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class VoidPlan implements Serializable {
        private static final long serialVersionUID = 1L;

        private String orderNo;
        private Integer orderId;
        private Integer shopId;
        private String transacStatus;
        private Long totalOriginalPaidFen;
        private Long totalAlreadyRefundedFen;
        private Long totalAlreadyReversedFen;
        private Long totalRemainingRefundableFen;
        private Map<String, ChannelVoidPlan> channelPlans;
        private ReceivableVoidPlan receivablePlan;
        private boolean directVoidWithoutRefund;
        private boolean hasProcessingPayment;
        private List<String> blockers;
        private boolean canVoid;
    }

    /**
     * 计算作废方案与各渠道资金退回明细
     *
     * @param order 订单实体
     * @param ledgers 订单全生命周期收支流水列表
     * @param chargedFen 挂账发生总额（若有挂账，分）
     * @param collectedFen 挂账已回款总额（若有挂账回款，分）
     * @param memberPrincipalRatio 会员储值本金比例 (0.0 ~ 1.0)，默认 1.0
     * @return 完整作废计算方案
     */
    public static VoidPlan calculate(
            Order order,
            List<PaymentLedger> ledgers,
            Long chargedFen,
            Long collectedFen,
            Double memberPrincipalRatio
    ) {
        String orderNo = order != null ? order.getOrder_no() : "";
        Integer orderId = order != null ? order.getId() : null;
        Integer shopId = order != null ? order.getShop_id() : null;
        String transacStatus = order != null ? order.getTransac_status() : "";

        List<String> blockers = new ArrayList<>();
        boolean hasProcessing = false;

        // 统计渠道维度流水
        Map<String, Long> paidMap = new LinkedHashMap<>();
        Map<String, Long> refundedMap = new LinkedHashMap<>();
        Map<String, Long> reversedMap = new LinkedHashMap<>();

        if (ledgers != null) {
            for (PaymentLedger pl : ledgers) {
                if (pl == null) continue;
                String st = pl.getStatus();
                if (PaymentLedger.STATUS_PENDING.equalsIgnoreCase(st)) {
                    hasProcessing = true;
                    blockers.add("存在待确认或处理中的支付流水 [" + pl.getLedger_no() + "]，须先查单/关单确认状态");
                }

                if (!PaymentLedger.STATUS_SUCCEEDED.equalsIgnoreCase(st)) {
                    continue;
                }

                String rawChannel = pl.getChannel() != null ? pl.getChannel().trim().toLowerCase() : "unknown";
                String entryType = pl.getEntry_type();
                long amount = pl.getAmount_fen() != null ? pl.getAmount_fen().longValue() : 0L;

                if (PaymentLedger.ENTRY_TYPE_PAYMENT.equalsIgnoreCase(entryType)) {
                    paidMap.put(rawChannel, paidMap.getOrDefault(rawChannel, 0L) + Math.max(0L, amount));
                } else if (PaymentLedger.ENTRY_TYPE_REFUND.equalsIgnoreCase(entryType)) {
                    refundedMap.put(rawChannel, refundedMap.getOrDefault(rawChannel, 0L) + Math.abs(amount));
                } else if (PaymentLedger.ENTRY_TYPE_REVERSAL.equalsIgnoreCase(entryType)) {
                    reversedMap.put(rawChannel, reversedMap.getOrDefault(rawChannel, 0L) + Math.abs(amount));
                }
            }
        }

        // 合并所有涉及的渠道
        Set<String> allChannels = new LinkedHashSet<>();
        allChannels.addAll(paidMap.keySet());
        allChannels.addAll(refundedMap.keySet());
        allChannels.addAll(reversedMap.keySet());

        Map<String, ChannelVoidPlan> channelPlans = new LinkedHashMap<>();
        long totalOriginalPaid = 0L;
        long totalAlreadyRefunded = 0L;
        long totalAlreadyReversed = 0L;
        long totalRemainingRefundable = 0L;

        double principalRatio = (memberPrincipalRatio != null && memberPrincipalRatio >= 0.0 && memberPrincipalRatio <= 1.0)
                ? memberPrincipalRatio : 1.0;

        for (String ch : allChannels) {
            long p = paidMap.getOrDefault(ch, 0L);
            long r = refundedMap.getOrDefault(ch, 0L);
            long rev = reversedMap.getOrDefault(ch, 0L);

            // 核心公式：剩余可退金额 = 原成功收款 - 已成功退款 - 已成功资金冲正
            long remaining = Math.max(0L, p - r - rev);

            totalOriginalPaid += p;
            totalAlreadyRefunded += r;
            totalAlreadyReversed += rev;
            totalRemainingRefundable += remaining;

            Long principalFen = null;
            Long giftFen = null;
            if ("balance_principal".equals(ch)) {
                principalFen = remaining;
                giftFen = 0L;
            } else if ("gift".equals(ch)) {
                principalFen = 0L;
                giftFen = remaining;
            } else if (isBalanceChannel(ch)) {
                principalFen = Math.round(remaining * principalRatio);
                giftFen = remaining - principalFen;
            }

            channelPlans.put(ch, ChannelVoidPlan.builder()
                    .channel(ch)
                    .originalPaidFen(p)
                    .alreadyRefundedFen(r)
                    .alreadyReversedFen(rev)
                    .remainingRefundableFen(remaining)
                    .principalFen(principalFen)
                    .giftFen(giftFen)
                    .build());
        }

        // 挂账应收处理
        ReceivableVoidPlan receivablePlan = null;
        if (chargedFen != null && chargedFen > 0) {
            long coll = collectedFen != null ? Math.max(0L, collectedFen) : 0L;
            long out = Math.max(0L, chargedFen - coll);
            receivablePlan = ReceivableVoidPlan.builder()
                    .chargedFen(chargedFen)
                    .collectedFen(coll)
                    .outstandingFen(out)
                    .refundFromCollectedFen(coll)
                    .revokeOutstandingFen(out)
                    .build();
        }

        // 判断是否无须退款直接取消/作废
        boolean isUnpaid = "unpay".equalsIgnoreCase(transacStatus)
                || !StringUtils.hasText(transacStatus)
                || "cancel".equalsIgnoreCase(transacStatus);

        boolean directVoid = (isUnpaid && totalOriginalPaid == 0L) || (totalOriginalPaid > 0 && totalRemainingRefundable == 0L);

        boolean canVoid = blockers.isEmpty();

        return VoidPlan.builder()
                .orderNo(orderNo)
                .orderId(orderId)
                .shopId(shopId)
                .transacStatus(transacStatus)
                .totalOriginalPaidFen(totalOriginalPaid)
                .totalAlreadyRefundedFen(totalAlreadyRefunded)
                .totalAlreadyReversedFen(totalAlreadyReversed)
                .totalRemainingRefundableFen(totalRemainingRefundable)
                .channelPlans(channelPlans)
                .receivablePlan(receivablePlan)
                .directVoidWithoutRefund(directVoid)
                .hasProcessingPayment(hasProcessing)
                .blockers(blockers)
                .canVoid(canVoid)
                .build();
    }

    private static boolean isBalanceChannel(String channel) {
        if (channel == null) return false;
        String s = channel.toLowerCase();
        return s.contains("balance") || s.contains("wallet") || s.contains("member");
    }
}
