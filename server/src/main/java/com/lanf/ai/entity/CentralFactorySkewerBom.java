package com.lanf.ai.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 中央工厂多级穿串 BOM 与库存排产表，对应 t_central_factory_skewer_bom
 */
@Data
@TableName("t_central_factory_skewer_bom")
public class CentralFactorySkewerBom {

    @TableId
    private String sku_code;

    private String sku_name;

    /** 单串生肉原料成本(含修割损耗, 整数分) */
    private Integer raw_meat_cost_per_skewer_fen;

    /** 单串腌料+竹签成本(分) */
    private Integer marinade_and_stick_fen;

    /** 单串穿串计件人工(分) */
    private Integer piecework_labor_fen;

    /** 冷库安全库存串数(ROP重订线) */
    private Integer safety_stock_skewers;

    /** 当前冷库库存串数 */
    private Integer current_stock_skewers;

    private Date created_at;

    private Date updated_at;
}
