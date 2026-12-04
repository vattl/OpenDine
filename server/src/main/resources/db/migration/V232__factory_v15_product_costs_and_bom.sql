-- V232: 壹品油边王 V1.5（2026-10-27）内部供货产品成本与门店 BOM 毛利落库
-- 口径（经经营方确认）：
--   1. 门店 #1（老肥家烧烤·大鹏路店，江门本地）：按「生产成本」核算
--   2. 门店 #5（壹品油边王，深圳宝安）：按「包邮价」核算
--   3. 门店 #3（老肥油边王·龙江n+夜市，佛山顺德）：按「包邮价」核算
--   4. #21 销魂鸡爪：1 串 = 3 只（PDF 成本为按只计价：生产 2.63元/只 → 7.89元/串；包邮 3.40元/只 → 10.20元/串）
--   5. 映射确认：油边→#17、牛肉→#18吊龙牛肉、羊肉→#19、鸡翅→#20、翅根→#100、牛油→#44/#196、掌中宝→#27/#171、
--      鸡爪→#21、澳椒牛肉→#71/#170彩椒牛肉、牛燕翅→#121、山葵肠→#82、鸡胗→#26、五花肉→#23、墨鱼丸→#113/#198、实肠→#22东北肉肠

-- ==================== 1. 更新 t_dish 参考成本价 (cost_price，元) ====================
UPDATE t_dish SET cost_price = 7.14  WHERE id = 17;
UPDATE t_dish SET cost_price = 7.03  WHERE id = 18;
UPDATE t_dish SET cost_price = 7.40  WHERE id = 19;
UPDATE t_dish SET cost_price = 8.85  WHERE id = 20;
UPDATE t_dish SET cost_price = 5.15  WHERE id = 100;
UPDATE t_dish SET cost_price = 13.07 WHERE id = 44;
UPDATE t_dish SET cost_price = 4.45  WHERE id = 27;
UPDATE t_dish SET cost_price = 7.89  WHERE id = 21;
UPDATE t_dish SET cost_price = 11.90 WHERE id = 71;
UPDATE t_dish SET cost_price = 7.46  WHERE id = 121;
UPDATE t_dish SET cost_price = 7.20  WHERE id = 82;
UPDATE t_dish SET cost_price = 3.64  WHERE id = 26;
UPDATE t_dish SET cost_price = 8.46  WHERE id = 23;
UPDATE t_dish SET cost_price = 4.83  WHERE id = 113;
UPDATE t_dish SET cost_price = 6.60  WHERE id = 22;
-- 仅深圳 #5 在售的独立菜品（按包邮价）
UPDATE t_dish SET cost_price = 12.90 WHERE id = 170;
UPDATE t_dish SET cost_price = 5.30  WHERE id = 171;
-- 仅佛山 #3 在售的独立菜品（按包邮价）
UPDATE t_dish SET cost_price = 14.10 WHERE id = 196;
UPDATE t_dish SET cost_price = 5.70  WHERE id = 198;

-- ==================== 2. 分店写入 t_dish_food_profile.factory_amortized_cost_fen (整数分) ====================
CREATE TEMPORARY TABLE tmp_v232_shop_cost (
  shop_id INT NOT NULL,
  dish_id INT NOT NULL,
  material_name VARCHAR(64) NOT NULL,
  material_unit VARCHAR(16) NOT NULL,
  unit_cost DECIMAL(12,4) NOT NULL,
  bom_qty DECIMAL(10,3) NOT NULL,
  cost_fen INT NOT NULL
);

