-- WI-114: accepted WI099 command schema integrated as a unique higher version; deploy before the MCP application; MySQL/InnoDB required.
ALTER TABLE t_store_solver_strategy_config ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
CREATE TABLE t_mcp_strategy_command (
 shop_id INT NOT NULL,
 idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 operator_id INT NOT NULL,
 terminal_id VARCHAR(64) NOT NULL,
 request_id VARCHAR(64) NOT NULL,
 command_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 expected_version BIGINT NOT NULL,
 result_version BIGINT NOT NULL,
 solver_mode VARCHAR(32) NOT NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY (shop_id,idempotency_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT IGNORE INTO t_permission (permission_code,permission_name,module,remark,sort_order) VALUES
 ('ai:ops:view','MCP operations view','AI','Private diagnostic availability; unavailable metrics are UNKNOWN',60),
 ('ai:strategy:manage','MCP strategy manage','AI','Approval-bound strategy commands',61),
 ('ai:strategy:manage:approve','MCP strategy approval','AI','Exact approval permission',62);
-- Deliberately no automatic role grants: administrators must assign least-privilege roles.
INSERT INTO t_api_permission (method,path_pattern,permission_code,remark) VALUES
 ('GET','/admin/mcp/v1/tools','ai:ops:view','MCP tool catalog'),
 ('GET','/admin/mcp/v1/config','ai:ops:view','MCP configuration'),
 ('GET','/admin/mcp/v1/strategy','ai:ops:view','MCP current strategy'),
 ('POST','/admin/mcp/v1/strategy/preview','ai:strategy:manage','MCP approval context'),
 ('POST','/admin/mcp/v1/tools/','ai:ops:view','MCP dispatch; service adds write permission'),
 ('POST','/admin/mcp/v1/chat','ai:ops:view','MCP merchant chat')
ON DUPLICATE KEY UPDATE permission_code=VALUES(permission_code),remark=VALUES(remark);
