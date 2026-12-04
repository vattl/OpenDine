-- V060: Clean legacy hidden routing_rule_json to prevent unexpected routing to secondary merchant
-- 彻底清除商户配置表中遗留的隐藏 routing_rule_json，确保未配置分流规则时资金 100% 归入默认主商户
UPDATE `t_payment_merchant_config`
SET `routing_rule_json` = NULL
WHERE `routing_rule_json` IS NOT NULL;
