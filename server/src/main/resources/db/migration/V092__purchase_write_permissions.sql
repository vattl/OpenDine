INSERT INTO t_api_permission (method, path_pattern, permission_code) VALUES
('*', '/admin/inventory/purchases', 'inventory:manage'),
('GET', '/admin/inventory/purchases$', 'inventory:view|inventory:manage'),
('*', '/admin/inventory/purchases/', 'inventory:manage')
ON DUPLICATE KEY UPDATE method=VALUES(method), permission_code=VALUES(permission_code);
