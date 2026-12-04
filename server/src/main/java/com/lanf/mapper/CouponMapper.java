package com.lanf.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lanf.entity.Coupon;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Select;
import java.util.List;

@Mapper
public interface CouponMapper extends BaseMapper<Coupon> {
    // 查询可用优惠券（未过期、已启用、库存充足）
    List<Coupon> selectAvailableCoupons();

    // 根据ID查询有效优惠券
    Coupon selectValidCouponById(@Param("id") Long id);

    /** 发放成功一张用户券时递增（与 t_user_coupon 写入一致） */
    @Update("UPDATE t_coupon SET granted_count = IFNULL(granted_count, 0) + 1 WHERE id = #{couponId}")
    int incrementGrantedCount(@Param("couponId") Long couponId);

    /** Lock only after every original/canonical recipient user row is locked. */
    @Select("SELECT * FROM t_coupon WHERE id = #{id} FOR UPDATE")
    Coupon selectByIdForIssuance(@Param("id") Long id);

    /** A single checked write conserves both finite/unlimited stock and granted_count. */
    @Update("UPDATE t_coupon SET stock = CASE WHEN stock = -1 THEN -1 ELSE stock - 1 END, "
            + "granted_count = IFNULL(granted_count, 0) + 1 WHERE id = #{id} AND status = 1 "
            + "AND (stock = -1 OR stock > 0) AND IFNULL(granted_count, 0) >= 0 "
            + "AND IFNULL(granted_count, 0) < 2147483647")
    int reserveIssuance(@Param("id") Long id);
}