package com.lanf.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.Date;

/**
 * 账单作废工单主表实体，对应 t_order_void
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("t_order_void")
public class OrderVoid implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final String STATUS_PENDING_CONFIRM = "PENDING_CONFIRM";
    public static final String STATUS_PROCESSING = "PROCESSING";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_MANUAL_INTERVENTION = "MANUAL_INTERVENTION";
    public static final String STATUS_CANCELLED = "CANCELLED";

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 作废业务唯一编号 */
    private String void_no;

    /** 原订单主键ID */
    private Integer order_id;

    /** 原订单编号 */
    private String order_no;

    /** 门店ID */
    private Integer shop_id;

    /** 作废状态: PENDING_CONFIRM, PROCESSING, COMPLETED, MANUAL_INTERVENTION, CANCELLED */
    private String status;

    /** 作废原因 */
    private String reason;

    /** 操作人员ID */
    private Integer operator_id;

    /** 操作人员姓名 */
    private String operator_name;

    /** 发起作废时的订单乐观锁版本 */
    private Integer order_version;

    /** 原单实收总金额(分) */
    private Long original_amount_fen;

    /** 本次应退总金额(分) */
    private Long refund_amount_fen;

    /** 关联审批记录ID */
    private Long approval_id;

    /** 审批快照信息 (JSON) */
    private String approval_info;

    /** 作废前原订单及流水完整快照JSON */
    private String snapshot_json;

    /** 失败/阻断原因 */
    private String failure_reason;

    /** 完成作废时间 */
    private Date completed_at;

    /** 创建时间 */
    private Date created_at;

    /** 更新时间 */
    private Date updated_at;
}
