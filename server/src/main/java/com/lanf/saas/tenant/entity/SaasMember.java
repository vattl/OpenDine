package com.lanf.saas.tenant.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * SaaS 租户成员实体，对应 v2_saas_member。
 */
@Data
@TableName("v2_saas_member")
public class SaasMember {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenant_id;
    private String principal_type;
    private Long principal_id;
    private Integer legacy_admin_id;
    private String role_code;
    private String status;
    private Date created_at;
    private Date updated_at;
}
