-- V108: 注册 SaaS V1 创建租户门店接口权限
INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT '*', '/api/saas/v1/stores', 'shop:manage|admin:manage', 'SaaS V1-创建租户门店'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/stores'
);
