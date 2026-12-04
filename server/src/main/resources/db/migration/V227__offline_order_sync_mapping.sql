-- KDS-CA-2.0: Idempotent mapping tables for offline failover orders and dish lines synced on cloud recovery
CREATE TABLE IF NOT EXISTS t_offline_order_sync_map (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    shop_id INT NOT NULL,
    client_order_uuid VARCHAR(80) NOT NULL,
    cloud_order_id INT NOT NULL,
    order_no VARCHAR(64) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_offline_order_shop_uuid (shop_id, client_order_uuid),
    KEY idx_offline_order_cloud (shop_id, cloud_order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='收银离线容灾单与云端正式订单幂等映射';

CREATE TABLE IF NOT EXISTS t_offline_line_sync_map (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    shop_id INT NOT NULL,
    client_order_uuid VARCHAR(80) NOT NULL,
    client_line_uuid VARCHAR(80) NOT NULL,
    cloud_order_id INT NOT NULL,
    cloud_detail_id INT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_offline_line_shop_uuid (shop_id, client_line_uuid),
    KEY idx_offline_line_order (shop_id, client_order_uuid)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='收银离线容灾菜品行与云端正式明细幂等映射';
