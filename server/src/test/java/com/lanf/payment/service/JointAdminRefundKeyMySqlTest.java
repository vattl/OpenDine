package com.lanf.payment.service;

import com.lanf.controller.OrderController;
import com.lanf.controller.admin.AdminOrderController;
import com.lanf.access.service.HighRiskActionAuthorizationService;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.service.ITakeoutDeliveryService;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static com.lanf.payment.service.ProviderRefundProtocolMySqlTest.*;

/** Public admin adapter -> real original-success reservation/transport/settlement. */
public class JointAdminRefundKeyMySqlTest {
 @BeforeAll static void open() throws Exception {JointProviderUncheckoutMySqlTest.open();}
 @AfterAll static void close(){JointProviderUncheckoutMySqlTest.close();}
 @Test void camelCaseKeySurvivesSettledPartialRetry() throws Exception {retry("idempotencyKey");}
 @Test void snakeAndLegacyKeysRetainCompatibility() throws Exception {retry("idempotency_key");retry("out_refund_no");}
 @Test void distinctAdminRequestsUseRemainingOriginalBudget() throws Exception {
  ProviderRefundProtocolMySqlTest f=new ProviderRefundProtocolMySqlTest();f.setup();AdminOrderController admin=admin(f);AtomicInteger posts=new AtomicInteger();List<String> outs=new ArrayList<>();transport(f,posts,outs);
  Map<String,Object> body=new LinkedHashMap<>();body.put("orderNo","ORD-1");body.put("refundAmount",5);body.put("idempotencyKey","DISTINCT-A");assertTrue(Boolean.TRUE.equals(admin.wechatRefund(body).get("pending")));assertTrue(f.settlement.settleProvider(f.evidence(outs.get(0),500,"SUCCESS"),"MCH-7","actual-admin-first"));
  body.put("refundAmount",3);body.put("idempotencyKey","DISTINCT-B");body.put("idempotency_key","  ");body.put("out_refund_no","DISTINCT-B");assertTrue(Boolean.TRUE.equals(admin.wechatRefund(body).get("pending")),"JOINT_ADMIN_REFUND_KEY: nonblank matching aliases allow a distinct legal request");assertTrue(f.settlement.settleProvider(f.evidence(outs.get(1),300,"SUCCESS"),"MCH-7","actual-admin-second"));
  assertAll("JOINT_ADMIN_REFUND_KEY",()->assertEquals(2,posts.get()),()->assertEquals(2,f.count("t_payment_refund_request")),()->assertEquals(8.0,f.orders.getById(1).getRefund_amount()),()->assertEquals(-800,db.queryForObject("SELECT SUM(amount_fen) FROM t_payment_ledger WHERE entry_type='REFUND'",Integer.class)));f.remote.verify();
 }
 private void retry(String alias) throws Exception {
  ProviderRefundProtocolMySqlTest f=new ProviderRefundProtocolMySqlTest();f.setup();AdminOrderController admin=admin(f);AtomicInteger posts=new AtomicInteger();List<String> outs=new ArrayList<>();transport(f,posts,outs);
  Map<String,Object> body=new LinkedHashMap<>();body.put("orderNo","ORD-1");body.put("refundAmount",5);body.put(alias,"ADMIN-K");Map<String,Object> original=new LinkedHashMap<>(body);
  R first=admin.wechatRefund(body);assertTrue(Boolean.TRUE.equals(first.get("pending")));assertEquals(1,posts.get());String out=outs.get(0);
  assertTrue(f.settlement.settleProvider(f.evidence(out,500,"SUCCESS"),"MCH-7","actual-admin-callback"));
  R replay=admin.wechatRefund(body);int requests=f.count("t_payment_refund_request");int afterReplay=posts.get();
  Map<String,Object> conflict=new LinkedHashMap<>(body);conflict.put("refundAmount",4);R changed=admin.wechatRefund(conflict);
  assertAll("JOINT_ADMIN_REFUND_KEY",()->assertEquals(0,replay.get("code")),()->assertEquals(Boolean.TRUE,replay.get("idempotent")),()->assertEquals(out,replay.get("out_refund_no")),()->assertEquals(1,requests),()->assertEquals(1,afterReplay),()->assertEquals(1,posts.get()),()->assertEquals(40912,changed.get("code")),()->assertTrue(String.valueOf(changed.get("msg")).contains("幂等键已被其他退款请求占用")),()->assertEquals(5.0,f.orders.getById(1).getRefund_amount()),()->assertEquals(-500,db.queryForObject("SELECT SUM(amount_fen) FROM t_payment_ledger WHERE entry_type='REFUND'",Integer.class)),()->assertEquals(original,body));f.remote.verify();
 }
 @Test void conflictingNonblankKeyAliasesRefuseBeforeReservation() throws Exception {
  ProviderRefundProtocolMySqlTest f=new ProviderRefundProtocolMySqlTest();f.setup();AdminOrderController admin=admin(f);AtomicInteger posts=new AtomicInteger();List<String> outs=new ArrayList<>();transport(f,posts,outs);
  Map<String,Object> body=new LinkedHashMap<>();body.put("orderNo","ORD-1");body.put("refundAmount",5);body.put("idempotency_key","A");body.put("idempotencyKey","B");R result=admin.wechatRefund(body);
  assertAll("JOINT_ADMIN_REFUND_KEY",()->assertEquals(400,result.get("code")),()->assertTrue(String.valueOf(result.get("msg")).contains("幂等标识冲突")),()->assertEquals(0,posts.get()),()->assertEquals(0,f.count("t_payment_refund_request")),()->assertEquals(0.0,f.orders.getById(1).getRefund_amount()));f.remote.verify();
 }
 private AdminOrderController admin(ProviderRefundProtocolMySqlTest f){
  OrderController orders=new OrderController();field(orders,"orderService",f.orders);field(orders,"wechatJsapiChannel",f.channel);field(orders,"takeoutDeliveryService",mock(ITakeoutDeliveryService.class));
  AdminOrderController admin=new AdminOrderController();field(admin,"orderController",orders);MockHttpServletRequest request=new MockHttpServletRequest();request.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID,7);request.setAttribute(SysInterceptor.ATTR_ADMIN_ID,1);field(admin,"httpServletRequest",request);
  HighRiskActionAuthorizationService authorization=mock(HighRiskActionAuthorizationService.class);HighRiskActionAuthorizationService.Result allowed=mock(HighRiskActionAuthorizationService.Result.class);when(allowed.isAllowed()).thenReturn(true);when(allowed.getAuthorizedAdminId()).thenReturn(1);when(authorization.authorize(any())).thenReturn(allowed);field(admin,"highRiskActionAuthorizationService",authorization);return admin;
 }
 private void transport(ProviderRefundProtocolMySqlTest f,AtomicInteger posts,List<String> outs){
  f.remote.expect(ExpectedCount.between(0,4),requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds")).andRespond(request->{posts.incrementAndGet();Map<String,Object> wire=json.readValue(((org.springframework.mock.http.client.MockClientHttpRequest)request).getBodyAsString(),Map.class);String out=wire.get("out_refund_no").toString();outs.add(out);int amount=((Number)((Map)wire.get("amount")).get("refund")).intValue();String raw=json.writeValueAsString(f.evidence(out,amount,"PROCESSING"));try{return withSuccess(raw,MediaType.APPLICATION_JSON).headers(f.signed(raw,false)).createResponse(request);}catch(Exception error){throw new java.io.IOException(error);}});
 }
}
