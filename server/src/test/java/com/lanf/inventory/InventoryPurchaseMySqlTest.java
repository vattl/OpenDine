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

@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="WI135_DB_PASSWORD",matches=".+")
class InventoryPurchaseMySqlTest extends InventoryPurchaseCommandTest {
    @Override @BeforeEach void fixture() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
            "jdbc:mysql://127.0.0.1:34135/wi135_synthetic?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",
            "root",System.getenv("WI135_DB_PASSWORD"));
        db = new JdbcTemplate(ds);
        db.execute("DROP TABLE IF EXISTS t_inventory_batch");
        db.execute("DROP TABLE IF EXISTS t_inventory_purchase");
        db.execute("CREATE TABLE t_inventory_purchase(id BIGINT AUTO_INCREMENT PRIMARY KEY,shop_id INT,supplier_id BIGINT,warehouse_id BIGINT,status VARCHAR(32),items_json TEXT,audit_json TEXT,created_by INT,created_at TIMESTAMP NULL,updated_at TIMESTAMP NULL) ENGINE=InnoDB");
        db.execute("CREATE TABLE t_inventory_batch(id BIGINT AUTO_INCREMENT PRIMARY KEY,shop_id INT,material_id INT,warehouse_id BIGINT,batch_no VARCHAR(64),qty DECIMAL(12,3),expiry_date DATE,created_at TIMESTAMP NULL,updated_at TIMESTAMP NULL) ENGINE=InnoDB");
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
            new org.springframework.core.io.ClassPathResource("db/migration/V091__inventory_purchase_commands.sql")).execute(ds);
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


    @Test void existingAndFreshPermissionTablesAdoptPurchaseWriteContract() {
        db.execute("DROP TABLE IF EXISTS t_api_permission");
        db.execute("CREATE TABLE t_api_permission(id INT PRIMARY KEY AUTO_INCREMENT,method VARCHAR(12),path_pattern VARCHAR(190) UNIQUE, permission_code VARCHAR(130))");
        for(boolean upgrade : new boolean[]{false,true}) {
            db.update("DELETE FROM t_api_permission");
            if(upgrade) db.update("INSERT INTO t_api_permission(method,path_pattern,permission_code) VALUES('*','/admin/inventory/purchases','inventory:view|inventory:manage')");
            new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource("db/migration/V092__purchase_write_permissions.sql")).execute(db.getDataSource());
            assertEquals("inventory:manage",db.queryForObject("SELECT permission_code FROM t_api_permission WHERE method='*' AND path_pattern='/admin/inventory/purchases'",String.class));
            assertEquals("inventory:view|inventory:manage",db.queryForObject("SELECT permission_code FROM t_api_permission WHERE method='GET' AND path_pattern='/admin/inventory/purchases$'",String.class));
        }
    }
    @Test void historicalReceiptsAndForeignShopsCannotCredit() {
        long id=create(4);
        assertThrows(ApiException.class,()->service.updatePurchase(136,id,Collections.singletonMap("action","approve"),8));
        db.update("UPDATE t_inventory_purchase SET status='RECEIVED' WHERE id=?",id);
        assertEquals("PURCHASE_RECEIPT_UNVERIFIED",assertThrows(ApiException.class,()->act(id,"receive")).getErrorCode());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_inventory_batch",Integer.class));
    }

    @Test void competingDecisionsSerialize() throws Exception {
        long id=create(4);
        ExecutorService pool=Executors.newFixedThreadPool(2);
        CountDownLatch start=new CountDownLatch(1);
        try {
            List<Future<Boolean>> results=new ArrayList<>();
            for(String action:Arrays.asList("approve","reject")) results.add(pool.submit(()->{
                start.await();
                try {act(id,action); return true;}
                catch(ApiException invalid){assertEquals("PURCHASE_INVALID_STATUS_TRANSITION",invalid.getErrorCode());return false;}
            }));
            start.countDown();
            assertNotEquals(results.get(0).get(),results.get(1).get());
            assertEquals(2,db.queryForObject("SELECT JSON_LENGTH(audit_json) FROM t_inventory_purchase WHERE id=?",Integer.class,id));
        } finally {pool.shutdownNow();}
    }

    @Test void concurrentReceiptsCreditOnce() throws Exception {
        long id=create(4);act(id,"approve");
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> results=pool.invokeAll(Arrays.asList(()->{act(id,"receive");return true;},()->{act(id,"receive");return true;}));
            for(Future<Boolean> result:results) assertTrue(result.get());
            assertEquals(8,db.queryForObject("SELECT SUM(qty) FROM t_inventory_batch",Integer.class));
        } finally {pool.shutdownNow();}
    }
}
