SET @col_exists := (
  SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_category' AND COLUMN_NAME = 'v2_saas_tenant_id'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE `t_category` ADD COLUMN `v2_saas_tenant_id` BIGINT NULL COMMENT ''所属 SaaS 租户 ID''',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists := (
  SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_category' AND INDEX_NAME = 'idx_category_v2_saas_tenant'
);
SET @sql := IF(@idx_exists = 0,
  'ALTER TABLE `t_category` ADD INDEX `idx_category_v2_saas_tenant` (`v2_saas_tenant_id`)',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2. t_dish 增加 v2_saas_tenant_id 与索引
SET @col_exists := (
  SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_dish' AND COLUMN_NAME = 'v2_saas_tenant_id'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE `t_dish` ADD COLUMN `v2_saas_tenant_id` BIGINT NULL COMMENT ''所属 SaaS 租户 ID''',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists := (
  SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_dish' AND INDEX_NAME = 'idx_dish_v2_saas_tenant'
);
SET @sql := IF(@idx_exists = 0,
  'ALTER TABLE `t_dish` ADD INDEX `idx_dish_v2_saas_tenant` (`v2_saas_tenant_id`)',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3. t_admin 增加 v2_saas_tenant_id 与索引
SET @col_exists := (
  SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_admin' AND COLUMN_NAME = 'v2_saas_tenant_id'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE `t_admin` ADD COLUMN `v2_saas_tenant_id` BIGINT NULL COMMENT ''所属 SaaS 租户 ID''',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists := (
  SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_admin' AND INDEX_NAME = 'idx_admin_v2_saas_tenant'
);
SET @sql := IF(@idx_exists = 0,
  'ALTER TABLE `t_admin` ADD INDEX `idx_admin_v2_saas_tenant` (`v2_saas_tenant_id`)',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;


CREATE TABLE IF NOT EXISTS `v2_saas_plan` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '套餐主键',
  `plan_code` VARCHAR(32) NOT NULL COMMENT '套餐编码：FREE / PRO / AI_OPS / STANDALONE_AI',
  `name` VARCHAR(64) NOT NULL COMMENT '套餐名称',
  `description` VARCHAR(255) NULL COMMENT '套餐说明',
  `status` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE / INACTIVE',
  `sort_order` INT NOT NULL DEFAULT 0 COMMENT '展示排序',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_plan_code` (`plan_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 订阅套餐定义表';

CREATE TABLE IF NOT EXISTS `v2_saas_plan_version` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '套餐版本主键',
  `plan_id` BIGINT NOT NULL COMMENT '所属套餐 ID',
  `version_no` INT NOT NULL DEFAULT 1 COMMENT '版本号',
  `monthly_price_fen` INT NOT NULL DEFAULT 0 COMMENT '月付价格（分）',
  `yearly_price_fen` INT NOT NULL DEFAULT 0 COMMENT '年付价格（分）',
  `feature_flags_json` TEXT NOT NULL COMMENT '功能开关 JSON 对象',
  `quota_limits_json` TEXT NOT NULL COMMENT '配额限制 JSON 对象（-1 表示不限）',
  `is_active` TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否当前有效版本：1=是，0=否',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_plan_version` (`plan_id`, `version_no`),
  KEY `idx_saas_pv_active` (`plan_id`, `is_active`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 套餐价格与权益快照版本表';

CREATE TABLE IF NOT EXISTS `v2_saas_subscription` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '订阅主键',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `plan_version_id` BIGINT NOT NULL COMMENT '绑定的套餐版本 ID',
  `plan_code` VARCHAR(32) NOT NULL COMMENT '冗余套餐编码',
  `status` VARCHAR(24) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：TRIAL / ACTIVE / GRACE / EXPIRED / CANCELLED',
  `billing_cycle` VARCHAR(16) NOT NULL DEFAULT 'MONTHLY' COMMENT '计费周期：MONTHLY / YEARLY / FREE',
  `started_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '生效时间',
  `expires_at` DATETIME(3) NULL COMMENT '到期时间（FREE 可为 NULL）',
  `grace_until` DATETIME(3) NULL COMMENT '宽限期截止时间',
  `auto_renew` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否自动续费',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_saas_sub_tenant_status` (`tenant_id`, `status`, `expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 租户订阅记录表';

CREATE TABLE IF NOT EXISTS `v2_saas_entitlement_usage` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '用量主键',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `saas_store_id` BIGINT NOT NULL DEFAULT 0 COMMENT '门店 ID（0 表示租户级配额）',
  `feature_key` VARCHAR(64) NOT NULL COMMENT '能力/配额键',
  `period_key` VARCHAR(16) NOT NULL COMMENT '计费周期键：YYYY-MM / YYYY-MM-DD / TOTAL',
  `used_count` INT NOT NULL DEFAULT 0 COMMENT '已使用次数',
  `quota_limit` INT NOT NULL DEFAULT 0 COMMENT '当时配额上限快照',
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_usage_key` (`tenant_id`, `saas_store_id`, `feature_key`, `period_key`),
  KEY `idx_saas_usage_tenant_period` (`tenant_id`, `period_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 租户权益配额用量表';

-- 6. 幂等初始化默认套餐与版本（PRD §3.1 价格与 FR-020 权益矩阵）
INSERT INTO `v2_saas_plan` (`plan_code`, `name`, `description`, `status`, `sort_order`)
SELECT 'FREE', '基础免费版', '永久免费核心收银、KDS 后厨协同、交接班与近 7 天基础经营看板', 'ACTIVE', 1
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `v2_saas_plan` WHERE `plan_code` = 'FREE');

INSERT INTO `v2_saas_plan` (`plan_code`, `name`, `description`, `status`, `sort_order`)
SELECT 'PRO', '专业经营版', '解锁无限历史经营趋势、商品毛利分析、CSV 数据导入与多店对比', 'ACTIVE', 2
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `v2_saas_plan` WHERE `plan_code` = 'PRO');

INSERT INTO `v2_saas_plan` (`plan_code`, `name`, `description`, `status`, `sort_order`)
SELECT 'AI_OPS', 'AI 经营参谋版', '包含 PRO 全部能力，并解锁每日/每周 AI 经营诊断、行动建议与经营问答参谋', 'ACTIVE', 3
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `v2_saas_plan` WHERE `plan_code` = 'AI_OPS');

INSERT INTO `v2_saas_plan` (`plan_code`, `name`, `description`, `status`, `sort_order`)
SELECT 'STANDALONE_AI', '独立外接 AI 版', '无需更换现有收银机，通过 CSV 导入即可启用完整 AI 经营诊断与参谋能力', 'ACTIVE', 4
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `v2_saas_plan` WHERE `plan_code` = 'STANDALONE_AI');

INSERT INTO `v2_saas_plan_version` (`plan_id`, `version_no`, `monthly_price_fen`, `yearly_price_fen`, `feature_flags_json`, `quota_limits_json`, `is_active`)
SELECT p.`id`, 1, 0, 0,
  '{"pos.order.create":true,"pos.checkout":true,"pos.refund":true,"pos.order.history.basic":true,"pos.kds.operate":true,"pos.daily.settle":true,"analytics.history.view":false,"analytics.product.view":false,"analytics.cost.view":false,"data.import.csv":false,"data.export.basic":false,"ai.diagnosis.run":false,"ai.report.daily":false,"ai.report.weekly":false,"ai.chat.use":false,"billing.manage":true}',
  '{"max_stores":1,"history_days":7,"ai.diagnosis.run":0,"ai.chat.use":0,"data.import.csv":0}',
  1
FROM `v2_saas_plan` p
WHERE p.`plan_code` = 'FREE'
  AND NOT EXISTS (SELECT 1 FROM `v2_saas_plan_version` pv WHERE pv.`plan_id` = p.`id` AND pv.`version_no` = 1);

INSERT INTO `v2_saas_plan_version` (`plan_id`, `version_no`, `monthly_price_fen`, `yearly_price_fen`, `feature_flags_json`, `quota_limits_json`, `is_active`)
SELECT p.`id`, 1, 5900, 59000,
  '{"pos.order.create":true,"pos.checkout":true,"pos.refund":true,"pos.order.history.basic":true,"pos.kds.operate":true,"pos.daily.settle":true,"analytics.history.view":true,"analytics.product.view":true,"analytics.cost.view":true,"data.import.csv":true,"data.export.basic":true,"ai.diagnosis.run":false,"ai.report.daily":false,"ai.report.weekly":false,"ai.chat.use":false,"billing.manage":true}',
  '{"max_stores":5,"history_days":365,"ai.diagnosis.run":0,"ai.chat.use":0,"data.import.csv":30}',
  1
FROM `v2_saas_plan` p
WHERE p.`plan_code` = 'PRO'
  AND NOT EXISTS (SELECT 1 FROM `v2_saas_plan_version` pv WHERE pv.`plan_id` = p.`id` AND pv.`version_no` = 1);

INSERT INTO `v2_saas_plan_version` (`plan_id`, `version_no`, `monthly_price_fen`, `yearly_price_fen`, `feature_flags_json`, `quota_limits_json`, `is_active`)
SELECT p.`id`, 1, 14900, 149000,
  '{"pos.order.create":true,"pos.checkout":true,"pos.refund":true,"pos.order.history.basic":true,"pos.kds.operate":true,"pos.daily.settle":true,"analytics.history.view":true,"analytics.product.view":true,"analytics.cost.view":true,"data.import.csv":true,"data.export.basic":true,"ai.diagnosis.run":true,"ai.report.daily":true,"ai.report.weekly":true,"ai.chat.use":true,"billing.manage":true}',
  '{"max_stores":20,"history_days":1095,"ai.diagnosis.run":200,"ai.chat.use":300,"data.import.csv":100}',
  1
FROM `v2_saas_plan` p
WHERE p.`plan_code` = 'AI_OPS'
  AND NOT EXISTS (SELECT 1 FROM `v2_saas_plan_version` pv WHERE pv.`plan_id` = p.`id` AND pv.`version_no` = 1);

INSERT INTO `v2_saas_plan_version` (`plan_id`, `version_no`, `monthly_price_fen`, `yearly_price_fen`, `feature_flags_json`, `quota_limits_json`, `is_active`)
SELECT p.`id`, 1, 9900, 99000,
  '{"pos.order.create":true,"pos.checkout":true,"pos.refund":true,"pos.order.history.basic":true,"pos.kds.operate":true,"pos.daily.settle":true,"analytics.history.view":true,"analytics.product.view":true,"analytics.cost.view":true,"data.import.csv":true,"data.export.basic":true,"ai.diagnosis.run":true,"ai.report.daily":true,"ai.report.weekly":true,"ai.chat.use":true,"billing.manage":true}',
  '{"max_stores":10,"history_days":730,"ai.diagnosis.run":120,"ai.chat.use":200,"data.import.csv":100}',
  1
FROM `v2_saas_plan` p
WHERE p.`plan_code` = 'STANDALONE_AI'
  AND NOT EXISTS (SELECT 1 FROM `v2_saas_plan_version` pv WHERE pv.`plan_id` = p.`id` AND pv.`version_no` = 1);
