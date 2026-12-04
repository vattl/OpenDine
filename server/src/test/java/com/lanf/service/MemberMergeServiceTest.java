package com.lanf.service;

import com.lanf.common.ApiException;
import com.lanf.dto.DuplicateMemberGroupDTO;
import com.lanf.dto.MemberMergeResultDTO;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.service.impl.MemberMergeServiceImpl;
import com.lanf.service.support.MemberAssetCoordinator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class MemberMergeServiceTest {

    @Mock
    private UserMapper userMapper;

    @Mock
    private MemberMergeLogMapper memberMergeLogMapper;

    @Mock
    private ShopMemberWalletMapper shopMemberWalletMapper;

    @Mock
    private UserCouponMapper userCouponMapper;

    @Mock
    private OrderMapper orderMapper;

    @Mock
    private MemberRechargeMapper memberRechargeMapper;

    @InjectMocks
    private MemberMergeServiceImpl memberMergeService;

    private PlatformTransactionManager txManager;
    private MemberAssetCoordinator assetCoordinator;

    @BeforeEach
    void setUp() {
        txManager = mock(PlatformTransactionManager.class);
        lenient().when(txManager.getTransaction(any()))
                .thenReturn(new SimpleTransactionStatus());
        assetCoordinator = new MemberAssetCoordinator(txManager);

        ReflectionTestUtils.setField(memberMergeService, "assetCoordinator", assetCoordinator);
        ReflectionTestUtils.setField(memberMergeService, "userMapper", userMapper);
        ReflectionTestUtils.setField(memberMergeService, "memberMergeLogMapper", memberMergeLogMapper);
        ReflectionTestUtils.setField(memberMergeService, "shopMemberWalletMapper", shopMemberWalletMapper);
        ReflectionTestUtils.setField(memberMergeService, "userCouponMapper", userCouponMapper);
        ReflectionTestUtils.setField(memberMergeService, "orderMapper", orderMapper);
        ReflectionTestUtils.setField(memberMergeService, "memberRechargeMapper", memberRechargeMapper);
    }

    @Test
    void testMergeUsers_StrictAssetConservation() {
        User primary = new User();
        primary.setId(101);
        primary.setName("线下老会员");
        primary.setPhone("13800138000");
        primary.setOpenid("wx_old_openid");
        primary.setBalance(new BigDecimal("50.00"));
        primary.setPrincipal_balance(new BigDecimal("30.00"));
        primary.setGift_balance(new BigDecimal("20.00"));
        primary.setPoints(100);

        User secondary = new User();
        secondary.setId(102);
        secondary.setName("小程序新账号");
        secondary.setPhone("13800138000");
        secondary.setOpenid("wx_new_openid");
        secondary.setBalance(new BigDecimal("100.00"));
        secondary.setPrincipal_balance(new BigDecimal("80.00"));
        secondary.setGift_balance(new BigDecimal("20.00"));
        secondary.setPoints(200);

        lenient().when(userMapper.selectById(101)).thenReturn(primary);
        when(userMapper.selectByIdForUpdate(101)).thenReturn(primary);
        lenient().when(userMapper.selectById(102)).thenReturn(secondary);
        when(userMapper.selectByIdForUpdate(102)).thenReturn(secondary);

        // Shop member wallet setup
        ShopMemberWallet secWallet = ShopMemberWallet.builder()
                .id(1L)
                .user_id(102)
                .shop_id(1)
                .principal_balance(new BigDecimal("80.00"))
                .gift_balance(new BigDecimal("20.00"))
                .total_recharge_principal(new BigDecimal("100.00"))
                .total_recharge_gift(new BigDecimal("20.00"))
                .build();

        ShopMemberWallet priWallet = ShopMemberWallet.builder()
                .id(2L)
                .user_id(101)
                .shop_id(1)
                .principal_balance(new BigDecimal("30.00"))
                .gift_balance(new BigDecimal("20.00"))
                .total_recharge_principal(new BigDecimal("50.00"))
                .total_recharge_gift(new BigDecimal("20.00"))
                .build();

        when(shopMemberWalletMapper.selectWalletsByPairForUpdate(101, 102))
                .thenReturn(Arrays.asList(priWallet, secWallet));
        when(shopMemberWalletMapper.addWalletAssets(eq(2L), any(), any(), any(), any(), any())).thenReturn(1);
        when(shopMemberWalletMapper.deleteById(1L)).thenReturn(1);

        when(userMapper.tombstoneMergedSecondaryUser(eq(102), eq(101), any(Date.class))).thenReturn(1);
        when(userMapper.applyMergedAssetsAndIdentityToPrimary(eq(101), any(), any(), any(), any(), any())).thenReturn(1);

        when(memberMergeLogMapper.insert(any(MemberMergeLog.class))).thenAnswer(invocation -> {
            MemberMergeLog l = invocation.getArgument(0);
            l.setId(1L);
            return 1;
        });

        // Execute merge
        MemberMergeResultDTO result = memberMergeService.mergeUsers(101, 102, "ADMIN", "测试资产守恒合并");

        assertNotNull(result);
        assertEquals(101, result.getPrimaryUserId());
        assertEquals(102, result.getSecondaryUserId());
        assertEquals(new BigDecimal("150.00"), result.getMergedTotalBalance(), "总余额必须严格守恒相加: 50 + 100 = 150");
        assertEquals(new BigDecimal("110.00"), result.getMergedPrincipalBalance(), "本金必须严格守恒相加: 30 + 80 = 110");
        assertEquals(new BigDecimal("40.00"), result.getMergedGiftBalance(), "赠金必须严格守恒相加: 20 + 20 = 40");
        assertEquals(300, result.getMergedPoints(), "积分必须严格相加: 100 + 200 = 300");

        // Verify primary assets and identity applied via atomic SQL
        verify(userMapper).applyMergedAssetsAndIdentityToPrimary(
                eq(101),
                eq(new BigDecimal("80.00")),
                eq(new BigDecimal("20.00")),
                eq(200),
                eq("13800138000"),
                eq("wx_old_openid")
        );

        // Verify secondary account tombstoned to release phone unique key
        verify(userMapper).tombstoneMergedSecondaryUser(eq(102), eq(101), any(Date.class));

        // Verify shop wallet atomic balance increment and secondary deletion
        verify(shopMemberWalletMapper).addWalletAssets(
                eq(2L),
                eq(new BigDecimal("80.00")),
                eq(new BigDecimal("20.00")),
                eq(new BigDecimal("100.00")),
                eq(new BigDecimal("20.00")),
                any(Date.class)
        );
        verify(shopMemberWalletMapper).deleteById(1L);

        // Verify coupon, order, and recharge transferred via column-scoped update
        verify(userCouponMapper).update(isNull(), any());
        verifyNoInteractions(orderMapper);
        verify(memberRechargeMapper).update(isNull(), any());

        // Verify audit log insert
        ArgumentCaptor<MemberMergeLog> logCaptor = ArgumentCaptor.forClass(MemberMergeLog.class);
        verify(memberMergeLogMapper).insert(logCaptor.capture());
        MemberMergeLog savedLog = logCaptor.getValue();
        assertEquals(101, savedLog.getPrimary_user_id());
        assertEquals(102, savedLog.getSecondary_user_id());
        assertEquals("13800138000", savedLog.getPhone());
        assertEquals(new BigDecimal("100.00"), savedLog.getMerged_balance());
        assertEquals("ADMIN", savedLog.getOperator());
    }

    @Test
    void testMergeUsers_MismatchedPhone_ThrowsApiException() {
        User primary = new User();
        primary.setId(101);
        primary.setPhone("13800138000");

        User secondary = new User();
        secondary.setId(102);
        secondary.setPhone("13900139000");

        lenient().when(userMapper.selectById(101)).thenReturn(primary);
        when(userMapper.selectByIdForUpdate(101)).thenReturn(primary);
        lenient().when(userMapper.selectById(102)).thenReturn(secondary);
        when(userMapper.selectByIdForUpdate(102)).thenReturn(secondary);

        ApiException ex = assertThrows(ApiException.class, () ->
                memberMergeService.mergeUsers(101, 102, "ADMIN", "测试跨手机号合并")
        );
        assertTrue(ex.getMessage().contains("禁止跨手机号合并"));
    }

    @Test
    void testMergeUsers_SameAccount_ThrowsApiException() {
        ApiException ex = assertThrows(ApiException.class, () ->
                memberMergeService.mergeUsers(101, 101, "ADMIN", "同一账号")
        );
        assertTrue(ex.getMessage().contains("无需合并"));
    }

    @Test
    void testDuplicateMembersGrouping() {
        User u1 = new User();
        u1.setId(1);
        u1.setPhone("13800138000");
        u1.setBalance(new BigDecimal("50.00"));
        u1.setPoints(10);

        User u2 = new User();
        u2.setId(2);
        u2.setPhone("13800138000");
        u2.setBalance(new BigDecimal("80.00"));
        u2.setPoints(20);

        User u3 = new User();
        u3.setId(3);
        u3.setPhone("13900139000");
        u3.setBalance(new BigDecimal("10.00"));
        u3.setPoints(5);

        when(userMapper.selectList(any())).thenReturn(Arrays.asList(u1, u2, u3));

        List<DuplicateMemberGroupDTO> duplicates = memberMergeService.getDuplicateMembers();
        assertEquals(1, duplicates.size(), "只有 13800138000 存在重复");
        DuplicateMemberGroupDTO group = duplicates.get(0);
        assertEquals("13800138000", group.getPhone());
        assertEquals(2, group.getDuplicateCount());
        assertEquals(new BigDecimal("130.00"), group.getTotalBalance());
        assertEquals(30, group.getTotalPoints());
    }

    @Test
    void testBindOrMergeOfficialPhoneNumber_BrandNewNoConflict() {
        User current = new User();
        current.setId(201);
        current.setOpenid("wx_brand_new");
        current.setBalance(BigDecimal.ZERO);

        User freshWithPhone = new User();
        freshWithPhone.setId(201);
        freshWithPhone.setOpenid("wx_brand_new");
        freshWithPhone.setPhone("13800138000");
        freshWithPhone.setBalance(BigDecimal.ZERO);

        when(userMapper.selectById(201)).thenReturn(current, freshWithPhone);
        when(userMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(userMapper.selectByIdForUpdate(201)).thenReturn(current);
        when(userMapper.update(isNull(), any())).thenReturn(1);

        User result = memberMergeService.bindOrMergeOfficialPhoneNumber(current, "13800138000");
        assertNotNull(result);
        assertEquals("13800138000", result.getPhone());
        verify(userMapper).update(isNull(), any());
        verify(userMapper, never()).updateById(any());
    }
}
