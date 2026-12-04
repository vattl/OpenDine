-- No rollout or external signal is seeded. Operations may be enabled per tenant/store/domain.
CREATE TABLE IF NOT EXISTS saas_ops_rollout (
 tenant_id BIGINT NOT NULL, saas_store_id BIGINT NOT NULL, domain VARCHAR(16) NOT NULL,
 enabled TINYINT NOT NULL DEFAULT 0, PRIMARY KEY (tenant_id, saas_store_id, domain)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS saas_ops_task (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL, saas_store_id BIGINT NOT NULL,
 domain VARCHAR(16) NOT NULL, report_id BIGINT NULL, title VARCHAR(160) NOT NULL,
 owner_member_id BIGINT NOT NULL, due_date DATE NOT NULL, review_metric VARCHAR(120) NOT NULL,
 created_by BIGINT NOT NULL, request_key VARCHAR(64) NOT NULL, status VARCHAR(12) NOT NULL,
 review_note VARCHAR(512) NULL, reviewed_by BIGINT NULL, reviewed_at_ms BIGINT NULL,
 created_at_ms BIGINT NOT NULL, version INT NOT NULL,
 UNIQUE KEY uk_ops_task_request(tenant_id,saas_store_id,created_by,request_key),
 KEY ix_ops_task_store(tenant_id,saas_store_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS saas_ops_workflow (
 task_id BIGINT NOT NULL PRIMARY KEY, request_key VARCHAR(64) NOT NULL, created_by BIGINT NOT NULL,
 cancelled_by BIGINT NULL, cancel_note VARCHAR(512) NULL, cancel_key VARCHAR(64) NULL, cancelled_at_ms BIGINT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS saas_ops_step (
 task_id BIGINT NOT NULL, step_no INT NOT NULL, title VARCHAR(160) NOT NULL, proposal_id VARCHAR(64) NULL,
 step_kind VARCHAR(24) NOT NULL DEFAULT 'CHECK', on_issue_step INT NULL, on_ok_step INT NULL, compensates_step INT NULL,
 outcome VARCHAR(12) NULL, skipped_by BIGINT NULL, skip_reason VARCHAR(120) NULL,
 proposal_version INT NULL, proposal_digest CHAR(64) NULL, completed_by BIGINT NULL, completed_at_ms BIGINT NULL, completion_key VARCHAR(64) NULL,
 evidence VARCHAR(512) NULL, PRIMARY KEY(task_id,step_no), UNIQUE KEY uk_ops_step_request(task_id,completion_key),
 UNIQUE KEY uk_ops_step_proposal(task_id,proposal_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS saas_ops_workflow_notice (
 task_id BIGINT NOT NULL, step_no INT NOT NULL, event_id BIGINT NOT NULL, status VARCHAR(24) NOT NULL,
 created_at_ms BIGINT NOT NULL,PRIMARY KEY(task_id,step_no,event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS saas_ops_market_source (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL,saas_store_id BIGINT NOT NULL,
 source_key VARCHAR(64) NOT NULL,provider VARCHAR(160) NOT NULL,applicability VARCHAR(255) NOT NULL,
 license_terms VARCHAR(512) NOT NULL,authorization_ref VARCHAR(512) NOT NULL, valid_from_ms BIGINT NOT NULL,
 valid_until_ms BIGINT NOT NULL,created_by BIGINT NOT NULL,authorized INT NOT NULL DEFAULT 0,
 revoked_by BIGINT NULL,revoked_at_ms BIGINT NULL,UNIQUE KEY uk_ops_market_source(tenant_id,saas_store_id,source_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;


CREATE TABLE IF NOT EXISTS saas_ops_market_signal (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL, saas_store_id BIGINT NOT NULL,
 source_id BIGINT NOT NULL, external_key VARCHAR(64) NOT NULL, created_by BIGINT NOT NULL,
 kind VARCHAR(32) NOT NULL, summary VARCHAR(512) NOT NULL, provider VARCHAR(160) NOT NULL,
 source_ref VARCHAR(512) NOT NULL, applicability VARCHAR(255) NOT NULL, license_terms VARCHAR(512) NOT NULL,
 collected_at_ms BIGINT NOT NULL, expires_at_ms BIGINT NOT NULL, authorized TINYINT NOT NULL DEFAULT 0,
 UNIQUE KEY uk_ops_market_event(tenant_id,saas_store_id,source_id,external_key),
 KEY ix_ops_signal_store(tenant_id,saas_store_id,collected_at_ms)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'GET','/api/saas/v1/operations/tasks$','cashier:operate|statistics:view|shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='GET' AND path_pattern='/api/saas/v1/operations/tasks$');
INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'POST','/api/saas/v1/operations/tasks','shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='POST' AND path_pattern='/api/saas/v1/operations/tasks');
INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'GET','/api/saas/v1/operations/tasks/*','cashier:operate|statistics:view|shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='GET' AND path_pattern='/api/saas/v1/operations/tasks/*');
INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'POST','/api/saas/v1/operations/tasks/*/review','cashier:operate|statistics:view|shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='POST' AND path_pattern='/api/saas/v1/operations/tasks/*/review');
INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'GET','/api/saas/v1/operations/market-signals$','statistics:view|shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='GET' AND path_pattern='/api/saas/v1/operations/market-signals$');
INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'GET','/api/saas/v1/operations/assignees','statistics:view|shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='GET' AND path_pattern='/api/saas/v1/operations/assignees');

INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'POST','/api/saas/v1/operations/tasks/*/workflow','shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='POST' AND path_pattern='/api/saas/v1/operations/tasks/*/workflow');

INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'GET','/api/saas/v1/operations/tasks/*/workflow$','cashier:operate|statistics:view|shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='GET' AND path_pattern='/api/saas/v1/operations/tasks/*/workflow$');

INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'POST','/api/saas/v1/operations/tasks/*/workflow/steps/*/complete','cashier:operate|statistics:view|shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='POST' AND path_pattern='/api/saas/v1/operations/tasks/*/workflow/steps/*/complete');

INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'POST','/api/saas/v1/operations/tasks/*/workflow/cancel','shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='POST' AND path_pattern='/api/saas/v1/operations/tasks/*/workflow/cancel');

INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'GET','/api/saas/v1/operations/market-sources$','shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='GET' AND path_pattern='/api/saas/v1/operations/market-sources$');

INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'POST','/api/saas/v1/operations/market-sources','shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='POST' AND path_pattern='/api/saas/v1/operations/market-sources');

INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'POST','/api/saas/v1/operations/market-sources/*/revoke','shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='POST' AND path_pattern='/api/saas/v1/operations/market-sources/*/revoke');

INSERT INTO t_api_permission(method,path_pattern,permission_code,remark)
SELECT 'POST','/api/saas/v1/operations/market-signals','shop:manage|admin:manage','V2.1 merchant operations'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='POST' AND path_pattern='/api/saas/v1/operations/market-signals');
