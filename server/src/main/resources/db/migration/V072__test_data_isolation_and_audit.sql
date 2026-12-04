-- V072: Test data financial isolation, indexes, and audit logging
-- Support soft-marking test orders (is_test = 1), isolating cash/non-cash ledgers,
-- auto-healing cash drawer and daily close statistics, and logging isolation operations.

SET @dbname = DATABASE();

-- 1. 为 t_order 表添加 is_test 字段
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.columns
   WHERE table_schema = @dbname AND table_name = 't_order' AND column_name = 'is_test') = 0,
  'ALTER TABLE `t_order` ADD COLUMN `is_test` TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''是否测试数据: 0否, 1是''',
  'SELECT 1'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2. 为 t_payment_ledger 表添加 is_test 字段
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.columns
   WHERE table_schema = @dbname AND table_name = 't_payment_ledger' AND column_name = 'is_test') = 0,
  'ALTER TABLE `t_payment_ledger` ADD COLUMN `is_test` TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''是否测试数据: 0否, 1是''',
  'SELECT 1'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3. 为 t_cash_movement 表添加 is_test 字段
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.columns
   WHERE table_schema = @dbname AND table_name = 't_cash_movement' AND column_name = 'is_test') = 0,
  'ALTER TABLE `t_cash_movement` ADD COLUMN `is_test` TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''是否测试数据: 0否, 1是''',
  'SELECT 1'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 4. 添加覆盖查询联合索引
-- t_order: idx_order_shop_test_paytime
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_order' AND index_name = 'idx_order_shop_test_paytime') = 0,
  'ALTER TABLE `t_order` ADD KEY `idx_order_shop_test_paytime` (`shop_id`, `is_test`, `pay_time`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- t_payment_ledger: idx_ledger_shop_test_occurred
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_payment_ledger' AND index_name = 'idx_ledger_shop_test_occurred') = 0,
  'ALTER TABLE `t_payment_ledger` ADD KEY `idx_ledger_shop_test_occurred` (`shop_id`, `is_test`, `occurred_at`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- t_cash_movement: idx_cash_movement_shop_test
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_cash_movement' AND index_name = 'idx_cash_movement_shop_test') = 0,
  'ALTER TABLE `t_cash_movement` ADD KEY `idx_cash_movement_shop_test` (`shop_id`, `is_test`, `occurred_at`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 5. 创建测试数据隔离审计日志表
CREATE TABLE IF NOT EXISTS `t_test_data_isolation_log` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `shop_id` int NOT NULL COMMENT '门店ID',
    `action_type` varchar(32) NOT NULL COMMENT '动作类型: ISOLATE(批量隔离), RESTORE(批量恢复), MARK_SINGLE(单笔标记)',
    `operator_id` int DEFAULT NULL COMMENT '操作人管理员ID',
    `operator_name` varchar(64) DEFAULT NULL COMMENT '操作人姓名',
    `affected_order_count` int NOT NULL DEFAULT 0 COMMENT '受影响订单笔数',
    `affected_amount_fen` bigint NOT NULL DEFAULT 0 COMMENT '受影响实付金额(分)',
    `affected_cash_fen` bigint NOT NULL DEFAULT 0 COMMENT '受影响现金金额(分)',
    `rollback_member_assets` tinyint(1) NOT NULL DEFAULT 0 COMMENT '是否回滚会员储值/积分: 0否, 1是',
    `order_ids_json` text DEFAULT NULL COMMENT '涉及订单ID列表(JSON)',
    `remark` varchar(255) DEFAULT NULL COMMENT '备注或原因说明',
    `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_isolation_log_shop_created` (`shop_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='测试数据隔离与恢复审计日志表';
