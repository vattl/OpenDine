package com.lanf.service.payment.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * 账单作废提交响应 DTO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BillVoidSubmitResponse implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 作废业务编号 */
    private String voidNo;

    /** 目标订单号 */
    private String orderNo;

    /** 作废状态: PROCESSING(处理中), COMPLETED(已完成), MANUAL_INTERVENTION(待人工处理) */
    private String status;

    /** 提示消息 */
    private String message;

    /** 本次应退总额(元) */
    private Double totalRefundAmount;

    /** 已成功执行的步骤类型列表 */
    private List<String> completedSteps;

    /** 待执行或进行中的步骤类型列表 */
    private List<String> pendingSteps;

    /** 失败需人工介入的步骤类型列表 */
    private List<String> failedSteps;

    public boolean isSuccess() {
        return "COMPLETED".equalsIgnoreCase(status) || "PROCESSING".equalsIgnoreCase(status);
    }
}
