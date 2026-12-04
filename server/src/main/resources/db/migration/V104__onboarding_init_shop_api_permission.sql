-- 首次使用收银系统引导与门店初始化接口权限映射
INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`) VALUES
('*', '/admin/shop/init', 'shop:manage|admin:manage', '初始化门店（创建门店、绑定管理员、初始化KDS/通知配置及默认桌台）')
ON DUPLICATE KEY UPDATE `method` = VALUES(`method`), `permission_code` = VALUES(`permission_code`), `remark` = VALUES(`remark`);
