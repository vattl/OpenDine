package com.lanf.payment.service;
import com.lanf.entity.*;
import com.lanf.service.*;
import org.junit.jupiter.api.*;
import java.util.concurrent.Callable;
import static org.junit.jupiter.api.Assertions.*;
public class ProviderUncheckoutPersistenceMySqlTest extends ProviderRefundProtocolMySqlTest {
 CashierCheckoutService cashier,entry;ProviderUncheckoutFixture fixture;
 @BeforeEach void cash(TestInfo info){if(info.getTestMethod().get().getDeclaringClass()!=ProviderUncheckoutPersistenceMySqlTest.class)return;db.update("DELETE FROM t_payment_ledger WHERE id<>11");db.update("UPDATE t_order SET pay_amount_wechat=0,pay_amount_balance=0,pay_amount_gift=0,pay_amount_cash=3,balance_pay_principal=0,balance_pay_gift_wallet=0,sett_amount=3 WHERE id=1");cashier=new CashierCheckoutService();field(cashier,"orderService",orders);field(cashier,"paymentLedgerService",money);field(cashier,"wechatJsapiChannel",channel);fixture=ProviderUncheckoutFixture.install(cashier);entry=proxy(cashier);}
 void blocked(Callable<R> call) throws Exception {boolean failed;try{failed=!Integer.valueOf(0).equals(call.call().get("code"));}catch(RuntimeException expected){failed=true;}assertTrue(failed,"uncheckout must not report financial completion with missing or unpersisted authority");assertEquals(1,count("t_payment_ledger"));assertEquals("success",orders.getById(1).getTransac_status());assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_cash_movement",Integer.class));remote.verify();}
 @Test void missingLedgerAuthorityCannotClearPaidOrder() throws Exception {field(cashier,"paymentLedgerService",null);blocked(()->entry.unCheckout(7,"ORD-1",true,"test"));}
 @Test void missingCashAuthorityCannotReverseMoney() throws Exception {field(cashier,"drawerSessionService",null);blocked(()->entry.unCheckout(7,"ORD-1",true,"test"));}
 @Test void rowZeroCashWriteRollsBackOrderAndReversal() throws Exception {fixture.zeroCashInsert=true;blocked(()->entry.unCheckout(7,"ORD-1",true,"test"));}
 @Test void rowZeroCouponReleaseRollsBackAllLocalFunds() throws Exception {ProviderUncheckoutFixture.seedCoupon();fixture.zeroCouponUpdate=true;blocked(()->entry.unCheckout(7,"ORD-1",true,"test"));assertEquals(1,db.queryForObject("SELECT status FROM t_user_coupon",Integer.class));}
 @Test void validCashAndCouponReleasePersistExactlyOnce(){ProviderUncheckoutFixture.seedCoupon();assertEquals(0,entry.unCheckout(7,"ORD-1",true,"test").get("code"));assertEquals("unsettled",orders.getById(1).getTransac_status());assertEquals(2,count("t_payment_ledger"));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_cash_movement WHERE movement_type='CASH_REFUND' AND amount_fen=-300 AND drawer_session_id=1 AND order_no='ORD-1'",Integer.class));assertEquals(0,db.queryForObject("SELECT status FROM t_user_coupon",Integer.class));assertNull(db.queryForObject("SELECT order_no FROM t_user_coupon",String.class),"coupon release must persist NULL binding, not rely on ignored-null entity fields");assertNull(db.queryForObject("SELECT use_time FROM t_user_coupon",java.util.Date.class));assertEquals(0,entry.unCheckout(7,"ORD-1",true,"again").get("code"));assertEquals(2,count("t_payment_ledger"));}
}
