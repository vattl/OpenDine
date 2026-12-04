-- Fix wildcard syntax in t_api_permission for V229 AI Agent Console endpoints.
-- DbApiPermissionMapping.matchesPath uses '*' for single path segment matching, not regex '[^/]+'.

DELETE FROM t_api_permission
WHERE path_pattern IN (
  '/admin/saas/super/ai/skills/[^/]+$',
  '/admin/saas/super/ai/skills/[^/]+/enabled$',
  '/admin/saas/super/ai/capabilities/[^/]+/enabled$',
  '/admin/saas/super/ai/mcp-servers/[^/]+$',
  '/admin/saas/super/ai/mcp-servers/[^/]+/enabled$',
  '/admin/saas/super/ai/mcp-servers/[^/]+/probe$'
);

INSERT INTO t_api_permission (method, path_pattern, permission_code) VALUES
('*', '/admin/saas/super/ai/skills/*$', 'admin:manage'),
('*', '/admin/saas/super/ai/skills/*/enabled$', 'admin:manage'),
('*', '/admin/saas/super/ai/capabilities/*/enabled$', 'admin:manage'),
('*', '/admin/saas/super/ai/mcp-servers/*$', 'admin:manage'),
('*', '/admin/saas/super/ai/mcp-servers/*/enabled$', 'admin:manage'),
('*', '/admin/saas/super/ai/mcp-servers/*/probe$', 'admin:manage')
ON DUPLICATE KEY UPDATE method=VALUES(method), permission_code=VALUES(permission_code);
