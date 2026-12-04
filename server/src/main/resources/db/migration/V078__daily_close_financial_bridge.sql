-- Preserve every historical closed fact. New seals record their observed financial bridge.
ALTER TABLE t_daily_close_snapshot ADD COLUMN financial_bridge_json LONGTEXT NULL;

-- NULL means not attributable to a selected payment merchant; existing stored values are retained.
ALTER TABLE t_daily_close_snapshot
  MODIFY COLUMN member_recharge_fen BIGINT NULL DEFAULT NULL,
  MODIFY COLUMN member_recharge_gift_fen BIGINT NULL DEFAULT NULL,
  MODIFY COLUMN member_recharge_count INT NULL DEFAULT NULL,
  MODIFY COLUMN receivable_charged_fen BIGINT NULL DEFAULT NULL,
  MODIFY COLUMN receivable_collected_fen BIGINT NULL DEFAULT NULL,
  MODIFY COLUMN receivable_writeoff_fen BIGINT NULL DEFAULT NULL,
  MODIFY COLUMN receivable_reversed_fen BIGINT NULL DEFAULT NULL,
  MODIFY COLUMN receivable_outstanding_fen BIGINT NULL DEFAULT NULL,
  MODIFY COLUMN total_collections_fen BIGINT NULL DEFAULT NULL;
