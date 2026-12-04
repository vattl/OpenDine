package com.lanf.service;
import com.lanf.entity.R;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
/** Exact current sender type/key contract through real SQL wallet/payment/clearing authority. */
public class WalletRefundWireReplayMySqlTest {
    WalletRefundCallerMySqlTest harness;
    @BeforeAll static void start() throws Exception { WalletRefundConservationMySqlTest.start(); }
    @AfterAll static void stop() { WalletRefundConservationMySqlTest.stop(); }
    @BeforeEach void setup() throws Exception { harness=new WalletRefundCallerMySqlTest();harness.setup();harness.fixture.settle(); }
    Map<String,Object> body(Object amount) { Map<String,Object>b=new HashMap<>();b.put("refundAmount",amount);b.put("idempotency_key","actual-caller-persistent-key");return b; }
    R refund(Map<String,Object>b) { return WalletRefundConservationMySqlTest.tx.execute(a->{harness.fixture.lock();return harness.checkout.refundWalletComponent("same-order",b,3);}); }
    void once(Object amount) {
        Map<String,Object>b=body(amount);assertEquals(0,refund(b).get("code"));assertEquals(true,refund(b).get("alreadyRefunded"));
        harness.fixture.sums(4800,1200);
        assertEquals(1,WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_wallet_refund",Integer.class));
        assertEquals("actual-caller-persistent-key",WalletRefundConservationMySqlTest.db.queryForObject("SELECT request_id FROM t_wallet_refund",String.class));
        assertEquals(2,WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_payment_ledger WHERE entry_type='REFUND'",Integer.class));
    }
    @Test void numericStringSenderPartialReplayCreditsOnlyOnce() { once("10.00"); }
    @Test void numericSenderPartialReplayCreditsOnlyOnce() { once(10); }
    @Test void conflictingRequestAliasesRejectBeforeAnySqlAssetMutation() {
        Map<String,Object>b=body(10);b.put("request_id","other-request");String generation=WalletRefundConservationMySqlTest.db.queryForObject("SELECT wallet_debit_generation FROM t_order",String.class);
        assertNotEquals(0,refund(b).get("code"));harness.fixture.sums(4000,1000);
        assertEquals(generation,WalletRefundConservationMySqlTest.db.queryForObject("SELECT wallet_debit_generation FROM t_order",String.class));
        assertEquals(0,WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_wallet_refund",Integer.class));
        assertEquals(2,WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_payment_ledger",Integer.class));
    }
}
