CREATE TABLE saas_operation_proposal (
  id CHAR(36) NOT NULL PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  store_id BIGINT NOT NULL,
  legacy_shop_id INT NULL,
  action_id VARCHAR(64) NOT NULL,
  capability_version INT NOT NULL,
  arguments_json TEXT NOT NULL,
  resource_json TEXT NOT NULL,
  review_nonce CHAR(36) NOT NULL,
  status VARCHAR(20) NOT NULL,
  version INT NOT NULL,
  expires_at TIMESTAMP(3) NOT NULL,
  readback_json TEXT,
  created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  KEY ix_operation_scope (tenant_id, store_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE saas_operation_request (
  tenant_id BIGINT NOT NULL,
  store_id BIGINT NOT NULL,
  actor_id INT NOT NULL,
  nonce CHAR(36) NOT NULL UNIQUE,
  request_key VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  fingerprint CHAR(64) NOT NULL,
  proposal_id CHAR(36) NOT NULL,
  PRIMARY KEY (tenant_id, store_id, actor_id, request_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE saas_operation_audit (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  proposal_id CHAR(36) NOT NULL,
  version INT NOT NULL,
  event_type VARCHAR(24) NOT NULL,
  actor_id INT,
  member_id BIGINT,
  snapshot_json TEXT NOT NULL,
  created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_operation_version (proposal_id, version),
  FOREIGN KEY (proposal_id) REFERENCES saas_operation_proposal(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE saas_store_expense (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  store_id BIGINT NOT NULL,
  source_proposal_id CHAR(36) NOT NULL UNIQUE,
  amount_fen BIGINT NOT NULL,
  business_date DATE NOT NULL,
  category VARCHAR(20) NOT NULL,
  remark VARCHAR(500),
  created_by INT NOT NULL,
  created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  KEY ix_store_expense (tenant_id, store_id, business_date),
  FOREIGN KEY (source_proposal_id) REFERENCES saas_operation_proposal(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE saas_operation_attempt (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL, store_id BIGINT NOT NULL, actor_id INT NOT NULL,
  proposal_id CHAR(36), action_id VARCHAR(64), command_name VARCHAR(16) NOT NULL,
  expected_version INT, error_code VARCHAR(64) NOT NULL, event_type VARCHAR(16) NOT NULL,
  created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  KEY ix_operation_attempt (tenant_id,store_id,proposal_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Preserve a write-history counter for legacy callers as well as the proposal executor.
ALTER TABLE t_dish ADD COLUMN ai_price_revision BIGINT NOT NULL DEFAULT 0;
ALTER TABLE t_dish_shop ADD COLUMN ai_price_revision BIGINT NOT NULL DEFAULT 0;
ALTER TABLE t_payment_capability ADD COLUMN ai_cashier_revision BIGINT NOT NULL DEFAULT 0;
CREATE TRIGGER tr_v202_dish_price BEFORE UPDATE ON t_dish FOR EACH ROW
SET NEW.ai_price_revision = OLD.ai_price_revision + IF(OLD.unitprice <=> NEW.unitprice,0,1);
CREATE TRIGGER tr_v202_store_price BEFORE UPDATE ON t_dish_shop FOR EACH ROW
SET NEW.ai_price_revision = OLD.ai_price_revision + IF(OLD.unitprice <=> NEW.unitprice,0,1);
CREATE TRIGGER tr_v202_payment_revision BEFORE UPDATE ON t_payment_capability FOR EACH ROW
SET NEW.ai_cashier_revision = OLD.ai_cashier_revision + 1;

INSERT INTO t_permission(permission_code,permission_name,module,remark,sort_order)
VALUES ('operations:expense:manage','管理门店经营费用','经营','登记实际门店费用',202);

INSERT IGNORE INTO t_permission(permission_code,permission_name,module,remark,sort_order)
VALUES ('payment:config:write:approve','支付配置二次授权','支付','对已绑定门店和提案的高风险动作授权',203);

INSERT INTO t_api_permission(method,path_pattern,permission_code,remark) VALUES
('GET','/api/saas/v1/operations/proposals$','admin:login','经营提案列表'),
('POST','/api/saas/v1/operations/proposals','admin:login','新建经营提案'),
('GET','/api/saas/v1/operations/proposals/*','admin:login','经营提案及证据'),
('POST','/api/saas/v1/operations/proposals/*/revise','admin:login','修订经营提案'),
('POST','/api/saas/v1/operations/proposals/*/reject','admin:login','拒绝经营提案'),
('POST','/api/saas/v1/operations/proposals/*/approve','admin:login','确认经营提案');
