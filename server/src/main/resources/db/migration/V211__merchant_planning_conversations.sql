CREATE TABLE IF NOT EXISTS saas_ai_planning_conversation (
    id CHAR(36) NOT NULL PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    actor_id INT NOT NULL,
    context_json TEXT NULL,
    turns INT NOT NULL DEFAULT 0,
    expires_at DATETIME(3) NOT NULL,
    absolute_expires_at DATETIME(3) NOT NULL,
    lease_id CHAR(36) NULL,
    lease_expires_at DATETIME(3) NULL,
    KEY ix_merchant_planning_member (tenant_id,member_id,expires_at),
    KEY ix_merchant_planning_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO t_api_permission (method,path_pattern,permission_code,remark)
SELECT 'POST','/api/saas/v1/ai/conversations','admin:login','Create scoped planning context'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='POST' AND path_pattern='/api/saas/v1/ai/conversations');

INSERT INTO t_api_permission (method,path_pattern,permission_code,remark)
SELECT 'POST','/api/saas/v1/ai/conversations/*/messages','admin:login','Scoped merchant planning turn'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='POST' AND path_pattern='/api/saas/v1/ai/conversations/*/messages');
