package com.lanf.saas.operations.domains;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.lanf.common.ApiException;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.lanf.marketing.mapper.FirstOrderCampaignMapper;
import com.lanf.marketing.service.FirstOrderCampaignService;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.operations.MerchantOperationHandler;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import com.lanf.service.DishMenuPushService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MerchantDomainOperationsTest {
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private DriverManagerDataSource ds;
    private final TenantContext ctx = new TenantContext(1L,"T",11L,7,"OWNER",53L,135,
            "POS","Asia/Shanghai","06:00", Collections.emptyList());

    @BeforeEach void configure() {
        ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        jdbc = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    }

    @Test void stockChangeRequiresMatchingSnapshotAndWritesAnAuditableMovement() {
        jdbc.execute("CREATE TABLE t_dish(id INT PRIMARY KEY,tenant_id BIGINT,name VARCHAR(80),onsale BOOLEAN)");
        jdbc.execute("CREATE TABLE t_dish_shop(shop_id INT,dish_id INT,name_override VARCHAR(80),stock INT,stock_enabled INT,sold_out INT,updated_at TIMESTAMP,PRIMARY KEY(shop_id,dish_id))");
        jdbc.execute("CREATE TABLE t_dish_stock_log(id BIGINT AUTO_INCREMENT PRIMARY KEY,shop_id INT,dish_id INT,dish_name VARCHAR(80),change_type VARCHAR(30),delta INT,stock_before INT,stock_after INT,operator_id VARCHAR(30),remark VARCHAR(160),created_at TIMESTAMP)");
        jdbc.update("INSERT INTO t_dish VALUES(6,1,'油边',true)");
        jdbc.update("INSERT INTO t_dish_shop VALUES(135,6,NULL,4,1,0,NULL)");
        DishMenuPushService menu=mock(DishMenuPushService.class);
        DishStockAdjustment action=new DishStockAdjustment(jdbc,menu);
        Map<String,Object> args=new HashMap<>();
        args.put("dishId",6); args.put("delta",-4); args.put("reason","盘点"); args.put("expectedStock",4); args.put("lastLogId",0);
        jdbc.update("UPDATE t_dish SET tenant_id=2");
        assertThrows(IllegalArgumentException.class, () -> action.validate(ctx,args));
        jdbc.update("UPDATE t_dish SET tenant_id=1");
        action.validate(ctx,args);
        assertEquals(4,action.resourceVersion(ctx,args).get("stock"));
        assertEquals(0L,action.resourceVersion(ctx,args).get("lastLogId"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM t_dish_stock_log",Integer.class));
        assertThrows(IllegalStateException.class, () -> tx.execute(t -> {
            action.execute(ctx,"rolled-back",args);
            throw new IllegalStateException("abort outer proposal transaction");
        }));
        assertEquals(4, jdbc.queryForObject("SELECT stock FROM t_dish_shop",Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM t_dish_stock_log",Integer.class));
        verifyNoInteractions(menu);
        Map<String,Object> receipt=tx.execute(t -> action.execute(ctx,"stock-command",args));
        assertEquals(0,((Number)receipt.get("afterStock")).intValue());
        assertEquals(1,jdbc.queryForObject("SELECT sold_out FROM t_dish_shop",Integer.class));
        assertEquals(409, assertThrows(ApiException.class,() -> tx.execute(t -> action.execute(ctx,"stale-command",args))).getHttpStatus());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM t_dish_stock_log",Integer.class));
        verify(menu).notifyCatalogChanged("refresh",null,null,null);
        Map<String,Object> restock = new HashMap<>(args);
        restock.put("expectedStock",0);
        restock.put("delta",4);
        restock.put("lastLogId",receipt.get("stockLogId"));
        tx.execute(t -> action.execute(ctx,"restock",restock));
        assertEquals(4,jdbc.queryForObject("SELECT stock FROM t_dish_shop",Integer.class));
        assertEquals(409,assertThrows(ApiException.class,() -> action.resourceVersion(ctx,args)).getHttpStatus());
        jdbc.update("UPDATE t_dish SET tenant_id=2 WHERE id=6");
        assertThrows(IllegalArgumentException.class,() -> action.validate(ctx,args));
    }

    private void prepareShifts() {
        jdbc.execute("CREATE TABLE v2_saas_member(id BIGINT PRIMARY KEY,tenant_id BIGINT,status VARCHAR(20))");
        jdbc.execute("CREATE TABLE v2_saas_store(id BIGINT PRIMARY KEY,tenant_id BIGINT,status VARCHAR(20))");
        jdbc.execute("CREATE TABLE v2_saas_member_store(member_id BIGINT,saas_store_id BIGINT)");
        jdbc.execute("CREATE TABLE v2_saas_staff_shift(proposal_id VARCHAR(64) PRIMARY KEY,tenant_id BIGINT,store_id BIGINT,member_id BIGINT,start_ms BIGINT,end_ms BIGINT,job VARCHAR(80),created_by BIGINT)");
        jdbc.update("INSERT INTO v2_saas_member VALUES(21,1,'ACTIVE')");
        jdbc.update("INSERT INTO v2_saas_store VALUES(53,1,'ACTIVE')");
        jdbc.update("INSERT INTO v2_saas_member_store VALUES(21,53)");
    }

    @Test void shiftCrossingMidnightRejectsOverlapAndAllowsAdjacentAssignment() {
        prepareShifts();
        TenantContext ctx = storeScope(53L);
        StaffSchedule action=new StaffSchedule(jdbc);
        Map<String,Object> args=new HashMap<>();
        args.put("memberId",21); args.put("job","晚班");
        args.put("startsAt","2026-12-01T20:00:00+08:00"); args.put("endsAt","2026-12-02T02:00:00+08:00");
        tx.execute(t -> action.execute(ctx,"shift-a",args));
        assertEquals(409, assertThrows(ApiException.class,() -> tx.execute(t -> action.execute(ctx,"shift-b",args))).getHttpStatus());
        args.put("startsAt","2026-12-02T02:00:00+08:00");args.put("endsAt","2026-12-02T04:00:00+08:00");
        tx.execute(t -> action.execute(ctx,"shift-c",args));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM v2_saas_staff_shift",Integer.class));
        args.put("memberId",9999);
        assertThrows(IllegalArgumentException.class,() -> action.validate(ctx,args));
    }

    private TenantContext storeScope(long store) {
        return new TenantContext(1L,"T",11L,7,"OWNER",store,null,"IMPORT_ONLY","Asia/Shanghai","06:00",Collections.emptyList());
    }

    @Test void concurrentOverlappingAssignmentsAcrossStoresCommitOnlyOnce() throws Exception {
        prepareShifts();
        jdbc.update("INSERT INTO v2_saas_store VALUES(54,1,'ACTIVE')");
        jdbc.update("INSERT INTO v2_saas_member_store VALUES(21,54)");
        StaffSchedule action = new StaffSchedule(jdbc);
        Map<String,Object> args = new HashMap<>();
        args.put("memberId",21); args.put("job","收银");
        args.put("startsAt","2026-12-01T10:00:00+08:00");
        args.put("endsAt","2026-12-01T14:00:00+08:00");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch begin = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (long store : Arrays.asList(53L,54L)) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    if (!begin.await(5, TimeUnit.SECONDS)) throw new AssertionError("start barrier timed out");
                    try {
                        tx.execute(t -> action.execute(storeScope(store),"shift-" + store,args));
                        return 200;
                    } catch (ApiException ex) {
                        return ex.getHttpStatus();
                    }
                }));
            }
            assertTrue(ready.await(5,TimeUnit.SECONDS));
            begin.countDown();
            List<Integer> codes = Arrays.asList(results.get(0).get(10,TimeUnit.SECONDS),results.get(1).get(10,TimeUnit.SECONDS));
            Collections.sort(codes);
            assertEquals(Arrays.asList(200,409), codes);
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM v2_saas_staff_shift",Integer.class));
        } finally {
            begin.countDown();
            pool.shutdownNow();
        }
    }

    @Test void springRefusesAllThreeDomainWritesOutsideProposalTransaction() {
        TransactionInterceptor mandatory = new TransactionInterceptor(new DataSourceTransactionManager(ds),
                new AnnotationTransactionAttributeSource());
        List<MerchantOperationHandler> actions = Arrays.asList(
                new DishStockAdjustment(jdbc, mock(DishMenuPushService.class)),
                new StaffSchedule(jdbc),
                new MarketingDraft(mock(FirstOrderCampaignService.class),jdbc));
        for (MerchantOperationHandler action : actions) {
            ProxyFactory factory = new ProxyFactory(action);
            factory.addAdvice(mandatory);
            MerchantOperationHandler proxy = (MerchantOperationHandler) factory.getProxy();
            assertThrows(IllegalTransactionStateException.class, () -> proxy.execute(ctx,"outside",Collections.emptyMap()));
        }
    }

    @Test void campaignReadbackIsDraftAndKeepsExactAmounts() throws Exception {
        jdbc.execute("CREATE TABLE t_first_order_campaign(id BIGINT AUTO_INCREMENT PRIMARY KEY,shop_id INT,name VARCHAR(80),campaign_type VARCHAR(20),threshold_amount DECIMAL(12,2),discount_value DECIMAL(12,2),discount_desc VARCHAR(80),start_time TIMESTAMP,end_time TIMESTAMP,status VARCHAR(20),version INT,updated_at TIMESTAMP,created_at TIMESTAMP)");
        MybatisConfiguration config=new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(false);
        config.addMapper(FirstOrderCampaignMapper.class);
        MybatisSqlSessionFactoryBean factory=new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);factory.setConfiguration(config);
        FirstOrderCampaignService campaigns=new FirstOrderCampaignService();
        ReflectionTestUtils.setField(campaigns,"campaignMapper",new SqlSessionTemplate(factory.getObject()).getMapper(FirstOrderCampaignMapper.class));
        MarketingDraft action=new MarketingDraft(campaigns,jdbc);
        Map<String,Object> args=new HashMap<>();
        args.put("name","夜宵首单");args.put("thresholdFen",5050);args.put("discountFen",555);
        args.put("startsAt","2026-12-01T18:00");args.put("endsAt","2026-12-08T02:00");
        Map<String,Object> receipt=tx.execute(t -> action.execute(ctx,"draft-a",args));
        assertEquals("DRAFT",receipt.get("status"));
        assertEquals("5.55",jdbc.queryForObject("SELECT discount_value FROM t_first_order_campaign",java.math.BigDecimal.class).toPlainString());
    }

    @Test void dishAiProfileBatchUpdateSupportsLiveV2SaasTenantIdColumnAndRejectsForeignTenant() {
        jdbc.execute("CREATE TABLE t_dish(id INT PRIMARY KEY,v2_saas_tenant_id BIGINT,name VARCHAR(80))");
        jdbc.execute("CREATE TABLE t_dish_shop(shop_id INT,dish_id INT,name_override VARCHAR(80),PRIMARY KEY(shop_id,dish_id))");
        jdbc.update("INSERT INTO t_dish VALUES(114,NULL,'油边王')");
        jdbc.update("INSERT INTO t_dish VALUES(115,1,'吊龙牛肉')");
        jdbc.update("INSERT INTO t_dish VALUES(200,2,'他店菜品')");
        jdbc.update("INSERT INTO t_dish_shop VALUES(135,114,NULL)");
        jdbc.update("INSERT INTO t_dish_shop VALUES(135,115,NULL)");
        jdbc.update("INSERT INTO t_dish_shop VALUES(135,200,NULL)");

        com.lanf.ai.service.IDishFoodProfileService profileService = mock(com.lanf.ai.service.IDishFoodProfileService.class);
        when(profileService.batchSaveProfiles(eq(135), anyList())).thenReturn(2);
        DishAiProfileBatchUpdate action = new DishAiProfileBatchUpdate(jdbc, profileService);

        Map<String, Object> item1 = new LinkedHashMap<>();
        item1.put("dishId", 114);
        item1.put("dishName", "油边王");
        item1.put("nonSpicyAvailable", true);
        Map<String, Object> item2 = new LinkedHashMap<>();
        item2.put("dishId", 115);
        item2.put("nonSpicyAvailable", true);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("reason", "批量初始化配餐画像");
        args.put("profiles", Arrays.asList(item1, item2));

        Map<String, Object> receipt = tx.execute(t -> action.execute(ctx, "prop-1", args));
        assertEquals(2, ((Number) receipt.get("appliedCount")).intValue());
        assertEquals(Arrays.asList("油边王(#114)", "吊龙牛肉(#115)"), receipt.get("dishLabels"));

        // 跨租户菜品（v2_saas_tenant_id = 2）必须被拒绝
        Map<String, Object> foreignItem = new LinkedHashMap<>();
        foreignItem.put("dishId", 200);
        foreignItem.put("nonSpicyAvailable", true);
        Map<String, Object> foreignArgs = new LinkedHashMap<>();
        foreignArgs.put("reason", "越权测试");
        foreignArgs.put("profiles", Collections.singletonList(foreignItem));
        assertThrows(IllegalArgumentException.class, () -> action.validate(ctx, foreignArgs));
    }
}
