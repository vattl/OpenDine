-- Additive. Code-reviewed manifests are packaged with the application.
-- DRAFT plus zero store bindings keeps every capability disabled after installation.
CREATE TABLE IF NOT EXISTS saas_ai_capability_release (
    action_id VARCHAR(64) NOT NULL,
    version_no INT NOT NULL,
    manifest_sha256 CHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    reviewed_by VARCHAR(100) NULL,
    reviewed_at DATETIME NULL,
    PRIMARY KEY (action_id, version_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS saas_ai_capability_store (
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    action_id VARCHAR(64) NOT NULL,
    version_no INT NOT NULL,
    enabled TINYINT NOT NULL DEFAULT 0,
    health_status VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN',
    health_checked_at DATETIME NULL,
    PRIMARY KEY (tenant_id, store_id, action_id),
    CONSTRAINT fk_ai_store_cap_release FOREIGN KEY (action_id, version_no)
        REFERENCES saas_ai_capability_release (action_id, version_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS saas_ai_model_binding (
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    provider_code VARCHAR(32) NOT NULL,
    enabled TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, store_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO saas_ai_capability_release (action_id, version_no, manifest_sha256)
VALUES
 ('expense.create', 1, 'b9a73c7d5f204fc83a76cbc308067b6033611dba2f52ba90ec2906842a50452a'),
 ('inventory.adjustDishStock', 1, '49837bebf6dfcbddebf810d919e66c6e3b68ea0d1bee7646449aa2558b37dfb6'),
 ('marketing.createDraft', 1, '4ca3554e97428c2deb6283fc6ccbd93d46a89b32cb79aef6ea5bd6369cf743a4'),
 ('staff.scheduleShift', 1, '13cd15a50e6106fa56d99961e13640f50f9625520103ffa1e57a060ab24b5612'),
 ('payment.channel.update', 1, 'bb49e45b616f87be44db1bafd1b7adbe6c497626549a586fa8e4750abbf61c25'),
 ('product.price.update', 1, '0c0bc0dbc21bec11e30f869f440bf23675c8248a6a5b409f10b34e8a311b172e'),
 ('purchase.create', 1, 'b6cd439a6f66e6ad02c5c1afa434622e18045e4b41fc9e73c09176cac21a088a'),
 ('store.profile.read', 1, '022e0b28d65ba0bb4a145f4f14ee824344d8304ac2f815db0d4ac06db46a35a5')
ON DUPLICATE KEY UPDATE action_id=VALUES(action_id);

INSERT INTO t_api_permission (method, path_pattern, permission_code, remark)
SELECT 'GET','/api/saas/v1/ai/capabilities','admin:login','Merchant capability catalog'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='GET' AND path_pattern='/api/saas/v1/ai/capabilities');

INSERT INTO t_api_permission (method, path_pattern, permission_code, remark)
SELECT 'GET','/api/saas/v1/ai/store-profile','shop:manage','Scoped store profile'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='GET' AND path_pattern='/api/saas/v1/ai/store-profile');

INSERT INTO t_api_permission (method, path_pattern, permission_code, remark)
SELECT 'POST','/api/saas/v1/ai/commands/resolve','admin:login','Resolve merchant command without execution'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission WHERE method='POST' AND path_pattern='/api/saas/v1/ai/commands/resolve');
