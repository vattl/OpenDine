ALTER TABLE v2_saas_fact_order
    ADD COLUMN record_kind VARCHAR(12) NOT NULL DEFAULT 'ORDER',
    ADD COLUMN parent_order_id BIGINT NULL,
    DROP INDEX uk_saas_fact_order_source_record,
    ADD UNIQUE KEY uk_saas_fact_order_source_record (saas_store_id, source_id, record_kind, source_record_id),
    ADD INDEX ix_saas_refund_parent (parent_order_id),
    ADD CONSTRAINT fk_v2_saas_refund_parent FOREIGN KEY (parent_order_id) REFERENCES v2_saas_fact_order (id);
