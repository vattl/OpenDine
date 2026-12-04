-- V111: 注册 SaaS V1 平台账单与订阅购买接口权限
INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT '*', '/api/saas/v1/billing/orders', 'shop:manage|admin:manage', 'SaaS V1-创建与查询订阅账单'
FROM DUAL WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission` WHERE `path_pattern` = '/api/saas/v1/billing/orders'
);

INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT 'GET', '/api/saas/v1/billing/orders/*', 'shop:manage|admin:manage', 'SaaS V1-查询单笔账单详情'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/billing/orders/*'
);
