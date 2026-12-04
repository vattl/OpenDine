-- V063: 商户配置增加费率(fee_rate)支持，用于日结预估手续费与实际到账测算
ALTER TABLE `t_payment_merchant_config`
  ADD COLUMN `fee_rate` DECIMAL(6, 4) NOT NULL DEFAULT 0.0060 COMMENT '签约交易手续费率(默认0.0060即0.6%)' AFTER `mch_id`;

ALTER TABLE `t_payment_merchant_config_history`
  ADD COLUMN `fee_rate` DECIMAL(6, 4) NOT NULL DEFAULT 0.0060 COMMENT '签约交易手续费率快照' AFTER `mch_id`;
