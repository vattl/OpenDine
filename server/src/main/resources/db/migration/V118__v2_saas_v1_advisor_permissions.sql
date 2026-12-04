-- V118: 注册 SaaS V1 AI 经营参谋诊断、报告列表与反馈接口权限
INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT 'POST', '/api/saas/v1/advisor/diagnose', 'statistics:view|shop:manage|admin:manage', 'SaaS V1-触发AI经营诊断'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/advisor/diagnose'
);

INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT 'GET', '/api/saas/v1/advisor/reports', 'statistics:view|shop:manage|admin:manage', 'SaaS V1-查询AI诊断报告列表'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/advisor/reports'
);

INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`)
SELECT 'POST', '/api/saas/v1/advisor/reports/*/feedback', 'statistics:view|shop:manage|admin:manage', 'SaaS V1-提交AI诊断报告反馈'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM `t_api_permission`
    WHERE `path_pattern` = '/api/saas/v1/advisor/reports/*/feedback'
);
