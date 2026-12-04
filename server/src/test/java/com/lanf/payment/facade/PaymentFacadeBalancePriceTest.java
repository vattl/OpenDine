package com.lanf.payment.facade;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.lanf.entity.Order;
import com.lanf.entity.ShopMemberWallet;
import com.lanf.entity.User;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.payment.service.CashierCollectionIntentService;
import com.lanf.payment.service.PaymentOnlineGuardService;
import com.lanf.payment.service.WechatJsapiPaymentService;
import com.lanf.payment.settlement.PaymentSettlementService;
import com.lanf.payment.support.OrderPaymentBridge;
import com.lanf.payment.support.PaymentNotifyState;
import com.lanf.payment.support.PaymentSettlementLedgerHelper;
import com.lanf.security.MemberAssetAccess;
import com.lanf.service.DiningAdmission;
import com.lanf.service.IOrderService;
import com.lanf.service.IShopMemberWalletService;
import com.lanf.service.IUserService;
import com.lanf.service.WalletRefundAuthority;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PaymentFacadeBalancePriceTest {
    private final PaymentFacadeService service = new PaymentFacadeService();
    private final IOrderService orders = mock(IOrderService.class);
    private final IUserService users = mock(IUserService.class);
    private final UserCouponMapper coupons = mock(UserCouponMapper.class);
    private final IShopMemberWalletService wallets = mock(IShopMemberWalletService.class);
    private final PaymentSettlementLedgerHelper ledger = mock(PaymentSettlementLedgerHelper.class);
    private final WalletRefundAuthority refund = mock(WalletRefundAuthority.class);
    private final WechatJsapiPaymentService wechat = mock(WechatJsapiPaymentService.class);
    private final CashierCollectionIntentService collection = mock(CashierCollectionIntentService.class);
    private final PaymentSettlementService discounted = mock(PaymentSettlementService.class);
    private final DiningAdmission dining = mock(DiningAdmission.class);
    private final Order order = new Order();
    private final Map<String, String> request = new HashMap<>();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "balanceOriginalPriceEnabled", true);
        ReflectionTestUtils.setField(service, "paymentNotifyState", new PaymentNotifyState());
        ReflectionTestUtils.setField(service, "orderService", orders);
        ReflectionTestUtils.setField(service, "userService", users);
        ReflectionTestUtils.setField(service, "diningAdmission", dining);
        ReflectionTestUtils.setField(service, "userCouponMapper", coupons);
        ReflectionTestUtils.setField(service, "shopMemberWalletService", wallets);
        ReflectionTestUtils.setField(service, "paymentSettlementLedgerHelper", ledger);
        ReflectionTestUtils.setField(service, "walletRefundAuthority", refund);
        ReflectionTestUtils.setField(service, "wechatJsapiPaymentService", wechat);
        ReflectionTestUtils.setField(service, "collectionIntentService", collection);
        ReflectionTestUtils.setField(service, "paymentSettlementService", discounted);
        ReflectionTestUtils.setField(service, "paymentOnlineGuardService", mock(PaymentOnlineGuardService.class));
        ReflectionTestUtils.setField(service, "orderPaymentBridge", mock(OrderPaymentBridge.class));
        MemberAssetAccess owner = mock(MemberAssetAccess.class);
        ReflectionTestUtils.setField(service, "memberAssets", owner);
        when(owner.requireOwner("payer")).thenReturn(9);
        User payer = new User();
        payer.setId(9);
        payer.setPrincipal_balance(new BigDecimal("10.30"));
        when(users.getById(9)).thenReturn(payer);
        when(wallets.isCrossShopBalanceEnabled(7)).thenReturn(true);
        when(users.subtractBalanceSplitIfEnough(9, new BigDecimal("10.30"), new BigDecimal("0.00"))).thenAnswer(call -> {
            assertEquals(1.03d, order.getDiscount_amount());
            assertEquals("unsettled", order.getTransac_status());
            return true;
        });
        when(wallets.deductAndClearBalance(anyInt(), anyInt(), any(), any(), anyString())).thenReturn(true);
        when(ledger.recordAuthoritativePayment(eq(order), isNull(), isNull(), anyString()))
                .thenReturn(Collections.emptyList());
        when(orders.updateById(order)).thenReturn(true);
        order.setId(21);
        order.setShop_id(7);
        order.setOrder_no("ORD-PRICE");
        order.setOpenid("payer");
        order.setTransac_status("unsettled");
        order.setSett_amount(10.10d);
        order.setService_fee(0.20d);
        order.setDiscount_amount(1.03d);
        when(orders.getOne(any(Wrapper.class))).thenReturn(order);
        when(orders.count(any(Wrapper.class))).thenAnswer(call -> {
            Wrapper<?> query = call.getArgument(0);
            return query.getSqlSegment().contains("physical_openid") ? 1 : 0;
        });
        when(wechat.prepareForBalancePayment(order)).thenReturn(order);
        request.put("orderNo", "ORD-PRICE");
        request.put("openid", "payer");
        request.put("expectedBalanceFen", "1030");
    }

    @Test
    void paysAcknowledgedOriginalPriceAndCommitsDiscountOnlyWithWallet() {
        assertEquals(1030, service.balanceQuoteFen(order, "payer"));
        assertEquals(10.30d, service.payByBalance(request, 7).get("paidYuan"));
        assertEquals(0d, order.getDiscount_amount());
        assertEquals("BAL_ORD-PRICE", order.getTransaction_id());
        verify(wechat).prepareForBalancePayment(order);
        verify(discounted, never()).settle(any(), any(), anyString(), anyBoolean());
        verify(refund).sealPayments(order, Collections.emptyList());
    }

    @Test
    void staleAndMissingConfirmationsDoNotDebitOrChangeDiscount() {
        request.put("expectedBalanceFen", "927");
        assertEquals(40937, service.payByBalance(request, 7).get("code"));
        request.remove("expectedBalanceFen");
        assertEquals(40937, service.payByBalance(request, 7).get("code"));
        assertUnchanged();
        verifyNoInteractions(wechat, collection);
    }

    @Test
    void wrongShopWrongPayerAndBoundCouponDoNotDebit() {
        assertEquals(404, service.payByBalance(request, 8).get("code"));
        request.put("openid", "other");
        assertEquals(404, service.payByBalance(request, 7).get("code"));
        assertEquals(0, service.balanceQuoteFen(order, "other"));
        request.put("openid", "payer");
        when(coupons.selectCount(any())).thenReturn(1);
        assertEquals(500, service.payByBalance(request, 7).get("code"));
        assertUnchanged();
    }

    @Test
    void unknownProviderOrOpenCashierCollectionBlocksWallet() {
        when(collection.hasCollectionBlockingBalance(7, "ORD-PRICE")).thenReturn(true, false);
        assertEquals(40931, service.payByBalance(request, 7).get("code"));
        verifyNoInteractions(wechat);
        when(wechat.prepareForBalancePayment(order)).thenThrow(new IllegalStateException("unknown"));
        assertEquals(40931, service.payByBalance(request, 7).get("code"));
        assertUnchanged();
    }

    @Test
    void cashierPlaceholderRequiresAdmissionToTheCurrentDiningSession() {
        order.setOpenid("cashier_system");
        order.setOrder_channel("cashier");
        order.setDineInOrTakeOut("堂食");
        assertEquals(0, service.balanceQuoteFen(order, "payer"));
        assertEquals(404, service.payByBalance(request, 7).get("code"));
        assertUnchanged();
        when(dining.admitted(21, "payer")).thenReturn(true);
        assertEquals(1030, service.balanceQuoteFen(order, "payer"));
    }

    @Test
    void fractionalFenAndInsufficientFundsDoNotChangeDiscount() {
        order.setService_fee(0.201d);
        assertEquals(0, service.balanceQuoteFen(order, "payer"));
        assertEquals(500, service.payByBalance(request, 7).get("code"));
        order.setService_fee(0.20d);
        users.getById(9).setPrincipal_balance(new BigDecimal("10.29"));
        assertEquals(500, service.payByBalance(request, 7).get("code"));
        assertUnchanged();
    }

    @Test
    void usesLocalBucketsEvenWhenOtherStoresHoldGlobalGiftBalance() {
        when(wallets.isCrossShopBalanceEnabled(7)).thenReturn(false);
        when(wallets.getOne(any(Wrapper.class))).thenReturn(ShopMemberWallet.builder()
                .principal_balance(new BigDecimal("10.30")).gift_balance(BigDecimal.ZERO).build());
        users.getById(9).setGift_balance(new BigDecimal("25.00"));
        assertEquals(10.30d, service.payByBalance(request, 7).get("paidYuan"));
        verify(wallets).deductAndClearBalance(eq(9), eq(7), eq(new BigDecimal("10.30")), eq(new BigDecimal("0.00")), anyString());
    }

    @Test
    void aFailedLocalWalletDebitCannotAdvanceOrderOrWritableLedger() {
        when(wallets.deductAndClearBalance(anyInt(), anyInt(), any(), any(), anyString()))
                .thenReturn(false);
        org.junit.jupiter.api.Assertions.assertThrows(com.lanf.common.ApiException.class,
                () -> service.payByBalance(request, 7));
        assertEquals(1.03d, order.getDiscount_amount());
        assertEquals("unsettled", order.getTransac_status());
        verify(orders, never()).updateById(any(Order.class));
        verifyNoInteractions(ledger);
    }

    private void assertUnchanged() {
        assertEquals(1.03d, order.getDiscount_amount());
        assertEquals("unsettled", order.getTransac_status());
        verify(users, never()).subtractBalanceSplitIfEnough(anyInt(), any(), any());
        verify(orders, never()).updateById(any(Order.class));
        verifyNoInteractions(ledger, refund);
    }
}
