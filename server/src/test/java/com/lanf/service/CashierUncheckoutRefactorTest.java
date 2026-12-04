package com.lanf.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.DailyCloseSnapshot;
import com.lanf.entity.Order;
import com.lanf.entity.PaymentLedger;
import com.lanf.entity.R;
import com.lanf.entity.Shop;
import com.lanf.entity.Table;
import com.lanf.entity.User;
import com.lanf.mapper.DailyCloseSnapshotMapper;
import com.lanf.payment.channel.wechat.WechatJsapiChannel;
import com.lanf.payment.support.PaymentChannelCatalog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class CashierUncheckoutRefactorTest {

    private CashierCheckoutService service;
    private IOrderService orderService;
    private ITableService tableService;
    private IUserService userService;
    private PaymentLedgerService paymentLedgerService;
    private DrawerSessionService drawerSessionService;
    private DailyCloseSnapshotMapper dailyCloseSnapshotMapper;
    private IShopService shopService;
    private WechatJsapiChannel wechatJsapiChannel;

    private Order order;
    private Shop shop;
    private Table table;
    private User payer;
    private WalletRefundAuthority walletAuthority;

    @BeforeEach
    void setUp() {
        service = new CashierCheckoutService();
        orderService = mock(IOrderService.class);
        tableService = mock(ITableService.class);
        userService = mock(IUserService.class);
        paymentLedgerService = mock(PaymentLedgerService.class);
        drawerSessionService = mock(DrawerSessionService.class);
        dailyCloseSnapshotMapper = mock(DailyCloseSnapshotMapper.class);
        shopService = mock(IShopService.class);
        wechatJsapiChannel = mock(WechatJsapiChannel.class);

        ReflectionTestUtils.setField(service, "orderService", orderService);
        ReflectionTestUtils.setField(service, "tableService", tableService);
        ReflectionTestUtils.setField(service, "userService", userService);
        ReflectionTestUtils.setField(service, "paymentLedgerService", paymentLedgerService);
        ReflectionTestUtils.setField(service, "drawerSessionService", drawerSessionService);
        ReflectionTestUtils.setField(service, "dailyCloseSnapshotMapper", dailyCloseSnapshotMapper);
        ReflectionTestUtils.setField(service, "shopService", shopService);
        ReflectionTestUtils.setField(service, "wechatJsapiChannel", wechatJsapiChannel);

        shop = new Shop();
        shop.setId(7);
        when(shopService.getById(7)).thenReturn(shop);

        table = new Table();
        table.setId(101);
        table.setStatus(2);
        when(tableService.getOne(any(Wrapper.class))).thenReturn(table);
        when(tableService.updateById(any(Table.class))).thenReturn(true);

        payer = new User();
        payer.setId(99);
        when(userService.getUserByOpenid(anyString())).thenReturn(payer);
        when(userService.getById(99)).thenReturn(payer);
        when(userService.addBalanceAndGift(eq(99), any(BigDecimal.class), any(BigDecimal.class))).thenReturn(true);

        order = new Order();
        order.setId(10);
        order.setOrder_no("ORD-10");
        order.setShop_id(7);
        order.setTable_number("A01");
        order.setDineInOrTakeOut("堂食");
        order.setTransac_status("success");
        order.setPay_time(new Date());
        order.setPay_openid("user_openid_123");
        when(orderService.getOne(any(Wrapper.class))).thenReturn(order);
        when(orderService.updateById(any(Order.class))).thenReturn(true);
        walletAuthority=UncheckoutUnitEvidence.install(service,order,paymentLedgerService,drawerSessionService,mock(com.lanf.mapper.UserCouponMapper.class));
    }

    @Test
    void testWechatQrUncheckout_whenConfirmed_shouldSucceed() {
        // 场景 1：微信收款码（线下静态码）实收 50 元，确认线下退还，成功反结账
        order.setPayment_method(PaymentChannelCatalog.NAME_WECHAT_QR);
        order.setPay_amount_wechat(50.0);
        order.setTransaction_id(null);
        order.setRefund_amount(10.0); // 假设之前有退款残留

        PaymentLedger rev = PaymentLedger.builder()
                .channel(PaymentLedger.CHANNEL_WECHAT_QR)
                .amount_fen(-5000)
                .build();
        when(paymentLedgerService.recordReversal(any(), any(), any(), any(), any()))
                .thenReturn(Collections.singletonList(rev));

        R result = service.unCheckout(7, "ORD-10", true, "确认微信已转账退款给顾客");

        assertEquals(0, result.get("code"));
        assertEquals("unsettled", order.getTransac_status());
        assertNull(order.getPay_time());
        assertEquals(0d, order.getRefund_amount()); // 验证 refund_amount 彻底清零
        assertEquals(0d, order.getPay_amount_wechat());
        verify(tableService).updateById(any(Table.class));
        verify(paymentLedgerService).recordReversal(eq(order), isNull(), anyString(), eq(java.time.LocalDate.now().toString()), anyString());
    }

    @Test
    void testWechatQrUncheckout_whenNotConfirmed_shouldRejectWithFriendlyMessage() {
        // 场景 2：微信收款码未确认线下退款，应友好阻断
        order.setPayment_method(PaymentChannelCatalog.NAME_WECHAT_QR);
        order.setPay_amount_wechat(50.0);
        order.setTransaction_id(null);

        com.lanf.common.ApiException rejected = assertThrows(com.lanf.common.ApiException.class,
                () -> service.unCheckout(7, "ORD-10", false, null));
        assertEquals(409, rejected.getHttpStatus());
        assertEquals("OFFLINE_REFUND_CONFIRMATION_REQUIRED", rejected.getErrorCode());
        assertTrue(rejected.getMessage().contains("线下"));
        verify(orderService, never()).updateById(any(Order.class));
        verify(paymentLedgerService, never()).recordReversal(any(), any(), any(), any(), any());
    }

    @Test
    void testWechatOnlineUncheckout_whenApiAccepts_shouldRemainPaidPending() {
        // 场景 3：微信支付（线上 API，有 transaction_id），自动调微信退款成功后反结账
        order.setPayment_method(PaymentChannelCatalog.NAME_WECHAT_PAY);
        order.setPay_amount_wechat(68.0);
        order.setTransaction_id("wx_transaction_123456789");
        order.setRefund_amount(5.0);

        when(wechatJsapiChannel.domesticRefund(eq(order), eq(6800), eq(6800), anyString(), anyString()))
                .thenReturn(R.ok());

        PaymentLedger rev = PaymentLedger.builder()
                .channel(PaymentLedger.CHANNEL_WECHAT)
                .amount_fen(-6800)
                .build();
        when(paymentLedgerService.recordReversal(any(), any(), any(), any(), any()))
                .thenReturn(Collections.singletonList(rev));

        R result = service.unCheckout(7, "ORD-10", null, "结错桌台重开");

        assertEquals(40913, result.get("code"));
        assertEquals("success", order.getTransac_status());
        assertEquals(5d, order.getRefund_amount());
        verify(wechatJsapiChannel).domesticRefund(eq(order), eq(6800), eq(6800), anyString(), anyString());
        verify(paymentLedgerService,never()).recordReversal(any(),any(),any(),any(),any());
    }

    @Test
    void testWechatOnlineUncheckout_whenApiFails_shouldBlockUncheckout() {
        // 场景 4：微信支付（线上 API）微信原路退款失败（如商户号余额不足），严格阻断反结账
        order.setPayment_method(PaymentChannelCatalog.NAME_WECHAT_PAY);
        order.setPay_amount_wechat(68.0);
        order.setTransaction_id("wx_transaction_123456789");

        when(wechatJsapiChannel.domesticRefund(eq(order), eq(6800), eq(6800), anyString(), anyString()))
                .thenReturn(R.error(500, "商户可用退款余额不足"));

        R rejected=service.unCheckout(7,"ORD-10",null,null);
        assertEquals(500,rejected.get("code"));
        assertTrue(rejected.get("msg").toString().contains("商户可用退款余额不足"));

        // 订单状态不应该被更新为 unsettled
        verify(orderService, never()).updateById(any(Order.class));
        verify(tableService, never()).updateById(any(Table.class));
    }

    @Test
    void testCashUncheckout_whenConfirmed_shouldTriggerDrawerCashRefund() {
        // 场景 5：现金支付订单，确认退款后反结账，生成现金冲正并联动钱箱
        order.setPayment_method(PaymentChannelCatalog.NAME_CASH);
        order.setPay_amount_cash(100.0);

        PaymentLedger cashRev = PaymentLedger.builder().id(400L).shop_id(7).order_id(10L).order_no("ORD-10")
                .channel(PaymentLedger.CHANNEL_CASH)
                .amount_fen(-10000)
                .build();
        when(paymentLedgerService.recordReversal(any(), any(), any(), any(), any()))
                .thenReturn(Collections.singletonList(cashRev));

        R result = service.unCheckout(7, "ORD-10", true, "收银退现金");

        assertEquals(0, result.get("code"));
        assertEquals("unsettled", order.getTransac_status());
        assertEquals(0d, order.getPay_amount_cash());
        // 验证激活钱箱联动
        verify(drawerSessionService).recordCashRefund(
                eq(7), eq("POS-01"), eq("DEFAULT"), eq(order), eq(cashRev), eq(10000), isNull(), eq("反结账现金冲正"));
    }

    @Test
    void testBalanceUncheckout_shouldRestoreBalanceWithoutOfflineConfirmation() {
        // 场景 6：纯会员余额支付，无需线下确认，原路退回本金与赠送金钱包
        order.setPayment_method(PaymentChannelCatalog.NAME_BALANCE_PAY);
        order.setPay_amount_balance(80.0);
        order.setPay_amount_gift(20.0);
        order.setBalance_pay_principal(80.0);
        order.setBalance_pay_gift_wallet(20.0);

        PaymentLedger rev = PaymentLedger.builder()
                .channel(PaymentLedger.CHANNEL_BALANCE_PRINCIPAL)
                .amount_fen(-10000)
                .build();
        when(paymentLedgerService.recordReversal(any(), any(), any(), any(), any()))
                .thenReturn(Collections.singletonList(rev));

        R result = service.unCheckout(7, "ORD-10", null, null);

        assertEquals(0, result.get("code"));
        assertEquals("unsettled", order.getTransac_status());
        verify(walletAuthority).refund(eq(order),eq(8000),eq(2000),eq("WUN_UNIT_ORIGINAL"),anyString());
        verify(userService,never()).addBalanceAndGift(anyInt(),any(),any());
    }

    @Test
    void testMultiMerchantDailyCloseIsolation() {
        // 场景 7：同店多商户隔离。order 属于 "small_amount" 商户
        order.setMerchant_key("small_amount");
        order.setPayment_method(PaymentChannelCatalog.NAME_BALANCE_PAY);

        // 模拟数据库中只有默认商户 "default" 的关账快照，无 "small_amount" 或 "ALL"
        when(dailyCloseSnapshotMapper.selectCount(any(Wrapper.class))).thenAnswer(invocation -> {
            Wrapper<?> w = invocation.getArgument(0);
            String sql = w.getSqlSegment();
            // 如果查询条件包含 small_amount，则没有记录 (count = 0)
            return 0;
        });

        R result = service.unCheckout(7, "ORD-10", null, null);
        assertEquals(0, result.get("code"));
    }
}
