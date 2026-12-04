package com.lanf.saas.billing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_billing_payment")
public class SaasBillingPayment {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("billing_order_id")
    private Long billingOrderId;

    @TableField("channel")
    private String channel;

    @TableField("provider_txn_id")
    private String providerTxnId;

    @TableField("amount_fen")
    private Long amountFen;

    @TableField("status")
    private String status;

    @TableField("provider_event_id")
    private String providerEventId;

    @TableField("raw_payload_digest")
    private String rawPayloadDigest;

    @TableField("paid_at")
    private Date paidAt;

    @TableField("created_at")
    private Date createdAt;
}
