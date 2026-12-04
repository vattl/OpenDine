-- V229: Super-admin AI & Agent Console persistence (saas_ai_skill + saas_ai_mcp_server) and API permissions.

CREATE TABLE IF NOT EXISTS `saas_ai_skill` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `skill_id` VARCHAR(80) NOT NULL COMMENT '唯一Skill编码，如 inventory-demand-planning',
  `name` VARCHAR(120) NOT NULL COMMENT '展示名称',
  `version` VARCHAR(32) NOT NULL DEFAULT '1.0.0',
  `source` VARCHAR(160) NOT NULL DEFAULT 'custom' COMMENT '来源：clawhub:... 或 custom',
  `license` VARCHAR(64) NOT NULL DEFAULT '',
  `summary` VARCHAR(512) NOT NULL DEFAULT '' COMMENT '1行极简目录摘要（供ReAct按需索引）',
  `triggers_json` TEXT COMMENT '触发关键词JSON数组',
  `related_capabilities_json` TEXT COMMENT '关联Agent能力JSON数组',
  `adaptation_notes` VARCHAR(1000) NOT NULL DEFAULT '' COMMENT 'OpenDine门店适配说明',
  `content_md` MEDIUMTEXT NOT NULL COMMENT '核心SKILL.md正文',
  `frameworks_md` MEDIUMTEXT COMMENT '可选扩展决策框架章节',
  `edge_cases_md` MEDIUMTEXT COMMENT '可选边界场景章节',
  `max_inline_chars` INT NOT NULL DEFAULT 6000,
  `enabled` TINYINT(1) NOT NULL DEFAULT 1,
  `is_builtin` TINYINT(1) NOT NULL DEFAULT 0,
  `updated_by` INT DEFAULT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_ai_skill_id` (`skill_id`),
  KEY `idx_saas_ai_skill_enabled` (`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='超级管理员可维护的AI专家Skill库';

CREATE TABLE IF NOT EXISTS `saas_ai_mcp_server` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `server_code` VARCHAR(64) NOT NULL COMMENT 'MCP服务唯一标识',
  `name` VARCHAR(120) NOT NULL COMMENT '展示名称',
  `protocol` VARCHAR(32) NOT NULL DEFAULT 'STREAMABLE_HTTP' COMMENT 'STREAMABLE_HTTP / SSE / HTTP_JSON',
  `endpoint_url` VARCHAR(512) NOT NULL COMMENT 'MCP服务地址',
  `auth_type` VARCHAR(32) NOT NULL DEFAULT 'NONE' COMMENT 'NONE / BEARER / API_KEY_HEADER',
  `auth_header_name` VARCHAR(64) NOT NULL DEFAULT 'Authorization',
  `auth_secret` VARCHAR(512) NOT NULL DEFAULT '' COMMENT '鉴权密钥（响应中脱敏）',
  `description` VARCHAR(512) NOT NULL DEFAULT '',
  `enabled` TINYINT(1) NOT NULL DEFAULT 1,
  `last_probe_status` VARCHAR(32) NOT NULL DEFAULT 'UNKNOWN',
  `last_probe_message` VARCHAR(255) NOT NULL DEFAULT '',
  `last_probed_at` DATETIME DEFAULT NULL,
  `updated_by` INT DEFAULT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_ai_mcp_server_code` (`server_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='超级管理员外部MCP Server注册表';

INSERT INTO t_api_permission (method, path_pattern, permission_code) VALUES
('*', '/admin/saas/super/ai/console/overview$', 'admin:manage'),
('*', '/admin/saas/super/ai/skills$', 'admin:manage'),
('*', '/admin/saas/super/ai/skills/upload$', 'admin:manage'),
('*', '/admin/saas/super/ai/skills/route-test$', 'admin:manage'),
('*', '/admin/saas/super/ai/skills/[^/]+$', 'admin:manage'),
('*', '/admin/saas/super/ai/skills/[^/]+/enabled$', 'admin:manage'),
('*', '/admin/saas/super/ai/capabilities$', 'admin:manage'),
('*', '/admin/saas/super/ai/capabilities/[^/]+/enabled$', 'admin:manage'),
('*', '/admin/saas/super/ai/mcp-servers$', 'admin:manage'),
('*', '/admin/saas/super/ai/mcp-servers/[^/]+$', 'admin:manage'),
('*', '/admin/saas/super/ai/mcp-servers/[^/]+/enabled$', 'admin:manage'),
('*', '/admin/saas/super/ai/mcp-servers/[^/]+/probe$', 'admin:manage')
ON DUPLICATE KEY UPDATE method=VALUES(method), permission_code=VALUES(permission_code);
