ALTER TABLE t_courier_cancellation
    MODIFY open_order_id BIGINT NULL,
    ADD COLUMN waiting_generation INT GENERATED ALWAYS AS (IF(open_order_id IS NULL,dispatch_attempt,NULL)) STORED,
    ADD UNIQUE KEY uq_courier_cancel_waiting (shop_id,order_id,delivery_id,waiting_generation);
