package com.lanf.inventory;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.entity.Material;
import com.lanf.inventory.entity.*;
import com.lanf.inventory.mapper.*;
import com.lanf.inventory.service.InventoryService;
import com.lanf.mapper.MaterialMapper;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InventoryPurchaseCommandTest {
    Material stockMaterial;
    JdbcTemplate db;
    InventoryService service;

    @BeforeEach void fixture() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE t_inventory_purchase(id BIGINT AUTO_INCREMENT PRIMARY KEY,shop_id INT,supplier_id BIGINT,warehouse_id BIGINT,status VARCHAR(32),items_json TEXT,audit_json TEXT,created_by INT,created_at TIMESTAMP,updated_at TIMESTAMP,command_key VARCHAR(100),command_hash VARCHAR(64),UNIQUE(shop_id,command_key))");
        db.execute("CREATE TABLE t_inventory_batch(id BIGINT AUTO_INCREMENT PRIMARY KEY,shop_id INT,material_id INT,warehouse_id BIGINT,batch_no VARCHAR(80),qty DECIMAL(12,3),expiry_date DATE,created_at TIMESTAMP,updated_at TIMESTAMP,purchase_id BIGINT,purchase_line INT,UNIQUE(purchase_id,purchase_line))");
        MybatisConfiguration conf = new MybatisConfiguration();
        conf.setMapUnderscoreToCamelCase(false);
        conf.addMapper(InventoryPurchaseMapper.class);
        conf.addMapper(InventoryBatchMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(conf);
        SqlSessionTemplate sessions = new SqlSessionTemplate(factory.getObject());
        InventoryService raw = new InventoryService();
        ReflectionTestUtils.setField(raw,"purchaseMapper",sessions.getMapper(InventoryPurchaseMapper.class));
        ReflectionTestUtils.setField(raw,"batchMapper",sessions.getMapper(InventoryBatchMapper.class));
        InventoryWarehouse warehouse = new InventoryWarehouse(); warehouse.setShop_id(135);
        InventoryWarehouseMapper warehouses = mock(InventoryWarehouseMapper.class);
        when(warehouses.selectById(3L)).thenReturn(warehouse);
        InventorySupplier supplier = new InventorySupplier(); supplier.setShop_id(135);
        InventorySupplierMapper suppliers = mock(InventorySupplierMapper.class);
        when(suppliers.selectById(2L)).thenReturn(supplier);
        Material material = stockMaterial = new Material(); material.setShop_id(135); material.setUnit("kg");
        MaterialMapper materials = mock(MaterialMapper.class);
        when(materials.selectById(5)).thenReturn(material);
        ReflectionTestUtils.setField(raw,"warehouseMapper",warehouses);
        ReflectionTestUtils.setField(raw,"supplierMapper",suppliers);
        ReflectionTestUtils.setField(raw,"materialMapper",materials);
        ReflectionTestUtils.setField(raw,"objectMapper",new ObjectMapper());
        ProxyFactory proxy = new ProxyFactory(raw);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(ds),new AnnotationTransactionAttributeSource()));
        service = (InventoryService)proxy.getProxy();
    }

    long create(int qty) {
        Map<String,Object> body = new HashMap<>();
        body.put("warehouseId",3); body.put("supplierId",2); body.put("commandKey","delivery-1");
        Map<String,Object> item = new HashMap<>();
        item.put("materialId",5); item.put("qty",qty);
        body.put("items",Arrays.asList(item,item));
        return ((Number)service.createPurchase(135,body,7).get("id")).longValue();
    }
    void act(long id,String action) { service.updatePurchase(135,id,Collections.singletonMap("action",action),7); }

    @Test void rejectsUnknownHistoricalUnitsAndInvalidMaterialIds() {
        long id=create(4);
        act(id,"approve");
        for(String line:Arrays.asList("{\"materialId\":5,\"qty\":2}", "{\"materialId\":5,\"qty\":2,\"unit\":\"g\"}",
                "{\"materialId\":5.0000000000000001,\"qty\":2,\"unit\":\"kg\"}", "{\"materialId\":5.9,\"qty\":2,\"unit\":\"kg\"}", "{\"materialId\":4294967301,\"qty\":2,\"unit\":\"kg\"}")) {
            db.update("UPDATE t_inventory_purchase SET items_json=? WHERE id=?","["+line+"]",id);
            assertThrows(ApiException.class,()->act(id,"receive"));
            assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_inventory_batch",Integer.class));
        }
    }

    @Test void malformedPurchaseIdsNeverAliasExistingRows() {
        long id=create(4);
        com.lanf.controller.admin.AdminInventoryPurchaseController controller=new com.lanf.controller.admin.AdminInventoryPurchaseController();
        com.lanf.inventory.web.InventoryWebSupport support=mock(com.lanf.inventory.web.InventoryWebSupport.class);
        when(support.requireShopId(any())).thenReturn(135);
        ReflectionTestUtils.setField(controller,"support",support);
        ReflectionTestUtils.setField(controller,"inventoryService",service);
        for(String field:Arrays.asList("id","supplierId","warehouseId")) {
            long valid="id".equals(field)?id:"supplierId".equals(field)?2:3;
            for(Object invalid:Arrays.asList(new java.math.BigDecimal(valid+".75"),
                    java.math.BigInteger.ONE.shiftLeft(64).add(java.math.BigInteger.valueOf(valid)),0,-1,"1e0")) {
                Map<String,Object> body=new HashMap<>();
                Map<String,Object> line=new HashMap<>(); line.put("materialId",5); line.put("qty",1);
                body.put("items",Collections.singletonList(line));
                body.put("supplierId",2);body.put("warehouseId",3);body.put("action","approve");body.put(field,invalid);
                assertThrows(ApiException.class,()-> {
                    if("id".equals(field)) controller.update(body); else controller.create(body);
                },field+" "+invalid);
                assertEquals("PENDING_REVIEW",db.queryForObject("SELECT status FROM t_inventory_purchase WHERE id=?",String.class,id));
                assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_inventory_purchase",Integer.class));
            }
        }
    }

    @Test void controllerRetriesAuditOnlyCommittedCommands() {
        com.lanf.controller.admin.AdminInventoryPurchaseController controller=new com.lanf.controller.admin.AdminInventoryPurchaseController();
        com.lanf.inventory.web.InventoryWebSupport support=mock(com.lanf.inventory.web.InventoryWebSupport.class);
        when(support.requireShopId(any())).thenReturn(135); when(support.currentAdminId(any())).thenReturn(7);
        ReflectionTestUtils.setField(controller,"support",support);
        ReflectionTestUtils.setField(controller,"inventoryService",service);
        Map<String,Object> body=new HashMap<>();
        body.put("warehouseId",3);body.put("supplierId",2);body.put("commandKey","test-audit");
        Map<String,Object> line=new HashMap<>();line.put("materialId",5);line.put("qty",2);
        body.put("items",Collections.singletonList(line));
        long id=((Number)controller.create(body).get("id")).longValue();
        controller.create(body);
        Map<String,Object> decision=new HashMap<>();decision.put("id",id);decision.put("action","approve");
        controller.update(decision);decision.put("action","receive");controller.update(decision);controller.update(decision);
        verify(support,times(1)).audit(any(),eq(135),eq("purchase_create"),anyString(),any(),eq(7));
        verify(support,times(2)).audit(any(),eq(135),eq("purchase_action"),anyString(),any(),eq(7));
    }
    @Test void exactPriceSurvivesCreateReplayAndList() {
        java.math.BigDecimal price=new java.math.BigDecimal("12345.67890123456789012345");
        Map<String,Object> line=new HashMap<>();line.put("materialId",5);line.put("qty",2);line.put("price",price);
        Map<String,Object> body=new HashMap<>();body.put("supplierId",2);body.put("warehouseId",3);body.put("commandKey","price");
        body.put("items",Collections.singletonList(line));
        Map<String,Object> first=service.createPurchase(135,body,7);
        Map<String,Object> again=service.createPurchase(135,body,7);
        Object listed=((List<?>)service.listPurchases(135,null,1,20).get("items")).get(0);
        for(Object purchase:Arrays.asList(first,again,listed)) {
            Map<?,?> item=(Map<?,?>)((List<?>)((Map<?,?>)purchase).get("items")).get(0);
            assertEquals(price,item.get("price"));
        }
    }

    @Test void knownLegacyHashReplaysAgainstStoredUnitsOnly() throws Exception {
        long id=create(4);
        String oldLines="[{"+"\"materialId\":5,\"qty\":4,\"unit\":\"kg\",\"price\":null,\"remark\":null},{\"materialId\":5,\"qty\":4,\"unit\":\"kg\",\"price\":null,\"remark\":null}]";
        String hash=org.apache.commons.codec.digest.DigestUtils.sha256Hex(new ObjectMapper().writeValueAsString(Arrays.asList(2,3,oldLines,null)));
        db.update("UPDATE t_inventory_purchase SET items_json=?,command_hash=? WHERE id=?",oldLines,hash,id);
        stockMaterial.setUnit("g");
        assertEquals(id,assertDoesNotThrow(()->create(4)));
        assertEquals("PURCHASE_COMMAND_CONFLICT",assertThrows(ApiException.class,()->create(5)).getErrorCode());
        db.update("UPDATE t_inventory_purchase SET command_hash=? WHERE id=?",hash.substring(1)+"0",id);
        assertEquals("PURCHASE_COMMAND_CONFLICT",assertThrows(ApiException.class,()->create(4)).getErrorCode());
    }
    @Test void replayIgnoresChangesToCurrentUnit() {
        long id=create(4); stockMaterial.setUnit("g");
        assertEquals(id,assertDoesNotThrow(()->create(4)));
        assertEquals("PURCHASE_COMMAND_CONFLICT",assertThrows(ApiException.class,()->create(5)).getErrorCode());
        act(id,"approve");
        assertEquals("PURCHASE_UNIT_MISMATCH",assertThrows(ApiException.class,()->act(id,"receive")).getErrorCode());
    }

    @Test void rawHttpQuantityKeepsItsExactDecimal() throws Exception {
        com.lanf.controller.admin.AdminInventoryPurchaseController controller=new com.lanf.controller.admin.AdminInventoryPurchaseController();
        com.lanf.inventory.web.InventoryWebSupport support=mock(com.lanf.inventory.web.InventoryWebSupport.class);
        when(support.requireShopId(any())).thenReturn(135);
        ReflectionTestUtils.setField(controller,"support",support);
        ReflectionTestUtils.setField(controller,"inventoryService",service);
        org.springframework.test.web.servlet.MockMvc mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new com.lanf.config.GlobalApiExceptionHandler()).build();
        String template="{\"warehouseId\":3,\"supplierId\":2,\"items\":[{\"materialId\":5,\"qty\":%s}]}";
        for(String qty:Arrays.asList("1.00000000000000001","999999999.99900000001","0.00000000000001")){
            assertEquals(400,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/admin/inventory/purchases")
                    .contentType("application/json").content(String.format(template,qty))).andReturn().getResponse().getStatus(),qty);
        }
        assertEquals(400,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/admin/inventory/purchases")
                .contentType("application/json").content(String.format(template,"1").replace("\"supplierId\":2","\"supplierId\":2e0")))
                .andReturn().getResponse().getStatus());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_inventory_purchase",Integer.class));
        assertEquals(200,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/admin/inventory/purchases")
                .contentType("application/json").content(String.format(template,"999999999.999"))).andReturn().getResponse().getStatus());
    }

    @Test void concurrentCreateReplaysAndChangedContentConflicts() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Long>> results = pool.invokeAll(Arrays.asList(()->create(4),()->create(4)));
            assertEquals(results.get(0).get(),results.get(1).get());
            assertThrows(ApiException.class,()->create(5));
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_inventory_purchase",Integer.class));
        } finally { pool.shutdownNow(); }
    }
    @Test void receiptCreatesOneBatchPerLine() {
        long id=create(4); act(id,"approve"); act(id,"receive");
        assertEquals(8,db.queryForObject("SELECT COALESCE(SUM(qty),0) FROM t_inventory_batch",Integer.class));
        act(id,"receive");
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM t_inventory_batch",Integer.class));
    }
    @Test void corruptedAuditCannotBeReplacedDuringReceipt() {
        long id=create(4); act(id,"approve");
        for(String damaged:Arrays.asList(""," \t\r\n","{broken","[] trailing","null","{}","[null]","[{}]")) {
            db.update("UPDATE t_inventory_purchase SET audit_json=? WHERE id=?",damaged,id);
            assertEquals("PURCHASE_AUDIT_INVALID",assertThrows(ApiException.class,()->act(id,"receive")).getErrorCode());
            assertEquals(damaged,db.queryForObject("SELECT audit_json FROM t_inventory_purchase WHERE id=?",String.class,id));
            assertEquals("APPROVED",db.queryForObject("SELECT status FROM t_inventory_purchase WHERE id=?",String.class,id));
            assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_inventory_batch",Integer.class));
        }
    }

    @Test void sqlNullAuditRetainsLegacyEmptyHistoryCompatibility() {
        long id=create(4); act(id,"approve");
        db.update("UPDATE t_inventory_purchase SET audit_json=NULL WHERE id=?",id);
        act(id,"receive");
        assertEquals("RECEIVED",db.queryForObject("SELECT status FROM t_inventory_purchase WHERE id=?",String.class,id));
        assertEquals(8,db.queryForObject("SELECT SUM(qty) FROM t_inventory_batch",Integer.class));
    }

    @Test void failedSecondCreditRollsBack() {
        long id=create(4); act(id,"approve");
        db.execute("ALTER TABLE t_inventory_batch ADD CONSTRAINT injected CHECK(purchase_line <> 2)");
        assertThrows(RuntimeException.class,()->act(id,"receive"));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_inventory_batch",Integer.class));
        assertEquals("APPROVED",db.queryForObject("SELECT status FROM t_inventory_purchase WHERE id=?",String.class,id));
    }
}
