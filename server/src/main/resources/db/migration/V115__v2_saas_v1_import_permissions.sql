-- V115: 注册 SaaS V1 数据导入与质量健康接口权限
INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT 'POST', '/api/saas/v1/imports/csv', 'shop:manage|admin:manage', 'SaaS V1-CSV历史订单导入'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/imports/csv'
);

INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT 'GET', '/api/saas/v1/imports/batches', 'shop:manage|admin:manage', 'SaaS V1-导入批次列表'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/imports/batches'
);

INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT 'GET', '/api/saas/v1/imports/batches/*', 'shop:manage|admin:manage', 'SaaS V1-导入批次详情'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/imports/batches/*'
);

INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT 'POST', '/api/saas/v1/imports/batches/*/rollback', 'shop:manage|admin:manage', 'SaaS V1-撤销导入批次'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/imports/batches/*/rollback'
);

INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT 'GET', '/api/saas/v1/imports/health', 'shop:manage|admin:manage', 'SaaS V1-数据源健康度汇总'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/imports/health'
);
