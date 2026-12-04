CREATE TABLE saas_tenant (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(120) NOT NULL,
    created_by_admin INT NOT NULL,
    registration_key VARCHAR(96) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    PRIMARY KEY (id),
    UNIQUE KEY uq_saas_tenant_registration (created_by_admin, registration_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE saas_member (
    tenant_id BIGINT NOT NULL,
    admin_id INT NOT NULL,
    role_code VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    PRIMARY KEY (tenant_id, admin_id),
    KEY idx_saas_member_admin (admin_id, status, tenant_id),
    CONSTRAINT fk_saas_member_tenant FOREIGN KEY (tenant_id) REFERENCES saas_tenant (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE saas_store (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    name VARCHAR(120) NOT NULL,
    source_mode VARCHAR(16) NOT NULL DEFAULT 'IMPORT_ONLY',
    timezone VARCHAR(64) NOT NULL DEFAULT 'Asia/Shanghai',
    settle_time TIME NOT NULL DEFAULT '06:00:00',
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    onboarding_slot SMALLINT,
    PRIMARY KEY (id),
    UNIQUE KEY uq_saas_store_tenant (tenant_id, id),
    UNIQUE KEY uq_saas_store_onboarding (tenant_id, onboarding_slot),
    CONSTRAINT fk_saas_store_tenant FOREIGN KEY (tenant_id) REFERENCES saas_tenant (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE saas_store_grant (
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    admin_id INT NOT NULL,
    PRIMARY KEY (tenant_id, store_id, admin_id),
    CONSTRAINT fk_saas_grant_store FOREIGN KEY (tenant_id, store_id) REFERENCES saas_store (tenant_id, id),
    CONSTRAINT fk_saas_grant_member FOREIGN KEY (tenant_id, admin_id) REFERENCES saas_member (tenant_id, admin_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
