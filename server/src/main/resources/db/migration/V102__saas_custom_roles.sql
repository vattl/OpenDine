CREATE TABLE saas_custom_role (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    name_key VARCHAR(100) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    can_view TINYINT NOT NULL DEFAULT 1,
    can_analyze TINYINT NOT NULL DEFAULT 0,
    can_import TINYINT NOT NULL DEFAULT 0,
    can_view_cost TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uq_saas_role_tenant_id (tenant_id, id),
    UNIQUE KEY uq_saas_role_name (tenant_id, name_key),
    CONSTRAINT fk_saas_role_tenant FOREIGN KEY (tenant_id) REFERENCES saas_tenant (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE saas_member ADD COLUMN custom_role_id BIGINT NULL;
ALTER TABLE saas_member ADD CONSTRAINT fk_saas_member_custom_role
    FOREIGN KEY (tenant_id, custom_role_id) REFERENCES saas_custom_role (tenant_id, id);
