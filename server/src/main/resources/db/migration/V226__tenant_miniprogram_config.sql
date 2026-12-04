-- SaaS 租户级微信小程序配置表（支持租户自助引导开通、填报 AppID/AppSecret 加密存储、连通性校验与启停控制）
CREATE TABLE IF NOT EXISTS v2_saas_tenant_miniprogram (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL COMMENT 'SaaS租户ID，0表示单租户默认全局租户',
    status VARCHAR(32) NOT NULL DEFAULT 'UNCONFIGURED' COMMENT 'UNCONFIGURED/DRAFT/ACTIVE/DISABLED',
    enabled TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否启用租户独立小程序配置',
    app_id VARCHAR(64) DEFAULT NULL COMMENT '微信小程序AppID',
    app_secret_cipher VARCHAR(512) DEFAULT NULL COMMENT 'AES-256-GCM加密存储的AppSecret',
    app_secret_masked VARCHAR(64) DEFAULT NULL COMMENT '脱敏展示的AppSecret',
    mini_program_name VARCHAR(128) DEFAULT NULL COMMENT '小程序名称',
    original_id VARCHAR(64) DEFAULT NULL COMMENT '小程序原始ID(gh_xxx)',
    mch_id VARCHAR(64) DEFAULT NULL COMMENT '关联微信支付商户号',
    env_version VARCHAR(32) NOT NULL DEFAULT 'release' COMMENT '运行环境版本: release/trial/develop',
    server_domain VARCHAR(255) DEFAULT NULL COMMENT '自定义服务器合法域名(可选)',
    remark VARCHAR(500) DEFAULT NULL COMMENT '备注',
    last_verified_at DATETIME DEFAULT NULL COMMENT '最近一次微信连通性校验时间',
    last_verify_status VARCHAR(32) DEFAULT NULL COMMENT 'OK/FAILED',
    last_verify_message VARCHAR(255) DEFAULT NULL COMMENT '最近一次校验结果说明',
    updated_by INT DEFAULT NULL COMMENT '最后更新管理员ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_v2_saas_tenant_mp_tenant (tenant_id),
    KEY idx_v2_saas_tenant_mp_appid (app_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='租户级微信小程序接入配置';
