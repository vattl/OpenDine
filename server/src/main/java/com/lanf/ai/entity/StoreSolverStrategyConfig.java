package com.lanf.ai.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 门店动态配餐求解策略与换购配置表，对应 t_store_solver_strategy_config
 */
@Data
@TableName("t_store_solver_strategy_config")
public class StoreSolverStrategyConfig {

    @TableId
    private Integer shop_id;

    /** 求解模式: BALANCED / PROFIT_MAX / RELIEVE_GRILL / LATE_NIGHT_PUB */
    private String solver_mode;

    private BigDecimal cold_drink_weight;

    private BigDecimal foil_pot_weight;

    private BigDecimal grill_fast_weight;

    private BigDecimal grill_slow_weight;

    /** 结账页换购触发门槛(分) */
    private Integer upsell_trigger_min_fen;

    /** 换购推荐品名 */
    private String upsell_addon_dish_name;

    /** 加价购金额(分) */
    private Integer upsell_price_fen;

    /** 最后更新幂等键 */
    private String last_idempotency_key;

    private Long version;

    private Date updated_at;
}
