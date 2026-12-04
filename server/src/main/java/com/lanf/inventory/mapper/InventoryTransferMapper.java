package com.lanf.inventory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import com.lanf.inventory.entity.InventoryTransfer;

public interface InventoryTransferMapper extends BaseMapper<InventoryTransfer> {
    @Select("SELECT * FROM t_inventory_transfer WHERE id=#{id} AND shop_id=#{shopId} FOR UPDATE")
    InventoryTransfer lockForReceipt(@Param("id") Long id,
                                     @Param("shopId") int shopId);

}
