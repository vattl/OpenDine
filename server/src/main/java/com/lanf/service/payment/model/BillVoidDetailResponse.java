package com.lanf.service.payment.model;

import com.lanf.entity.OrderVoidStep;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * 账单作废详情与时间线响应 DTO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BillVoidDetailResponse implements Serializable {

    private static final long serialVersionUID = 1L;

    private String voidNo;
    private String orderNo;
    private Integer orderId;
    private Integer shopId;
    private String status;
    private String reason;
    private String operatorName;
    private Double originalAmount;
    private Double refundAmount;
    private String failureReason;
    private Date createdAt;
    private Date completedAt;

    /** 各步骤明细 */
    private List<OrderVoidStep> steps;
}
