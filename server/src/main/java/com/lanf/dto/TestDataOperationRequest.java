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
public class TestDataOperationRequest {

    /** 候选订单ID列表 */
    private List<Long> orderIds;

    /** 单号前缀或关键字（如 TEST-, CS-） */
    private String orderNoKeyword;

    /** 桌号筛选（如 T-99） */
    private String tableNumber;

    /** 起始时间 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd */
    private String startDate;

    /** 截止时间 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd */
    private String endDate;

    /** 单笔操作订单ID */
    private Long orderId;

    /** 单笔目标状态: 0正常, 1测试 */
    private Integer targetIsTest;

    /** 兼容旧客户端的字段；批量隔离仅接受 false/null，true 须使用独立退款流程 */
    @Builder.Default
    private Boolean rollbackMemberAssets = false;

    /** 操作备注说明 */
    private String remark;
}
