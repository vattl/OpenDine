-- V110: T1-05 SaaS 平台账单、支付流水与门店计费状态锁表
-- 兼容 MySQL 5.7+；与商户 POS 订单表 (t_order) 物理隔离。

CREATE TABLE IF NOT EXISTS `v2_saas_billing_order` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '平台账单主键',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `saas_store_id` BIGINT NOT NULL DEFAULT 0 COMMENT '关联 SaaS 门店 ID（0 表示租户级）',
  `order_no` VARCHAR(64) NOT NULL COMMENT '平台唯一账单号',
  `client_idempotency_key` VARCHAR(128) NOT NULL COMMENT '客户端幂等键',
  `plan_version_id` BIGINT NOT NULL COMMENT '购买的套餐版本 ID',
  `plan_code` VARCHAR(32) NOT NULL COMMENT '套餐编码：PRO / AI_OPS / STANDALONE_AI',
  `billing_cycle` VARCHAR(16) NOT NULL DEFAULT 'MONTHLY' COMMENT '计费周期：MONTHLY / YEARLY',
  `amount_fen` BIGINT NOT NULL COMMENT '服务端计算应付金额（分）',
  `status` VARCHAR(24) NOT NULL DEFAULT 'CREATED' COMMENT '状态：CREATED / PAYING / PAID / CANCELLED / EXPIRED / REFUNDED',
  `payment_deadline` DATETIME(3) NOT NULL COMMENT '支付截止时间',
  `paid_at` DATETIME(3) NULL COMMENT '支付完成时间',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_billing_order_no` (`order_no`),
  UNIQUE KEY `uk_billing_idem` (`tenant_id`, `client_idempotency_key`),
  KEY `idx_billing_tenant_created` (`tenant_id`, `created_at`),
  KEY `idx_billing_store_created` (`saas_store_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 平台订阅账单表';

CREATE TABLE IF NOT EXISTS `v2_saas_billing_payment` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '平台支付流水主键',
  `billing_order_id` BIGINT NOT NULL COMMENT '关联 v2_saas_billing_order.id',
  `channel` VARCHAR(24) NOT NULL COMMENT '支付渠道：WECHAT_PAY / ALIPAY / MANUAL',
  `provider_txn_id` VARCHAR(128) NOT NULL COMMENT '渠道交易流水号',
  `amount_fen` BIGINT NOT NULL COMMENT '实付金额（分）',
  `status` VARCHAR(24) NOT NULL COMMENT '状态：SUCCESS / FAILED / REFUNDED',
  `provider_event_id` VARCHAR(128) NULL COMMENT '渠道回调事件唯一 ID',
  `raw_payload_digest` VARCHAR(64) NULL COMMENT '回调报文 SHA-256 摘要',
  `paid_at` DATETIME(3) NULL COMMENT '渠道支付时间',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_billing_provider_txn` (`channel`, `provider_txn_id`),
  UNIQUE KEY `uk_billing_provider_event` (`channel`, `provider_event_id`),
  KEY `idx_payment_billing_order` (`billing_order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 平台支付流水表';

CREATE TABLE IF NOT EXISTS `v2_saas_store_billing_state` (
  `saas_store_id` BIGINT NOT NULL COMMENT '门店 ID（0 表示租户级计费状态行）',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `active_subscription_id` BIGINT NULL COMMENT '当前生效订阅 ID',
  `version` BIGINT NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`saas_store_id`, `tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 门店计费并发互斥状态行';
