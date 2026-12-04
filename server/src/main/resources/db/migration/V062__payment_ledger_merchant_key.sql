-- V062: 支付流水账本增加商户标识及日结商户拆分支持
ALTER TABLE `t_payment_ledger`
  ADD COLUMN `merchant_key` VARCHAR(64) DEFAULT NULL COMMENT '商户标识Key (如: default, small_amount)' AFTER `channel`,
  ADD COLUMN `mch_id` VARCHAR(32) DEFAULT NULL COMMENT '微信真实商户号' AFTER `merchant_key`,
  ADD KEY `idx_payment_ledger_merchant` (`shop_id`, `business_day`, `merchant_key`);

-- 回填存量微信流水的 merchant_key 与 mch_id (从 t_order 关联)
UPDATE `t_payment_ledger` l
JOIN `t_order` o ON l.order_no = o.order_no
LEFT JOIN `t_payment_merchant_config` c ON o.merchant_config_id = c.id
SET 
  l.merchant_key = CASE 
    WHEN o.merchant_key IS NOT NULL AND o.merchant_key != '' THEN o.merchant_key
    WHEN o.merchantId = '2' THEN 'small_amount'
    ELSE 'default'
  END,
  l.mch_id = c.mch_id
WHERE l.channel IN ('WECHAT', 'WECHAT_QR') AND (l.merchant_key IS NULL OR l.merchant_key = '');
