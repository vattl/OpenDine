package com.lanf.payment.service;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
/** Real persisted historical exact-success request with immutable split money entries; no new provider claim. */
public class ProviderLinkedRefundMoneyMySqlTest extends ProviderVoidBindingMySqlTest {
 void split(int a,int b,String secondOut,long secondOriginal){
  db.update("DELETE FROM t_payment_ledger WHERE id<>10");db.update("UPDATE t_order SET pay_amount_balance=0,pay_amount_gift=0,pay_amount_cash=0,pay_amount_wechat=0,refund_amount=10,sett_amount=10,revision=1 WHERE id=1");reserve("B",1000);pending("B");reservations.observeProvider("RF-B",evidence("RF-B",1000,"SUCCESS"),"MCH-7");tx.execute(s->{reservations.markSuccess("RF-B",1000);return null;});
  db.update("INSERT INTO t_payment_ledger(id,ledger_no,request_id,shop_id,order_id,order_no,entry_type,channel,amount_fen,status,source,trust_level,provider_transaction_id,original_ledger_id,business_day) VALUES(20,'LEGACY-20','LEGACY-20',7,1,'ORD-1','REFUND','WECHAT',?,'SUCCEEDED','NATIVE','TRUST_HIGH','RF-B',10,'2026-11-15'),(21,'LEGACY-21','LEGACY-21',7,1,'ORD-1','REFUND','WECHAT',?,'SUCCEEDED','NATIVE','TRUST_HIGH',?,?,'2026-11-15')",a,b,secondOut,secondOriginal);
 }
 void noNewMoney(Runnable call){List<Map<String,Object>> before=db.queryForList("SELECT * FROM t_payment_ledger ORDER BY id");try{call.run();}catch(RuntimeException explicitDiscrepancy){}assertEquals("PROCESSING",db.queryForObject("SELECT status FROM t_order_void WHERE id=90",String.class));assertEquals("PROCESSING",db.queryForObject("SELECT status FROM t_order_void_step WHERE id=91",String.class));assertEquals(before,db.queryForList("SELECT * FROM t_payment_ledger ORDER BY id"));}
 @Test void linkedExactSameOriginSplitCanCompleteAndReplayWithoutNewMoney(){split(-200,-800,"RF-B",10);List<Map<String,Object>> before=db.queryForList("SELECT * FROM t_payment_ledger ORDER BY id");actual.onPaymentRefundSettled("ORD-1","WECHAT",800);assertEquals("COMPLETED",db.queryForObject("SELECT status FROM t_order_void WHERE id=90",String.class),"full exact same-origin money must finish the financial void");assertEquals("SUCCESS",db.queryForObject("SELECT status FROM t_order_void_step WHERE id=91",String.class));actual.onPaymentRefundSettled("ORD-1","WECHAT",800);assertEquals(before,db.queryForList("SELECT * FROM t_payment_ledger ORDER BY id"));assertEquals(3,count("t_payment_ledger"));}
 @Test void linkedDifferentRequestCannotBeCombined(){split(-200,-800,"RF-A",10);noNewMoney(()->actual.onPaymentRefundSettled("ORD-1","WECHAT",800));}
 @Test void linkedDifferentOriginalSourceCannotBeCombined(){split(-200,-800,"RF-B",99);noNewMoney(()->actual.onPaymentRefundSettled("ORD-1","WECHAT",800));}
 @Test void linkedUnderOrDuplicateOverRefundCannotManufactureCompletion(){split(-200,-799,"RF-B",10);noNewMoney(()->actual.onPaymentRefundSettled("ORD-1","WECHAT",799));db.update("UPDATE t_payment_ledger SET amount_fen=-801 WHERE id=21");noNewMoney(()->actual.onPaymentRefundSettled("ORD-1","WECHAT",801));}
 @Test void linkedInvalidSignAndIntegerBoundaryRemainDiscrepancy(){split(-200,800,"RF-B",10);noNewMoney(()->actual.onPaymentRefundSettled("ORD-1","WECHAT",800));db.update("UPDATE t_payment_ledger SET amount_fen=? WHERE id=21",Integer.MIN_VALUE);noNewMoney(()->actual.onPaymentRefundSettled("ORD-1","WECHAT",800));}
}