INSERT INTO tmp_v232_shop_cost (shop_id, dish_id, material_name, material_unit, unit_cost, bom_qty, cost_fen) VALUES
  -- 门店 #1（江门大鹏路店，按生产成本）
  (1,  17, '工厂半成品-油边',     '串',  7.1400, 1.000,  714),
  (1,  18, '工厂半成品-牛肉',     '串',  7.0300, 1.000,  703),
  (1,  19, '工厂半成品-羊肉',     '串',  7.4000, 1.000,  740),
  (1,  20, '工厂半成品-鸡翅',     '串',  8.8500, 1.000,  885),
  (1, 100, '工厂半成品-翅根',     '串',  5.1500, 1.000,  515),
  (1,  44, '工厂半成品-牛油',     '串', 13.0700, 1.000, 1307),
  (1,  27, '工厂半成品-掌中宝',   '串',  4.4500, 1.000,  445),
  (1,  21, '工厂半成品-鸡爪',     '只',  2.6300, 3.000,  789),
  (1,  71, '工厂半成品-澳椒牛肉', '串', 11.9000, 1.000, 1190),
  (1, 121, '工厂半成品-牛燕翅',   '串',  7.4600, 1.000,  746),
  (1,  82, '工厂半成品-山葵肠',   '串',  7.2000, 1.000,  720),
  (1,  26, '工厂半成品-鸡胗',     '串',  3.6400, 1.000,  364),
  (1,  23, '工厂半成品-五花肉',   '串',  8.4600, 1.000,  846),
  (1, 113, '工厂半成品-墨鱼丸',   '串',  4.8300, 1.000,  483),
  (1,  22, '工厂半成品-实肠',     '串',  6.6000, 1.000,  660),
  -- 门店 #5（深圳壹品油边王，按包邮价）
  (5,  17, '工厂半成品-油边',     '串',  8.0000, 1.000,  800),
  (5,  18, '工厂半成品-牛肉',     '串',  7.9000, 1.000,  790),
  (5,  19, '工厂半成品-羊肉',     '串',  8.3000, 1.000,  830),
  (5,  20, '工厂半成品-鸡翅',     '串',  9.8000, 1.000,  980),
  (5, 100, '工厂半成品-翅根',     '串',  6.0000, 1.000,  600),
  (5,  44, '工厂半成品-牛油',     '串', 14.1000, 1.000, 1410),
  (5, 171, '工厂半成品-掌中宝',   '串',  5.3000, 1.000,  530),
  (5,  21, '工厂半成品-鸡爪',     '只',  3.4000, 3.000, 1020),
  (5, 170, '工厂半成品-澳椒牛肉', '串', 12.9000, 1.000, 1290),
  (5, 121, '工厂半成品-牛燕翅',   '串',  8.4000, 1.000,  840),
  (5,  82, '工厂半成品-山葵肠',   '串',  8.1000, 1.000,  810),
  (5,  26, '工厂半成品-鸡胗',     '串',  4.5000, 1.000,  450),
  (5,  23, '工厂半成品-五花肉',   '串',  9.4000, 1.000,  940),
  (5, 113, '工厂半成品-墨鱼丸',   '串',  5.7000, 1.000,  570),
  (5,  22, '工厂半成品-实肠',     '串',  7.5000, 1.000,  750),
  -- 门店 #3（佛山龙江n+夜市，按包邮价，覆盖该店当前在售 13 款）
  (3,  17, '工厂半成品-油边',     '串',  8.0000, 1.000,  800),
  (3,  18, '工厂半成品-牛肉',     '串',  7.9000, 1.000,  790),
  (3,  19, '工厂半成品-羊肉',     '串',  8.3000, 1.000,  830),
  (3, 100, '工厂半成品-翅根',     '串',  6.0000, 1.000,  600),
  (3, 196, '工厂半成品-牛油',     '串', 14.1000, 1.000, 1410),
  (3,  21, '工厂半成品-鸡爪',     '只',  3.4000, 3.000, 1020),
  (3,  71, '工厂半成品-澳椒牛肉', '串', 12.9000, 1.000, 1290),
  (3, 121, '工厂半成品-牛燕翅',   '串',  8.4000, 1.000,  840),
  (3,  82, '工厂半成品-山葵肠',   '串',  8.1000, 1.000,  810),
  (3,  26, '工厂半成品-鸡胗',     '串',  4.5000, 1.000,  450),
  (3,  23, '工厂半成品-五花肉',   '串',  9.4000, 1.000,  940),
  (3, 198, '工厂半成品-墨鱼丸',   '串',  5.7000, 1.000,  570),
  (3,  22, '工厂半成品-实肠',     '串',  7.5000, 1.000,  750);

