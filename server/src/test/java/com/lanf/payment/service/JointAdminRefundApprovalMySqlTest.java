package com.lanf.payment.service;

import com.lanf.controller.OrderController;
import com.lanf.controller.admin.AdminOrderController;
import com.lanf.access.service.*;
import com.lanf.access.model.*;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.service.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static com.lanf.payment.service.ProviderRefundProtocolMySqlTest.*;

/** Real approval v2/CAS plus actual admin -> provider reservation and money settlement. */
public class JointAdminRefundApprovalMySqlTest {
 ProviderRefundProtocolMySqlTest f;AccessApprovalMapper approvals;
 List<String> outs;List<Integer> amounts;AtomicReference<BigDecimal> authorized;AtomicInteger authCalls;
 @BeforeAll static void open() throws Exception {
  JointProviderUncheckoutMySqlTest.open();db.execute("DROP TABLE IF EXISTS t_access_approval");entityTable(AccessApproval.class,"t_access_approval");
  if(!ss.getConfiguration().hasMapper(AccessApprovalMapper.class))ss.getConfiguration().addMapper(AccessApprovalMapper.class);
 }
 @AfterAll static void close(){JointProviderUncheckoutMySqlTest.close();}
 private void fresh() throws Exception {
  f=new ProviderRefundProtocolMySqlTest();f.setup();db.update("DELETE FROM t_access_approval");
  db.update("DELETE FROM t_payment_ledger WHERE id<>10");db.update("UPDATE t_payment_ledger SET amount_fen=2000 WHERE id=10");db.update("UPDATE t_wechat_jsapi_payment_attempt SET amount_fen=2000");
  db.update("UPDATE t_order SET pay_amount_wechat=20,pay_amount_balance=0,pay_amount_gift=0,pay_amount_cash=0,sett_amount=20 WHERE id=1");
  approvals=ss.getMapper(AccessApprovalMapper.class);outs=new ArrayList<>();amounts=new ArrayList<>();authorized=new AtomicReference<>();authCalls=new AtomicInteger();
  f.remote.expect(ExpectedCount.between(0,12),requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds")).andRespond(req->{Map wire=json.readValue(((org.springframework.mock.http.client.MockClientHttpRequest)req).getBodyAsString(),Map.class);String out=wire.get("out_refund_no").toString();int amount=((Number)((Map)wire.get("amount")).get("refund")).intValue();outs.add(out);amounts.add(amount);String response=json.writeValueAsString(evidence(out,amount,"PROCESSING"));try{return withSuccess(response,MediaType.APPLICATION_JSON).headers(f.signed(response,false)).createResponse(req);}catch(Exception e){throw new java.io.IOException(e);}});
 }
 private Map<String,Object> evidence(String out,int amount,String status){Map<String,Object> e=f.evidence(out,amount,status);((Map)e.get("amount")).put("total",2000);return e;}
 private void settleLast(){int i=outs.size()-1;assertTrue(f.settlement.settleProvider(evidence(outs.get(i),amounts.get(i),"SUCCESS"),"MCH-7","actual-admin-approval"));}
 private String token(int fen) throws Exception {
  String raw="SYNTHETIC-STRICT-"+UUID.randomUUID();StringBuilder hash=new StringBuilder();for(byte b:MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)))hash.append(String.format("%02x",b&255));
  approvals.insert(AccessApproval.builder().approval_no(UUID.randomUUID().toString()).permission_code("order:operate:refund").operator_id(1).authorizer_id(2).shop_id(7).biz_type("ORDER").biz_id("ORD-1").amount(BigDecimal.valueOf(fen,2)).max_amount(BigDecimal.valueOf(fen,2)).status("APPROVED").token_hash(hash.toString()).binding_version(2).expires_at(new Date(System.currentTimeMillis()+300000)).request_id("REQ-STRICT").terminal_id("POS-01").created_at(new Date()).build());return raw;
 }
 private AdminOrderController admin(boolean strict,Runnable afterAuthorization){
  ApprovalService rawApproval=new ApprovalService();field(rawApproval,"approvalMapper",approvals);ApprovalService approval=proxy(rawApproval);
  AccessDecisionService decisions=new AccessDecisionService();AdminMapper admins=mock(AdminMapper.class);Admin admin=new Admin();admin.setId(1);when(admins.selectById(1)).thenReturn(admin);field(decisions,"adminMapper",admins);
  IAdminShopAccessService shops=mock(IAdminShopAccessService.class);when(shops.listAccessibleShopIds(1)).thenReturn(Collections.singleton(7));field(decisions,"adminShopAccessService",shops);
  IAdminPermissionService permissions=mock(IAdminPermissionService.class);Set<String> codes=new HashSet<>(Arrays.asList("order:operate","cashier:operate"));if(!strict)codes.add("order:operate:refund");when(permissions.getPermissionCodesByAdminId(1)).thenReturn(codes);field(decisions,"adminPermissionService",permissions);
  AdminPermissionOverrideMapper overrides=mock(AdminPermissionOverrideMapper.class);when(overrides.selectList(any())).thenReturn(Collections.emptyList());field(decisions,"overrideMapper",overrides);
  AdminRoleMapper roles=mock(AdminRoleMapper.class);when(roles.selectList(any())).thenReturn(Collections.emptyList());field(decisions,"adminRoleMapper",roles);field(decisions,"roleMapper",mock(RoleMapper.class));field(decisions,"rolePolicyMapper",mock(RolePolicyMapper.class));
  AccessPolicyMapper policies=mock(AccessPolicyMapper.class);when(policies.selectList(any())).thenReturn(Collections.emptyList());field(decisions,"accessPolicyMapper",policies);field(decisions,"approvalService",approval);
  AccessDecisionService observed=spy(decisions);doAnswer(call->{AccessContext ctx=call.getArgument(0);authCalls.incrementAndGet();authorized.set(ctx.getAmount());AccessDecision result=(AccessDecision)call.callRealMethod();if(result.isAllow()&&afterAuthorization!=null)afterAuthorization.run();return result;}).when(observed).evaluate(any());
  OrderController controller=new OrderController();field(controller,"orderService",f.orders);field(controller,"wechatJsapiChannel",f.channel);field(controller,"takeoutDeliveryService",mock(ITakeoutDeliveryService.class));
  AdminOrderController endpoint=new AdminOrderController();field(endpoint,"orderController",controller);field(endpoint,"orderService",f.orders);
  MockHttpServletRequest request=new MockHttpServletRequest();request.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID,7);request.setAttribute(SysInterceptor.ATTR_ADMIN_ID,1);request.addHeader("X-Terminal-Id","POS-01");request.addHeader("X-Client-Request-Id","REQ-STRICT");field(endpoint,"httpServletRequest",request);field(endpoint,"highRiskActionAuthorizationService",new HighRiskActionAuthorizationService(observed,approval));return endpoint;
 }
 private Map<String,Object> body(String key){Map<String,Object>b=new LinkedHashMap<>();b.put("orderNo","ORD-1");b.put("idempotencyKey",key);return b;}
 private void approvedFive(Map<String,Object>b) throws Exception {
  b.put("approvalToken",token(500));Map<String,Object> original=new LinkedHashMap<>(b);R result=admin(true,null).wechatRefund(b);if(!outs.isEmpty())settleLast();
  assertAll("JOINT_APPROVED_REFUND_AMOUNT",()->assertEquals(0,result.get("code")),()->assertEquals(Collections.singletonList(500),amounts),()->assertNotNull(authorized.get()),()->assertEquals(0,authorized.get()==null?-1:authorized.get().compareTo(new BigDecimal("5"))),()->assertEquals(5.0,f.orders.getById(1).getRefund_amount()),()->assertEquals(-500,db.queryForObject("SELECT SUM(amount_fen) FROM t_payment_ledger WHERE entry_type='REFUND'",Integer.class)),()->assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_access_approval WHERE status='CONSUMED'",Integer.class)),()->assertEquals(original,b));f.remote.verify();
 }
 @Test void strictSnakeFiveCannotExecuteRemainingTwenty() throws Exception {fresh();Map<String,Object>b=body("SNAKE");b.put("refund_amount",5);approvedFive(b);}
 @Test void numericStringAndEqualAmountAliasesShareOneApprovalValue() throws Exception {
  for(int variant=0;variant<4;variant++){fresh();Map<String,Object>b=body("AMOUNT-"+variant);if(variant<2)b.put("refundAmount",variant==0?5:"5.00");else b.put("refund_amount","5.00");if(variant==3)b.put("refundAmount",5);approvedFive(b);}
 }
 @Test void explicitInvalidOrConflictingAmountsDoNotConsumeApproval() throws Exception {
  for(Object bad:Arrays.asList(null,"","bad","0.001",-1,"21474836.48")){fresh();Map<String,Object>b=body("INVALID");b.put("refund_amount",bad);b.put("approvalToken",token(500));R result=admin(true,null).wechatRefund(b);assertAll("JOINT_APPROVED_REFUND_AMOUNT",()->assertEquals(400,result.get("code")),()->assertTrue(amounts.isEmpty()),()->assertEquals(0,f.count("t_payment_refund_request")),()->assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_access_approval WHERE status='APPROVED'",Integer.class)));}
  for(Object other:Arrays.asList(20,"",null)){fresh();Map<String,Object>b=body("CONFLICT");b.put("refundAmount",5);b.put("refund_amount",other);b.put("approvalToken",token(500));R result=admin(true,null).wechatRefund(b);assertAll("JOINT_APPROVED_REFUND_AMOUNT",()->assertEquals(400,result.get("code")),()->assertTrue(amounts.isEmpty()),()->assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_access_approval WHERE status='APPROVED'",Integer.class)));}
 }
 @Test void omittedAmountBindsActualFullAmountAndRawBody() throws Exception {
  fresh();Map<String,Object>b=body("FULL-DEFAULT");Map<String,Object> original=new LinkedHashMap<>(b);R result=admin(false,null).wechatRefund(b);if(!outs.isEmpty())settleLast();
  assertAll("JOINT_APPROVED_REFUND_AMOUNT",()->assertEquals(0,result.get("code")),()->assertEquals(Collections.singletonList(2000),amounts),()->assertEquals(new BigDecimal("20.00"),authorized.get()),()->assertEquals(20.0,f.orders.getById(1).getRefund_amount()),()->assertEquals(original,b));
 }
 @Test void fullDefaultCannotRecalculateAfterAuthorization() throws Exception {
  fresh();AdminOrderController other=admin(false,null);AtomicBoolean once=new AtomicBoolean();AdminOrderController first=admin(false,()->{if(once.compareAndSet(false,true)){Map<String,Object>b=body("OTHER");b.put("refundAmount",5);assertEquals(0,other.wechatRefund(b).get("code"));settleLast();}});Map<String,Object>b=body("RACING-FULL");Map<String,Object> original=new LinkedHashMap<>(b);R result=first.wechatRefund(b);
  assertAll("JOINT_APPROVED_REFUND_AMOUNT",()->assertEquals(400,result.get("code")),()->assertEquals(Collections.singletonList(500),amounts),()->assertEquals(1,f.count("t_payment_refund_request")),()->assertEquals(5.0,f.orders.getById(1).getRefund_amount()),()->assertEquals(original,b));
 }
 @Test void majorityFullAndOldReceiptReplayIgnoreNewCapacityOnly() throws Exception {
  for(int first:new int[]{1500,2000,500}){fresh();AdminOrderController a=admin(false,null);Map<String,Object>b=body("OLD");b.put("refundAmount",BigDecimal.valueOf(first,2));assertEquals(0,a.wechatRefund(b).get("code"));settleLast();String out=outs.get(0);if(first==500){Map<String,Object> next=body("OTHER-LEGAL");next.put("refundAmount",15);assertEquals(0,a.wechatRefund(next).get("code"));settleLast();}int count=outs.size();double refunded=f.orders.getById(1).getRefund_amount();R replay=a.wechatRefund(b);Map<String,Object> changed=new LinkedHashMap<>(b);changed.put("refundAmount",1);R rejected=a.wechatRefund(changed);
   assertAll("JOINT_STABLE_REFUND_RECEIPT",()->assertEquals(0,replay.get("code")),()->assertEquals(Boolean.TRUE,replay.get("idempotent")),()->assertEquals(out,replay.get("out_refund_no")),()->assertEquals(40912,rejected.get("code")),()->assertEquals(count,outs.size()),()->assertEquals(count,f.count("t_payment_refund_request")),()->assertEquals(refunded,f.orders.getById(1).getRefund_amount()));f.remote.verify();}
 }
 @Test void consumedOrInvalidApprovalCannotBypassAuthorizationForReceipt() throws Exception {
  fresh();Map<String,Object>b=body("STRICT-REPLAY");b.put("refundAmount",5);b.put("approvalToken",token(500));AdminOrderController a=admin(true,null);assertEquals(0,a.wechatRefund(b).get("code"));settleLast();R consumed=a.wechatRefund(b);b.put("approvalToken","INVALID");R invalid=a.wechatRefund(b);
  assertAll("JOINT_APPROVED_REFUND_AMOUNT",()->assertEquals(403,consumed.get("code")),()->assertEquals(403,invalid.get("code")),()->assertEquals(1,amounts.size()),()->assertEquals(1,f.count("t_payment_refund_request")),()->assertEquals(5.0,f.orders.getById(1).getRefund_amount()));
 }
 @Test void identityAliasConflictsCannotChangeApprovedResource() throws Exception {
  for(String alias:new String[]{"order_no","transactionId"}){fresh();Map<String,Object>b=body("IDENTITY");b.put("refundAmount",5);b.put("approvalToken",token(500));if(alias.equals("order_no"))b.put(alias,"OTHER");else{b.put("transaction_id","TX-1");b.put(alias,"OTHER");}R result=admin(true,null).wechatRefund(b);assertAll("JOINT_APPROVED_REFUND_AMOUNT",()->assertEquals(400,result.get("code")),()->assertTrue(amounts.isEmpty()),()->assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_access_approval WHERE status='APPROVED'",Integer.class)));}
 }
}
