-- WI125: future-only immutable wallet debit and refund lineage; no historical backfill.
ALTER TABLE t_order ADD COLUMN wallet_debit_generation CHAR(36) NULL;
CREATE TABLE t_wallet_debit (
 generation CHAR(36) NOT NULL PRIMARY KEY,
 order_id BIGINT NOT NULL, order_no VARCHAR(100) NOT NULL, shop_id INT NOT NULL,
 payer_user_id INT NOT NULL, payer_openid VARCHAR(128) NOT NULL,
 principal_fen INT NOT NULL, gift_fen INT NOT NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 KEY ix_wallet_debit_order (shop_id, order_no),
 CHECK (principal_fen >= 0 AND gift_fen >= 0 AND principal_fen + gift_fen > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE t_wallet_debit_source (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, generation CHAR(36) NOT NULL,
 source_shop_id INT NOT NULL, principal_fen INT NOT NULL, gift_fen INT NOT NULL,
 original_clearing_id BIGINT NULL,
 UNIQUE KEY uk_wallet_debit_source (generation, source_shop_id),
 UNIQUE KEY uk_wallet_debit_clearing (original_clearing_id),
 FOREIGN KEY (generation) REFERENCES t_wallet_debit(generation),
 CHECK (principal_fen >= 0 AND gift_fen >= 0 AND principal_fen + gift_fen > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE t_wallet_debit_payment (
 generation CHAR(36) NOT NULL, channel VARCHAR(32) NOT NULL, payment_ledger_id BIGINT NOT NULL,
 PRIMARY KEY (generation, channel), UNIQUE KEY uk_wallet_original_payment (payment_ledger_id),
 FOREIGN KEY (generation) REFERENCES t_wallet_debit(generation),
 FOREIGN KEY (payment_ledger_id) REFERENCES t_payment_ledger(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE t_wallet_refund (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, generation CHAR(36) NOT NULL,
 shop_id INT NOT NULL, order_no VARCHAR(100) NOT NULL, request_id VARCHAR(128) NOT NULL,
 canonical_user_id INT NOT NULL, principal_fen INT NOT NULL, gift_fen INT NOT NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE KEY uk_wallet_refund_request (shop_id, order_no, request_id),
 FOREIGN KEY (generation) REFERENCES t_wallet_debit(generation),
 CHECK (principal_fen >= 0 AND gift_fen >= 0 AND principal_fen + gift_fen > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE t_wallet_refund_source (
 refund_id BIGINT NOT NULL, debit_source_id BIGINT NOT NULL,
 principal_fen INT NOT NULL, gift_fen INT NOT NULL, reversal_clearing_id BIGINT NULL,
 PRIMARY KEY (refund_id, debit_source_id),
 KEY ix_wallet_refund_source_debit (debit_source_id),
 UNIQUE KEY uk_wallet_clearing_reversal (reversal_clearing_id),
 FOREIGN KEY (refund_id) REFERENCES t_wallet_refund(id),
 FOREIGN KEY (debit_source_id) REFERENCES t_wallet_debit_source(id),
 CHECK (principal_fen >= 0 AND gift_fen >= 0 AND principal_fen + gift_fen > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
