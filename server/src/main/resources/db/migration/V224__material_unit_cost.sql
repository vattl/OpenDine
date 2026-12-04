-- Add moving weighted average unit cost to t_material for real-time inventory valuation and BOM costing
ALTER TABLE t_material
    ADD COLUMN unit_cost DECIMAL(12,4) NOT NULL DEFAULT 0.0000 COMMENT '移动加权平均采购单价(元)';
