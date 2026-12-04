package com.lanf.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TestDataPreviewDTO {
    private Integer candidateOrderCount;
    private Long totalAmountFen;
    private Long cashAmountFen;
    private Long wechatAmountFen;
    private Long alipayAmountFen;
    private Long memberCardAmountFen;
    private Long otherAmountFen;
    private Long memberBalanceDeductedFen;
    private Integer memberPointsDeducted;
    private Integer affectedCashMovementsCount;
    private Integer affectedLedgersCount;
    private List<CandidateOrderItem> candidateOrders;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CandidateOrderItem {
        private Long orderId;
        private String orderNo;
        private String tableName;
        private Long totalAmountFen;
        private String paymentMethod;
        private String orderTime;
        private Integer isTest;
        private String reason;
    }
}
