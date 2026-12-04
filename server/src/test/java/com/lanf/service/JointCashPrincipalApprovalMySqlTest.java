package com.lanf.service;
import com.lanf.entity.*;
import com.lanf.mapper.OrderClientRequestMapper;
import com.lanf.controller.cashier.CashierOrderController;
import com.lanf.access.service.HighRiskActionAuthorizationService;
import com.lanf.interceptor.SysInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.mybatis.spring.SqlSessionTemplate;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
/** Supplemental current-source controller->real cash service/MyBatis actor and raw fingerprint contract. */
public class JointCashPrincipalApprovalMySqlTest {
 @Test void verifiedSupervisorApprovalKeepsHandlerAndApproverSeparate() throws Exception {scenario(true);}
 @Test void directSelfAuthorizationDoesNotInventAnApprover() throws Exception {scenario(false);}
 private void scenario(boolean approved) throws Exception {
  try(JointMemberWalletPrivacyFixture f=new JointMemberWalletPrivacyFixture()){f.rollbackOnly(()->{
   DrawerSessionService drawer=ReflectionTestUtils.invokeMethod(JointUncheckoutOriginMySqlTest.class,"drawer",f);DrawerSession session=drawer.openSession(1,null,null,1,0,f.businessDay,"ACTOR-OPEN-"+f.token);
   Order o=f.order("ACTOR-CASH",f.user("joint-guest","0.00","0.00").getOpenid());Map<String,Object>pay=new LinkedHashMap<>();pay.put("order_no",o.getOrder_no());pay.put("payment_method","cash");pay.put("request_id","ACTOR-P-"+f.token);pay.put("drawer_session_id",session.getId());pay.put("operator_id",1);assertEquals(0,f.cashier.checkout(1,pay).get("code"));
   assertEquals(1,f.jdbc.queryForObject("SELECT COUNT(*) FROM t_admin WHERE id=1",Integer.class));f.jdbc.update("INSERT INTO t_admin(userName,password,work_no,real_name,account_status) SELECT ?,password,?,?,'ACTIVE' FROM t_admin WHERE id=1","ac"+f.token.substring(Math.max(0,f.token.length()-8)),"ac"+f.token.substring(Math.max(0,f.token.length()-8)),"Known spoofed actor");int operator=f.jdbc.queryForObject("SELECT id FROM t_admin WHERE userName=?",Integer.class,"ac"+f.token.substring(Math.max(0,f.token.length()-8)));assertNotEquals(1,operator);
   String third="cp"+f.token.substring(Math.max(0,f.token.length()-8));f.jdbc.update("INSERT INTO t_admin(userName,password,work_no,real_name,account_status) SELECT ?,password,?,?,'ACTIVE' FROM t_admin WHERE id=1",third,third,"Forged third actor");int forged=f.jdbc.queryForObject("SELECT id FROM t_admin WHERE userName=?",Integer.class,third);assertNotEquals(1,forged);assertNotEquals(operator,forged);
   HighRiskActionAuthorizationService authorization=mock(HighRiskActionAuthorizationService.class);HighRiskActionAuthorizationService.Result permission=mock(HighRiskActionAuthorizationService.Result.class);when(permission.isAllowed()).thenReturn(true);when(permission.getAuthorizedAdminId()).thenReturn(approved?1:operator);when(authorization.authorize(any())).thenReturn(permission);
   SqlSessionTemplate sql=(SqlSessionTemplate)ReflectionTestUtils.getField(Proxy.getInvocationHandler(f.userMapper),"sqlSession");if(!sql.getConfiguration().hasMapper(OrderClientRequestMapper.class))sql.getConfiguration().addMapper(OrderClientRequestMapper.class);CashierClientRequestService requests=new CashierClientRequestService();ReflectionTestUtils.setField(requests,"requestMapper",sql.getMapper(OrderClientRequestMapper.class));ReflectionTestUtils.setField(requests,"objectMapper",new com.fasterxml.jackson.databind.ObjectMapper());
   CashierOrderController controller=new CashierOrderController();MockHttpServletRequest request=new MockHttpServletRequest();request.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID,1);request.setAttribute(SysInterceptor.ATTR_ADMIN_ID,operator);request.addHeader("X-Terminal-Id","POS-01");String key="ACTOR-R-"+f.token;request.addHeader("X-Client-Request-Id",key);
   ReflectionTestUtils.setField(controller,"request",request);ReflectionTestUtils.setField(controller,"orderService",ReflectionTestUtils.getField((Object)org.springframework.test.util.AopTestUtils.getUltimateTargetObject(f.cashier),"orderService"));ReflectionTestUtils.setField(controller,"cashierCheckoutService",f.cashier);ReflectionTestUtils.setField(controller,"takeoutDeliveryService",mock(ITakeoutDeliveryService.class));ReflectionTestUtils.setField(controller,"highRiskActionAuthorizationService",authorization);ReflectionTestUtils.setField(controller,"clientRequestService",requests);
   Map<String,Object>body=new LinkedHashMap<>();body.put("order_no",o.getOrder_no());body.put("request_id",key);body.put("refund_amount",5);for(String alias:Arrays.asList("operator_id","operatorId","admin_id","adminId"))body.put(alias,forged);for(String alias:Arrays.asList("approver_id","approverId","authorized_admin_id","authorizedAdminId"))body.put(alias,forged);Map<String,Object>original=new LinkedHashMap<>(body);String fingerprint=requests.fingerprint(body);
   R first=controller.refund(body);R replay=controller.refund(body);PaymentLedger refund=f.ledgers.listByOrder(1,o.getOrder_no()).stream().filter(x->x.getAmount_fen()<0).findFirst().get();Map<String,Object>movement=f.jdbc.queryForMap("SELECT operator_id,approver_id,amount_fen FROM t_cash_movement WHERE order_no=? AND movement_type='CASH_REFUND'",o.getOrder_no());Map<String,Object>stored=f.jdbc.queryForMap("SELECT admin_id,request_fingerprint,status FROM t_order_client_request WHERE shop_id=1 AND client_request_id=?",key);
   assertAll("JOINT_CASH_PRINCIPAL_APPROVAL",()->assertEquals(0,first.get("code")),()->assertEquals(0,replay.get("code")),()->assertEquals(operator,refund.getOperator_id(),"financial operator must be the trusted logged-in handler, never supervisor or forged body"),()->assertEquals(operator,((Number)movement.get("operator_id")).intValue()),()->assertEquals(approved?1:operator,request.getAttribute("com.lanf.security.sensitiveAuthorizedAdminId")),()->assertEquals(approved?Integer.valueOf(1):null,movement.get("approver_id"),"trusted approver is separate; direct self-authorization has no invented approver"),()->assertEquals(original,body),()->assertEquals(fingerprint,requests.fingerprint(body)),()->assertEquals(fingerprint,stored.get("request_fingerprint")),()->assertEquals("COMPLETED",stored.get("status")),()->assertEquals(operator,((Number)stored.get("admin_id")).intValue()),()->assertEquals(1500,drawer.getCurrentCashBalanceFen(session.getId())),()->assertEquals(2,f.ledgers.listByOrder(1,o.getOrder_no()).size()));verify(authorization,times(1)).authorize(any());
  });}
 }
}
