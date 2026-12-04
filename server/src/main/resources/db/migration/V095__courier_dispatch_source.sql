CREATE TABLE t_courier_dispatch_source (
    shop_id INT NOT NULL,
    order_id INT NOT NULL,
    delivery_id BIGINT NOT NULL,
    dispatch_attempt INT NOT NULL,
    route_state VARCHAR(16) NOT NULL,
    target_open_id BIGINT NULL,
    previous_parent VARCHAR(64) COLLATE utf8mb4_bin NOT NULL,
    receipt_parent VARCHAR(64) COLLATE utf8mb4_bin NULL,
    receipt_at DATETIME(6) NULL,
    PRIMARY KEY (shop_id,order_id,delivery_id,dispatch_attempt)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE t_courier_cancellation ADD COLUMN reconciliation_note VARCHAR(255) NULL;
