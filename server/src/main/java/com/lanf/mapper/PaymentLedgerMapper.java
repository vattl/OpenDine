package com.lanf.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lanf.entity.PaymentLedger;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;
import java.util.List;
import java.util.Map;

@Mapper
public interface PaymentLedgerMapper extends BaseMapper<PaymentLedger> {
    @Select("SELECT ds.id AS drawer_id,ds.terminal_id,ds.business_day,s.id AS shift_id FROM t_drawer_session ds "
        + "LEFT JOIN t_shift s ON s.drawer_session_id=ds.id AND s.shop_id=ds.shop_id AND s.end_time IS NULL "
        + "WHERE ds.shop_id=#{shopId} AND ds.terminal_id='POS-01' AND ds.drawer_code='DEFAULT' "
        + "AND ds.state IN ('OPEN','CLOSING') FOR UPDATE")
    List<Map<String,Object>> lockDefaultCashRefundContext(@Param("shopId") Integer shopId);
}
