-- V065: 日结快照固化支付商户维度并升级联合唯一索引
-- 允许同一门店在同一营业日下对不同支付商户（及 ALL 视图）独立生成不可变日结快照

SET @dbname = DATABASE();

-- 1. 添加 merchant_key 字段 (默认 ALL)
SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=@dbname AND TABLE_NAME='t_daily_close_snapshot' AND COLUMN_NAME='merchant_key') > 0,
    'SELECT 1',
    'ALTER TABLE `t_daily_close_snapshot` ADD COLUMN `merchant_key` VARCHAR(64) NOT NULL DEFAULT ''ALL'' AFTER `shop_id`'
));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2. 安全删除旧单一唯一索引 uk_shop_business_day (若存在)，避免多商户同日关账报重复键
SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA=@dbname AND TABLE_NAME='t_daily_close_snapshot' AND INDEX_NAME='uk_shop_business_day') > 0,
    'ALTER TABLE `t_daily_close_snapshot` DROP INDEX `uk_shop_business_day`',
    'SELECT 1'
));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3. 建立联合唯一索引 uk_shop_business_day_merchant
SET @sql = (SELECT IF(
    (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA=@dbname AND TABLE_NAME='t_daily_close_snapshot' AND INDEX_NAME='uk_shop_business_day_merchant') > 0,
    'SELECT 1',
    'ALTER TABLE `t_daily_close_snapshot` ADD UNIQUE KEY `uk_shop_business_day_merchant` (`shop_id`, `business_day`, `merchant_key`)'
));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
