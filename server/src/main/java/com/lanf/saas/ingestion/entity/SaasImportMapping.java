package com.lanf.saas.ingestion.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_import_mapping")
public class SaasImportMapping {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("saas_store_id")
    private Long saasStoreId;

    @TableField("source_id")
    private Long sourceId;

    @TableField("mapping_name")
    private String mappingName;

    @TableField("mapping_version")
    private Integer mappingVersion;

    @TableField("field_mapping_json")
    private String fieldMappingJson;

    @TableField("status")
    private String status;

    @TableField("created_at")
    private Date createdAt;

    @TableField("updated_at")
    private Date updatedAt;
}
