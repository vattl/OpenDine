-- WI-086: Cashier WeChat payment sync and reconciliation endpoint permission

INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`) VALUES
('POST', '/cashier/order/sync-wechat', 'cashier:operate|order:operate', '收银单笔订单微信对账核验'),
('POST', '/cashier/orders/sync-wechat', 'cashier:operate|order:operate', '收银单笔订单微信对账核验复数路径'),
('POST', '/api/pos/orders/sync-wechat', 'cashier:operate|order:operate', 'POS单笔订单微信对账核验'),
('POST', '/api/pos/sync-wechat', 'cashier:operate|order:operate', 'POS单笔订单微信对账核验别名')
ON DUPLICATE KEY UPDATE `permission_code` = VALUES(`permission_code`), `remark` = VALUES(`remark`);
