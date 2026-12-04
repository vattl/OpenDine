-- V113: 注册 SaaS V1 取消未支付账单接口权限
INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT 'POST', '/api/saas/v1/billing/orders/*/cancel', 'shop:manage|admin:manage', 'SaaS V1-取消未支付订阅账单'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/billing/orders/*/cancel'
);
