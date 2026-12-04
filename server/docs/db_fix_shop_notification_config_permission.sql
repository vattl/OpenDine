-- ============================================================
-- 修复：PUT /admin/shop/notification-config 返回 403「接口权限未配置」
-- 根因：t_api_permission 唯一键 uk_path_pattern 仅锁 path_pattern（一 path 一条，不区分 method）；
--       V053__unified_realtime_notification_channel.sql 中先执行了 GET /admin/shop/notification-config 插入，
--       后续插入的 '*' 和 'PUT' 触发 uk_path_pattern 唯一键冲突，ON DUPLICATE KEY UPDATE 仅更新了权限码但未更新 method，
--       导致数据库中该路径记录的 method 依然为 'GET'。
--       收银端/管理端在发起 PUT /admin/shop/notification-config 时，DbApiPermissionMapping 无法按 PUT 或 * 匹配到记录，
--       触发 SysInterceptor 步骤 4 失败关闭（Fail-Closed），返回 403 接口权限未配置。
--
-- 修复内容（幂等，可重复执行）：
--   1) 将 /admin/shop/notification-config 收敛为 method='*'，权限码配置为
--      'shop:manage|order:config|settings:manage|cashier:operate'（满足收银员 cashier:operate、店长/管理员与超管操作）
--   2) 修复其他受 uk_path_pattern 影响的断点方法收敛为 '*'
--
-- 执行说明：
--   直接在生产数据库（如 api.opendine.example.com 对应 MySQL 库）执行下方 SQL 即可；
--   执行完毕后，调用 POST /admin/rbac/api-permissions/reload 或重启服务端以即时生效缓存。
-- ============================================================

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

-- 修复其他因 uk_path_pattern 导致 method 锁死为单个 HTTP 谓词的接口映射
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
