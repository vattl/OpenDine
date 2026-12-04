package com.lanf.saas.operations;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.access.service.ApprovalService;
import com.lanf.entity.AccessApproval;
import com.lanf.entity.Material;
import com.lanf.inventory.entity.*;
import com.lanf.inventory.mapper.*;
import com.lanf.inventory.service.InventoryService;
import com.lanf.mapper.AccessApprovalMapper;
import com.lanf.mapper.MaterialMapper;
import com.lanf.payment.config.PaymentConfigCache;
import com.lanf.payment.entity.PaymentCapabilityEntity;
import com.lanf.payment.mapper.PaymentCapabilityMapper;
import com.lanf.payment.service.CashierWechatAdmission;
import com.lanf.payment.service.PaymentCapabilityService;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import com.lanf.service.*;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Field;
import java.util.*;
import static com.lanf.saas.operations.OperationJson.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MerchantBusinessAdaptersTest {
    final DriverManagerDataSource ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
    final JdbcTemplate jdbc=new JdbcTemplate(ds);
    final TransactionTemplate tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
    final TenantContext owner=MerchantProposalDatabaseTest.scope(1,2,3);

    SqlSessionTemplate mappers(Class<?>... types) throws Exception {
        MybatisConfiguration configuration=new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(false);
        for (Class<?> type:types) configuration.addMapper(type);
        MybatisSqlSessionFactoryBean factory=new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);factory.setConfiguration(configuration);
        SqlSessionFactory sessions=factory.getObject();
        return new SqlSessionTemplate(sessions);
    }
    void entityTable(String table,Class<?> entity) {
        List<String> columns=new ArrayList<>();
        for (Field f:entity.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            String name=f.getName(),type=f.getType().getSimpleName();
            String sql="id".equals(name)?"BIGINT AUTO_INCREMENT PRIMARY KEY":
                    "Integer".equals(type)?"INT":"Long".equals(type)?"BIGINT":"BigDecimal".equals(type)?"DECIMAL(16,4)":
                    ("LocalDateTime".equals(type)||"Date".equals(type))?"TIMESTAMP":"VARCHAR(4000)";
            columns.add(name+" "+sql);
        }
        jdbc.execute("CREATE TABLE "+table+"("+String.join(",",columns)+")");
    }

    @Test void purchaseUsesInventoryServiceAndPersistedLines() throws Exception {
        entityTable("t_inventory_supplier",InventorySupplier.class);
        entityTable("t_inventory_warehouse",InventoryWarehouse.class);
        entityTable("t_inventory_purchase",InventoryPurchase.class);
        entityTable("t_material",Material.class);
        jdbc.update("INSERT INTO t_inventory_supplier(id,shop_id,name,status) VALUES(8,3,'s','ACTIVE')");
        jdbc.update("INSERT INTO t_inventory_warehouse(id,shop_id,name,status) VALUES(7,3,'w','ACTIVE')");
        jdbc.update("INSERT INTO t_material(id,shop_id,name,unit) VALUES(6,3,'flour','kg')");
        SqlSessionTemplate sql=mappers(InventorySupplierMapper.class,InventoryWarehouseMapper.class,InventoryPurchaseMapper.class,MaterialMapper.class);
        InventoryService inventory=new InventoryService();
        ReflectionTestUtils.setField(inventory,"supplierMapper",sql.getMapper(InventorySupplierMapper.class));
        ReflectionTestUtils.setField(inventory,"warehouseMapper",sql.getMapper(InventoryWarehouseMapper.class));
        ReflectionTestUtils.setField(inventory,"purchaseMapper",sql.getMapper(InventoryPurchaseMapper.class));
        ReflectionTestUtils.setField(inventory,"materialMapper",sql.getMapper(MaterialMapper.class));
        ReflectionTestUtils.setField(inventory,"objectMapper",new ObjectMapper());
        IAdminShopAccessService grants=mock(IAdminShopAccessService.class);
        when(grants.listAccessibleShopIds(5)).thenReturn(Collections.singleton(3));
        CapabilityRegistry registry=mock(CapabilityRegistry.class);
        doCallRealMethod().when(registry).validateArguments(anyString(),any());
        MerchantActionDomains domains=new MerchantActionDomains(jdbc,inventory,new MerchantExpenseService(jdbc),mock(DishMenuPushService.class),
                grants,registry,new ObjectMapper(),Collections.emptyList());
        Map<String,Object> args=fields("supplierId",8,"warehouseId",7,"items",Collections.singletonList(fields("materialId",6,"qty",3,"unit","kg")));
        String ddl=org.springframework.util.StreamUtils.copyToString(new org.springframework.core.io.ClassPathResource("db/migration/V202__merchant_operations.sql").getInputStream(),java.nio.charset.StandardCharsets.UTF_8);
        for (String statement:ddl.substring(0,ddl.indexOf("-- Preserve a write-history counter"))
                .replace(" CHARACTER SET ascii COLLATE ascii_bin","").replace(" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4","").split(";"))
            if (!statement.trim().isEmpty()) jdbc.execute(statement);
        when(registry.requireCurrent(any(),anyString(),any())).thenReturn(1);
        MerchantProposalService proposals=new MerchantProposalService(jdbc,registry,domains,new MerchantAttemptAudit(jdbc,new DataSourceTransactionManager(ds)),MerchantProposalDatabaseTest.confirmations());
        Map<String,Object> proposal=tx.execute(t->proposals.create(owner,fields("actionId","purchase.create","arguments",args,"idempotencyKey","real-purchase")));
        String proposalId=(String)proposal.get("id");
        Map<String,Object> preview=tx.execute(t->proposals.preview(owner,proposalId,MerchantProposalDatabaseTest.SESSION));
        Map<String,Object> confirmation=fields("confirmationProof",preview.get("confirmationProof"),"expectedVersion",1,"confirmed",true,"confirmationDigest",proposal.get("confirmationDigest"),"idempotencyKey","same-purchase-confirm");
        java.util.concurrent.ExecutorService workers=java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.CountDownLatch start=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.Callable<Map<String,Object>> approve=()->{
            start.await();return tx.execute(t->proposals.change(owner,proposalId,"approve",confirmation,null,null,MerchantProposalDatabaseTest.SESSION));
        };
        try {
            java.util.concurrent.Future<Map<String,Object>> first=workers.submit(approve), second=workers.submit(approve);
            start.countDown();
            Map<String,Object> result=object(first.get(8,java.util.concurrent.TimeUnit.SECONDS).get("readback"));
            assertEquals(result,second.get(8,java.util.concurrent.TimeUnit.SECONDS).get("readback"));
            assertEquals("PENDING_REVIEW",result.get("status"));
            assertEquals(6,object(((List<?>)result.get("items")).get(0)).get("materialId"));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM t_inventory_purchase WHERE shop_id=3 AND created_by=5 AND status='PENDING_REVIEW'",Integer.class));
        } finally { start.countDown(); workers.shutdownNow(); }
    }

    @Test void paymentAndStrictTokenCommitTogetherAndHistoricalRecordsSurvive() throws Exception {
        entityTable("t_payment_capability",PaymentCapabilityEntity.class);
        entityTable("t_access_approval",AccessApproval.class);
        jdbc.execute("CREATE TABLE t_shop(id INT PRIMARY KEY)");
        jdbc.execute("CREATE TABLE saas_member(id INT,tenant_id BIGINT,legacy_admin_id INT,role_code VARCHAR(16),status VARCHAR(16))");
        jdbc.execute("CREATE TABLE saas_member_store(member_id BIGINT,saas_store_id BIGINT)");
        jdbc.execute("CREATE TABLE t_admin(id INT,account_status VARCHAR(24))");
        jdbc.execute("CREATE TABLE t_wechat_native_payment_attempt(id BIGINT PRIMARY KEY,shop_id INT,status VARCHAR(24))");
        jdbc.execute("CREATE TABLE t_wechat_micropay_attempt(id BIGINT PRIMARY KEY,shop_id INT,status VARCHAR(24))");
        jdbc.execute("CREATE TABLE t_order(id INT,shop_id INT,transac_status VARCHAR(16),payment_method VARCHAR(32),pay_amount_wechat DECIMAL(12,2))");
        jdbc.update("INSERT INTO t_shop VALUES(3)");
        jdbc.update("INSERT INTO t_admin VALUES(7,'ACTIVE')");
        jdbc.update("INSERT INTO saas_member VALUES(8,1,7,'OWNER','ACTIVE')");
        jdbc.update("INSERT INTO t_payment_capability(shop_id,cashier_pay_enabled,cashier_wechat_enabled,cashier_balance_enabled) VALUES(3,1,1,1)");
        jdbc.update("INSERT INTO t_wechat_native_payment_attempt VALUES(9,3,'SUCCESS')");
        jdbc.update("INSERT INTO t_order VALUES(42,3,'settled','wechat',1.50)");
        String token="signed-human-proof", id=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO t_access_approval(token_hash,binding_version,status,operator_id,shop_id,permission_code,biz_type,biz_id,terminal_id,expires_at,authorizer_id) "
                +"VALUES(?,2,'APPROVED',5,3,'payment:config:write','MERCHANT_PROPOSAL',?,'merchant-web',?,7)",
                ApprovalService.sha256(token),id+":1",new java.sql.Timestamp(System.currentTimeMillis()+120000));
        SqlSessionTemplate sql=mappers(AccessApprovalMapper.class,PaymentCapabilityMapper.class);
        ApprovalService approvals=new ApprovalService();
        ReflectionTestUtils.setField(approvals,"approvalMapper",sql.getMapper(AccessApprovalMapper.class));
        CashierWechatAdmission gate=new CashierWechatAdmission(jdbc);
        PaymentCapabilityService payments=new PaymentCapabilityService();
        PaymentConfigCache cache=new PaymentConfigCache();
        ReflectionTestUtils.setField(payments,"capabilityMapper",sql.getMapper(PaymentCapabilityMapper.class));
        ReflectionTestUtils.setField(payments,"configCache",cache);
        ReflectionTestUtils.setField(payments,"merchantAdmission",gate);
        IAdminPermissionService rights=mock(IAdminPermissionService.class);
        when(rights.getPermissionCodesByAdminId(7)).thenReturn(Collections.singleton("payment:config:write:approve"));
        IAdminShopAccessService stores=mock(IAdminShopAccessService.class);
        when(stores.listAccessibleShopIds(anyInt())).thenReturn(Collections.singleton(3));
        TenantContextResolver tenants=mock(TenantContextResolver.class);
        when(tenants.resolveForAdmin(7,2L,3)).thenReturn(new TenantContext(1L,"tenant",8L,7,"OWNER",2L,3,"POS","UTC","06:00",Collections.emptyList()));
        MerchantCashierWechatClosure adapter=new MerchantCashierWechatClosure(jdbc,gate,payments,approvals,stores,rights,tenants);
        Map<String,Object> args=fields("terminal","CASHIER","channel","WECHAT","enabled",false);
        tx.execute(t->{adapter.validate(owner,args);adapter.authorize(owner,id,1,"merchant-web",token);
            adapter.execute(owner,id,args);assertNull(cache.getCapabilityRow(3));t.setRollbackOnly();return null;});
        assertEquals("APPROVED",jdbc.queryForObject("SELECT status FROM t_access_approval",String.class));
        assertNull(cache.getCapabilityRow(3));
        Map<String,Object> receipt=tx.execute(t->{adapter.validate(owner,args);adapter.authorize(owner,id,1,"merchant-web",token);
            return adapter.execute(owner,id,args);});
        assertEquals(false,receipt.get("enabled"));
        assertEquals(0,cache.getCapabilityRow(3).getCashier_wechat_enabled().intValue());
        assertEquals("CONSUMED",jdbc.queryForObject("SELECT status FROM t_access_approval",String.class));
        assertEquals("SUCCESS",jdbc.queryForObject("SELECT status FROM t_wechat_native_payment_attempt WHERE id=9",String.class));
        assertEquals("settled",jdbc.queryForObject("SELECT transac_status FROM t_order WHERE id=42",String.class));
        assertThrows(com.lanf.common.ApiException.class,()->tx.execute(t->{gate.reserve(3,()->fail("Must not admit a new charge"));return null;}));
    }
}
