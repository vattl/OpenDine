package com.lanf.saas.operations;

import com.lanf.access.model.AccessContext;
import com.lanf.access.service.ApprovalService;
import com.lanf.common.ApiException;
import com.lanf.payment.service.CashierWechatAdmission;
import com.lanf.payment.service.PaymentCapabilityService;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import static com.lanf.saas.operations.OperationJson.fields;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MerchantPaymentClosureTest {
    JdbcTemplate db;
    TransactionTemplate tx;
    ApprovalService approvals;
    PaymentCapabilityService payments;
    CashierWechatAdmission admission;
    MerchantCashierWechatClosure closure;
    TenantContext owner=MerchantProposalDatabaseTest.scope(1,2,3);
    Map<String,Object> args=fields("terminal","CASHIER","channel","WECHAT","enabled",false);

    @BeforeEach void setup() {
        DriverManagerDataSource ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        db=new JdbcTemplate(ds); tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        db.execute("CREATE TABLE t_shop(id INTEGER PRIMARY KEY)");
        db.execute("CREATE TABLE t_payment_capability(shop_id INT PRIMARY KEY,cashier_pay_enabled INT,cashier_wechat_enabled INT,cashier_balance_enabled INT)");
        db.execute("CREATE TABLE t_wechat_micropay_attempt(id BIGINT PRIMARY KEY,shop_id INT,status VARCHAR(24))");
        db.execute("CREATE TABLE t_wechat_native_payment_attempt(id BIGINT PRIMARY KEY,shop_id INT,status VARCHAR(24))");
        db.execute("CREATE TABLE t_order(id INT PRIMARY KEY,shop_id INT,transac_status VARCHAR(24),payment_method VARCHAR(40),pay_amount_wechat DECIMAL(12,2))");
        db.execute("CREATE TABLE t_access_approval(token_hash VARCHAR(80),binding_version INT,status VARCHAR(16),operator_id INT,shop_id INT,permission_code VARCHAR(64),biz_type VARCHAR(32),biz_id VARCHAR(64),terminal_id VARCHAR(64),expires_at TIMESTAMP,authorizer_id INT)");
        db.execute("CREATE TABLE t_admin(id INT,account_status VARCHAR(24))");
        db.execute("CREATE TABLE saas_member(id INT,tenant_id BIGINT,legacy_admin_id INT,role_code VARCHAR(16),status VARCHAR(16))");
        db.execute("CREATE TABLE saas_member_store(member_id BIGINT,saas_store_id BIGINT)");
        db.update("INSERT INTO t_shop VALUES(3)");db.update("INSERT INTO t_payment_capability VALUES(3,1,1,1)");
        db.update("INSERT INTO t_admin VALUES(7,'ACTIVE')");db.update("INSERT INTO saas_member VALUES(8,1,7,'OWNER','ACTIVE')");
        IAdminShopAccessService grants=mock(IAdminShopAccessService.class);
        when(grants.listAccessibleShopIds(anyInt())).thenReturn(Collections.singleton(3));
        IAdminPermissionService permissions=mock(IAdminPermissionService.class);
        when(permissions.getPermissionCodesByAdminId(7)).thenReturn(Collections.singleton("payment:config:write:approve"));
        admission=new CashierWechatAdmission(db); approvals=mock(ApprovalService.class);payments=mock(PaymentCapabilityService.class);
        TenantContextResolver tenants=mock(TenantContextResolver.class);
        when(tenants.resolveForAdmin(7,2L,3)).thenReturn(new TenantContext(1L,"tenant",8L,7,"OWNER",2L,3,"POS","UTC","06:00",Collections.emptyList()));
        closure=new MerchantCashierWechatClosure(db,admission,payments,approvals,grants,permissions,tenants);
    }

    @Test void requiresOwnerAlternativeAndKnownTerminalStates() {
        TenantContext cashier=new TenantContext(1L,"t",4L,5,"STAFF",2L,3,"POS","UTC","06:00",Collections.emptyList());
        assertEquals(403,assertThrows(ApiException.class,()->closure.validate(cashier,args)).getHttpStatus());
        db.update("UPDATE t_payment_capability SET cashier_balance_enabled=0");
        assertEquals(409,assertThrows(ApiException.class,()->closure.validate(owner,args)).getHttpStatus());
        db.update("UPDATE t_payment_capability SET cashier_balance_enabled=1");
        db.update("INSERT INTO t_wechat_native_payment_attempt VALUES(1,3,'UNKNOWN_FUTURE')");
        assertEquals(409,assertThrows(ApiException.class,()->closure.validate(owner,args)).getHttpStatus());
        db.update("UPDATE t_wechat_native_payment_attempt SET status='SUCCESS'");
        tx.execute(t->{closure.validate(owner,args);return null;});
        db.execute("DROP TABLE t_wechat_micropay_attempt");
        assertThrows(org.springframework.dao.DataAccessException.class,()->closure.validate(owner,args));
        verifyNoInteractions(payments);
    }

    @Test void consumesOnlyStrictLiveProofForExactProposalVersionStoreAndDevice() {
        String token="fresh-proof";
        String id=UUID.randomUUID().toString();
        db.update("INSERT INTO t_access_approval VALUES(?,1,'APPROVED',5,3,'payment:config:write','MERCHANT_PROPOSAL',?,'cashier-03',?,7)",
                ApprovalService.sha256(token),id+":2",Timestamp.from(Instant.now().plusSeconds(60)));
        assertThrows(ApiException.class,()->closure.authorize(owner,id,2,"cashier-03",token));
        db.update("UPDATE t_access_approval SET binding_version=2");
        assertThrows(ApiException.class,()->closure.authorize(owner,id,1,"cashier-03",token));
        assertThrows(ApiException.class,()->closure.authorize(owner,id,2,"cashier-04",token));
        verifyNoInteractions(approvals);
        when(approvals.validateAndConsume(eq(token),any(AccessContext.class))).thenReturn(true);
        tx.execute(t->{closure.authorize(owner,id,2,"cashier-03",token);return null;});
        verify(approvals).validateAndConsume(eq(token),argThat(ctx->ctx.getShopId()==3 && ctx.getAdminId()==5 && ctx.getResourceId().equals(id+":2")));
    }

    @Test void pendingAdmissionAndClosureSerialize() throws Exception {
        ExecutorService threads=Executors.newFixedThreadPool(2);
        CountDownLatch reserved=new CountDownLatch(1),release=new CountDownLatch(1);
        try {
            Future<?> reserve=threads.submit(()->tx.execute(t->{
                admission.reserve(3,()->{
                    db.update("INSERT INTO t_wechat_micropay_attempt VALUES(1,3,'CREATING')");reserved.countDown();
                    try {if (!release.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("timeout");}
                    catch (InterruptedException e) {throw new IllegalStateException(e);}
                });return null;}));
            assertTrue(reserved.await(5,TimeUnit.SECONDS));
            Future<?> close=threads.submit(()->tx.execute(t->{closure.validate(owner,args);return null;}));
            release.countDown();reserve.get(5,TimeUnit.SECONDS);
            assertTrue(assertThrows(ExecutionException.class,()->close.get(5,TimeUnit.SECONDS)).getCause() instanceof ApiException);
        } finally {release.countDown();threads.shutdownNow();}
    }
}
