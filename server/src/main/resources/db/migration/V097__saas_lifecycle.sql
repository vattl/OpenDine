CREATE TABLE saas_tenant_invitation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    recipient_admin_id INT NOT NULL,
    inviter_admin_id INT NOT NULL,
    role_code VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    created_at_ms BIGINT NOT NULL,
    expires_at_ms BIGINT NOT NULL,
    resolved_at_ms BIGINT,
    PRIMARY KEY (id),
    KEY idx_saas_invite_recipient (recipient_admin_id, status, id),
    KEY idx_saas_invite_tenant (tenant_id, recipient_admin_id, id),
    CONSTRAINT fk_saas_invite_store FOREIGN KEY (tenant_id, store_id) REFERENCES saas_store (tenant_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE saas_tenant_audit (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    actor_admin_id INT NOT NULL,
    action_code VARCHAR(32) NOT NULL,
    subject_id BIGINT,
    store_id BIGINT,
    occurred_at_ms BIGINT NOT NULL,
    PRIMARY KEY (id),
    KEY idx_saas_audit_tenant (tenant_id, id),
    CONSTRAINT fk_saas_audit_tenant FOREIGN KEY (tenant_id) REFERENCES saas_tenant (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
