package com.lanf.payment.service;
import com.lanf.entity.*;
import static org.mockito.Mockito.*;
/** Unit/financial-hook composition fixture. Real authority SQL is independently exercised in ProviderVoidBindingMySqlTest. */
public final class ProviderVoidTestProofs {
 public static PaymentRefundLedger successful(Order order,OrderVoidStep step,PaymentLedger refund,Long originalId){
  String key="BOUND_TEST_KEY",out="RF_BOUND_TEST";step.setIdempotency_key(key);step.setOut_refund_no(out);refund.setProvider_transaction_id(out);refund.setOriginal_ledger_id(originalId);
  int fen=-refund.getAmount_fen();PaymentRefundLedger ledger=mock(PaymentRefundLedger.class);when(ledger.findByOutRefundNo(out)).thenReturn(new PaymentRefundLedger.Entry(order.getOrder_no(),key,out,fen,fen,"SUCCESS",order.getShop_id(),9L,2,"TX_TEST","MCH_TEST",originalId,fen,"PROVIDER_TEST"));return ledger;
 }
}
