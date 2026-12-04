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
 * 账务跨期调整记录实体，对应 t_financial_adjustment
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("t_financial_adjustment")
public class FinancialAdjustment implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final String TYPE_REFUND_ADJUSTMENT = "REFUND_ADJUSTMENT";
    public static final String TYPE_REVERSAL_ADJUSTMENT = "REVERSAL_ADJUSTMENT";
    public static final String TYPE_RECEIVABLE_ADJUSTMENT = "RECEIVABLE_ADJUSTMENT";

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 调整业务编号（全局唯一） */
    private String adjustment_no;

    /** 原订单主键ID */
    private Integer order_id;

    /** 原订单编号 */
    private String order_no;

    /** 门店ID */
    private Integer shop_id;

    /** 商户号路由键 */
    private String merchant_key;

    /** 原交易所属营业日 */
    private Date original_stat_date;

    /** 原交易所属班次ID */
    private Integer original_shift_id;

    /** 实际记账/调整营业日 */
    private Date adjusted_stat_date;

    /** 实际记账班次ID */
    private Integer adjusted_shift_id;

    /** 发生现金退款的钱箱会话ID */
    private Long drawer_session_id;

    /** 调整渠道: wechat, alipay, cash, balance, receivable */
    private String channel;

    /** 调整类型: REFUND_ADJUSTMENT, REVERSAL_ADJUSTMENT, RECEIVABLE_ADJUSTMENT */
    private String adjustment_type;

    /** 调整金额(分)，正数增，负数减 */
    private Long amount_fen;

    /** 调整原因 */
    private String reason;

    /** 关联作废工单号 */
    private String void_no;

    /** 关联原收支流水ID */
    private Long source_ledger_id;

    /** 生成的调整收支流水ID */
    private Long adjustment_ledger_id;

    /** 创建时间 */
    private Date created_at;
}
