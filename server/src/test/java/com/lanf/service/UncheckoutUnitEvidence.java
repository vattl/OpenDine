package com.lanf.service;
import com.lanf.entity.*;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.payment.service.PaymentRefundLedger;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
/** Explicit unit-only dependency facts; real MySQL/AOP certification is in Joint* native classes. */
final class UncheckoutUnitEvidence {
 static WalletRefundAuthority install(CashierCheckoutService service,Order order,PaymentLedgerService ledgers,DrawerSessionService drawer,UserCouponMapper coupons){
  ReflectionTestUtils.setField(service,"userCouponMapper",coupons);
  WalletRefundAuthority wallet=mock(WalletRefundAuthority.class);ReflectionTestUtils.setField(service,"walletRefundAuthority",wallet);
  when(wallet.remaining(any())).thenAnswer(i->new int[]{fen(order.getBalance_pay_principal()),fen(order.getBalance_pay_gift_wallet())});when(wallet.requestKey(any(),anyString(),anyInt())).thenReturn("WUN_UNIT_ORIGINAL");
  when(ledgers.listByOrder(anyInt(),anyString())).thenAnswer(i->{List<PaymentLedger> facts=new ArrayList<>();add(facts,order,PaymentLedger.CHANNEL_CASH,fen(order.getPay_amount_cash()));String wx=order.getTransaction_id();boolean online=wx!=null&&!wx.startsWith("OFFLINE_")&&!wx.startsWith("CASHIER_")&&!wx.startsWith("BAL_");add(facts,order,online?PaymentLedger.CHANNEL_WECHAT:PaymentLedger.CHANNEL_WECHAT_QR,fen(order.getPay_amount_wechat()));add(facts,order,PaymentLedger.CHANNEL_BALANCE_PRINCIPAL,fen(order.getBalance_pay_principal()));add(facts,order,PaymentLedger.CHANNEL_GIFT,fen(order.getBalance_pay_gift_wallet()));return facts;});
  PaymentRefundLedger provider=mock(PaymentRefundLedger.class);ReflectionTestUtils.setField(service,"paymentRefundLedger",provider);when(provider.verifiedRemainingForUncheckout(anyInt(),anyString(),anyString())).thenAnswer(i->fen(order.getPay_amount_wechat()));
  DrawerSession session=DrawerSession.builder().id(300L).shop_id(order.getShop_id()).terminal_id("POS-01").drawer_code("DEFAULT").state(DrawerSession.STATE_OPEN).build();when(drawer.getActiveSession(anyInt(),isNull(),isNull())).thenReturn(session);when(drawer.list(any())).thenReturn(Collections.singletonList(session));
  AtomicReference<CashMovement> movement=new AtomicReference<>();when(drawer.recordCashRefund(anyInt(),anyString(),anyString(),any(),any(),anyInt(),isNull(),anyString())).thenAnswer(i->{Order o=i.getArgument(3);PaymentLedger row=i.getArgument(4);CashMovement m=CashMovement.builder().id(600L).shop_id(o.getShop_id()).drawer_session_id(session.getId()).order_id(o.getId().longValue()).order_no(o.getOrder_no()).payment_ledger_id(row.getId()).amount_fen(-((Integer)i.getArgument(5))).movement_type(CashMovement.TYPE_CASH_REFUND).build();movement.set(m);return m;});when(drawer.listMovements(300L)).thenAnswer(i->movement.get()==null?Collections.emptyList():Collections.singletonList(movement.get()));
  when(ledgers.recordReversal(any(),any(),any(),any(),any())).thenReturn(Collections.emptyList());return wallet;
 }
 static void add(List<PaymentLedger> rows,Order o,String channel,int amount){if(amount<=0)return;rows.add(PaymentLedger.builder().id(100L+rows.size()).shop_id(o.getShop_id()).order_id(o.getId().longValue()).order_no(o.getOrder_no()).channel(channel).entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).status(PaymentLedger.STATUS_SUCCEEDED).source(PaymentLedger.SOURCE_NATIVE).trust_level(PaymentLedger.TRUST_HIGH).amount_fen(amount).provider_transaction_id(o.getTransaction_id()).build());}
 static int fen(Double x){return x==null?0:(int)Math.round(x*100);}
}
