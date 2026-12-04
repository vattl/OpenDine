package com.lanf.payment.service;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
public class ProviderRefundLegacyStatusMySqlTest extends ProviderRefundProtocolMySqlTest {
 @Test void historicalShortSuccessCannotReplayAsCompletedOrChangeFunds(){
  String key="legacy",out=com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo("ORD-1",key);
  reservations.reserve(7,"ORD-1",key,out,700,9L,2,"TX-1","MCH-7");tx.execute(s->{reservations.markSuccess(out,700);return null;});
  for(int applied:new int[]{0,300}){
   db.update("UPDATE t_payment_refund_request SET applied_fen=? WHERE out_refund_no=?",applied,out);
   List<Map<String,Object>> history=db.queryForList("SELECT shop_id,order_no,idempotency_key,out_refund_no,requested_fen,applied_fen,status,merchant_config_id,merchant_config_version,expected_transaction_id,expected_mch_id,original_ledger_id,total_fen,provider_refund_id FROM t_payment_refund_request");
   assertNotEquals(0,channel.domesticRefund(orders.getById(1),700,1000,"test",key).get("code"),"historical short or zero SUCCESS must never replay completed code0");
   assertThrows(RuntimeException.class,()->reservations.observeProvider(out,evidence(out,700,"SUCCESS"),"MCH-7"));
   assertThrows(RuntimeException.class,()->reserve("other"+applied,400));
   assertTrue(reservations.findPending(50).stream().anyMatch(e->e.outRefundNo.equals(out)),"historical success discrepancy must remain query visible");
   assertEquals(history,db.queryForList("SELECT shop_id,order_no,idempotency_key,out_refund_no,requested_fen,applied_fen,status,merchant_config_id,merchant_config_version,expected_transaction_id,expected_mch_id,original_ledger_id,total_fen,provider_refund_id FROM t_payment_refund_request"));
   assertEquals(4,count("t_payment_ledger"));assertEquals(new java.math.BigDecimal("10.00"),db.queryForObject("SELECT pay_amount_wechat FROM t_order",java.math.BigDecimal.class));remote.verify();
  }
 }
 @Test void exactSuccessRetainsPersistentIdempotentReplay(){String key="exact",out=com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo("ORD-1",key);reservations.reserve(7,"ORD-1",key,out,700,9L,2,"TX-1","MCH-7");settlement.settleProvider(evidence(out,700,"SUCCESS"),"MCH-7","test");assertEquals(0,channel.domesticRefund(orders.getById(1),700,1000,"replay",key).get("code"));assertEquals(5,count("t_payment_ledger"));assertEquals(new java.math.BigDecimal("3.00"),db.queryForObject("SELECT pay_amount_wechat FROM t_order",java.math.BigDecimal.class));remote.verify();}
}
