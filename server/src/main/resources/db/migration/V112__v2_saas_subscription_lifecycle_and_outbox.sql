-- V112: T1-06 订阅生命周期 outbox 事件表与租户站内到期提醒消息表
-- 兼容 MySQL 5.7+

CREATE TABLE IF NOT EXISTS `v2_saas_domain_event_outbox` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT 'Outbox 主键',
  `event_type` VARCHAR(64) NOT NULL COMMENT '事件类型：SubscriptionExpiringSoon / SubscriptionExpired / SubscriptionActivated',
  `aggregate_type` VARCHAR(48) NOT NULL DEFAULT 'SAAS_SUBSCRIPTION' COMMENT '聚合根类型',
  `aggregate_id` BIGINT NOT NULL COMMENT '聚合根 ID（如 v2_saas_subscription.id）',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `idempotency_key` VARCHAR(128) NOT NULL COMMENT '事件幂等键',
  `payload_json` TEXT NOT NULL COMMENT '事件载荷 JSON',
  `status` VARCHAR(24) NOT NULL DEFAULT 'PENDING' COMMENT '投递状态：PENDING / PUBLISHED / FAILED',
  `retry_count` INT NOT NULL DEFAULT 0 COMMENT '重试次数',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `published_at` DATETIME(3) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_outbox_idem` (`idempotency_key`),
  KEY `idx_saas_outbox_status` (`status`, `created_at`),
  KEY `idx_saas_outbox_tenant` (`tenant_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 领域事件 Outbox 表';

CREATE TABLE IF NOT EXISTS `v2_saas_tenant_notice` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '站内消息主键',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `notice_type` VARCHAR(48) NOT NULL COMMENT '消息类型：SUBSCRIPTION_EXPIRING / SUBSCRIPTION_EXPIRED',
  `title` VARCHAR(128) NOT NULL COMMENT '消息标题',
  `content` VARCHAR(512) NOT NULL COMMENT '消息正文',
  `is_read` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否已读：0=未读，1=已读',
  `dedupe_key` VARCHAR(128) NOT NULL COMMENT '幂等去重键',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `read_at` DATETIME(3) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_notice_dedupe` (`dedupe_key`),
  KEY `idx_saas_notice_tenant_read` (`tenant_id`, `is_read`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 租户站内提醒消息表';
