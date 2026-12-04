-- V212: OpenDine V2.1 Admin Commercial Capabilities
-- 1. Custom takeout courier platforms per shop
CREATE TABLE IF NOT EXISTS `t_takeout_courier_platform` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `shop_id` INT NOT NULL,
  `platform_code` VARCHAR(64) NOT NULL,
  `platform_name` VARCHAR(100) NOT NULL,
  `integration_type` VARCHAR(32) NOT NULL DEFAULT 'DIRECT_API',
  `api_base_url` VARCHAR(255) DEFAULT NULL,
  `merchant_code` VARCHAR(128) DEFAULT NULL,
  `base_fee_fen` INT NOT NULL DEFAULT 500,
  `auto_dispatch` TINYINT(1) NOT NULL DEFAULT 0,
  `enabled` TINYINT(1) NOT NULL DEFAULT 1,
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_courier_shop_code` (`shop_id`, `platform_code`),
  KEY `idx_courier_shop_enabled` (`shop_id`, `enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Custom delivery courier platform configurations';

-- 2. Platform balance column on v2_saas_tenant (idempotent)
SET @dbname = DATABASE();
SET @add_bal_col = (SELECT IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @dbname AND TABLE_NAME = 'v2_saas_tenant' AND COLUMN_NAME = 'platform_balance_fen') > 0,
  'SELECT 1',
  'ALTER TABLE `v2_saas_tenant` ADD COLUMN `platform_balance_fen` BIGINT NOT NULL DEFAULT 0 COMMENT ''Developer platform balance in fen'''
));
PREPARE stmt FROM @add_bal_col;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3. Immutable platform super-admin ledger for tenant recharges, plan updates, and status changes
CREATE TABLE IF NOT EXISTS `v2_saas_platform_ledger` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `tenant_id` BIGINT NOT NULL,
  `entry_type` VARCHAR(32) NOT NULL COMMENT 'RECHARGE, PLAN_CHANGE, STATUS_CHANGE, REGISTER, DELETE',
  `amount_fen` BIGINT NOT NULL DEFAULT 0,
  `balance_after_fen` BIGINT NOT NULL DEFAULT 0,
  `operator_admin_id` INT DEFAULT NULL,
  `remark` VARCHAR(255) DEFAULT NULL,
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_platform_ledger_tenant` (`tenant_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS developer super-admin platform ledger';

-- 4. API permission mappings for WI-139 commercial admin endpoints (unique path_pattern)
INSERT IGNORE INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`) VALUES
('*',      '/admin/takeout/platforms',                        'order:config',       'List and create custom delivery courier platforms'),
('PUT',    '/admin/takeout/platforms/*/toggle',               'order:config',       'Toggle custom delivery courier platform'),
('DELETE', '/admin/takeout/platforms/*',                      'order:config',       'Delete custom delivery courier platform'),
('GET',    '/admin/analytics/commercial/overview',            'statistics:view',    'Commercial overview KPIs with repeat rate, refund, discount and recharge'),
('GET',    '/admin/analytics/commercial/coupon-attribution',  'coupon:manage',      'Coupon redemption attribution analytics'),
('GET',    '/admin/saas/super/tenants',                       'admin:manage',       'Super-admin list all SaaS tenants'),
('POST',   '/admin/saas/super/tenants/register',              'admin:manage',       'Super-admin register new SaaS tenant'),
('POST',   '/admin/saas/super/tenants/*/recharge',            'admin:manage',       'Super-admin recharge SaaS tenant balance'),
('PUT',    '/admin/saas/super/tenants/*/plan',                'admin:manage',       'Super-admin change SaaS tenant plan and expiry'),
('PUT',    '/admin/saas/super/tenants/*/status',              'admin:manage',       'Super-admin suspend or resume SaaS tenant'),
('DELETE', '/admin/saas/super/tenants/*',                     'admin:manage',       'Super-admin soft-delete SaaS tenant'),
('GET',    '/admin/saas/super/plans',                         'admin:manage',       'Super-admin list SaaS plans and platform ledger');
