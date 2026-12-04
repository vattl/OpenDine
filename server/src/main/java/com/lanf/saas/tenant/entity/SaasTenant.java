package com.lanf.saas.tenant.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * SaaS 商家租户实体，对应 v2_saas_tenant。
 */
@Data
@TableName("v2_saas_tenant")
public class SaasTenant {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenant_code;
    private String name;
    private String status;
    private Date created_at;
    private Date updated_at;
}
