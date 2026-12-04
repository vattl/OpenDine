package com.lanf.saas.tenant.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * SaaS 门店实体，对应 v2_saas_store。
 * 支持 POS / IMPORT_ONLY / HYBRID 三种来源模式；纯导入门店 legacy_shop_id 为 null。
 */
@Data
@TableName("v2_saas_store")
public class SaasStore {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenant_id;
    private Integer legacy_shop_id;
    private String name;
    private String source_mode;
    private String timezone;
    private String settle_time;
    private String status;
    private Date created_at;
    private Date updated_at;
}
