-- V214: Member recharge ledger hardening (WI-145)
-- Adds biz_type (RECHARGE | ADMIN_DEDUCT), payment_method (CASH | WECHAT | ALIPAY | CARD | OTHER),
-- idempotency_key (with UNIQUE index), composite reporting index, and idempotent historical backfill.

SET @dbname = DATABASE();

-- 1. Add biz_type column
SET @add_biz_type = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_member_recharge' AND COLUMN_NAME = 'biz_type') > 0,
  'SELECT 1',
  'ALTER TABLE `t_member_recharge` ADD COLUMN `biz_type` VARCHAR(24) NOT NULL DEFAULT ''RECHARGE'' COMMENT ''RECHARGE | ADMIN_DEDUCT'' AFTER `channel`'
));
PREPARE stmt FROM @add_biz_type;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2. Add payment_method column
SET @add_payment_method = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_member_recharge' AND COLUMN_NAME = 'payment_method') > 0,
  'SELECT 1',
  'ALTER TABLE `t_member_recharge` ADD COLUMN `payment_method` VARCHAR(32) DEFAULT NULL COMMENT ''CASH | WECHAT | ALIPAY | CARD | OTHER'' AFTER `biz_type`'
));
PREPARE stmt FROM @add_payment_method;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3. Add idempotency_key column
SET @add_idempotency_key = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_member_recharge' AND COLUMN_NAME = 'idempotency_key') > 0,
  'SELECT 1',
  'ALTER TABLE `t_member_recharge` ADD COLUMN `idempotency_key` VARCHAR(64) DEFAULT NULL COMMENT ''Client idempotency key for manual recharge/deduct'' AFTER `payment_method`'
));
PREPARE stmt FROM @add_idempotency_key;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 4. Add UNIQUE index uk_member_recharge_idempotency_key
SET @add_uk_idem = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_member_recharge' AND INDEX_NAME = 'uk_member_recharge_idempotency_key') > 0,
  'SELECT 1',
  'ALTER TABLE `t_member_recharge` ADD UNIQUE KEY `uk_member_recharge_idempotency_key` (`idempotency_key`)'
));
PREPARE stmt FROM @add_uk_idem;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 5. Add composite reporting index idx_recharge_shop_biz_status_pay
SET @add_idx_report = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_member_recharge' AND INDEX_NAME = 'idx_recharge_shop_biz_status_pay') > 0,
  'SELECT 1',
  'ALTER TABLE `t_member_recharge` ADD KEY `idx_recharge_shop_biz_status_pay` (`shop_id`, `biz_type`, `status`, `pay_time`)'
));
PREPARE stmt FROM @add_idx_report;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 6. Idempotent historical backfill
UPDATE `t_member_recharge`
SET `biz_type` = 'ADMIN_DEDUCT'
WHERE (`recharge_amount` < 0 OR `gift_amount` < 0 OR `total_amount` < 0)
  AND (`biz_type` IS NULL OR `biz_type` <> 'ADMIN_DEDUCT');

UPDATE `t_member_recharge`
SET `biz_type` = 'RECHARGE'
WHERE `biz_type` IS NULL;

UPDATE `t_member_recharge`
SET `payment_method` = 'WECHAT'
WHERE `channel` = 'wechat'
  AND `payment_method` IS NULL;

UPDATE `t_member_recharge`
SET `payment_method` = 'OTHER'
WHERE `channel` = 'admin'
  AND `biz_type` = 'RECHARGE'
  AND `payment_method` IS NULL;
