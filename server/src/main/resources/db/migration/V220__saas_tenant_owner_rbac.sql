-- WI-153: SaaS 两层超管解耦（平台超管 super_admin vs 租户超管 tenant_owner）
-- 1. 新增系统内置角色 tenant_owner（租户超级管理员）
INSERT INTO t_role (role_code, role_name, remark, sort_order, version)
SELECT 'tenant_owner', '租户超级管理员', 'SaaS 租户创始人/老板：拥有本租户全量业务权限，严格隔离于本租户名下门店', 1, 1
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM t_role WHERE role_code = 'tenant_owner');

-- 2. 为 tenant_owner 授予全量商户级业务权限（排除平台级超管保留权限码）
INSERT IGNORE INTO t_role_permission (role_id, permission_id)
SELECT r.id, p.id
FROM t_role r
JOIN t_permission p
  ON p.permission_code NOT IN ('platform:super', 'admin:super')
WHERE r.role_code = 'tenant_owner';

-- 3. 存量已通过模式 C 自助注册的 SaaS 租户 OWNER 账号平滑升级为 tenant_owner（不动平台 super_admin）
INSERT IGNORE INTO t_admin_role (admin_id, role_id)
SELECT m.legacy_admin_id, r_owner.id
FROM v2_saas_member m
JOIN t_role r_owner ON r_owner.role_code = 'tenant_owner'
WHERE m.role_code = 'OWNER'
  AND m.status = 'ACTIVE'
  AND m.legacy_admin_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1
      FROM t_admin_role ar
      JOIN t_role r_super ON r_super.id = ar.role_id
      WHERE ar.admin_id = m.legacy_admin_id
        AND r_super.role_code = 'super_admin'
  );
