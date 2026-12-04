package com.lanf.saas.advisor.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_ai_diagnosis_report")
public class SaasAiDiagnosisReport {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("saas_store_id")
    private Long saasStoreId;

    @TableField("report_type")
    private String reportType;

    @TableField("from_date")
    private String fromDate;

    @TableField("to_date")
    private String toDate;

    @TableField("source_fingerprint")
    private String sourceFingerprint;

    @TableField("metric_version")
    private String metricVersion;

    @TableField("status")
    private String status;

    @TableField("findings_count")
    private Integer findingsCount;

    @TableField("report_json")
    private String reportJson;

    @TableField("feedback_status")
    private String feedbackStatus;

    @TableField("feedback_note")
    private String feedbackNote;

    @TableField("created_by")
    private Long createdBy;

    @TableField("created_at")
    private Date createdAt;

    @TableField("updated_at")
    private Date updatedAt;
}
