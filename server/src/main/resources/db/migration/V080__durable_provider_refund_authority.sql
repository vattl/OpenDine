-- No historical original merchant/config/amount backfill from mutable orders.
CREATE TABLE t_provider_refund_budget (
 original_ledger_id BIGINT NOT NULL PRIMARY KEY,
 shop_id INT NOT NULL, order_id BIGINT NOT NULL, order_no VARCHAR(64) NOT NULL,
 total_fen INT NOT NULL, merchant_config_id BIGINT NOT NULL, merchant_config_version INT NOT NULL,
 expected_transaction_id VARCHAR(64) NOT NULL, expected_mch_id VARCHAR(32) NOT NULL,
 UNIQUE KEY uk_provider_refund_original(expected_mch_id,expected_transaction_id),
 CHECK(total_fen>0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
ALTER TABLE t_payment_refund_request ADD COLUMN original_ledger_id BIGINT NULL,
 ADD COLUMN total_fen INT NULL, ADD COLUMN provider_refund_id VARCHAR(64) NULL,
 ADD COLUMN last_queried_at DATETIME(6) NULL,
 ADD KEY idx_provider_refund_query(status,last_queried_at,id),
 ADD KEY idx_provider_refund_payment(original_ledger_id,status);
