-- WI-153: Diverse LLM configuration (protocol, sampling, timeout, JSON mode, thinking toggle, extra headers)
-- and connectivity test API permission.

ALTER TABLE saas_ai_runtime_config ADD COLUMN api_protocol VARCHAR(32) NOT NULL DEFAULT 'OPENAI_COMPATIBLE';
ALTER TABLE saas_ai_runtime_config ADD COLUMN temperature DECIMAL(4,2) NOT NULL DEFAULT 0.00;
ALTER TABLE saas_ai_runtime_config ADD COLUMN max_tokens INT NOT NULL DEFAULT 800;
ALTER TABLE saas_ai_runtime_config ADD COLUMN timeout_ms INT NOT NULL DEFAULT 15000;
ALTER TABLE saas_ai_runtime_config ADD COLUMN json_mode_enabled TINYINT NOT NULL DEFAULT 1;
ALTER TABLE saas_ai_runtime_config ADD COLUMN disable_thinking TINYINT NOT NULL DEFAULT 1;
ALTER TABLE saas_ai_runtime_config ADD COLUMN extra_headers_json VARCHAR(1024) NULL;

INSERT INTO t_api_permission (method, path_pattern, permission_code, remark)
SELECT 'POST', '/admin/saas/super/ai/config/test', 'admin:manage', 'Super-admin test LLM connectivity'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM t_api_permission WHERE path_pattern = '/admin/saas/super/ai/config/test'
);
