-- V217: 领券中心可见性开关与每人限领上限（MySQL 5.7 / 8.0 兼容）
-- 默认 center_visible = 0，避免邀请券、兑换码券、后台定向发券等内部券在领券中心公开暴露。

SET @db = DATABASE();

SET @has_center_visible = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 't_coupon' AND COLUMN_NAME = 'center_visible'
);
SET @sql_cv = IF(
  @has_center_visible = 0,
  'ALTER TABLE t_coupon ADD COLUMN center_visible TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''是否在领券中心公开可领：0-否（仅定向/兑换码/邀请发放） 1-是''',
  'SELECT 1'
);
PREPARE stmt_cv FROM @sql_cv;
EXECUTE stmt_cv;
DEALLOCATE PREPARE stmt_cv;

SET @has_per_user_limit = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 't_coupon' AND COLUMN_NAME = 'per_user_limit'
);
SET @sql_pul = IF(
  @has_per_user_limit = 0,
  'ALTER TABLE t_coupon ADD COLUMN per_user_limit INT NOT NULL DEFAULT 1 COMMENT ''领券中心每人限领张数（>=1，默认1张）''',
  'SELECT 1'
);
PREPARE stmt_pul FROM @sql_pul;
EXECUTE stmt_pul;
DEALLOCATE PREPARE stmt_pul;
