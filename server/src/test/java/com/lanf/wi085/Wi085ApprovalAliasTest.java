package com.lanf.wi085;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.access.model.AccessContext;
import com.lanf.access.security.ApprovalTokenEnvelopeCipher;
import com.lanf.access.service.*;
import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.security.SecurityAuditService;
import com.lanf.service.*;
import com.lanf.util.AdminPasswordUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class Wi085ApprovalAliasTest {
    ApprovalService service; AccessApprovalMapper approvals; AdminMapper admins; OrderMapper orders;
    IAdminShopAccessService scopes; IAdminPermissionService permissions;
    AtomicReference<AccessApproval> issued; AtomicBoolean consumed;
    @BeforeEach void setup() throws Exception {
        OwnedMySql db=new OwnedMySql();
        db.jdbc.execute("CREATE TABLE t_order(id INT PRIMARY KEY,order_no VARCHAR(64),shop_id INT)");
        db.jdbc.execute("INSERT INTO t_order VALUES (71,'SYNTH-71',1),(72,'SYNTH-72',2),(73,'71',1),(74,'SYNTH-74',1)");
        service=new ApprovalService(); approvals=mock(AccessApprovalMapper.class); admins=mock(AdminMapper.class); orders=mock(OrderMapper.class);
        scopes=mock(IAdminShopAccessService.class); permissions=mock(IAdminPermissionService.class);
        ReflectionTestUtils.setField(service,"approvalMapper",approvals); ReflectionTestUtils.setField(service,"adminMapper",admins);
        ReflectionTestUtils.setField(service,"adminShopAccessService",scopes); ReflectionTestUtils.setField(service,"adminPermissionService",permissions);
        ReflectionTestUtils.setField(service,"rateLimitService",mock(ApprovalRateLimitService.class));
        ReflectionTestUtils.setField(service,"securityAuditService",mock(SecurityAuditService.class));
        ReflectionTestUtils.setField(service,"tokenEnvelopeCipher",new ApprovalTokenEnvelopeCipher("wi085-only-synthetic-envelope-32-bytes"));
        OwnedMySql.injectWhenDeclared(service,"orderMapper",orders);
        when(orders.selectOne(any())).thenAnswer(inv->{
            QueryWrapper<Order> w=inv.getArgument(0); OwnedMySql.BoundSql bound=OwnedMySql.bind(w,w.getSqlSegment());
            List<Order> rows=db.jdbc.query("SELECT id,order_no,shop_id FROM t_order WHERE "+bound.sql,(rs,n)->{Order o=new Order();o.setId(rs.getInt(1));o.setOrder_no(rs.getString(2));o.setShop_id(rs.getInt(3));return o;},bound.args);
            return rows.isEmpty()?null:rows.get(0);
        });
        Admin manager=new Admin(); manager.setId(5); manager.setAccountStatus(Admin.STATUS_ACTIVE); manager.setPassword(AdminPasswordUtil.encode("synthetic-password"));
        when(admins.selectOne(any())).thenReturn(manager); when(admins.selectById(9)).thenReturn(new Admin());
        when(scopes.isSuperAdmin(5)).thenReturn(false); when(scopes.listAccessibleShopIds(5)).thenReturn(Collections.singleton(1));
        when(permissions.getPermissionCodesByAdminId(5)).thenReturn(Collections.singleton("order:delete:approve"));
        issued=new AtomicReference<>(); consumed=new AtomicBoolean();
        when(approvals.insert(any())).thenAnswer(inv->{AccessApproval a=inv.getArgument(0);a.setId(1L);issued.set(a);consumed.set(false);return 1;});
        when(approvals.selectOne(any())).thenAnswer(inv->issued.get());
        when(approvals.update(isNull(),any())).thenAnswer(inv->consumed.compareAndSet(false,true)?1:0);
    }
    Map<String,Object> onsite(String id,String type,String permission) {
        return service.authorizeAndCreateToken(9,1,permission,type,id,null,"合成测试","manager","synthetic-password","PASSWORD","req","terminal-1",2);
    }
    void qr(String id) {service.createQrApproval(9,1,"order:delete","ORDER",id,null,"合成测试","req","terminal-1",2);}
    AccessContext context(String id) {return AccessContext.builder().adminId(9).shopId(1).permissionCode("order:delete").resourceType("ORDER").resourceId(id).terminalId("terminal-1").build();}
    @Test void onsiteAliasUsesVerifiedOrderNumberAndNumericLookingExactNumberWins() {
        onsite("74","ORDER","order:delete"); assertEquals("SYNTH-74",issued.get().getBiz_id(),"WI085_ONSITE_ALIAS");
        onsite("71","order","order:delete"); assertEquals("71",issued.get().getBiz_id(),"精确数字订单号优先于同值主键");
        onsite("SYNTH-74","ORDER","order:delete"); assertEquals("SYNTH-74",issued.get().getBiz_id());
    }
    @Test void qrAliasUsesSameScopedCanonicalIdentity() {
        qr("74"); assertEquals("SYNTH-74",issued.get().getBiz_id(),"WI085_QR_ALIAS");
        qr("71"); assertEquals("71",issued.get().getBiz_id());
    }
    @Test void crossShopAndUnknownIdsAndOrderNumbersAreRejectedInBothIssuancePaths() {
        for(String id:Arrays.asList("72","SYNTH-72","999999","999999999999999999999999999999999999")) {
            assertThrows(ApiException.class,()->onsite(id,"ORDER","order:delete"),"WI085_CROSS_SHOP_ONSITE "+id);
            assertThrows(ApiException.class,()->qr(id),"WI085_CROSS_SHOP_QR "+id);
        }
        verify(approvals,never()).insert(any());
    }
    @Test void normalizationHappensAfterCredentialsScopeAndPermissionChecks() {
        assertThrows(ApiException.class,()->service.authorizeAndCreateToken(9,1,"order:delete","ORDER","74",null,"合成测试","manager","incorrect","PASSWORD","req","terminal-1",2));
        verifyNoInteractions(orders);
        when(scopes.listAccessibleShopIds(5)).thenReturn(Collections.singleton(2));
        assertThrows(ApiException.class,()->onsite("74","ORDER","order:delete")); verifyNoInteractions(orders);
        when(scopes.listAccessibleShopIds(5)).thenReturn(Collections.singleton(1)); when(permissions.getPermissionCodesByAdminId(5)).thenReturn(Collections.emptySet());
        assertThrows(ApiException.class,()->onsite("74","ORDER","order:delete")); verifyNoInteractions(orders);
    }
    @Test void unrelatedBusinessAndActionsKeepExactOriginalBinding() {
        when(permissions.getPermissionCodesByAdminId(5)).thenReturn(Collections.singleton("order:refund:approve"));
        onsite("74","ORDER","order:refund"); assertEquals("74",issued.get().getBiz_id()); verifyNoInteractions(orders);
        when(permissions.getPermissionCodesByAdminId(5)).thenReturn(Collections.singleton("order:delete:approve"));
        onsite("74","OTHER","order:delete"); assertEquals("74",issued.get().getBiz_id()); verifyNoInteractions(orders);
    }
    @Test void canonicalIssuedTokenStillRejectsWrongOrderShopOperatorTerminalAndReplay() {
        String token=onsite("74","ORDER","order:delete").get("approvalToken").toString();
        assertEquals("SYNTH-74",issued.get().getBiz_id(),"WI085_CANONICAL_BINDING");
        assertFalse(service.validateAndConsume(token,context("SYNTH-71")));
        assertFalse(service.validateAndConsume(token,context("74")),"消费端不能放宽为主键别名匹配");
        AccessContext c=context("SYNTH-74");c.setShopId(2);assertFalse(service.validateAndConsume(token,c));
        c=context("SYNTH-74");c.setAdminId(10);assertFalse(service.validateAndConsume(token,c));
        c=context("SYNTH-74");c.setTerminalId("other");assertFalse(service.validateAndConsume(token,c));
        c=context("SYNTH-74");c.setPermissionCode("order:refund");assertFalse(service.validateAndConsume(token,c));
        verify(approvals,never()).update(isNull(),any());
        assertTrue(service.validateAndConsume(token,context("SYNTH-74"))); assertFalse(service.validateAndConsume(token,context("SYNTH-74")));
    }
    @Test void expiredCanonicalTokenAndOldNumericTokenRemainStrict() {
        String token=onsite("SYNTH-74","ORDER","order:delete").get("approvalToken").toString();
        issued.get().setExpires_at(new Date(0)); assertFalse(service.validateAndConsume(token,context("SYNTH-74")));
        issued.get().setExpires_at(new Date(System.currentTimeMillis()+60000)); issued.get().setBiz_id("74");
        assertFalse(service.validateAndConsume(token,context("SYNTH-74")));verify(approvals,never()).update(isNull(),any());
    }
}
