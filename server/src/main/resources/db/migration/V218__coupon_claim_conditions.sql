-- V218: 领券中心优惠券领取条件（MySQL 5.7 / 8.0 幂等兼容）
-- 支持：NONE(无条件)、NEW_USER(新客专享)、BIND_PHONE(绑定手机)、MEMBER_ONLY(会员专享)、
--      BIRTHDAY_MONTH(生日月专享)、MIN_ORDERS(消费满N单)、INVITE_COUNT(邀请N位好友)。

SET @db = DATABASE();

SET @has_cond_type = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 't_coupon' AND COLUMN_NAME = 'claim_condition_type'
);
SET @sql_ct = IF(
  @has_cond_type = 0,
  'ALTER TABLE t_coupon ADD COLUMN claim_condition_type VARCHAR(32) NOT NULL DEFAULT ''NONE'' COMMENT ''领券中心领取条件：NONE/NEW_USER/BIND_PHONE/MEMBER_ONLY/BIRTHDAY_MONTH/MIN_ORDERS/INVITE_COUNT''',
  'SELECT 1'
);
PREPARE stmt_ct FROM @sql_ct;
EXECUTE stmt_ct;
DEALLOCATE PREPARE stmt_ct;

SET @has_cond_val = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 't_coupon' AND COLUMN_NAME = 'claim_condition_value'
);
SET @sql_cv = IF(
  @has_cond_val = 0,
  'ALTER TABLE t_coupon ADD COLUMN claim_condition_value INT NOT NULL DEFAULT 0 COMMENT ''领取条件阈值（如消费满N单/邀请满N人）''',
  'SELECT 1'
);
PREPARE stmt_cv FROM @sql_cv;
EXECUTE stmt_cv;
DEALLOCATE PREPARE stmt_cv;
