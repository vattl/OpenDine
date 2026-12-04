package com.lanf.service;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.receivable.service.ReceivableService;
import com.lanf.receivable.model.ReceivableWindowSummary;
import com.lanf.payment.service.OrderLedgerConsistencyService;
import com.lanf.service.impl.DailyCloseServiceImpl;
import com.lanf.security.JwtTokenService;
import com.lanf.common.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;

class FinanceBridgeScopeTest {
 DailyCloseServiceImpl s; IOrderService orders; PaymentLedgerMapper funds; IPaymentService payments; JwtTokenService jwt;
 @BeforeEach void setup() {
  s=new DailyCloseServiceImpl();orders=mock(IOrderService.class);funds=mock(PaymentLedgerMapper.class);payments=mock(IPaymentService.class);
  ReflectionTestUtils.setField(s,"orderService",orders);ReflectionTestUtils.setField(s,"paymentLedgerMapper",funds);ReflectionTestUtils.setField(s,"paymentService",payments);
  IShopService shops=mock(IShopService.class);Shop shop=new Shop();shop.setId(1);shop.setSettle_time("04:00");when(shops.getById(1)).thenReturn(shop);when(shops.getOne(any())).thenReturn(shop);when(shops.getOne(any(),anyBoolean())).thenReturn(shop);ReflectionTestUtils.setField(s,"shopService",shops);
  ReflectionTestUtils.setField(s,"snapshotMapper",mock(DailyCloseSnapshotMapper.class));ReflectionTestUtils.setField(s,"drawerSessionMapper",mock(DrawerSessionMapper.class));ReflectionTestUtils.setField(s,"cashMovementMapper",mock(CashMovementMapper.class));
  ReflectionTestUtils.setField(s,"adjustmentMapper",mock(DailyAdjustmentMapper.class));ReflectionTestUtils.setField(s,"adminService",mock(IAdminService.class));ReflectionTestUtils.setField(s,"dailyStatService",mock(IDailyStatService.class));
  IMemberRechargeService recharge=mock(IMemberRechargeService.class);when(recharge.summarizeSuccessfulByWindow(any(),any(),any())).thenReturn(MemberRechargeSummary.empty());ReflectionTestUtils.setField(s,"memberRechargeService",recharge);
  ReceivableService ar=mock(ReceivableService.class);when(ar.summarizeWindow(any(),any(),any(),any())).thenReturn(new ReceivableWindowSummary(1000,400,100,0,500,9));ReflectionTestUtils.setField(s,"receivableService",ar);
  OrderLedgerConsistencyService consistency=mock(OrderLedgerConsistencyService.class);ReflectionTestUtils.setField(s,"orderLedgerConsistencyService",consistency);
  jwt=new JwtTokenService("0123456789abcdef0123456789abcdef", "");ReflectionTestUtils.setField(s,"jwtTokenService",jwt);ReflectionTestUtils.setField(s,"objectMapper",new ObjectMapper());
 }
 Order sale(String no,double amount) {Order o=new Order();o.setOrder_no(no);o.setSett_amount(amount);o.setPayment_method("现金");return o;}
 PaymentLedger fund(long id,String no,String channel,int amount) {return PaymentLedger.builder().id(id).order_no(no).channel(channel).amount_fen(amount).status("SUCCEEDED").entry_type("PAYMENT").merchant_key("default").build();}
 @Test void merchantLiveReportUsesSalesScopeRatherThanAllShopOrFundAmount() {
  Order a=sale("A",100);Order b=sale("B",200);
  when(orders.list(any(Wrapper.class))).thenAnswer(i->((Wrapper<?>)i.getArgument(0)).getSqlSegment().contains("merchant_key")?Collections.singletonList(a):Arrays.asList(a,b));
  Map<String,Object> report=s.generateZReport(1,"2026-10-01","small_amount");
  assertEquals(10000L,((Map<?,?>)report.get("sales_summary")).get("net_sales_fen"),"merchant sales must come from selected orders, not funds or all shop");
 }
 @Test void bridgeSeparatesInternalTenderAndUnlinkedSignedFundsWithoutBalancing() {
  when(orders.list(any(Wrapper.class))).thenReturn(Collections.singletonList(sale("A",100)));
  when(funds.selectList(any())).thenReturn(Arrays.asList(fund(1,"A","CASH",6000),fund(2,"A","BALANCE_PRINCIPAL",3000),fund(3,"A","GIFT",1000),fund(4,"OLD","WECHAT",-500)));
  Map<String,Object> report=s.generateZReport(1,"2026-10-01");
  Map<?,?> b=(Map<?,?>)report.get("financial_bridge");assertNotNull(b,"bridge must expose unreconciled facts");
  assertEquals(9500L,b.get("payment_ledger_net_fen"));assertEquals(3000L,b.get("wallet_principal_tender_fen"));assertEquals(1000L,b.get("wallet_gift_tender_fen"));
  assertEquals(5500L,b.get("external_tender_net_fen"));assertEquals(-500L,b.get("unlinked_payment_net_fen"));assertEquals(400L,b.get("receivable_collected_fen"));
  assertEquals(10000L,b.get("eligible_net_sales_fen"));assertEquals("OBSERVED",b.get("status"));assertEquals("ALL",b.get("merchant_key"));
 }
 @Test void unchangedIdsButUpdatedFinancialRowInvalidatePrecheck() {
  Order sale=sale("A",100);when(orders.list(any(Wrapper.class))).thenReturn(Collections.singletonList(sale));
  Map<String,Object> check=s.precheck(1,7,"2026-10-01");String token=(String)check.get("precheck_token");assertNotNull(token);
  assertNotNull(jwt.parseToken(token).get("projection_fingerprint"),"ID watermark does not detect existing-row changes");
  sale.setSett_amount(110d);
  ApiException e=assertThrows(ApiException.class,()->ReflectionTestUtils.invokeMethod(s,"validatePrecheckToken",token,1,7,"2026-10-01",com.lanf.util.ShopBusinessWindowResolver.settlementWindowFor(shop(),java.time.LocalDate.parse("2026-10-01"))));
  assertEquals("WATERMARK_CHANGED",e.getErrorCode());
 }
 Shop shop(){Shop v=new Shop();v.setId(1);v.setSettle_time("04:00");return v;}
 @Test void missingAuthoritativeFundsNeverFallBackToLegacyPaymentRows() {
  Payment p=new Payment();p.setOrder_no("A");p.setPayment_method("现金");p.setAmount(new java.math.BigDecimal("50"));when(payments.list(any())).thenReturn(Collections.singletonList(p));
  Map<?,?> summary=(Map<?,?>)s.generateZReport(1,"2026-10-01").get("sales_summary");
  assertTrue(((List<?>)summary.get("channels")).isEmpty(),"legacy payment rows cannot prove succeeded immutable funds");
 }
 @Test void legacyClosedSnapshotBridgeIsNotReconstructedFromLiveFacts() {
  DailyCloseSnapshot snap=DailyCloseSnapshot.builder().id(2L).state("CLOSED").snapshot_no("CLOSED").total_sales_fen(100L).discount_amount_fen(0L).refund_amount_fen(0L).net_sales_fen(100L).total_cash_variance_fen(0).build();
  DailyCloseSnapshotMapper m=(DailyCloseSnapshotMapper)ReflectionTestUtils.getField(s,"snapshotMapper");when(m.selectOne(any())).thenReturn(snap);
  Map<String,Object> report=s.generateZReport(1,"2026-10-01");Map<?,?> bridge=(Map<?,?>)report.get("financial_bridge");assertNotNull(bridge);assertEquals("NOT_RECORDED",bridge.get("status"));verifyNoInteractions(orders,funds);
 }
}
