package com.lanf.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 会员账号合并审计日志
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("t_member_merge_log")
public class MemberMergeLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Integer primary_user_id;

    private Integer secondary_user_id;

    private String phone;

    private String primary_openid;

    private String secondary_openid;

    private BigDecimal merged_balance;

    private BigDecimal merged_principal;

    private BigDecimal merged_gift;

    private Integer merged_points;

    private Integer transferred_coupons_count;

    private Integer transferred_orders_count;

    private String operator;

    private String reason;

    private Date created_at;
}
