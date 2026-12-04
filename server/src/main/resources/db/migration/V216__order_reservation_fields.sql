-- V215: Dine-in advance reservation order fields and admin API permissions (WI-147)
-- Idempotent INFORMATION_SCHEMA guards on t_order + INSERT IGNORE into t_api_permission.

SET @dbname = DATABASE();

-- 1. is_reservation
SET @add_is_reservation = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_order' AND COLUMN_NAME = 'is_reservation') > 0,
  'SELECT 1',
  'ALTER TABLE `t_order` ADD COLUMN `is_reservation` TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''是否堂食提前预定单: 0否 1是'''
));
PREPARE stmt FROM @add_is_reservation;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2. reservation_time
SET @add_reservation_time = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_order' AND COLUMN_NAME = 'reservation_time') > 0,
  'SELECT 1',
  'ALTER TABLE `t_order` ADD COLUMN `reservation_time` DATETIME NULL COMMENT ''堂食预约到店时间（30分钟粒度）'''
));
PREPARE stmt FROM @add_reservation_time;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3. reservation_contact_name
SET @add_res_contact_name = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_order' AND COLUMN_NAME = 'reservation_contact_name') > 0,
  'SELECT 1',
  'ALTER TABLE `t_order` ADD COLUMN `reservation_contact_name` VARCHAR(64) NULL COMMENT ''预定联系人姓名（选填）'''
));
PREPARE stmt FROM @add_res_contact_name;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 4. reservation_contact_phone
SET @add_res_contact_phone = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_order' AND COLUMN_NAME = 'reservation_contact_phone') > 0,
  'SELECT 1',
  'ALTER TABLE `t_order` ADD COLUMN `reservation_contact_phone` VARCHAR(32) NULL COMMENT ''预定预留手机号（选填）'''
));
PREPARE stmt FROM @add_res_contact_phone;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 5. reservation_stock_locked
SET @add_res_stock_locked = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_order' AND COLUMN_NAME = 'reservation_stock_locked') > 0,
  'SELECT 1',
  'ALTER TABLE `t_order` ADD COLUMN `reservation_stock_locked` TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''预定单是否已支付并锁定菜品库存: 0未锁 1已锁'''
));
PREPARE stmt FROM @add_res_stock_locked;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 6. reservation_accepted_at
SET @add_res_accepted_at = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_order' AND COLUMN_NAME = 'reservation_accepted_at') > 0,
  'SELECT 1',
  'ALTER TABLE `t_order` ADD COLUMN `reservation_accepted_at` DATETIME NULL COMMENT ''收银端手动接单确认到店时间'''
));
PREPARE stmt FROM @add_res_accepted_at;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 7. reservation_accepted_by
SET @add_res_accepted_by = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_order' AND COLUMN_NAME = 'reservation_accepted_by') > 0,
  'SELECT 1',
  'ALTER TABLE `t_order` ADD COLUMN `reservation_accepted_by` INT NULL COMMENT ''收银端手动接单管理员ID'''
));
PREPARE stmt FROM @add_res_accepted_by;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 8. Composite index idx_order_shop_reservation_status
SET @add_idx_res = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 't_order' AND INDEX_NAME = 'idx_order_shop_reservation_status') > 0,
  'SELECT 1',
  'ALTER TABLE `t_order` ADD KEY `idx_order_shop_reservation_status` (`shop_id`, `is_reservation`, `transac_status`, `order_receiving`, `reservation_time`)'
));
PREPARE stmt FROM @add_idx_res;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 9. API permission mappings
INSERT IGNORE INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`) VALUES
('GET',  '/admin/order/reservation/list',   'order:view',    '查询堂食预定单列表与待接单数量'),
('POST', '/admin/order/reservation/accept', 'order:operate', '收银端手动接单堂食预定单');
