package com.lanf.saas.miniprogram.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 租户级微信小程序接入配置，对应 v2_saas_tenant_miniprogram。
 */
@Data
@TableName("v2_saas_tenant_miniprogram")
public class SaasTenantMiniProgram {

    public static final String STATUS_UNCONFIGURED = "UNCONFIGURED";
    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DISABLED = "DISABLED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenant_id;
    private String status;
    private Integer enabled;
    private String app_id;
    private String app_secret_cipher;
    private String app_secret_masked;
    private String mini_program_name;
    private String original_id;
    private String mch_id;
    private String env_version;
    private String server_domain;
    private String remark;
    private Date last_verified_at;
    private String last_verify_status;
    private String last_verify_message;
    private Integer updated_by;
    private Date created_at;
    private Date updated_at;
}
