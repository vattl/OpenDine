ALTER TABLE t_inventory_purchase
    ADD COLUMN command_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN command_hash CHAR(64) NULL,
    ADD UNIQUE KEY uk_inventory_purchase_command (shop_id, command_key);

ALTER TABLE t_inventory_batch
    ADD COLUMN purchase_id BIGINT NULL,
    ADD COLUMN purchase_line INT NULL,
    ADD UNIQUE KEY uk_inventory_purchase_receipt_line (purchase_id, purchase_line);
