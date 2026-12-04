-- V067: Optimize user table and member lookup indexes
-- Accelerate member search (phone/query), member list paging, and store member validation

SET @dbname = DATABASE();

-- 1. t_user: idx_user_phone (phone)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_user' AND index_name = 'idx_user_phone') = 0,
  'ALTER TABLE `t_user` ADD INDEX `idx_user_phone` (`phone`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2. t_user: idx_user_time (time)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_user' AND index_name = 'idx_user_time') = 0,
  'ALTER TABLE `t_user` ADD INDEX `idx_user_time` (`time`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3. t_user: idx_user_phone_time (phone, time)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_user' AND index_name = 'idx_user_phone_time') = 0,
  'ALTER TABLE `t_user` ADD INDEX `idx_user_phone_time` (`phone`, `time`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 4. t_shop_member_wallet: idx_wallet_shop_user (shop_id, user_id)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_shop_member_wallet' AND index_name = 'idx_wallet_shop_user') = 0,
  'ALTER TABLE `t_shop_member_wallet` ADD INDEX `idx_wallet_shop_user` (`shop_id`, `user_id`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
