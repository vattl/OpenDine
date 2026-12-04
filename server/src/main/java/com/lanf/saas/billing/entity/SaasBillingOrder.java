package com.lanf.saas.billing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_billing_order")
public class SaasBillingOrder {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("saas_store_id")
    private Long saasStoreId;

    @TableField("order_no")
    private String orderNo;

    @TableField("client_idempotency_key")
    private String clientIdempotencyKey;

    @TableField("plan_version_id")
    private Long planVersionId;

    @TableField("plan_code")
    private String planCode;

    @TableField("billing_cycle")
    private String billingCycle;

    @TableField("amount_fen")
    private Long amountFen;

    @TableField("status")
    private String status;

    @TableField("payment_deadline")
    private Date paymentDeadline;

    @TableField("paid_at")
    private Date paidAt;

    @TableField("created_at")
    private Date createdAt;

    @TableField("updated_at")
    private Date updatedAt;
}
