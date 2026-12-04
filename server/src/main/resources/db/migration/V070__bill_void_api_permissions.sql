-- WI-091: 账单作废与关联数据一致性接口权限

INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`) VALUES
('GET', '/admin/orders/*/void/preview', 'order:operate|cashier:operate', '账单作废预检查与预览'),
('POST', '/admin/orders/*/void/preview', 'order:operate|cashier:operate', '账单作废预检查与预览POST兼容'),
('GET', '/admin/order/*/void/preview', 'order:operate|cashier:operate', '账单作废预检查与预览单数路径'),
('POST', '/admin/order/*/void/preview', 'order:operate|cashier:operate', '账单作废预检查与预览单数路径POST兼容'),
('GET', '/admin/order/void/preview', 'order:operate|cashier:operate', '账单作废预检查与预览查询参数路径'),
('POST', '/admin/order/void/preview', 'order:operate|cashier:operate', '账单作废预检查与预览查询参数POST路径'),
('POST', '/admin/orders/*/void', 'order:operate|cashier:operate', '提交账单作废'),
('POST', '/admin/order/*/void', 'order:operate|cashier:operate', '提交账单作废单数路径'),
('POST', '/admin/orders/void', 'order:operate|cashier:operate', '提交账单作废通用路径'),
('POST', '/admin/order/void', 'order:operate|cashier:operate', '提交账单作废通用单数路径'),
('GET', '/admin/orders/void/*', 'order:view|cashier:operate', '查询作废工单详情与时间线'),
('GET', '/admin/order/void/*', 'order:view|cashier:operate', '查询作废工单详情与时间线单数路径'),

('GET', '/cashier/orders/*/void/preview', 'order:operate|cashier:operate', '收银端账单作废预检预览'),
('POST', '/cashier/orders/*/void/preview', 'order:operate|cashier:operate', '收银端账单作废预检预览POST'),
('GET', '/cashier/order/*/void/preview', 'order:operate|cashier:operate', '收银端账单作废预检预览单数路径'),
('POST', '/cashier/order/*/void/preview', 'order:operate|cashier:operate', '收银端账单作废预检预览单数POST'),
('POST', '/cashier/orders/*/void', 'order:operate|cashier:operate', '收银端提交账单作废'),
('POST', '/cashier/order/*/void', 'order:operate|cashier:operate', '收银端提交账单作废单数路径'),
('POST', '/cashier/orders/void', 'order:operate|cashier:operate', '收银端提交账单作废通用路径'),
('POST', '/cashier/order/void', 'order:operate|cashier:operate', '收银端提交账单作废通用单数路径'),
('GET', '/cashier/orders/void/*', 'order:view|cashier:operate', '收银端查询作废工单详情'),
('GET', '/cashier/order/void/*', 'order:view|cashier:operate', '收银端查询作废工单详情单数路径'),

('GET', '/api/pos/orders/*/void/preview', 'order:operate|cashier:operate', 'POS端账单作废预检预览'),
('POST', '/api/pos/orders/*/void/preview', 'order:operate|cashier:operate', 'POS端账单作废预检预览POST'),
('POST', '/api/pos/orders/*/void', 'order:operate|cashier:operate', 'POS端提交账单作废'),
('POST', '/api/pos/orders/void', 'order:operate|cashier:operate', 'POS端提交账单作废通用路径'),
('GET', '/api/pos/orders/void/*', 'order:view|cashier:operate', 'POS端查询作废工单详情')
ON DUPLICATE KEY UPDATE `permission_code` = VALUES(`permission_code`), `remark` = VALUES(`remark`);
