package com.lanf.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 会员充值流水，对应 t_member_recharge。
 */
@Data
@TableName("t_member_recharge")
public class MemberRecharge {

    public static final String BIZ_TYPE_RECHARGE = "RECHARGE";
    public static final String BIZ_TYPE_ADMIN_DEDUCT = "ADMIN_DEDUCT";

    public static final String PAYMENT_METHOD_CASH = "CASH";
    public static final String PAYMENT_METHOD_WECHAT = "WECHAT";
    public static final String PAYMENT_METHOD_ALIPAY = "ALIPAY";
    public static final String PAYMENT_METHOD_CARD = "CARD";
    public static final String PAYMENT_METHOD_OTHER = "OTHER";

    public static final Set<String> VALID_PAYMENT_METHODS = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(
                    PAYMENT_METHOD_CASH,
                    PAYMENT_METHOD_WECHAT,
                    PAYMENT_METHOD_ALIPAY,
                    PAYMENT_METHOD_CARD,
                    PAYMENT_METHOD_OTHER)));

    @TableId(type = IdType.AUTO)
    private Long id;

    private Integer user_id;

    private String openid;

    /** 微信充值商户单号（与 t_order.order_no 无关）；后台充值可为 null */
    private String order_no;

    private Integer shop_id;

    /** 后台人工充值操作员；C 端微信充值及历史记录可为空。 */
    private Integer operator_id;

    /** 后台人工充值发生的钱箱会话；无活动班次时为空。 */
    private Long drawer_session_id;

    /** wechat | admin */
    private String channel;

    /** RECHARGE | ADMIN_DEDUCT */
    private String biz_type;

    /** CASH | WECHAT | ALIPAY | CARD | OTHER */
    private String payment_method;

    /** 后台人工充值/扣减客户端幂等键（唯一索引，可为空） */
    private String idempotency_key;

    /** pending | success | cancelled */
    private String status;

    private BigDecimal recharge_amount;

    private BigDecimal gift_amount;

    private BigDecimal total_amount;

    private String transaction_id;

    @JsonSerialize(using = CustomDateTimeSerializer.class)
    private Date pay_time;

    private String remark;

    @JsonSerialize(using = CustomDateTimeSerializer.class)
    private Date created_at;

    @JsonSerialize(using = CustomDateTimeSerializer.class)
    private Date updated_at;

    /**
     * 会员手机号（非 t_member_recharge 物理列，由关联 t_user 补全返回）
     */
    @TableField(exist = false)
    private String phone;

    /**
     * 会员昵称/姓名（非 t_member_recharge 物理列，由关联 t_user 补全返回）
     */
    @TableField(exist = false)
    private String name;
}
