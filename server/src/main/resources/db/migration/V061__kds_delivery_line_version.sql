-- V061：只放开已知菜品行事件的版本0；不改原projection_version或已有业务数据。
-- 必须由KdsDeliveryLineVersionSchemaMigration显式执行，先迁移再部署JAR。
ALTER TABLE t_kds_delivery_event
  ADD COLUMN order_projection_version BIGINT GENERATED ALWAYS AS
    (CASE WHEN event_type = 'ORDER_LINE_STATUS_CHANGED' AND projection_version = 0
      THEN NULL ELSE projection_version END) STORED,
  DROP INDEX uk_kds_delivery_order_version,
  ADD UNIQUE INDEX uk_kds_delivery_order_version (order_id, order_projection_version);
