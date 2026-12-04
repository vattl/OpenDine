package com.lanf.inventory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lanf.inventory.entity.InventoryPurchase;

import org.apache.ibatis.annotations.*;

public interface InventoryPurchaseMapper extends BaseMapper<InventoryPurchase> {
    @Select("SELECT * FROM t_inventory_purchase WHERE shop_id=#{shop} AND id=#{id} FOR UPDATE")
    InventoryPurchase lock(@Param("shop") int shop, @Param("id") long id);

    @Select("SELECT * FROM t_inventory_purchase WHERE shop_id=#{shop} AND command_key=#{key}")
    InventoryPurchase byKey(@Param("shop") int shop, @Param("key") String key);

    @Insert("INSERT INTO t_inventory_batch(shop_id,warehouse_id,material_id,batch_no,qty,purchase_id,purchase_line,created_at,updated_at) VALUES(#{shop},#{warehouse},#{material},#{batch},#{qty},#{purchase},#{line},CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)")
    int credit(@Param("shop") int shop, @Param("warehouse") long warehouse, @Param("material") int material,
               @Param("batch") String batch, @Param("qty") java.math.BigDecimal qty,
               @Param("purchase") long purchase, @Param("line") int line);

}
