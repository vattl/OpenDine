package com.lanf.saas.billing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("v2_saas_tenant_notice")
public class SaasTenantNotice {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("notice_type")
    private String noticeType;

    @TableField("title")
    private String title;

    @TableField("content")
    private String content;

    @TableField("is_read")
    private Integer isRead;

    @TableField("dedupe_key")
    private String dedupeKey;

    @TableField("created_at")
    private Date createdAt;

    @TableField("read_at")
    private Date readAt;
}
