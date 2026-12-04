package com.lanf.inventory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import java.math.BigDecimal;
import com.lanf.inventory.entity.InventoryBatch;

public interface InventoryBatchMapper extends BaseMapper<InventoryBatch> {
    @Update("UPDATE t_inventory_batch SET qty=qty-#{qty}, updated_at=CURRENT_TIMESTAMP "
            + "WHERE id=#{id} AND shop_id=#{shopId} AND warehouse_id=#{warehouseId} AND material_id=#{materialId} AND qty>=#{qty}")
    int deductAvailable(@Param("id") Long id,
                        @Param("shopId") int shopId,
                        @Param("warehouseId") Long warehouseId,
                        @Param("materialId") Integer materialId,
                        @Param("qty") BigDecimal qty);

}
