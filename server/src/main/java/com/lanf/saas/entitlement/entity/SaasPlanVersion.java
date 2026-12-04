package com.lanf.saas.entitlement.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_plan_version")
public class SaasPlanVersion {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("plan_id")
    private Long planId;

    @TableField("version_no")
    private Integer versionNo;

    @TableField("monthly_price_fen")
    private Integer monthlyPriceFen;

    @TableField("yearly_price_fen")
    private Integer yearlyPriceFen;

    @TableField("feature_flags_json")
    private String featureFlagsJson;

    @TableField("quota_limits_json")
    private String quotaLimitsJson;

    @TableField("is_active")
    private Integer isActive;

    @TableField("created_at")
    private Date createdAt;
}
