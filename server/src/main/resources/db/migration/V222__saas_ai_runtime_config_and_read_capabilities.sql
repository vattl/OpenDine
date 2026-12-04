-- WI-153: SaaS AI 经营助手平台级运行时配置表（由 SaaS 租户管理超管控制台统一管理）
-- 默认关闭（registry_enabled=0, operations_enabled=0, model_enabled=0），由平台超管在管理端按需开启。
CREATE TABLE IF NOT EXISTS saas_ai_runtime_config (
    id INT NOT NULL PRIMARY KEY,
    registry_enabled TINYINT NOT NULL DEFAULT 0,
    operations_enabled TINYINT NOT NULL DEFAULT 0,
    model_enabled TINYINT NOT NULL DEFAULT 0,
    provider_code VARCHAR(32) NOT NULL DEFAULT 'DEEPSEEK',
    api_url VARCHAR(255) NOT NULL DEFAULT 'https://api.deepseek.com/chat/completions',
    model_name VARCHAR(64) NOT NULL DEFAULT 'deepseek-chat',
    api_key VARCHAR(512) NULL,
    auto_health_refresh TINYINT NOT NULL DEFAULT 1,
    updated_by INT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO saas_ai_runtime_config (id, registry_enabled, operations_enabled, model_enabled, provider_code, api_url, model_name, auto_health_refresh)
VALUES (1, 0, 0, 0, 'DEEPSEEK', 'https://api.deepseek.com/chat/completions', 'deepseek-chat', 1)
ON DUPLICATE KEY UPDATE id = VALUES(id);

INSERT INTO t_api_permission (method, path_pattern, permission_code, remark)
SELECT '*', '/admin/saas/super/ai/config', 'admin:manage', 'Super-admin view/update AI assistant runtime config and model key'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE path_pattern = '/admin/saas/super/ai/config');

INSERT INTO t_api_permission (method, path_pattern, permission_code, remark)
SELECT 'POST', '/admin/saas/super/ai/stores/*/activate', 'admin:manage', 'Super-admin activate AI capabilities and model binding for a store'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE path_pattern = '/admin/saas/super/ai/stores/*/activate');

INSERT INTO t_api_permission (method, path_pattern, permission_code, remark)
SELECT 'POST', '/admin/saas/super/ai/health-refresh', 'admin:manage', 'Super-admin refresh AI capability health timestamps'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE path_pattern = '/admin/saas/super/ai/health-refresh');
