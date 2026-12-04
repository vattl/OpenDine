package com.lanf.saas.tenant.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * SaaS 成员授权门店关联，对应 v2_saas_member_store。
 */
@Data
@TableName("v2_saas_member_store")
public class SaasMemberStore {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long member_id;
    private Long saas_store_id;
    private Date created_at;
}
