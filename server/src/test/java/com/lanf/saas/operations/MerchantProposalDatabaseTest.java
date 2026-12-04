package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.inventory.service.InventoryService;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.service.DishMenuPushService;
import com.lanf.service.IAdminShopAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StreamUtils;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import static com.lanf.saas.operations.OperationJson.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MerchantProposalDatabaseTest {
    JdbcTemplate jdbc;
    TransactionTemplate tx;
    MerchantProposalService service;
    CapabilityRegistry registry;
    InventoryService inventory;
    IAdminShopAccessService grants;
    static final String SESSION=String.join("",Collections.nCopies(64,"a"));
    static MerchantConfirmationProof confirmations() { return new MerchantConfirmationProof(new com.lanf.security.JwtTokenService("independent-test-key-32-characters-only",null)); }
    Map<String,String> seen=new ConcurrentHashMap<>();
    TenantContext owner=scope(1,2,3);
    static TenantContext scope(long tenant,long store,int shop) {
        return new TenantContext(tenant,"tenant",4L,5,"OWNER",store,shop,"POS","UTC","06:00",Collections.emptyList());
    }
    @BeforeEach void setup() throws Exception {
        DriverManagerDataSource ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        jdbc=new JdbcTemplate(ds); tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        String ddl=StreamUtils.copyToString(new ClassPathResource("db/migration/V202__merchant_operations.sql").getInputStream(),StandardCharsets.UTF_8);
        ddl=ddl.substring(0,ddl.indexOf("-- Preserve a write-history counter"))
                .replace(" CHARACTER SET ascii COLLATE ascii_bin","").replace(" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4","");
        for (String statement:ddl.split(";")) if (!statement.trim().isEmpty()) jdbc.execute(statement);
        registry=mock(CapabilityRegistry.class);
        when(registry.requireCurrent(any(),anyString(),any())).thenReturn(1);
        doCallRealMethod().when(registry).validateArguments(anyString(),any());
        inventory=mock(InventoryService.class);
        grants=mock(IAdminShopAccessService.class);
        when(grants.listAccessibleShopIds(5)).thenReturn(Collections.singleton(3));
        MerchantActionDomains domains=new MerchantActionDomains(jdbc,inventory,new MerchantExpenseService(jdbc),mock(DishMenuPushService.class),
                grants,registry,new ObjectMapper(),Collections.emptyList());
        service=new MerchantProposalService(jdbc,registry,domains,new MerchantAttemptAudit(jdbc,new DataSourceTransactionManager(ds)),confirmations());
    }

    Map<String,Object> expense(int amount) { return fields("amountFen",amount,"businessDate","2026-11-20","category","RENT"); }
    Map<String,Object> create(Map<String,Object> args,String key) { return remember(tx.execute(t -> service.create(owner,fields("actionId","expense.create","arguments",args,"idempotencyKey",key)))); }
    Map<String,Object> remember(Map<String,Object> proposal) {
        if (proposal.get("confirmationDigest")!=null) seen.put(proposal.get("id")+":"+proposal.get("version"),(String)proposal.get("confirmationDigest"));
        return proposal;
    }
    Map<String,Object> change(String id,String verb,Map<String,Object> args) {
        Map<String,Object> request=new LinkedHashMap<>(args);
        if ("approve".equals(verb) && !request.containsKey("confirmationDigest"))
            request.put("confirmationDigest",seen.get(id+":"+args.get("expectedVersion")));
        if ("approve".equals(verb) && !request.containsKey("confirmationProof")) {
            Map<String,Object> preview=tx.execute(t->service.preview(owner,id,SESSION));
            request.put("confirmationProof",preview.get("confirmationProof"));
        }
        return remember(tx.execute(t -> service.change(owner,id,verb,request,null,null,SESSION)));
    }

    @Test void revisesRejectsAndScopesReads() {
        Map<String,Object> proposal=create(expense(200),"create-01");
        String id=(String)proposal.get("id");
        assertEquals("PENDING",proposal.get("status"));
        assertEquals(0,jdbc.queryForObject("select count(*) from saas_store_expense",Integer.class));
        Map<String,Object> revision=fields("expectedVersion",1,"arguments",expense(170),"idempotencyKey","revision-01");
        assertEquals(2,change(id,"revise",revision).get("version"));
        assertEquals(2,change(id,"revise",revision).get("version"));
        assertEquals(409,assertThrows(ApiException.class,()->change(id,"approve",fields("expectedVersion",2,"confirmed",true,"confirmationDigest",seen.get(id+":1"),"idempotencyKey","wrong-digest"))).getHttpStatus());
        assertEquals(409,assertThrows(ApiException.class,()->change(id,"approve",fields("expectedVersion",1,"confirmed",true,"idempotencyKey","stale-approve"))).getHttpStatus());
        assertEquals(400,assertThrows(ApiException.class,()->change(id,"approve",fields("expectedVersion",2,"confirmed",false,"idempotencyKey","not-confirmed"))).getHttpStatus());
        for (TenantContext denied:Arrays.asList(scope(9,2,3),scope(1,9,3)))
            assertEquals(404,assertThrows(ApiException.class,()->tx.execute(t->service.detail(denied,id))).getHttpStatus());
        Map<String,Object> rejected=change(id,"reject",fields("expectedVersion",2,"idempotencyKey","reject-01"));
        assertEquals("REJECTED",rejected.get("status"));
        assertEquals(3,((List<?>)rejected.get("audit")).size());
        assertFalse(((List<?>)rejected.get("attempts")).isEmpty());
        assertEquals(0,jdbc.queryForObject("select count(*) from saas_store_expense",Integer.class));
    }

    @Test void serverConfirmationCannotCrossReviewerOrLoginSessions() {
        Map<String,Object> row=create(expense(800),"bound-proof-create");
        String id=(String)row.get("id");
        assertFalse(row.containsKey("confirmationProof"));
        Map<String,Object> preview=tx.execute(t->service.preview(owner,id,SESSION));
        assertEquals(Boolean.TRUE,tx.execute(t->service.preview(owner,id,null)).get("requiresReauthentication"));
        Map<String,Object> cmd=fields("expectedVersion",1,"confirmed",true,"confirmationDigest",preview.get("confirmationDigest"),
                "confirmationProof",preview.get("confirmationProof"),"idempotencyKey","bound-proof-confirm");
        String different=String.join("",Collections.nCopies(64,"b"));
        assertEquals(409,assertThrows(ApiException.class,()->tx.execute(t->service.change(owner,id,"approve",cmd,null,null,different))).getHttpStatus());
        TenantContext other=new TenantContext(1L,"tenant",17L,89,"OWNER",2L,3,"POS","UTC","06:00",Collections.emptyList());
        assertEquals(409,assertThrows(ApiException.class,()->tx.execute(t->service.change(other,id,"approve",cmd,null,null,SESSION))).getHttpStatus());
        Map<String,Object> noProof=new LinkedHashMap<>(cmd);noProof.remove("confirmationProof");
        assertEquals(409,assertThrows(ApiException.class,()->tx.execute(t->service.change(owner,id,"approve",noProof,null,null,SESSION))).getHttpStatus());
        Map<String,Object> result=tx.execute(t->service.change(owner,id,"approve",cmd,null,null,SESSION));
        assertEquals("EXECUTED",result.get("status"));
        assertFalse(OperationJson.encode(result).contains((String)preview.get("confirmationProof")));
    }

    @Test void concurrentConfirmAndRetryProduceOneRealExpense() throws Exception {
        String id=(String)create(expense(3790),"create-expense").get("id");
        assertEquals(id,create(expense(3790),"create-expense").get("id"));
        assertEquals(409,assertThrows(ApiException.class,()->create(expense(1),"create-expense")).getHttpStatus());
        Map<String,Object> cmd=fields("expectedVersion",1,"confirmed",true,"idempotencyKey","confirm-expense");
        ExecutorService threads=Executors.newFixedThreadPool(2);
        CountDownLatch start=new CountDownLatch(1);
        Callable<Map<String,Object>> execute=()->{start.await();return change(id,"approve",cmd);};
        try {
            Future<Map<String,Object>> a=threads.submit(execute),b=threads.submit(execute); start.countDown();
            assertEquals("EXECUTED",a.get(10,TimeUnit.SECONDS).get("status"));
            Map<String,Object> readback=object(b.get(10,TimeUnit.SECONDS).get("readback"));
            assertEquals(3790,((Number)readback.get("amountFen")).intValue());
            assertEquals(id,readback.get("sourceProposalId"));
        } finally {threads.shutdownNow();}
        assertEquals(1,jdbc.queryForObject("select count(*) from saas_store_expense",Integer.class));
        assertEquals(3,jdbc.queryForObject("select count(*) from saas_operation_audit",Integer.class));
    }

    @Test void expiredAndMalformedProposalsCannotExecute() {
        assertThrows(Exception.class,()->create(fields("amountFen",-1,"category","RENT","businessDate","2026-11-20"),"bad-expense"));
        String id=(String)create(expense(215),"create-expired").get("id");
        jdbc.update("update saas_operation_proposal set expires_at='2020-01-01 00:00:00' where id=?",id);
        assertEquals(410,assertThrows(ApiException.class,()->change(id,"approve",fields("expectedVersion",1,"confirmed",true,"idempotencyKey","expired-confirm"))).getHttpStatus());
        assertEquals("EXPIRED",tx.execute(t->service.detail(owner,id)).get("status"));
        assertEquals(0,jdbc.queryForObject("select count(*) from saas_store_expense",Integer.class));
    }

    @Test void priceChangesOnlyCurrentStoreAndStalePriceRollsBack() {
        jdbc.execute("CREATE TABLE t_dish(id INT PRIMARY KEY,tenant_id BIGINT,unitprice DECIMAL(12,2),ai_price_revision BIGINT DEFAULT 0)");
        jdbc.execute("CREATE TABLE t_dish_shop(id BIGINT AUTO_INCREMENT UNIQUE,shop_id INT,dish_id INT,unitprice DECIMAL(12,2),updated_at TIMESTAMP,ai_price_revision BIGINT DEFAULT 0,PRIMARY KEY(shop_id,dish_id))");
        jdbc.update("INSERT INTO t_dish(id,tenant_id,unitprice) VALUES(8,1,12)");
        jdbc.update("INSERT INTO t_dish_shop(shop_id,dish_id,unitprice) VALUES(3,8,NULL),(6,8,18)");
        Map<String,Object> args=fields("dishId",8,"expectedPriceFen",1200,"priceFen",1300);
        String id=(String)remember(tx.execute(t->service.create(owner,fields("actionId","product.price.update","arguments",args,"idempotencyKey","price-create")))).get("id");
        Object formerProof=tx.execute(t->service.preview(owner,id,SESSION)).get("confirmationProof");
        when(grants.listAccessibleShopIds(5)).thenReturn(Collections.emptySet());
        assertEquals(403,assertThrows(ApiException.class,()->change(id,"approve",fields("expectedVersion",1,"confirmed",true,"confirmationProof",formerProof,"idempotencyKey","revoked-stock"))).getHttpStatus());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM saas_operation_audit",Integer.class));
        when(grants.listAccessibleShopIds(5)).thenReturn(Collections.singleton(3));
        jdbc.update("update t_dish_shop set unitprice=12, ai_price_revision=2 where shop_id=3");
        assertEquals(409,assertThrows(ApiException.class,()->change(id,"approve",fields("expectedVersion",1,"confirmed",true,"idempotencyKey","changed-back"))).getHttpStatus());
        jdbc.update("update t_dish_shop set unitprice=11.90,ai_price_revision=3 where shop_id=3");
        assertEquals(409,assertThrows(ApiException.class,()->change(id,"approve",fields("expectedVersion",1,"confirmed",true,"idempotencyKey","price-confirm"))).getHttpStatus());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM saas_operation_audit",Integer.class));
        args.put("expectedPriceFen",1190);
        change(id,"revise",fields("expectedVersion",1,"idempotencyKey","price-revision","arguments",args));
        Map<String,Object> applied=change(id,"approve",fields("expectedVersion",2,"confirmed",true,"idempotencyKey","price-confirm2"));
        assertEquals(1300,object(applied.get("readback")).get("priceFen"));
        assertEquals(18,jdbc.queryForObject("select unitprice from t_dish_shop where shop_id=6",Integer.class));
        assertEquals(12,jdbc.queryForObject("select unitprice from t_dish",Integer.class));
    }
    @Test void crossStorePurchaseMaterialRejectedBeforeInventoryService() {
        for(String table:Arrays.asList("t_inventory_supplier","t_inventory_warehouse","t_material")) {
            jdbc.execute("CREATE TABLE "+table+"(id INT PRIMARY KEY,shop_id INT)");
            jdbc.update("INSERT INTO "+table+" VALUES(7,?)","t_material".equals(table)?7:3);
        }
        Map<String,Object> args=fields("supplierId",7,"warehouseId",7,"items",Collections.singletonList(fields("materialId",7,"qty",1)));
        assertEquals(404,assertThrows(ApiException.class,()->tx.execute(t->service.create(owner,
                fields("actionId","purchase.create","arguments",args,"idempotencyKey","purchase-bad")))).getHttpStatus());
        verifyNoInteractions(inventory);
    }
}
