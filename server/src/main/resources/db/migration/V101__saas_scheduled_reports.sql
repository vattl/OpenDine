CREATE TABLE saas_report_schedule (
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    daily_enabled TINYINT NOT NULL,
    weekly_enabled TINYINT NOT NULL,
    week_starts_on TINYINT NOT NULL,
    delay_minutes SMALLINT NOT NULL,
    daily_through DATE,
    weekly_through DATE,
    daily_retry_at_ms BIGINT NOT NULL DEFAULT 0,
    weekly_retry_at_ms BIGINT NOT NULL DEFAULT 0,
    next_run_at_ms BIGINT,
    updated_by_admin INT NOT NULL,
    updated_at_ms BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, store_id),
    KEY idx_saas_report_schedule_due (next_run_at_ms, tenant_id, store_id),
    CONSTRAINT fk_saas_report_schedule_store FOREIGN KEY (tenant_id, store_id)
        REFERENCES saas_store (tenant_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE saas_scheduled_report (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    kind VARCHAR(8) NOT NULL,
    covered_from DATE NOT NULL,
    covered_through DATE NOT NULL,
    status VARCHAR(8) NOT NULL,
    evidence_sha256 CHAR(64) NOT NULL,
    evidence_json MEDIUMTEXT NOT NULL,
    generated_at_ms BIGINT NOT NULL,
    UNIQUE KEY uq_saas_scheduled_report_window (tenant_id, store_id, kind, covered_through),
    KEY idx_saas_scheduled_report_cursor (tenant_id, store_id, id),
    CONSTRAINT fk_saas_scheduled_report_store FOREIGN KEY (tenant_id, store_id)
        REFERENCES saas_store (tenant_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
