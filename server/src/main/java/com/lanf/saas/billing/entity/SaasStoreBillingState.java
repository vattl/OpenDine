package com.lanf.saas.billing.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_store_billing_state")
public class SaasStoreBillingState {

    @TableField("saas_store_id")
    private Long saasStoreId;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("active_subscription_id")
    private Long activeSubscriptionId;

    @TableField("version")
    private Long version;

    @TableField("updated_at")
    private Date updatedAt;
}
