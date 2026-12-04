-- WI-078-FIX: Fix PUT /admin/shop/notification-config permission mapping and uk_path_pattern method convergence
--
-- Root Cause:
--   t_api_permission has UNIQUE KEY uk_path_pattern (path_pattern).
--   In V053, GET was inserted before '*' and PUT. Duplicate key handling updated permission_code
--   but did not update method, leaving the row locked to method='GET'.
--   SysInterceptor fails closed on PUT /admin/shop/notification-config with 403 "接口权限未配置".
--
-- Resolution:
--   1) Converge /admin/shop/notification-config to method='*' with permission_code:
--      'shop:manage|order:config|settings:manage|cashier:operate'
--   2) Ensure affected endpoints from V051, V053, V070 are also converged to method='*'

UPDATE `t_api_permission`
SET `method` = '*',
    `permission_code` = 'shop:manage|order:config|settings:manage|cashier:operate',
    `remark` = '查询/保存门店消息与出餐超时动态阈值配置'
WHERE `path_pattern` = '/admin/shop/notification-config';

INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT '*', '/admin/shop/notification-config', 'shop:manage|order:config|settings:manage|cashier:operate', '查询/保存门店消息与出餐超时动态阈值配置'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission` WHERE `path_pattern` = '/admin/shop/notification-config'
);

-- Converge other multi-method endpoints to method='*' to prevent similar fail-closed 403 errors
UPDATE `t_api_permission`
SET `method` = '*'
WHERE `path_pattern` IN (
    '/cashier/notifications/sync',
    '/cashier/notifications/ack',
    '/api/v1/notifications/sync',
    '/api/v1/notifications/ack',
    '/admin/orders/*/void/preview',
    '/admin/order/*/void/preview',
    '/admin/order/void/preview',
    '/cashier/orders/*/void/preview',
    '/cashier/order/*/void/preview',
    '/api/pos/orders/*/void/preview',
    '/admin/order/invoice/list',
    '/admin/order/invoice/reject',
    '/admin/order/invoice/issue',
    '/admin/order/invoice/insert-card'
);
