-- V068: Optimize order, order_detail, and member_recharge core query indexes
-- Fix slow queries in cashier order list, shift/daily close aggregation, dish sales report, and recharge list

SET @dbname = DATABASE();

-- 1. t_order: idx_order_shop_order_time (shop_id, order_time)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_order' AND index_name = 'idx_order_shop_order_time') = 0,
  'ALTER TABLE `t_order` ADD INDEX `idx_order_shop_order_time` (`shop_id`, `order_time`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2. t_order: idx_order_shop_pay_time (shop_id, pay_time)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_order' AND index_name = 'idx_order_shop_pay_time') = 0,
  'ALTER TABLE `t_order` ADD INDEX `idx_order_shop_pay_time` (`shop_id`, `pay_time`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3. t_order: idx_order_shop_status_table (shop_id, transac_status, table_number)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_order' AND index_name = 'idx_order_shop_status_table') = 0,
  'ALTER TABLE `t_order` ADD INDEX `idx_order_shop_status_table` (`shop_id`, `transac_status`, `table_number`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 4. t_order: idx_order_table_status (table_number, transac_status)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_order' AND index_name = 'idx_order_table_status') = 0,
  'ALTER TABLE `t_order` ADD INDEX `idx_order_table_status` (`table_number`, `transac_status`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 5. t_order_detail: idx_detail_mid_total (mId, total_price)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_order_detail' AND index_name = 'idx_detail_mid_total') = 0,
  'ALTER TABLE `t_order_detail` ADD INDEX `idx_detail_mid_total` (`mId`, `total_price`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 6. t_order_detail: idx_detail_cid (cid)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_order_detail' AND index_name = 'idx_detail_cid') = 0,
  'ALTER TABLE `t_order_detail` ADD INDEX `idx_detail_cid` (`cid`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 7. t_order_detail: idx_detail_name (name)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_order_detail' AND index_name = 'idx_detail_name') = 0,
  'ALTER TABLE `t_order_detail` ADD INDEX `idx_detail_name` (`name`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 8. t_member_recharge: idx_recharge_shop_created (shop_id, created_at)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_member_recharge' AND index_name = 'idx_recharge_shop_created') = 0,
  'ALTER TABLE `t_member_recharge` ADD INDEX `idx_recharge_shop_created` (`shop_id`, `created_at`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 9. t_member_recharge: idx_recharge_shop_status_created (shop_id, status, created_at)
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_member_recharge' AND index_name = 'idx_recharge_shop_status_created') = 0,
  'ALTER TABLE `t_member_recharge` ADD INDEX `idx_recharge_shop_status_created` (`shop_id`, `status`, `created_at`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
