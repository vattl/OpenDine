-- V107: SaaS 多租户底座（T1-01）
-- 兼容 MySQL 5.7+，不加物理外键锁死旧 POS 事务链路，通过唯一键与业务服务保障租户隔离。

CREATE TABLE IF NOT EXISTS `v2_saas_tenant` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '租户主键（不可变 tenant_id）',
  `tenant_code` VARCHAR(48) NOT NULL COMMENT '租户唯一编码',
  `name` VARCHAR(128) NOT NULL COMMENT '商家/品牌名称',
  `status` VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE / SUSPENDED / CLOSED',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_tenant_code` (`tenant_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 商家租户表';

CREATE TABLE IF NOT EXISTS `v2_saas_store` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT 'SaaS 门店主键（saas_store_id）',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `legacy_shop_id` INT NULL COMMENT '关联旧 POS t_shop.id；纯导入门店为 NULL',
  `name` VARCHAR(128) NOT NULL COMMENT '门店名称',
  `source_mode` VARCHAR(16) NOT NULL DEFAULT 'POS' COMMENT '数据模式：POS / IMPORT_ONLY / HYBRID',
  `timezone` VARCHAR(64) NOT NULL DEFAULT 'Asia/Shanghai' COMMENT 'IANA 时区标识',
  `settle_time` CHAR(5) NOT NULL DEFAULT '06:00' COMMENT '营业日截止时间 HH:mm',
  `status` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE / INACTIVE',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_store_legacy_shop` (`legacy_shop_id`),
  KEY `idx_saas_store_tenant` (`tenant_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 门店主表';

CREATE TABLE IF NOT EXISTS `v2_saas_member` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '租户成员主键',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `principal_type` VARCHAR(24) NOT NULL DEFAULT 'ADMIN' COMMENT '主体类型：ADMIN / SAAS_USER',
  `principal_id` BIGINT NOT NULL COMMENT '主体 ID（如 t_admin.id）',
  `legacy_admin_id` INT NULL COMMENT '关联旧 POS t_admin.id',
  `role_code` VARCHAR(48) NOT NULL DEFAULT 'STAFF' COMMENT '租户角色：OWNER / MANAGER / STAFF / ANALYST',
  `status` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE / DISABLED',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_member_tenant_principal` (`tenant_id`, `principal_type`, `principal_id`),
  UNIQUE KEY `uk_v2_saas_member_legacy_admin` (`legacy_admin_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 租户成员归属表';

CREATE TABLE IF NOT EXISTS `v2_saas_member_store` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `member_id` BIGINT NOT NULL COMMENT 'v2_saas_member.id',
  `saas_store_id` BIGINT NOT NULL COMMENT 'v2_saas_store.id',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_member_store` (`member_id`, `saas_store_id`),
  KEY `idx_saas_ms_store` (`saas_store_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 成员授权门店关联表';
