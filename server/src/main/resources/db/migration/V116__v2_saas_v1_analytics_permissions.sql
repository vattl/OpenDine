-- V116: 注册 SaaS V1 专业版经营趋势与 POS 规范投影接口权限
INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT 'GET', '/api/saas/v1/analytics/trends', 'statistics:view|shop:manage|admin:manage', 'SaaS V1-多日经营趋势与渠道分析'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/analytics/trends'
);

INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT 'POST', '/api/saas/v1/analytics/sync-pos', 'shop:manage|admin:manage', 'SaaS V1-同步内部POS订单至规范事实层'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/analytics/sync-pos'
);
