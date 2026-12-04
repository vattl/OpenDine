package com.lanf.saas.entitlement.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_entitlement_usage")
public class SaasEntitlementUsage {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("saas_store_id")
    private Long saasStoreId;

    @TableField("feature_key")
    private String featureKey;

    @TableField("period_key")
    private String periodKey;

    @TableField("used_count")
    private Integer usedCount;

    @TableField("quota_limit")
    private Integer quotaLimit;

    @TableField("updated_at")
    private Date updatedAt;
}
