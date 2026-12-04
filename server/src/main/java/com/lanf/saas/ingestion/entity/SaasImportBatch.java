package com.lanf.saas.ingestion.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_import_batch")
public class SaasImportBatch {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("saas_store_id")
    private Long saasStoreId;

    @TableField("source_id")
    private Long sourceId;

    @TableField("mapping_id")
    private Long mappingId;

    @TableField("mapping_version")
    private Integer mappingVersion;

    @TableField("file_name")
    private String fileName;

    @TableField("file_sha256")
    private String fileSha256;

    @TableField("object_key")
    private String objectKey;

    @TableField("cover_from")
    private String coverFrom;

    @TableField("cover_to")
    private String coverTo;

    @TableField("status")
    private String status;

    @TableField("total_rows")
    private Integer totalRows;

    @TableField("valid_rows")
    private Integer validRows;

    @TableField("error_rows")
    private Integer errorRows;

    @TableField("duplicate_rows")
    private Integer duplicateRows;

    @TableField("error_summary")
    private String errorSummary;

    @TableField("created_by")
    private Long createdBy;

    @TableField("created_at")
    private Date createdAt;

    @TableField("committed_at")
    private Date committedAt;
}
