package com.lanf.saas.ingestion.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_fact_order")
public class SaasFactOrder {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("saas_store_id")
    private Long saasStoreId;

    @TableField("source_id")
    private Long sourceId;

    @TableField("batch_id")
    private Long batchId;

    @TableField("source_record_id")
    private String sourceRecordId;

    @TableField("external_order_no")
    private String externalOrderNo;

    @TableField("business_date")
    private String businessDate;

    @TableField("ordered_at")
    private Date orderedAt;

    @TableField("channel")
    private String channel;

    @TableField("order_status")
    private String orderStatus;

    @TableField("gross_amount_fen")
    private Long grossAmountFen;

    @TableField("discount_amount_fen")
    private Long discountAmountFen;

    @TableField("net_amount_fen")
    private Long netAmountFen;

    @TableField("refund_amount_fen")
    private Long refundAmountFen;

    @TableField("cost_amount_fen")
    private Long costAmountFen;

    @TableField("observed_order_count")
    private Integer observedOrderCount;

    @TableField("close_snapshot_id")
    private Long closeSnapshotId;

    @TableField("close_snapshot_sha")
    private String closeSnapshotSha;

    @TableField("item_count")
    private Integer itemCount;

    @TableField("record_kind")
    private String recordKind;

    @TableField("parent_order_id")
    private Long parentOrderId;

    @TableField("source_version")
    private String sourceVersion;

    @TableField("ingested_at")
    private Date ingestedAt;
}
