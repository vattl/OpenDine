-- V073: 测试数据隔离与单笔标记接口权限配置 (WI-093 / WI-094)

-- 1. 确保细粒度测试数据管理权限存在于 t_permission 字典
INSERT IGNORE INTO `t_permission`
(`permission_code`, `permission_name`, `module`, `remark`, `sort_order`) VALUES
('order:testdata:manage', '测试数据治理', '订单', '测试订单候选预检、批量一键软隔离与恢复', 50);

-- 2. 绑定测试数据治理权限至管理角色
INSERT IGNORE INTO `t_role_permission` (`role_id`, `permission_id`)
SELECT role_row.id, permission_row.id
FROM `t_role` role_row
JOIN `t_permission` permission_row ON permission_row.permission_code IN (
  'order:testdata:manage'
)
WHERE role_row.role_code IN (
  'super_admin', 'owner', 'admin', 'boss', 'store_manager', 'shop_manager', 'shop_admin'
);

-- 3. 注册接口权限映射表 t_api_permission
INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`) VALUES
('*', '/admin/test-data/preview', 'order:operate|cashier:operate|admin:manage', '测试订单候选预检与影响预估'),
('*', '/admin/test-data/isolate', 'order:testdata:manage|order:operate|admin:manage', '批量一键财务软隔离测试订单'),
('*', '/admin/test-data/restore', 'order:testdata:manage|order:operate|admin:manage', '批量恢复已隔离测试订单'),
('*', '/admin/test-data/mark-single', 'order:operate|cashier:operate', '单笔订单测试标记切换'),
('*', '/admin/test-data/logs', 'order:view|cashier:operate|admin:manage', '查询测试数据隔离审计日志')
ON DUPLICATE KEY UPDATE `method` = VALUES(`method`), `permission_code` = VALUES(`permission_code`), `remark` = VALUES(`remark`);