-- 2a. Upsert 分店画像表到店成本（保留已有风味/营养字段）
INSERT INTO t_dish_food_profile (dish_id, shop_id, factory_amortized_cost_fen, category_group, prep_station, charcoal_grill_seconds)
SELECT c.dish_id, c.shop_id, c.cost_fen, 'skewer', 'GRILL_SLOW', 60
FROM tmp_v232_shop_cost c
INNER JOIN t_dish d ON d.id = c.dish_id
INNER JOIN t_shop s ON s.id = c.shop_id
ON DUPLICATE KEY UPDATE
  factory_amortized_cost_fen = VALUES(factory_amortized_cost_fen),
  updated_at = CURRENT_TIMESTAMP;

-- ==================== 3. 分店建立工厂半成品原材料档案 (t_material) ====================
INSERT INTO t_material (shop_id, name, unit, stock, alert_threshold, unit_cost)
SELECT c.shop_id, c.material_name, c.material_unit, 0.000, 20.000, c.unit_cost
FROM tmp_v232_shop_cost c
INNER JOIN t_shop s ON s.id = c.shop_id
INNER JOIN t_dish d ON d.id = c.dish_id
WHERE NOT EXISTS (
  SELECT 1 FROM t_material m
  WHERE m.shop_id = c.shop_id AND m.name = c.material_name
);

UPDATE t_material m
INNER JOIN tmp_v232_shop_cost c
  ON m.shop_id = c.shop_id AND m.name = c.material_name
SET m.unit = c.material_unit,
    m.unit_cost = c.unit_cost,
    m.updated_at = CURRENT_TIMESTAMP;

-- ==================== 4. 生成门店生效中 BOM 版本 (t_inventory_bom，供「BOM 配方与毛利」看板核算) ====================
INSERT INTO t_inventory_bom (shop_id, dish_id, version_no, status, items_json, effective_from, created_by)
SELECT
  c.shop_id,
  c.dish_id,
  1,
  'ACTIVE',
  CONCAT('[{"materialId":', m.id, ',"qty":', TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM CAST(c.bom_qty AS CHAR))), ',"unit":"', c.material_unit, '","alternates":[]}]'),
  NOW(),
  1
FROM tmp_v232_shop_cost c
INNER JOIN t_shop s ON s.id = c.shop_id
INNER JOIN t_dish d ON d.id = c.dish_id
INNER JOIN t_material m ON m.shop_id = c.shop_id AND m.name = c.material_name
ON DUPLICATE KEY UPDATE
  status = 'ACTIVE',
  items_json = VALUES(items_json),
  effective_from = COALESCE(t_inventory_bom.effective_from, VALUES(effective_from)),
  updated_at = CURRENT_TIMESTAMP;

-- ==================== 5. 同步菜品-原料消耗配比 (t_dish_material_bom，供 AI 智能备货预算核算) ====================
INSERT INTO t_dish_material_bom (shop_id, dish_id, material_id, dosage, unit, loss_rate, is_enabled)
SELECT
  c.shop_id,
  c.dish_id,
  m.id,
  c.bom_qty,
  c.material_unit,
  0.00,
  1
FROM tmp_v232_shop_cost c
INNER JOIN t_shop s ON s.id = c.shop_id
INNER JOIN t_dish d ON d.id = c.dish_id
INNER JOIN t_material m ON m.shop_id = c.shop_id AND m.name = c.material_name
ON DUPLICATE KEY UPDATE
  dosage = VALUES(dosage),
  unit = VALUES(unit),
  loss_rate = 0.00,
  is_enabled = 1,
  updated_at = CURRENT_TIMESTAMP;

DROP TEMPORARY TABLE IF EXISTS tmp_v232_shop_cost;
