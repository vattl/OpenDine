package com.lanf.saas.entitlement.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_subscription")
public class SaasSubscription {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("plan_version_id")
    private Long planVersionId;

    @TableField("plan_code")
    private String planCode;

    @TableField("status")
    private String status;

    @TableField("billing_cycle")
    private String billingCycle;

    @TableField("started_at")
    private Date startedAt;

    @TableField("expires_at")
    private Date expiresAt;

    @TableField("grace_until")
    private Date graceUntil;

    @TableField("auto_renew")
    private Integer autoRenew;

    @TableField("created_at")
    private Date createdAt;

    @TableField("updated_at")
    private Date updatedAt;
}
