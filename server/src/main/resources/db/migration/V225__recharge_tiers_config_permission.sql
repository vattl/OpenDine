-- V225: 注册小程序充值档位管理接口权限映射（order:config）
INSERT INTO t_api_permission (method, path_pattern, permission_code, remark)
VALUES ('*', '/admin/config/recharge-tiers', 'order:config', '查询与更新小程序会员充值档位配置')
ON DUPLICATE KEY UPDATE
  method = '*',
  permission_code = VALUES(permission_code),
  remark = VALUES(remark);
