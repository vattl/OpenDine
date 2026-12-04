-- ====================================================================
-- 增量迁移：AI 餐饮经营参谋助手与中央工厂 BOM 扩展
-- 版本：V056
-- 依赖：V044__ai_smart_dining_and_food_profile.sql
-- ====================================================================

-- 1. 扩展现有 t_dish_food_profile 表，补充工厂到店成本、品类分组、KDS档口与炭烤秒数
ALTER TABLE `t_dish_food_profile`
    ADD COLUMN `factory_amortized_cost_fen` INT NOT NULL DEFAULT 0 COMMENT '中央工厂分摊后到店成本(整数分)',
    ADD COLUMN `category_group` VARCHAR(32) NOT NULL DEFAULT 'skewer' COMMENT '品类分组: skewer(肉串)/side_dish(免烤副菜)/beverage(酒水主食)',
    ADD COLUMN `prep_station` VARCHAR(32) NOT NULL DEFAULT 'GRILL_SLOW' COMMENT 'KDS出品档口: COLD_DRINK(凉菜酒水)/FOIL_POT(锡纸砂锅)/GRILL_FAST(快烤)/GRILL_SLOW(慢烤)',
    ADD COLUMN `charcoal_grill_seconds` INT NOT NULL DEFAULT 60 COMMENT '单份占用炭烤工秒数(免烤菜品为0)';

-- 2. 新增门店动态配餐求解策略与换购配置表
CREATE TABLE IF NOT EXISTS `t_store_solver_strategy_config` (
    `shop_id` INT NOT NULL PRIMARY KEY COMMENT '门店ID (试点固定为3)',
    `solver_mode` VARCHAR(32) NOT NULL DEFAULT 'PROFIT_MAX' COMMENT '模式: BALANCED / PROFIT_MAX / RELIEVE_GRILL / LATE_NIGHT_PUB',
    `cold_drink_weight` DECIMAL(5,2) NOT NULL DEFAULT 1.50 COMMENT '凉菜酒水权重',
    `foil_pot_weight` DECIMAL(5,2) NOT NULL DEFAULT 1.80 COMMENT '锡纸砂锅权重',
    `grill_fast_weight` DECIMAL(5,2) NOT NULL DEFAULT 1.20 COMMENT '快烤预熟权重',
    `grill_slow_weight` DECIMAL(5,2) NOT NULL DEFAULT 1.00 COMMENT '生肉生烤权重',
    `upsell_trigger_min_fen` INT NOT NULL DEFAULT 6800 COMMENT '结账页换购触发门槛(分)',
    `upsell_addon_dish_name` VARCHAR(128) NOT NULL DEFAULT '东北老式黏糊麻辣烫 / 麻酱大拉皮' COMMENT '换购推荐品名',
    `upsell_price_fen` INT NOT NULL DEFAULT 1200 COMMENT '加价购金额(分)',
    `last_idempotency_key` VARCHAR(128) NOT NULL COMMENT '最后更新幂等键',
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='门店动态配餐规划与换购策略配置表';

-- 3. 新增中央工厂多级穿串 BOM 与库存排产表
CREATE TABLE IF NOT EXISTS `t_central_factory_skewer_bom` (
    `sku_code` VARCHAR(64) NOT NULL PRIMARY KEY COMMENT 'SKU编码',
    `sku_name` VARCHAR(128) NOT NULL COMMENT '单串品名',
    `raw_meat_cost_per_skewer_fen` INT NOT NULL COMMENT '单串生肉原料成本(含修割损耗, 整数分)',
    `marinade_and_stick_fen` INT NOT NULL DEFAULT 8 COMMENT '单串腌料+竹签成本(分)',
    `piecework_labor_fen` INT NOT NULL DEFAULT 15 COMMENT '单串穿串计件人工(分)',
    `safety_stock_skewers` INT NOT NULL DEFAULT 1500 COMMENT '冷库安全库存串数(ROP重订线)',
    `current_stock_skewers` INT NOT NULL DEFAULT 1200 COMMENT '当前冷库库存串数',
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='中央工厂多级穿串BOM与库存表';

-- 4. 初始化 3 号试点门店默认策略与示例配置
INSERT INTO `t_store_solver_strategy_config` (`shop_id`, `solver_mode`, `last_idempotency_key`)
VALUES (3, 'PROFIT_MAX', 'init-default-key-shop-3')
ON DUPLICATE KEY UPDATE `shop_id` = 3;

-- 5. 预填中央工厂多级 BOM 初始数据
INSERT INTO `t_central_factory_skewer_bom` (`sku_code`, `sku_name`, `raw_meat_cost_per_skewer_fen`, `marinade_and_stick_fen`, `piecework_labor_fen`, `safety_stock_skewers`, `current_stock_skewers`)
VALUES 
('SKU_BEEF_01', '齐齐哈尔大片牛肉串', 165, 8, 15, 1500, 1100),
('SKU_MUTTON_01', '呼伦贝尔鲜切羊肉串', 160, 8, 15, 1500, 950),
('SKU_CHICKEN_01', '秘制炭烤沈阳大鸡架', 450, 12, 18, 500, 420),
('SKU_PORK_SKIN_01', '东北秘制风味烤猪皮', 40, 5, 12, 800, 750)
ON DUPLICATE KEY UPDATE `sku_code` = VALUES(`sku_code`);
