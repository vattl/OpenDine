-- V213: Admin courier platform encrypted credentials, per-shop built-in ZSQ seed, and idempotent invoice token columns

-- 1. Idempotently add missing V050 / V052 columns and index on t_order_invoice
SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 't_order_invoice') > 0
  AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_order_invoice' AND column_name = 'token_hash') = 0,
  'ALTER TABLE `t_order_invoice` ADD COLUMN `token_hash` VARCHAR(64) NULL COMMENT ''访问token SHA-256哈希''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 't_order_invoice') > 0
  AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_order_invoice' AND column_name = 'token_expire_at') = 0,
  'ALTER TABLE `t_order_invoice` ADD COLUMN `token_expire_at` DATETIME NULL COMMENT ''token有效期截止时间''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 't_order_invoice') > 0
  AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_order_invoice' AND column_name = 'token_used_at') = 0,
  'ALTER TABLE `t_order_invoice` ADD COLUMN `token_used_at` DATETIME NULL COMMENT ''token首次提交/使用时间''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 't_order_invoice') > 0
  AND (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 't_order_invoice' AND index_name = 'idx_token_hash') = 0,
  'ALTER TABLE `t_order_invoice` ADD KEY `idx_token_hash` (`token_hash`)',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 't_order_invoice') > 0
  AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_order_invoice' AND column_name = 'card_id') = 0,
  'ALTER TABLE `t_order_invoice` ADD COLUMN `card_id` VARCHAR(64) NULL COMMENT ''微信发票卡券模板ID''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 't_order_invoice') > 0
  AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_order_invoice' AND column_name = 'card_code') = 0,
  'ALTER TABLE `t_order_invoice` ADD COLUMN `card_code` VARCHAR(64) NULL COMMENT ''微信卡包卡券Code''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 't_order_invoice') > 0
  AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_order_invoice' AND column_name = 'fapiao_media_id') = 0,
  'ALTER TABLE `t_order_invoice` ADD COLUMN `fapiao_media_id` VARCHAR(128) NULL COMMENT ''微信发票文件媒体ID''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 't_order_invoice') > 0
  AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_order_invoice' AND column_name = 'card_insert_status') = 0,
  'ALTER TABLE `t_order_invoice` ADD COLUMN `card_insert_status` VARCHAR(32) NOT NULL DEFAULT ''NOT_ATTEMPTED'' COMMENT ''卡包插卡状态''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 't_order_invoice') > 0
  AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_order_invoice' AND column_name = 'card_insert_msg') = 0,
  'ALTER TABLE `t_order_invoice` ADD COLUMN `card_insert_msg` VARCHAR(512) NULL COMMENT ''卡包插卡结果说明''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 't_order_invoice') > 0
  AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_order_invoice' AND column_name = 'card_inserted_at') = 0,
  'ALTER TABLE `t_order_invoice` ADD COLUMN `card_inserted_at` DATETIME NULL COMMENT ''卡包插入完成时间''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2. Ensure t_takeout_courier_platform exists and extend with built-in + encrypted credential columns
