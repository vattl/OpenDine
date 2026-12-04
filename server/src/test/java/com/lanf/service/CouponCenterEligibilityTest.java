package com.lanf.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.converter.UserCouponConverter;
import com.lanf.dto.CouponDTO;
import com.lanf.dto.R;
import com.lanf.entity.Coupon;
import com.lanf.entity.User;
import com.lanf.mapper.ComboMapper;
import com.lanf.mapper.CouponMapper;
import com.lanf.mapper.CouponRedeemCodeMapper;
import com.lanf.mapper.OrderMapper;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.mapper.UserMapper;
import com.lanf.service.impl.ICouponServiceImpl;
import com.lanf.service.support.CouponIssuanceService;
import com.lanf.service.support.MemberAssetCoordinator;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CouponCenterEligibilityTest {

    private static Coupon coupon(Long id, String name, int status, int centerVisible, int limit,
                                 long endOffsetMs, String shopIds) {
        Coupon c = new Coupon();
        c.setId(id);
        c.setCoupon_name(name);
        c.setCoupon_type("full_reduction");
        c.setDiscount_value(new BigDecimal("15"));
        c.setMin_amount(new BigDecimal("80"));
        c.setStatus(status);
        c.setCenter_visible(centerVisible);
        c.setPer_user_limit(limit);
        c.setStock(100);
        c.setEnd_time(new Date(System.currentTimeMillis() + endOffsetMs));
        c.setApply_shop_ids(shopIds);
        return c;
    }

    @Test
    void getAvailableCouponsFiltersPrivateExpiredAndOtherShopTemplates() {
        CouponMapper couponMapper = mock(CouponMapper.class);
        UserCouponMapper userCouponMapper = mock(UserCouponMapper.class);
        ICouponServiceImpl service = new ICouponServiceImpl(
                couponMapper,
                mock(CouponRedeemCodeMapper.class),
                userCouponMapper,
                mock(OrderMapper.class),
                mock(ComboMapper.class),
                mock(UserCouponConverter.class),
                mock(IDishService.class),
                mock(IShopService.class),
                new ObjectMapper()
        );

        Coupon publicShop1 = coupon(1L, "公开门店1券", 1, 1, 2, 86400_000L, "[1]");
        Coupon privateInvite = coupon(2L, "邀请专属券", 1, 0, 1, 86400_000L, null);
        Coupon expiredPublic = coupon(3L, "已过期公开券", 1, 1, 1, -60_000L, "[1]");
        Coupon otherShopPublic = coupon(4L, "门店2公开券", 1, 1, 1, 86400_000L, "[2]");
        when(couponMapper.selectAvailableCoupons()).thenReturn(
                Arrays.asList(publicShop1, privateInvite, expiredPublic, otherShopPublic));
        when(userCouponMapper.selectCount(any())).thenReturn(1);

        R<List<CouponDTO>> res = service.getAvailableCoupons("openid_u1", 1);
        assertEquals(0, res.getCode());
        assertNotNull(res.getData());
        assertEquals(1, res.getData().size());
        CouponDTO dto = res.getData().get(0);
        assertEquals(1L, dto.getId());
        assertEquals(2, dto.getPer_user_limit());
        assertEquals(1, dto.getReceived_count());
        assertEquals(Boolean.FALSE, dto.getHas_received());
    }

    @Test
    void receiveSelfRejectsNonPublicAndLimitExceededCoupons() {
        CouponMapper couponMapper = mock(CouponMapper.class);
        UserMapper userMapper = mock(UserMapper.class);
        UserCouponMapper userCouponMapper = mock(UserCouponMapper.class);
        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override public TransactionStatus getTransaction(TransactionDefinition def) { return new SimpleTransactionStatus(); }
            @Override public void commit(TransactionStatus status) {}
            @Override public void rollback(TransactionStatus status) {}
        };
        MemberAssetCoordinator coordinator = new MemberAssetCoordinator(txManager);

        CouponIssuanceService issuance = new CouponIssuanceService();
        ReflectionTestUtils.setField(issuance, "couponMapper", couponMapper);
        ReflectionTestUtils.setField(issuance, "userMapper", userMapper);
        ReflectionTestUtils.setField(issuance, "userCouponMapper", userCouponMapper);
        ReflectionTestUtils.setField(issuance, "assetCoordinator", coordinator);
        ReflectionTestUtils.setField(issuance, "transactionManager", txManager);

        User u = new User();
        u.setId(10);
        u.setOpenid("openid_u10");
        u.setBalance(BigDecimal.ZERO);
        u.setPoints(0);
        when(userMapper.selectOne(any())).thenReturn(u);
        when(userMapper.selectByIdForUpdate(10)).thenReturn(u);

        Coupon privateCoupon = coupon(2L, "内部补偿券", 1, 0, 1, 86400_000L, null);
        when(couponMapper.selectByIdForIssuance(2L)).thenReturn(privateCoupon);
        CouponIssuanceService.Rejected ex1 = assertThrows(
                CouponIssuanceService.Rejected.class,
                () -> issuance.receiveSelf("openid_u10", 2L));
        assertTrue(ex1.getMessage().contains("不支持在领券中心自行领取"));

        Coupon limitedCoupon = coupon(5L, "限领1张券", 1, 1, 1, 86400_000L, null);
        when(couponMapper.selectByIdForIssuance(5L)).thenReturn(limitedCoupon);
        when(userCouponMapper.selectCount(any())).thenReturn(1);
        CouponIssuanceService.Rejected ex2 = assertThrows(
                CouponIssuanceService.Rejected.class,
                () -> issuance.receiveSelf("openid_u10", 5L));
        assertTrue(ex2.getMessage().contains("每人限领上限"));
    }

    @Test
    void redeemFormatsDiscountCleanlyAndCatchesRejected() {
        CouponMapper couponMapper = mock(CouponMapper.class);
        UserCouponMapper userCouponMapper = mock(UserCouponMapper.class);
        CouponIssuanceService issuance = mock(CouponIssuanceService.class);
        ICouponServiceImpl service = new ICouponServiceImpl(
                couponMapper,
                mock(CouponRedeemCodeMapper.class),
                userCouponMapper,
                mock(OrderMapper.class),
                mock(ComboMapper.class),
                mock(UserCouponConverter.class),
                mock(IDishService.class),
                mock(IShopService.class),
                new ObjectMapper()
        );
        ReflectionTestUtils.setField(service, "couponIssuanceService", issuance);

        Coupon discount88 = coupon(7L, "生日券", 1, 1, 3, 86400_000L, "[3]");
        discount88.setCoupon_type("discount");
        discount88.setDiscount_value(new BigDecimal("88.00"));
        discount88.setValidity_time(720);
        discount88.setEnd_time(null);
        discount88.setApply_dish_ids("[101,102]");

        when(issuance.redeemAuthorized("openid_u1", "BDAY88")).thenReturn(discount88);
        R<java.util.Map<String, Object>> ok = service.redeemForCustomer("openid_u1", "BDAY88");
        assertEquals(0, ok.getCode());
        assertEquals("8.8折", ok.getData().get("discountText"));
        assertNotEquals("-", ok.getData().get("validUntil"));

        when(issuance.redeemAuthorized("openid_u1", "SOLDOUT")).thenThrow(new CouponIssuanceService.Rejected("优惠券已抢完或库存异常"));
        R<java.util.Map<String, Object>> soldOut = service.redeemForCustomer("openid_u1", "SOLDOUT");
        assertEquals(1, soldOut.getCode());
        assertTrue(soldOut.getMsg().contains("已抢完"));

        when(couponMapper.selectById(7L)).thenReturn(discount88);
        discount88.setEnd_time(new Date(System.currentTimeMillis() + 86400_000L));
        when(userCouponMapper.selectCount(any())).thenReturn(1);
        R<CouponDTO> detail = service.getCouponTemplateDetail("openid_u1", 7L, 3);
        assertEquals(0, detail.getCode());
        assertEquals(1, detail.getData().getReceived_count());
        assertEquals(Boolean.FALSE, detail.getData().getHas_received());
        assertEquals(Boolean.TRUE, detail.getData().getHas_dish_limit());
        assertEquals(Boolean.TRUE, detail.getData().getHas_shop_limit());
    }

    @Test
    void explicitUserCouponExpiryNotTruncatedByTemplateEndTime() {
        UserCouponMapper userCouponMapper = mock(UserCouponMapper.class);
        ICouponServiceImpl service = new ICouponServiceImpl(
                mock(CouponMapper.class),
                mock(CouponRedeemCodeMapper.class),
                userCouponMapper,
                mock(OrderMapper.class),
                mock(ComboMapper.class),
                mock(UserCouponConverter.class),
                mock(IDishService.class),
                mock(IShopService.class),
                new ObjectMapper()
        );

        com.lanf.dto.UserCouponDTO dto = new com.lanf.dto.UserCouponDTO();
        dto.setId(99L);
        dto.setStatus(0);
        dto.setApply_shop_ids("[3]");
        // 模板领取窗口已结束，但用户领取时固化的 30 天有效期仍未到期
        dto.setEnd_time(new Date(System.currentTimeMillis() - 86400_000L));
        dto.setExpire_time(new Date(System.currentTimeMillis() + 25L * 86400_000L));
        when(userCouponMapper.getUserCoupon(any(), any(), eq(0))).thenReturn(java.util.Collections.singletonList(dto));

        assertEquals(1, service.getAvailableCouponCount("openid_u1", 3));
    }
}
