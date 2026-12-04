package com.lanf.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemberMergeResultDTO {
    private Integer primaryUserId;
    private Integer secondaryUserId;
    private String phone;
    private BigDecimal mergedTotalBalance;
    private BigDecimal mergedPrincipalBalance;
    private BigDecimal mergedGiftBalance;
    private Integer mergedPoints;
    private Integer transferredCouponsCount;
    private Integer transferredOrdersCount;
    private Long auditLogId;
    private String message;
}
