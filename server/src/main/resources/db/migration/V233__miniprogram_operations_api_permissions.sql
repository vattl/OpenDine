-- V233: 补齐小程序自动识别同步与点餐/支付控制接口权限映射
INSERT INTO t_api_permission (method, path_pattern, permission_code, remark) VALUES
  ('POST', '/admin/miniprogram/adopt-detected', 'shop:manage|order:config', '一键同步自动识别的SaaS租户小程序配置'),
  ('PUT', '/admin/miniprogram/operations', 'shop:manage|order:config|payment:config:write', '保存门店小程序点餐与线上/全渠道支付控制开关')
ON DUPLICATE KEY UPDATE
  method = VALUES(method),
  permission_code = VALUES(permission_code),
  remark = VALUES(remark);
