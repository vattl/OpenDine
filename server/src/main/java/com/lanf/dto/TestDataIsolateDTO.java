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
public class TestDataIsolateDTO {
    private Integer isolatedOrderCount;
    private Long isolatedAmountFen;
    private Long isolatedCashFen;
    private Boolean memberAssetsRollbacked;
    private Long rollbackedMemberBalanceFen;
    private Integer rollbackedMemberPoints;
    private List<Long> affectedOrderIds;
    private Long auditLogId;
    private String message;
}
