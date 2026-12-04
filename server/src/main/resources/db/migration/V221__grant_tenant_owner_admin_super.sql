-- WI-154: 为租户超级管理员 (tenant_owner) 补授商户级超管权限码 admin:super（解锁店铺配置、历史账单、支付配置、应收挂账等全部本租户管理能力）
INSERT INTO t_permission (permission_code, permission_name, module)
SELECT 'admin:super', '商户超级管理权限', 'system'
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM t_permission WHERE permission_code = 'admin:super');

INSERT IGNORE INTO t_role_permission (role_id, permission_id)
SELECT r.id, p.id
FROM t_role r
JOIN t_permission p ON p.permission_code = 'admin:super'
WHERE r.role_code = 'tenant_owner';
