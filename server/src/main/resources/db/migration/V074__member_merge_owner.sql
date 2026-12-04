-- V074: Add non-destructive member merge ownership chain metadata on t_user (WI-105 / F09)
-- Idempotent DDL for MySQL 8+. Preserves all existing wallet and user data.
-- Rollback note: Only drop merged_into_user_id / merged_at if SELECT COUNT(*) FROM t_user WHERE merged_into_user_id IS NOT NULL is 0.

SET @col_merged_into_exists = (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 't_user'
      AND COLUMN_NAME = 'merged_into_user_id'
);
SET @ddl_merged_into = IF(
    @col_merged_into_exists = 0,
    'ALTER TABLE t_user ADD COLUMN merged_into_user_id INT NULL DEFAULT NULL COMMENT ''合并目标主账号ID''',
    'SELECT 1'
);
PREPARE stmt_merged_into FROM @ddl_merged_into;
EXECUTE stmt_merged_into;
DEALLOCATE PREPARE stmt_merged_into;

SET @col_merged_at_exists = (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 't_user'
      AND COLUMN_NAME = 'merged_at'
);
SET @ddl_merged_at = IF(
    @col_merged_at_exists = 0,
    'ALTER TABLE t_user ADD COLUMN merged_at DATETIME NULL DEFAULT NULL COMMENT ''账号合并完成时间''',
    'SELECT 1'
);
PREPARE stmt_merged_at FROM @ddl_merged_at;
EXECUTE stmt_merged_at;
DEALLOCATE PREPARE stmt_merged_at;

SET @idx_merged_into_exists = (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 't_user'
      AND INDEX_NAME = 'idx_user_merged_into'
);
SET @ddl_idx_merged_into = IF(
    @idx_merged_into_exists = 0,
    'ALTER TABLE t_user ADD INDEX idx_user_merged_into (merged_into_user_id)',
    'SELECT 1'
);
PREPARE stmt_idx_merged_into FROM @ddl_idx_merged_into;
EXECUTE stmt_idx_merged_into;
DEALLOCATE PREPARE stmt_idx_merged_into;
