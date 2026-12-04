package com.lanf.saas.ingestion.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_import_row_error")
public class SaasImportRowError {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("batch_id")
    private Long batchId;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("row_num")
    private Integer rowNum;

    @TableField("error_code")
    private String errorCode;

    @TableField("error_message")
    private String errorMessage;

    @TableField("raw_row_json")
    private String rawRowJson;

    @TableField("created_at")
    private Date createdAt;
}
