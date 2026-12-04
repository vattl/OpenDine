package com.lanf.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lanf.entity.ShopMemberWallet;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

public interface ShopMemberWalletMapper extends BaseMapper<ShopMemberWallet> {

    @Select("SELECT * FROM t_shop_member_wallet WHERE user_id = #{userId} AND shop_id = #{shopId} LIMIT 1")
    ShopMemberWallet selectByUserAndShop(@Param("userId") Integer userId, @Param("shopId") Integer shopId);

    @Select("SELECT * FROM t_shop_member_wallet WHERE user_id = #{userId} AND shop_id = #{shopId} FOR UPDATE")
    ShopMemberWallet selectByUserAndShopForUpdate(@Param("userId") Integer userId, @Param("shopId") Integer shopId);

    @Select("SELECT * FROM t_shop_member_wallet WHERE user_id IN (#{userA}, #{userB}) ORDER BY shop_id ASC, id ASC FOR UPDATE")
    List<ShopMemberWallet> selectWalletsByPairForUpdate(@Param("userA") Integer userA, @Param("userB") Integer userB);

    @Select("SELECT * FROM t_shop_member_wallet WHERE user_id = #{userId} ORDER BY shop_id ASC, id ASC FOR UPDATE")
    List<ShopMemberWallet> selectWalletsByUserForUpdate(@Param("userId") Integer userId);

    @Select("SELECT * FROM t_shop_member_wallet WHERE user_id = #{userId} AND (principal_balance > 0 OR gift_balance > 0)")
    List<ShopMemberWallet> selectWalletsWithBalance(@Param("userId") Integer userId);

    @Select("SELECT * FROM t_shop_member_wallet WHERE user_id = #{userId} AND (principal_balance > 0 OR gift_balance > 0) ORDER BY shop_id ASC, id ASC FOR UPDATE")
    List<ShopMemberWallet> selectWalletsWithBalanceForUpdate(@Param("userId") Integer userId);

    @Select("SELECT IFNULL(SUM(principal_balance + gift_balance), 0) FROM t_shop_member_wallet WHERE shop_id = #{shopId}")
    BigDecimal sumBalanceByShop(@Param("shopId") Integer shopId);

    @Update("UPDATE t_shop_member_wallet " +
            "SET principal_balance = ROUND(IFNULL(principal_balance, 0) + #{addPrincipal}, 2), " +
            "    gift_balance = ROUND(IFNULL(gift_balance, 0) + #{addGift}, 2), " +
            "    total_recharge_principal = ROUND(IFNULL(total_recharge_principal, 0) + #{addTotalPrincipal}, 2), " +
            "    total_recharge_gift = ROUND(IFNULL(total_recharge_gift, 0) + #{addTotalGift}, 2), " +
            "    updated_at = #{updatedAt} " +
            "WHERE id = #{id} " +
            "  AND #{addPrincipal} IS NOT NULL AND #{addPrincipal} >= 0 " +
            "  AND #{addGift} IS NOT NULL AND #{addGift} >= 0 " +
            "  AND #{addTotalPrincipal} IS NOT NULL AND #{addTotalPrincipal} >= 0 " +
            "  AND #{addTotalGift} IS NOT NULL AND #{addTotalGift} >= 0")
    int addWalletAssets(@Param("id") Long id,
                        @Param("addPrincipal") BigDecimal addPrincipal,
                        @Param("addGift") BigDecimal addGift,
                        @Param("addTotalPrincipal") BigDecimal addTotalPrincipal,
                        @Param("addTotalGift") BigDecimal addTotalGift,
                        @Param("updatedAt") Date updatedAt);

    @Update("UPDATE t_shop_member_wallet " +
            "SET user_id = #{newUserId}, updated_at = #{updatedAt} " +
            "WHERE id = #{id} AND user_id = #{expectedOldUserId}")
    int reassignWalletOwner(@Param("id") Long id,
                            @Param("newUserId") Integer newUserId,
                            @Param("expectedOldUserId") Integer expectedOldUserId,
                            @Param("updatedAt") Date updatedAt);

    @Update("UPDATE t_shop_member_wallet " +
            "SET principal_balance = ROUND(IFNULL(principal_balance, 0) - #{principal}, 2), " +
            "    gift_balance = ROUND(IFNULL(gift_balance, 0) - #{gift}, 2), " +
            "    updated_at = #{updatedAt} " +
            "WHERE id = #{id} " +
            "  AND #{principal} IS NOT NULL AND #{principal} >= 0 " +
            "  AND #{gift} IS NOT NULL AND #{gift} >= 0 " +
            "  AND IFNULL(principal_balance, 0) >= #{principal} " +
            "  AND IFNULL(gift_balance, 0) >= #{gift}")
    int subtractWalletSplitIfEnough(@Param("id") Long id,
                                    @Param("principal") BigDecimal principal,
                                    @Param("gift") BigDecimal gift,
                                    @Param("updatedAt") Date updatedAt);
}
