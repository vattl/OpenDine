-- V066: Optimize shop member isolation and lookup indexes
-- Accelerate POST /admin/order/getUserInfo, /admin/order/getAllUser, and member statistics

SET @dbname = DATABASE();

-- 1. t_order: idx_order_shop_openid (shop_id, openid)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_order' AND index_name = 'idx_order_shop_openid') = 0,
  'ALTER TABLE `t_order` ADD INDEX `idx_order_shop_openid` (`shop_id`, `openid`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2. t_order: idx_order_shop_pay_openid (shop_id, pay_openid)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_order' AND index_name = 'idx_order_shop_pay_openid') = 0,
  'ALTER TABLE `t_order` ADD INDEX `idx_order_shop_pay_openid` (`shop_id`, `pay_openid`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3. t_member_recharge: idx_recharge_shop_openid (shop_id, openid)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_member_recharge' AND index_name = 'idx_recharge_shop_openid') = 0,
  'ALTER TABLE `t_member_recharge` ADD INDEX `idx_recharge_shop_openid` (`shop_id`, `openid`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 4. t_member_recharge: idx_recharge_shop_user (shop_id, user_id)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_member_recharge' AND index_name = 'idx_recharge_shop_user') = 0,
  'ALTER TABLE `t_member_recharge` ADD INDEX `idx_recharge_shop_user` (`shop_id`, `user_id`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
