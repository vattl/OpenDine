-- GET paths use the exact-match suffix to coexist with POST under the unique path key.
INSERT INTO t_api_permission (method, path_pattern, permission_code) VALUES
('GET', '/cashier/menu/dishes$', 'dish:manage|cashier:operate'),
('POST', '/cashier/menu/dishes', 'dish:manage|cashier:operate'),
('GET', '/cashier/takeout/delivery/list$', 'order:view'),
('POST', '/cashier/takeout/delivery/list', 'order:view')
ON DUPLICATE KEY UPDATE method=VALUES(method), permission_code=VALUES(permission_code);
