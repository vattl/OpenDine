CREATE TABLE saas_analytics_batch (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    source_sha256 CHAR(64) NOT NULL,
    covered_from DATE NOT NULL,
    covered_through DATE NOT NULL,
    row_count INT NOT NULL,
    imported_by_admin INT NOT NULL,
    imported_at_ms BIGINT NOT NULL,
    UNIQUE KEY uq_saas_analytics_batch_tenant (tenant_id, store_id, id),
    UNIQUE KEY uq_saas_analytics_batch_sha (tenant_id, store_id, source_sha256),
    KEY idx_saas_analytics_batch_coverage (tenant_id, store_id, covered_from, covered_through),
    CONSTRAINT fk_saas_analytics_batch_store FOREIGN KEY (tenant_id, store_id)
        REFERENCES saas_store (tenant_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE saas_analytics_sale (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    batch_id BIGINT NOT NULL,
    external_ref_hash CHAR(64) NOT NULL,
    closed_at_ms BIGINT NOT NULL,
    business_day DATE NOT NULL,
    paid_fen BIGINT NOT NULL,
    refunded_fen BIGINT NOT NULL,
    cost_fen BIGINT,
    UNIQUE KEY uq_saas_analytics_sale_ref (tenant_id, store_id, external_ref_hash),
    KEY idx_saas_analytics_sale_period (tenant_id, store_id, business_day),
    CONSTRAINT fk_saas_analytics_sale_batch FOREIGN KEY (tenant_id, store_id, batch_id)
        REFERENCES saas_analytics_batch (tenant_id, store_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE saas_analytics_report (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    evidence_sha256 CHAR(64) NOT NULL,
    evidence_json TEXT NOT NULL,
    status VARCHAR(16) NOT NULL,
    model VARCHAR(128) NOT NULL,
    prompt_version VARCHAR(24) NOT NULL,
    billing_order_no VARCHAR(64) NOT NULL,
    reserved_cost_micros BIGINT NOT NULL,
    result_json TEXT,
    input_tokens INT,
    output_tokens INT,
    requested_by_admin INT NOT NULL,
    started_at_ms BIGINT NOT NULL,
    finished_at_ms BIGINT,
    UNIQUE KEY uq_saas_analytics_report_snapshot (tenant_id, store_id, evidence_sha256),
    KEY idx_saas_analytics_report_billing (tenant_id, store_id, billing_order_no),
    KEY idx_saas_analytics_report_lifecycle (tenant_id, status, started_at_ms),
    CONSTRAINT fk_saas_analytics_report_store FOREIGN KEY (tenant_id, store_id)
        REFERENCES saas_store (tenant_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
