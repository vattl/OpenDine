package com.lanf.payment.facade;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import com.lanf.entity.User;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.payment.service.PaymentNinefoldService;
import com.lanf.payment.service.PaymentOnlineGuardService;
import com.lanf.payment.settlement.PaymentSettlementService;
import com.lanf.payment.support.OrderPaymentBridge;
import com.lanf.payment.support.PaymentNotifyState;
import com.lanf.payment.support.PaymentSettlementLedgerHelper;
import com.lanf.service.IOrderService;
import com.lanf.service.IUserService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentFacadeBalanceNinefoldTest {

    @Test
    void payByBalance_allowsPaymentDuringNightHoursAtOriginalPrice() {
        PaymentFacadeService service = new PaymentFacadeService();
        IOrderService orderService = mock(IOrderService.class);
        IUserService userService = mock(IUserService.class);
        UserCouponMapper couponMapper = mock(UserCouponMapper.class);
        PaymentOnlineGuardService guard = mock(PaymentOnlineGuardService.class);
        PaymentSettlementService settlement = mock(PaymentSettlementService.class);
        OrderPaymentBridge bridge = mock(OrderPaymentBridge.class);
        PaymentNinefoldService ninefold = mock(PaymentNinefoldService.class);
        PaymentSettlementLedgerHelper ledgerHelper = mock(PaymentSettlementLedgerHelper.class);

        ReflectionTestUtils.setField(service, "orderService", orderService);
        ReflectionTestUtils.setField(service, "userService", userService);
        ReflectionTestUtils.setField(service, "userCouponMapper", couponMapper);
        ReflectionTestUtils.setField(service, "paymentOnlineGuardService", guard);
        ReflectionTestUtils.setField(service, "paymentSettlementService", settlement);
        ReflectionTestUtils.setField(service, "orderPaymentBridge", bridge);
        ReflectionTestUtils.setField(service, "paymentNinefoldService", ninefold);
        ReflectionTestUtils.setField(service, "paymentNotifyState", new PaymentNotifyState());
        ReflectionTestUtils.setField(service, "paymentSettlementLedgerHelper", ledgerHelper);
        com.lanf.security.MemberAssetAccess memberAssets = mock(com.lanf.security.MemberAssetAccess.class);
        when(memberAssets.requireOwner("night_payer")).thenReturn(88);
        ReflectionTestUtils.setField(service, "memberAssets", memberAssets);
        com.lanf.service.IShopMemberWalletService shopWallet = mock(com.lanf.service.IShopMemberWalletService.class);
        when(shopWallet.isCrossShopBalanceEnabled(1)).thenReturn(true);
        when(shopWallet.deductAndClearBalance(eq(88), eq(1), any(), any(), eq("ORD-BAL-NIGHT-31"))).thenReturn(true);
        ReflectionTestUtils.setField(service, "shopMemberWalletService", shopWallet);
        ReflectionTestUtils.setField(service, "walletRefundAuthority", mock(com.lanf.service.WalletRefundAuthority.class));

        Order order = new Order();
        order.setId(31);
        order.setOrder_no("ORD-BAL-NIGHT-31");
        order.setShop_id(1);
        order.setOpenid("night_payer");
        order.setTransac_status("unsettled");
        order.setSett_amount(100d);
        order.setDiscount_amount(0d);
        order.setService_fee(0d);

        when(orderService.getOne(any(Wrapper.class))).thenReturn(order);
        when(guard.checkBalancePay(1)).thenReturn(null);
        when(bridge.fillPayableAmountContext(eq(order), any(), eq("night_payer"), any())).thenReturn(R.ok());

        // Ninefold qualifies for this order!
        when(ninefold.qualifiesForNineFold(anyInt(), eq(false), any(), anyDouble(), any())).thenReturn(true);

        // When settlement is invoked with allowNineFold=false, it settles at 100d
        when(settlement.settle(order, null, "night_payer", false)).thenReturn(R.ok().put("paidYuan", 100d));

        User payer = new User();
        payer.setId(88);
        payer.setPrincipal_balance(new BigDecimal("120.00"));
        payer.setGift_balance(BigDecimal.ZERO);
        when(userService.getUserByOpenid("night_payer")).thenReturn(payer);
        when(userService.getById(88)).thenReturn(payer);
        when(userService.subtractBalanceSplitIfEnough(88, new BigDecimal("100.00"), new BigDecimal("0.00")))
                .thenReturn(true);
        when(orderService.updateById(any(Order.class))).thenReturn(true);

        Map<String, String> params = new HashMap<>();
        params.put("orderNo", "ORD-BAL-NIGHT-31");
        params.put("openid", "night_payer");

        R res = service.payByBalance(params);

        assertEquals(0, res.get("code"), "夜间九折时段使用余额支付应当成功放行，不应报错拦截");
        assertEquals(100d, res.get("paidYuan"), "余额支付实付应按未打折原价结算");
    }
}
