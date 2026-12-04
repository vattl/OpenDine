package com.lanf.inventory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;
import com.lanf.inventory.entity.InventoryWarehouse;

public interface InventoryWarehouseMapper extends BaseMapper<InventoryWarehouse> {
    @Select("SELECT * FROM t_inventory_warehouse WHERE id=#{id} FOR UPDATE")
    InventoryWarehouse lockById(@Param("id") Long id);
}
