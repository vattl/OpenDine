package com.lanf.saas.ingestion.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_data_source")
public class SaasDataSource {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("saas_store_id")
    private Long saasStoreId;

    @TableField("source_type")
    private String sourceType;

    @TableField("external_provider")
    private String externalProvider;

    @TableField("source_name")
    private String sourceName;

    @TableField("scope")
    private String scope;

    @TableField("authorization_status")
    private String authorizationStatus;

    @TableField("created_at")
    private Date createdAt;

    @TableField("updated_at")
    private Date updatedAt;
}
