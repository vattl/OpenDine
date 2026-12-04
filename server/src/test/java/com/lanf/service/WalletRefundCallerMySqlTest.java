package com.lanf.service;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
public class WalletRefundCallerMySqlTest {
    WalletRefundConservationMySqlTest fixture;
    CashierCheckoutService checkout;
    IUserService userService;
    IOrderService orders;
    @BeforeAll static void start() throws Exception {
        WalletRefundConservationMySqlTest.start();
    }
    @AfterAll static void stop(){
        WalletRefundConservationMySqlTest.stop();
    }
    @BeforeEach void setup() throws Exception {
        fixture=new WalletRefundConservationMySqlTest();
        fixture.schema();
        checkout=new CashierCheckoutService();
        orders=mock(IOrderService.class);
        userService=mock(IUserService.class);
        ReflectionTestUtils.setField(checkout,"orderService",orders);
        ReflectionTestUtils.setField(checkout,"userService",userService);
        ReflectionTestUtils.setField(checkout,"walletRefundAuthority",WalletRefundConservationMySqlTest.authority);
        ReflectionTestUtils.setField(checkout,"paymentLedgerService",WalletRefundConservationMySqlTest.ledger);
        // The production coupon authority is now mandatory, even when this wallet-only fixture has no coupons.
        WalletRefundConservationMySqlTest.db.execute("CREATE TABLE IF NOT EXISTS t_user_coupon(id BIGINT AUTO_INCREMENT PRIMARY KEY,user_openid VARCHAR(128),coupon_id BIGINT,get_time DATETIME,use_time DATETIME,order_no VARCHAR(64),status INT,expire_time DATETIME) ENGINE=InnoDB");
        if(WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='t_user_coupon' AND column_name='source_user_id'",Integer.class)==0) {
            try(java.sql.Connection connection=WalletRefundConservationMySqlTest.ds.getConnection()) {
                org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection,new org.springframework.core.io.ClassPathResource("db/migration/V082__coupon_issuance_original_provenance.sql"));
            }
        }
        WalletRefundConservationMySqlTest.db.update("DELETE FROM t_user_coupon");
        Object handler=java.lang.reflect.Proxy.getInvocationHandler(WalletRefundConservationMySqlTest.users);
        org.mybatis.spring.SqlSessionTemplate sql=(org.mybatis.spring.SqlSessionTemplate)ReflectionTestUtils.getField(handler,"sqlSession");
        if(!sql.getConfiguration().hasMapper(com.lanf.mapper.UserCouponMapper.class))sql.getConfiguration().addMapper(com.lanf.mapper.UserCouponMapper.class);
        ReflectionTestUtils.setField(checkout,"userCouponMapper",sql.getMapper(com.lanf.mapper.UserCouponMapper.class));
        when(orders.getOne(any(Wrapper.class))).thenAnswer(i->current());
        when(orders.updateById(any(Order.class))).thenAnswer(i->{
            Order o=i.getArgument(0);
            return WalletRefundConservationMySqlTest.db.update("UPDATE t_order SET transac_status=?,refund_amount=?,balance_pay_principal=?,balance_pay_gift_wallet=? WHERE id=?",o.getTransac_status(),o.getRefund_amount(),o.getBalance_pay_principal(),o.getBalance_pay_gift_wallet(),o.getId())==1;
        }
        );
    }
    Order current(){
        Map<String,Object>r=WalletRefundConservationMySqlTest.db.queryForMap("SELECT * FROM t_order WHERE id=1");
        Order o=fixture.order();
        o.setTransac_status((String)r.get("transac_status"));
        o.setRefund_amount(((BigDecimal)r.get("refund_amount")).doubleValue());
        o.setBalance_pay_principal(((BigDecimal)r.get("balance_pay_principal")).doubleValue());
        o.setBalance_pay_gift_wallet(((BigDecimal)r.get("balance_pay_gift_wallet")).doubleValue());
        o.setPay_amount_balance(o.getBalance_pay_principal());
        o.setPay_amount_gift(o.getBalance_pay_gift_wallet());
        return o;
    }
    R refund(double amount,String key){
        Map<String,Object>p=new HashMap<>();
        p.put("refundAmount",amount);
        p.put("request_id",key);
        return WalletRefundConservationMySqlTest.tx.execute(s->{
            fixture.lock();
            return checkout.refundWalletComponent("same-order",p,3);
        }
        );
    }
    @Test void actualUncheckoutResettleRefundUsesDistinctPersistentGenerations(){
        fixture.settle();
        String old=WalletRefundConservationMySqlTest.db.queryForObject("SELECT wallet_debit_generation FROM t_order",String.class);
        R un=WalletRefundConservationMySqlTest.tx.execute(s->checkout.unCheckout(3,"same-order",true,"synthetic"));
        assertEquals(0,un.get("code"));
        fixture.sums(12000,3000);
        fixture.settle();
        assertNotEquals(old,WalletRefundConservationMySqlTest.db.queryForObject("SELECT wallet_debit_generation FROM t_order",String.class));
        assertEquals(0,refund(100,"new-full").get("code"));
        fixture.sums(12000,3000);
        verify(userService,never()).addBalanceAndGift(anyInt(),any(),any());
    }
    @Test void actualPartialRefundReplayBeforeRemainingCapAndFullRemainder(){
        fixture.settle();
        assertEquals(0,refund(70,"large-partial").get("code"));
        assertEquals(true,refund(70,"large-partial").get("alreadyRefunded"));
        assertEquals(30d,refund(30,"remainder").get("refund_amount"));
        fixture.sums(12000,3000);
        assertEquals(true,refund(70,"large-partial").get("alreadyRefunded"));
        verify(userService,never()).addBalanceAndGift(anyInt(),any(),any());
    }
    @Test void actualLegacyUncheckoutRefusesBeforeOrderMutation(){
        WalletRefundConservationMySqlTest.db.update("UPDATE t_order SET transac_status='success',balance_pay_principal=80,balance_pay_gift_wallet=20 WHERE id=1");
        assertThrows(RuntimeException.class,()->WalletRefundConservationMySqlTest.tx.execute(s->checkout.unCheckout(3,"same-order",true,"legacy")));
        fixture.sums(12000,3000);
        assertEquals("success",WalletRefundConservationMySqlTest.db.queryForObject("SELECT transac_status FROM t_order",String.class));
        verify(orders,never()).updateById(any(Order.class));
    }
    @Test void restartNewAuthorityInstanceReplaysPersistedRefundReceipt(){
        fixture.settle();
        assertTrue(fixture.refund(3200,800,"restart"));
        WalletRefundAuthority copy=new WalletRefundAuthority();
        ReflectionTestUtils.setField(copy,"jdbcTemplate",WalletRefundConservationMySqlTest.db);
        ReflectionTestUtils.setField(copy,"assetCoordinator",WalletRefundConservationMySqlTest.coordinator);
        ReflectionTestUtils.setField(copy,"userMapper",WalletRefundConservationMySqlTest.users);
        ReflectionTestUtils.setField(copy,"walletMapper",WalletRefundConservationMySqlTest.wallets);
        ReflectionTestUtils.setField(copy,"paymentLedgerService",WalletRefundConservationMySqlTest.ledger);
        assertFalse((boolean)WalletRefundConservationMySqlTest.tx.execute(s->{
            fixture.lock();
            return copy.refund(fixture.order(),3200,800,"restart","2026-11-16");
        }
        ));
        fixture.sums(7200,1800);
    }
    @Test void coordinatorMergeLockRacesRefundWithoutLostAssets() throws Exception {
        fixture.settle();
        ExecutorService es=Executors.newFixedThreadPool(2);
        CountDownLatch start=new CountDownLatch(1);
        try{
            Future<?> merge=es.submit(()->{
                try{
                    start.await();
                }
                catch(InterruptedException e){
                    throw new RuntimeException(e);
                }
                return WalletRefundConservationMySqlTest.coordinator.executeInTransactionWithRetry(a->{
                    WalletRefundConservationMySqlTest.coordinator.lockMergePair(WalletRefundConservationMySqlTest.users,2,1);
                    WalletRefundConservationMySqlTest.wallets.selectWalletsByPairForUpdate(1,2);
                    WalletRefundConservationMySqlTest.db.update("UPDATE t_user p JOIN t_user s ON s.id=1 SET p.principal_balance=p.principal_balance+s.principal_balance,p.gift_balance=p.gift_balance+s.gift_balance,p.balance=p.balance+s.balance WHERE p.id=2");
                    WalletRefundConservationMySqlTest.db.update("UPDATE t_user SET principal_balance=0,gift_balance=0,balance=0,merged_into_user_id=2 WHERE id=1");
                    WalletRefundConservationMySqlTest.db.update("UPDATE t_shop_member_wallet SET user_id=2 WHERE user_id=1");
                    return null;
                }
                );
            }
            );
            Future<Boolean> refund=es.submit(()->{
                start.await();
                return WalletRefundConservationMySqlTest.coordinator.executeInTransactionWithRetry(a->{
                    fixture.lock();
                    return WalletRefundConservationMySqlTest.authority.refund(fixture.order(),8000,2000,"merge-race","2026-11-16");
                }
                );
            }
            );
            start.countDown();
            merge.get(20,TimeUnit.SECONDS);
            assertTrue(refund.get(20,TimeUnit.SECONDS));
            assertEquals(new BigDecimal("150.00"),WalletRefundConservationMySqlTest.db.queryForObject("SELECT balance FROM t_user WHERE id=2",BigDecimal.class));
            assertEquals(new BigDecimal("0.00"),WalletRefundConservationMySqlTest.db.queryForObject("SELECT balance FROM t_user WHERE id=1",BigDecimal.class));
            assertEquals(new BigDecimal("150.00"),WalletRefundConservationMySqlTest.db.queryForObject("SELECT SUM(principal_balance+gift_balance) FROM t_shop_member_wallet WHERE user_id=2",BigDecimal.class));
            assertEquals("original-private",WalletRefundConservationMySqlTest.db.queryForObject("SELECT openid FROM t_order",String.class));
        }
        finally{
            es.shutdownNow();
        }
    }
    @Test void paymentLedgerFailureAfterAllCreditsRollsBackEveryAsset() {
        fixture.settle();
        WalletRefundConservationMySqlTest.db.execute("CREATE TRIGGER wi125_ledger_failure BEFORE INSERT ON t_payment_ledger FOR EACH ROW BEGIN IF NEW.entry_type='REFUND' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic ledger failure'; END IF; END");
        try {
            assertThrows(RuntimeException.class, () -> WalletRefundConservationMySqlTest.tx.execute(a -> {
                fixture.lock();
                return WalletRefundConservationMySqlTest.authority.refund(fixture.order(),8000,2000,"ledger-failure","2026-11-16");
            }));
        } finally { WalletRefundConservationMySqlTest.db.execute("DROP TRIGGER wi125_ledger_failure"); }
        fixture.sums(4000,1000);
        assertEquals(0,WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_wallet_refund",Integer.class));
        assertEquals(0,WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_wallet_refund_source",Integer.class));
        assertEquals(2,WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_payment_ledger",Integer.class));
        assertEquals(new BigDecimal("100.00"),WalletRefundConservationMySqlTest.db.queryForObject("SELECT SUM(total_amount) FROM t_member_cross_shop_clearing",BigDecimal.class));
    }
    @Test void debitLineagePersistenceFailureRollsBackOriginalUserShopAndClearing() {
        WalletRefundConservationMySqlTest.db.execute("CREATE TRIGGER wi125_debit_failure BEFORE INSERT ON t_wallet_debit_source FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic debit lineage failure'");
        try { assertThrows(RuntimeException.class,fixture::settle); }
        finally { WalletRefundConservationMySqlTest.db.execute("DROP TRIGGER wi125_debit_failure"); }
        fixture.sums(12000,3000);
        assertEquals(0,WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_wallet_debit",Integer.class));
        assertEquals(0,WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_payment_ledger",Integer.class));
        assertEquals(0,WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_member_cross_shop_clearing",Integer.class));
        assertNull(WalletRefundConservationMySqlTest.db.queryForObject("SELECT wallet_debit_generation FROM t_order",String.class));
    }

}
