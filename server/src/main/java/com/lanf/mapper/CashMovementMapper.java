package com.lanf.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lanf.entity.CashMovement;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;
import java.util.List;

@Mapper
public interface CashMovementMapper extends BaseMapper<CashMovement> {
    @Select({"<script>",
        "SELECT cm.* FROM t_cash_movement cm JOIN t_drawer_session ds ON ds.id=cm.drawer_session_id AND ds.shop_id=cm.shop_id",
        "WHERE cm.shop_id=#{shopId} AND cm.order_id=#{orderId} AND cm.order_no=#{orderNo} AND cm.payment_ledger_id IN",
        "<foreach collection='ledgerIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>",
        "ORDER BY cm.id", "</script>"})
    List<CashMovement> selectOrderRefundProof(@Param("shopId") Integer shopId,
        @Param("orderId") Long orderId, @Param("orderNo") String orderNo,
        @Param("ledgerIds") List<Long> ledgerIds);
}
