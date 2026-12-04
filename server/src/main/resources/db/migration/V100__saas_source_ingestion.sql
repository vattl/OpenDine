ALTER TABLE saas_analytics_batch
    ADD COLUMN source_type VARCHAR(16) NOT NULL DEFAULT 'CSV';

CREATE TABLE saas_analytics_pos_binding (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    legacy_shop_id INT NOT NULL,
    status VARCHAR(16) NOT NULL,
    authorized_by_admin INT NOT NULL,
    authorized_at_ms BIGINT NOT NULL,
    revoked_by_admin INT,
    revoked_at_ms BIGINT,
    UNIQUE KEY uq_saas_pos_binding_store (tenant_id, store_id),
    UNIQUE KEY uq_saas_pos_binding_legacy_shop (legacy_shop_id),
    CONSTRAINT fk_saas_pos_binding_store FOREIGN KEY (tenant_id, store_id)
        REFERENCES saas_store (tenant_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE saas_analytics_pos_day (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    batch_id BIGINT NOT NULL,
    business_day DATE NOT NULL,
    legacy_shop_id INT NOT NULL,
    close_snapshot_id BIGINT NOT NULL,
    close_snapshot_sha256 CHAR(64) NOT NULL,
    cutoff_ledger_id BIGINT NOT NULL,
    order_count INT NOT NULL,
    paid_fen BIGINT NOT NULL,
    refunded_fen BIGINT NOT NULL,
    UNIQUE KEY uq_saas_pos_day (tenant_id, store_id, business_day),
    CONSTRAINT fk_saas_pos_day_batch FOREIGN KEY (tenant_id, store_id, batch_id)
        REFERENCES saas_analytics_batch (tenant_id, store_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
