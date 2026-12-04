INSERT INTO t_api_permission (method, path_pattern, permission_code) VALUES
('GET', '/cashier/report/overview$', 'report:view'),
('GET', '/cashier/report/daily-dashboard$', 'report:view')
ON DUPLICATE KEY UPDATE method=VALUES(method), permission_code=VALUES(permission_code);
