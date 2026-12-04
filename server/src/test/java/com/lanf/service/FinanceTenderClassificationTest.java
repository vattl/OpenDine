package com.lanf.service;
import com.lanf.entity.PaymentLedger;
import com.lanf.receivable.model.ReceivableWindowSummary;
import com.lanf.util.FinancialProjectionBridge;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class FinanceTenderClassificationTest {
 @Test void unknownAndLegacyBalanceChannelsAreNeverInferredAsExternalTender() {
  List<PaymentLedger> facts=Arrays.asList(PaymentLedger.builder().channel("BALANCE").amount_fen(1200).build(),PaymentLedger.builder().channel("FUTURE_UNKNOWN").amount_fen(-200).build(),PaymentLedger.builder().channel("CASH").amount_fen(300).build());
  Map<String,Object> b=FinancialProjectionBridge.observe(1,"2026-10-01","ALL",new Date[]{new Date(0),new Date(100)},Collections.emptyList(),facts,ReceivableWindowSummary.empty(),MemberRechargeSummary.empty());
  assertEquals(300L,b.get("external_tender_net_fen"));assertEquals(1000L,b.get("unclassified_tender_net_fen"));
 }
 @Test void paymentMerchantViewDoesNotClaimZeroShopReceivablesAndRecharge() {
  FinanceBridgeScopeTest f=new FinanceBridgeScopeTest();f.setup();Map<String,Object> report=f.s.generateZReport(1,"2026-10-01","small_amount");
  Map<?,?> ar=(Map<?,?>)report.get("receivable_summary");Map<?,?> recharge=(Map<?,?>)report.get("member_recharge_summary");
  assertEquals("NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT",ar.get("status"));assertNull(ar.get("collected_fen"));assertNull(recharge.get("principal_fen"));assertNull(report.get("total_collections_fen"));
 }
}