CREATE TABLE IF NOT EXISTS `t_takeout_courier_platform` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `shop_id` INT NOT NULL,
  `platform_code` VARCHAR(64) NOT NULL,
  `platform_name` VARCHAR(100) NOT NULL,
  `integration_type` VARCHAR(32) NOT NULL DEFAULT 'DIRECT_API',
  `api_base_url` VARCHAR(255) DEFAULT NULL,
  `merchant_code` VARCHAR(128) DEFAULT NULL,
  `base_fee_fen` INT NOT NULL DEFAULT 500,
  `auto_dispatch` TINYINT(1) NOT NULL DEFAULT 0,
  `enabled` TINYINT(1) NOT NULL DEFAULT 1,
  `is_builtin` TINYINT(1) NOT NULL DEFAULT 0,
  `account_username` VARCHAR(128) DEFAULT NULL,
  `account_password_cipher` VARCHAR(512) DEFAULT NULL,
  `account_role` VARCHAR(32) NOT NULL DEFAULT 'merchant',
  `login_mode` VARCHAR(32) NOT NULL DEFAULT 'password',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_shop_platform_code` (`shop_id`, `platform_code`),
  KEY `idx_courier_shop_enabled` (`shop_id`, `enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Delivery courier platform configurations and encrypted credentials';

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_takeout_courier_platform' AND column_name = 'is_builtin') = 0,
  'ALTER TABLE `t_takeout_courier_platform` ADD COLUMN `is_builtin` TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''是否系统内置运力(1=内置,0=自定义)''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_takeout_courier_platform' AND column_name = 'account_username') = 0,
  'ALTER TABLE `t_takeout_courier_platform` ADD COLUMN `account_username` VARCHAR(128) NULL COMMENT ''运力平台账号/手机号''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_takeout_courier_platform' AND column_name = 'account_password_cipher') = 0,
  'ALTER TABLE `t_takeout_courier_platform` ADD COLUMN `account_password_cipher` VARCHAR(512) NULL COMMENT ''运力平台密码AES-256-GCM密文''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_takeout_courier_platform' AND column_name = 'account_role') = 0,
  'ALTER TABLE `t_takeout_courier_platform` ADD COLUMN `account_role` VARCHAR(32) NOT NULL DEFAULT ''merchant'' COMMENT ''登录角色: merchant|partner''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 't_takeout_courier_platform' AND column_name = 'login_mode') = 0,
  'ALTER TABLE `t_takeout_courier_platform` ADD COLUMN `login_mode` VARCHAR(32) NOT NULL DEFAULT ''password'' COMMENT ''登录模式: password|sms''',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Deduplicate any pre-existing duplicate (shop_id, platform_code) rows before adding uk_shop_platform_code
DELETE p1 FROM `t_takeout_courier_platform` p1
INNER JOIN `t_takeout_courier_platform` p2
  ON p1.`shop_id` = p2.`shop_id`
 AND p1.`platform_code` = p2.`platform_code`
 AND p1.`id` > p2.`id`;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 't_takeout_courier_platform' AND index_name = 'uk_shop_platform_code') = 0,
  'ALTER TABLE `t_takeout_courier_platform` ADD UNIQUE KEY `uk_shop_platform_code` (`shop_id`, `platform_code`)',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3. Seed built-in ZSQ row for all shops in t_shop where missing
UPDATE `t_takeout_courier_platform`
SET `is_builtin` = 1
WHERE `platform_code` = 'ZSQ' AND `is_builtin` = 0;

SET @ddl = IF(
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 't_shop') > 0,
  'INSERT INTO `t_takeout_courier_platform` (`shop_id`, `platform_code`, `platform_name`, `integration_type`, `api_base_url`, `base_fee_fen`, `auto_dispatch`, `enabled`, `is_builtin`, `account_role`, `login_mode`) SELECT s.`id`, ''ZSQ'', ''真省钱聚合运力'', ''AGGREGATOR'', ''https://zsq.wlhulian.com/api'', 500, 0, 1, 1, ''merchant'', ''password'' FROM `t_shop` s WHERE NOT EXISTS (SELECT 1 FROM `t_takeout_courier_platform` p WHERE p.`shop_id` = s.`id` AND p.`platform_code` = ''ZSQ'')',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 4. Idempotent API permission mappings for courier platform update and invoice card retry
INSERT IGNORE INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`) VALUES
('PUT',  '/admin/takeout/platforms/*',          'order:config',                       'Update delivery courier platform configuration and credentials'),
('PUT',  '/admin/takeout/platforms/*$',         'order:config',                       'Update delivery courier platform configuration and credentials'),
('POST', '/admin/order/invoice/insert-card',    'order:operate|order:invoice:operate', 'Retry pushing issued invoice to WeChat card package');
