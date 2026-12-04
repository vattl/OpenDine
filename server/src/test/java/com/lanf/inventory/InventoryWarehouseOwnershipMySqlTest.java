package com.lanf.inventory;

import org.springframework.jdbc.datasource.DriverManagerDataSource;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.inventory.mapper.*;
import com.lanf.inventory.service.InventoryService;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import com.lanf.common.ApiException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Real SQL/proxy transaction tests; optional WI108_MYSQL=true is restricted to local synthetic DB. */
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="WI105_JDBC_URL",matches="jdbc:mysql://127[.]0[.]0[.]1:34116/wi105_synthetic.*")
class InventoryWarehouseOwnershipMySqlTest {
    static DriverManagerDataSource ds;
    static JdbcTemplate jdbc;
    static SqlSessionTemplate sessions;
    InventoryService service;
    InventoryTransferMapper transfers;
    InventoryBatchMapper batches;

    @BeforeAll static void database() throws Exception {
        ds = new DriverManagerDataSource();
        boolean mysql = true;
        if (mysql) {
            String url = System.getenv("WI105_JDBC_URL");
            if (url == null || !url.matches("^jdbc:mysql://127\\.0\\.0\\.1:34116/wi105_synthetic(\\?.*)?$"))
                throw new IllegalStateException("Only local synthetic MySQL permitted");
            ds.setDriverClassName("com.mysql.cj.jdbc.Driver"); ds.setUrl(url);
            ds.setUsername(System.getenv("WI105_DB_USER")); ds.setPassword(System.getenv("WI105_DB_PASSWORD"));
        } else {
            ds.setDriverClassName("org.h2.Driver"); ds.setUrl("jdbc:h2:mem:wi108;MODE=MySQL;DB_CLOSE_DELAY=-1");
            ds.setUsername("sa"); ds.setPassword("");
        }
        jdbc = new JdbcTemplate(ds);
        // Only these dedicated inventory fixtures are owned by WI108; no member/payment tables touched.
        jdbc.execute("CREATE TABLE IF NOT EXISTS t_inventory_warehouse(id BIGINT PRIMARY KEY,shop_id INT,name VARCHAR(64),legal_entity VARCHAR(64),address VARCHAR(200),status VARCHAR(16),created_at TIMESTAMP NULL,updated_at TIMESTAMP NULL)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS t_inventory_transfer(id BIGINT AUTO_INCREMENT PRIMARY KEY,shop_id INT,from_warehouse_id BIGINT,to_warehouse_id BIGINT,status VARCHAR(16),items_json TEXT,created_by INT,created_at TIMESTAMP NULL,updated_at TIMESTAMP NULL)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS t_inventory_batch(id BIGINT AUTO_INCREMENT PRIMARY KEY,shop_id INT,material_id INT,warehouse_id BIGINT,batch_no VARCHAR(64),qty DECIMAL(12,3),expiry_date DATE,created_at TIMESTAMP NULL,updated_at TIMESTAMP NULL)");
        MybatisConfiguration conf = new MybatisConfiguration(); conf.setMapUnderscoreToCamelCase(false);
        conf.addMapper(InventoryWarehouseMapper.class); conf.addMapper(InventoryTransferMapper.class); conf.addMapper(InventoryBatchMapper.class);
        GlobalConfig global = new GlobalConfig(); global.setBanner(false);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean(); factory.setDataSource(ds); factory.setConfiguration(conf); factory.setGlobalConfig(global);
        sessions = new SqlSessionTemplate(factory.getObject());
    }
    @AfterAll static void close() { /* DriverManagerDataSource holds no pooled connections. */ }
    @BeforeEach void fixture() {
        jdbc.update("DELETE FROM t_inventory_batch WHERE shop_id=108"); jdbc.update("DELETE FROM t_inventory_transfer WHERE shop_id=108");
        jdbc.update("DELETE FROM t_inventory_warehouse WHERE shop_id=108");
        jdbc.update("INSERT INTO t_inventory_warehouse(id,shop_id,name,legal_entity,status) VALUES(10801,108,'source','same','ENABLED'),(10802,108,'target','same','ENABLED')");
        jdbc.update("INSERT INTO t_inventory_batch(id,shop_id,material_id,warehouse_id,batch_no,qty,expiry_date) VALUES(10801,108,5,10801,'B108',10,'2027-01-01')");
        transfers=mock(InventoryTransferMapper.class, org.mockito.AdditionalAnswers.delegatesTo(sessions.getMapper(InventoryTransferMapper.class))); batches=mock(InventoryBatchMapper.class, org.mockito.AdditionalAnswers.delegatesTo(sessions.getMapper(InventoryBatchMapper.class)));
        InventoryService raw=new InventoryService();
        ReflectionTestUtils.setField(raw,"transferMapper",transfers); ReflectionTestUtils.setField(raw,"batchMapper",batches);
        ReflectionTestUtils.setField(raw,"warehouseMapper",sessions.getMapper(InventoryWarehouseMapper.class)); ReflectionTestUtils.setField(raw,"objectMapper",new ObjectMapper());
        ProxyFactory proxy=new ProxyFactory(raw); proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(ds),new AnnotationTransactionAttributeSource()));
        service=(InventoryService)proxy.getProxy();
    }
    Map<String,Object> command(String qty) {
        Map<String,Object> i=new LinkedHashMap<>(); i.put("batchId",10801L); i.put("materialId",5); i.put("qty",new BigDecimal(qty));
        Map<String,Object> b=new LinkedHashMap<>(); b.put("fromWarehouseId",10801L); b.put("toWarehouseId",10802L); b.put("items",Collections.singletonList(i)); return b;
    }
    long create(String qty) {return ((Number)service.createTransfer(108,command(qty),7).get("id")).longValue();}
    BigDecimal source(){return jdbc.queryForObject("SELECT qty FROM t_inventory_batch WHERE id=10801",BigDecimal.class);}
    BigDecimal destination(){return jdbc.queryForObject("SELECT COALESCE(SUM(qty),0) FROM t_inventory_batch WHERE shop_id=108 AND warehouse_id=10802",BigDecimal.class);}
    @Test void InventoryTransferConservation_createFailureRestoresSource() {
        doThrow(new IllegalStateException("injected transfer insert failure")).when(transfers).insert(any());
        assertThrows(IllegalStateException.class,()->create("4"));
        assertEquals(0,new BigDecimal("10").compareTo(source()),"Source debit must roll back when transfer insert fails");
    }
    @Test void InventoryTransferConservation_receiptReplayCreditsOnlyOnce() {
        long id=create("4"); service.receiveTransfer(108,id,7);
        assertDoesNotThrow(()->service.receiveTransfer(108,id,7),"Receipt replay must return committed terminal state");
        assertEquals(0,new BigDecimal("4").compareTo(destination()));
    }
    @Test void InventoryTransferConservation_receiptFailureRestoresDestinationAndState() {
        long id=create("4"); doThrow(new IllegalStateException("injected status failure")).when(transfers).updateById(any());
        assertThrows(IllegalStateException.class,()->service.receiveTransfer(108,id,7));
        assertEquals(0,BigDecimal.ZERO.compareTo(destination()),"Destination must roll back when terminal status write fails");
        assertEquals("IN_TRANSIT",jdbc.queryForObject("SELECT status FROM t_inventory_transfer WHERE id=?",String.class,id));
    }
    @Test void InventoryTransferConservation_concurrentReceiptCreditsOnlyOnce() throws Exception {
        long id=create("4"); race(()->{service.receiveTransfer(108,id,7); return true;},()->{service.receiveTransfer(108,id,8);return true;});
        assertEquals(0,new BigDecimal("4").compareTo(destination()),"Two receipts must not double destination inventory");
    }
    @Test void InventoryTransferConservation_concurrentCreationConservesStock() throws Exception {
        List<Boolean> outcomes=race(()->{try{create("7");return true;}catch(com.lanf.common.ApiException e){assertEquals("BATCH_QTY_INSUFFICIENT",e.getErrorCode());return false;}},()->{try{create("7");return true;}catch(com.lanf.common.ApiException e){assertEquals("BATCH_QTY_INSUFFICIENT",e.getErrorCode());return false;}});
        assertEquals(1,Collections.frequency(outcomes,true),"Only one seven-unit transfer fits ten units");
        assertEquals(0,new BigDecimal("3").compareTo(source()));
    }
    @Test void InventoryTransferConservation_missingSourceFailsClosed() {
        long id=create("4"); jdbc.update("DELETE FROM t_inventory_batch WHERE id=10801");
        assertThrows(RuntimeException.class,()->service.receiveTransfer(108,id,7),"Missing source provenance must not invent destination batch");
        assertEquals(0,BigDecimal.ZERO.compareTo(destination()));
    }
    @Test void InventoryTransferConservation_foreignShopCannotReceive() {
        long id=create("4"); assertThrows(RuntimeException.class,()->service.receiveTransfer(109,id,7)); assertEquals(0,BigDecimal.ZERO.compareTo(destination()));
    }
    @Test void InventoryTransferConservation_changedSourceOwnershipFailsClosed() {
        long id=create("4"); jdbc.update("UPDATE t_inventory_batch SET shop_id=109 WHERE id=10801");
        try {
            assertThrows(RuntimeException.class,()->service.receiveTransfer(108,id,7));
            assertEquals(0,BigDecimal.ZERO.compareTo(destination()));
            assertEquals("IN_TRANSIT",jdbc.queryForObject("SELECT status FROM t_inventory_transfer WHERE id=?",String.class,id));
        } finally {jdbc.update("UPDATE t_inventory_batch SET shop_id=108 WHERE id=10801");}
    }
    @Test void InventoryTransferConservation_subMillQuantityRejectedWithoutMutation() {
        assertThrows(com.lanf.common.ApiException.class,()->create("0.0005"),"Quantity must fit DECIMAL(12,3) without rounding inventory");
        assertEquals(0,new BigDecimal("10").compareTo(source()));
    }
    @Test void InventoryTransferConservation_corruptReceiptQuantityRejected() {
        long id=create("4"); jdbc.update("UPDATE t_inventory_transfer SET items_json=? WHERE id=?", "[{\"batchId\":10801,\"materialId\":5,\"qty\":0.0005}]",id);
        assertThrows(com.lanf.common.ApiException.class,()->service.receiveTransfer(108,id,7)); assertEquals(0,BigDecimal.ZERO.compareTo(destination()));
    }
    static List<Boolean> race(Callable<Boolean> a,Callable<Boolean> b) throws Exception {
        ExecutorService pool=Executors.newFixedThreadPool(2); CountDownLatch start=new CountDownLatch(1);
        try {Future<Boolean>x=pool.submit(()->{start.await();return a.call();});Future<Boolean>y=pool.submit(()->{start.await();return b.call();});start.countDown();return Arrays.asList(x.get(15,TimeUnit.SECONDS),y.get(15,TimeUnit.SECONDS));}
        finally{pool.shutdownNow();}
    }
    Map<String,Object> edit(String entity) { Map<String,Object>b=new HashMap<>();b.put("name","renamed");b.put("legalEntity",entity);return b; }
    @Test void stockPreventsOwnershipReassignment() {
        assertThrows(ApiException.class,()->service.updateWarehouse(108,10801L,edit("other"),7),"Existing stock cannot change owner through warehouse metadata");
        assertEquals("same",jdbc.queryForObject("SELECT legal_entity FROM t_inventory_warehouse WHERE id=10801",String.class));
    }
    @Test void inFlightTargetCannotChangeEntityBeforeReceipt() {
        long id=create("4");
        assertThrows(ApiException.class,()->service.updateWarehouse(108,10802L,edit("other"),7),"In-flight destination ownership cannot change");
        service.receiveTransfer(108,id,7);assertEquals(0,new BigDecimal("4").compareTo(destination()));
    }
    @Test void existingMismatchedTargetReceiptFailsWithoutWrites() {
        long id=create("4");jdbc.update("UPDATE t_inventory_warehouse SET legal_entity='other' WHERE id=10802");
        ApiException e=assertThrows(ApiException.class,()->service.receiveTransfer(108,id,7));assertEquals("TRANSFER_LEGAL_ENTITY_MISMATCH",e.getErrorCode());
        assertEquals(0,BigDecimal.ZERO.compareTo(destination()));assertEquals("IN_TRANSIT",jdbc.queryForObject("SELECT status FROM t_inventory_transfer WHERE id=?",String.class,id));
    }
    @Test void existingMismatchedSourceReceiptFailsWithoutWrites() {
        long id=create("4");jdbc.update("UPDATE t_inventory_warehouse SET legal_entity='other' WHERE id=10801");
        assertThrows(ApiException.class,()->service.receiveTransfer(108,id,7));assertEquals(0,BigDecimal.ZERO.compareTo(destination()));
    }
    @Test void existingForeignWarehouseReceiptFailsWithoutWrites() {
        long id=create("4");jdbc.update("UPDATE t_inventory_warehouse SET shop_id=109 WHERE id=10802");
        try {assertThrows(ApiException.class,()->service.receiveTransfer(108,id,7));assertEquals(0,BigDecimal.ZERO.compareTo(destination()));}
        finally {jdbc.update("UPDATE t_inventory_warehouse SET shop_id=108 WHERE id=10802");}
    }
    @Test void emptyWarehouseOwnershipAndNormalMetadataRemainEditable() {
        assertEquals("other",service.updateWarehouse(108,10802L,edit("other"),7).get("legalEntity"));
        assertEquals("renamed",service.updateWarehouse(108,10801L,edit("same"),7).get("name"));
    }
    @Test void concurrentCreateAndEntityChangeSerialize() throws Exception {
        race(()->{try{create("4");return true;}catch(ApiException e){assertEquals("TRANSFER_LEGAL_ENTITY_MISMATCH",e.getErrorCode());return false;}},()->{try{service.updateWarehouse(108,10802L,edit("other"),7);return true;}catch(ApiException e){assertEquals("WAREHOUSE_LEGAL_ENTITY_IN_USE",e.getErrorCode());return false;}});
        int count=jdbc.queryForObject("SELECT COUNT(*) FROM t_inventory_transfer WHERE shop_id=108",Integer.class);
        String entity=jdbc.queryForObject("SELECT legal_entity FROM t_inventory_warehouse WHERE id=10802",String.class);
        assertFalse(count>0&&"other".equals(entity),"Creation and entity mutation must have one serial legal outcome");
    }
    @Test void concurrentReceiveAndEntityChangeSerialize() throws Exception {
        long id=create("4");
        List<Boolean> outcomes=race(()->{service.receiveTransfer(108,id,7);return true;},()->{try{service.updateWarehouse(108,10802L,edit("other"),7);return true;}catch(ApiException e){assertEquals("WAREHOUSE_LEGAL_ENTITY_IN_USE",e.getErrorCode());return false;}});
        assertFalse(outcomes.get(1),"Ownership mutation must fail regardless of receipt race order");
        assertEquals("same",jdbc.queryForObject("SELECT legal_entity FROM t_inventory_warehouse WHERE id=10802",String.class));assertEquals(0,new BigDecimal("4").compareTo(destination()));
    }

}
