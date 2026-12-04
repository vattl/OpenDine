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
 * 账单作废步骤明细实体，对应 t_order_void_step
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("t_order_void_step")
public class OrderVoidStep implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_PROCESSING = "PROCESSING";
    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_SKIPPED = "SKIPPED";

    public static final String STEP_CANCEL_UNPAID = "CANCEL_UNPAID";
    public static final String STEP_WECHAT_REFUND = "WECHAT_REFUND";
    public static final String STEP_ALIPAY_REFUND = "ALIPAY_REFUND";
    public static final String STEP_CASH_REFUND = "CASH_REFUND";
    public static final String STEP_WALLET_REFUND = "WALLET_REFUND";
    public static final String STEP_RECEIVABLE_REVOKE = "RECEIVABLE_REVOKE";
    public static final String STEP_COUPON_RESTORE = "COUPON_RESTORE";
    public static final String STEP_POINT_ROLLBACK = "POINT_ROLLBACK";
    public static final String STEP_KDS_CANCEL = "KDS_CANCEL";
    public static final String STEP_TABLE_RELEASE = "TABLE_RELEASE";
    public static final String STEP_INVENTORY_RETURN = "INVENTORY_RETURN";

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联 t_order_void.id */
    private Long void_id;

    /** 作废工单编号 */
    private String void_no;

    /** 步骤执行序号 */
    private Integer step_no;

    /** 步骤类型 */
    private String step_type;

    /** 步骤状态: PENDING, PROCESSING, SUCCESS, FAILED, SKIPPED */
    private String status;

    /** 步骤唯一幂等键 */
    private String idempotency_key;

    /** 目标渠道 */
    private String target_channel;

    /** 涉及资金/资产金额(分) */
    private Long amount_fen;

    /** 重试次数 */
    private Integer retry_count;

    /** 原外部交易流水号 */
    private String out_trade_no;

    /** 外部退款编号/批次号 */
    private String out_refund_no;

    /** 执行结果快照JSON */
    private String result_json;

    /** 错误信息 */
    private String error_message;

    /** 执行时间 */
    private Date executed_at;

    /** 创建时间 */
    private Date created_at;

    /** 更新时间 */
    private Date updated_at;
}
