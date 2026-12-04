package com.lanf.service.impl;

import com.lanf.entity.Order;
import com.lanf.service.IOrderService;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.lanf.service.ITakeoutDeliveryService;
import com.lanf.service.IShopTakeoutConfigService;
import com.lanf.service.IShopService;
import com.lanf.service.IUserAddressService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.service.TakeoutDispatchAlertService;
import com.lanf.config.ZsqSystemSettings;
import com.lanf.controller.OrderController;
import org.springframework.test.util.ReflectionTestUtils;
import com.lanf.service.IOrderDetailService;
import org.springframework.mock.web.MockHttpServletRequest;
import com.lanf.interceptor.UserIdentityInterceptor;
import com.lanf.entity.R;
import com.lanf.service.TakeoutDeliveryStatusNotifier;
import com.lanf.entity.TakeoutDelivery;
import com.lanf.integration.remote.dto.ZsqCancelResult;
import com.lanf.integration.service.ZsqDeliveryService;
import com.lanf.integration.web.dto.ZsqRiderTrackingResponse;
import com.lanf.service.CourierCancellationRecovery;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierCancellationRecoveryMySqlTest {
    static class Fixture {
        final String database;
        final JdbcTemplate jdbc;
        final CourierCancellationRecovery recovery;
        final DataSourceTransactionManager manager;
        Fixture(ZsqDeliveryService remote) {
            String port = System.getenv("WI136_MYSQL_PORT");
            assertNotNull(port, "Requires isolated WI136 database");
            String url = "jdbc:mysql://127.0.0.1:"+port+"/";
            String suffix = "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
            String db = "wi136_"+ UUID.randomUUID().toString().replace("-","");
            database = db;
            JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(url+"wi126_synthetic"+suffix,"root",""));
            assertEquals(Paths.get(System.getenv("WI136_MYSQL_DATADIR")).normalize(),
                    Paths.get(admin.queryForObject("SELECT @@datadir", String.class)).normalize());
            admin.execute("CREATE DATABASE "+db);
            DriverManagerDataSource data = new DriverManagerDataSource(url+db+suffix,"root","");
            jdbc = new JdbcTemplate(data);
            manager = new DataSourceTransactionManager(data);
            recovery = new CourierCancellationRecovery(jdbc,manager,remote,mock(TakeoutDeliveryStatusNotifier.class));
            jdbc.execute("CREATE TABLE t_order(id INT PRIMARY KEY,shop_id INT,paid DECIMAL(10,2),refunded DECIMAL(10,2),transac_status VARCHAR(20) DEFAULT 'unsettled',order_receiving VARCHAR(20),off_time DATETIME,dineInOrTakeOut VARCHAR(10) DEFAULT '外卖')");
            jdbc.execute("CREATE TABLE t_takeout_delivery(id BIGINT PRIMARY KEY,order_id INT,shop_id INT,order_no VARCHAR(32),"
                    + "zsq_open_order_id BIGINT,zsq_dispatch_attempts INT,zsq_parent_order_no VARCHAR(64),"
                    + "dispatch_status VARCHAR(32),zsq_dispatch_status VARCHAR(32),zsq_phase VARCHAR(32),"
                    + "zsq_liability_fee DECIMAL(10,2),zsq_cancel_prompt VARCHAR(512),zsq_cancel_json TEXT,zsq_last_error VARCHAR(512))");
            try {
                jdbc.execute(StreamUtils.copyToString(new ClassPathResource(
                        "db/migration/V093__courier_cancellation_recovery.sql").getInputStream(), StandardCharsets.UTF_8));
                jdbc.execute(StreamUtils.copyToString(new ClassPathResource(
                        "db/migration/V094__courier_pending_dispatch_cancellation.sql").getInputStream(), StandardCharsets.UTF_8));
                String migrations = StreamUtils.copyToString(new ClassPathResource(
                        "db/migration/V095__courier_dispatch_source.sql").getInputStream(),StandardCharsets.UTF_8);
                for (String statement : migrations.split(";")) if (!statement.trim().isEmpty()) jdbc.execute(statement);
            } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        }
        void source(TakeoutDelivery d) {
            d.setId(1L);
            d.setShop_id(7);
            jdbc.update("INSERT INTO t_order(id,shop_id,paid,refunded) VALUES(?,7,55.00,3.00)",d.getOrder_id());
            jdbc.update("INSERT INTO t_takeout_delivery(id,order_id,shop_id,zsq_open_order_id,zsq_dispatch_attempts,"
                    + "zsq_parent_order_no,dispatch_status,zsq_dispatch_status) VALUES(1,?,7,?,?,?,?,?)",
                    d.getOrder_id(),d.getZsq_open_order_id(),d.getZsq_dispatch_attempts(),
                    d.getZsq_parent_order_no(),d.getDispatch_status(),d.getZsq_dispatch_status());
        }
        void due() { jdbc.update("UPDATE t_courier_cancellation SET next_query_at=NOW(6)"); }
        String state() { return jdbc.queryForObject("SELECT state FROM t_courier_cancellation",String.class); }
    }

    private TakeoutDelivery original(Fixture db) {
        TakeoutDelivery d = new TakeoutDelivery();
        d.setOrder_id(1); d.setZsq_open_order_id(42L); d.setZsq_parent_order_no("batch-A");
        d.setDispatch_status("delivering"); d.setZsq_dispatch_status("dispatched");
        db.source(d);
        return d;
    }

    private ZsqRiderTrackingResponse tracking(String phase) {
        ZsqRiderTrackingResponse t = new ZsqRiderTrackingResponse(); t.setOpenOrderId(42L);
        ZsqRiderTrackingResponse.EffectiveState state = new ZsqRiderTrackingResponse.EffectiveState();
        state.setPhase(phase); state.setParentOrderNo("batch-A"); t.setEffectiveState(state); return t;
    }

    @Test void crashAfterSendRecoversByQueryWithLeaseAndPreservesMoney() throws Exception {
        ZsqDeliveryService remote=mock(ZsqDeliveryService.class);
        Fixture db=new Fixture(remote); TakeoutDelivery d=original(db);
        when(remote.cancelTakeawayOrderWithConfig(42L,"batch-A",true)).thenAnswer(i -> {
            assertEquals("REQUESTED",db.state()); throw new AssertionError("simulated loss of sender process");
        });
        assertThrows(AssertionError.class,()->db.recovery.request(7,d,true));
        assertEquals("REQUESTED",db.recovery.request(7,d,true).getCancellationState());
        assertThrows(IllegalStateException.class,()->db.recovery.request(8,d,true));
        assertThrows(IllegalStateException.class,()->db.recovery.reserveDispatch(7,d));
        when(remote.getRiderTrackingWithConfig(42L)).thenReturn(tracking("TO_USER"),tracking("CANCELLED"));
        CourierCancellationRecovery restarted=new CourierCancellationRecovery(db.jdbc,db.manager,remote,mock(TakeoutDeliveryStatusNotifier.class));
        db.due(); ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            Future<?> one=pool.submit(restarted::recover), two=pool.submit(restarted::recover);
            one.get(10,TimeUnit.SECONDS); two.get(10,TimeUnit.SECONDS);
        } finally {pool.shutdownNow();}
        assertEquals("UNKNOWN",db.state());verify(remote,times(1)).getRiderTrackingWithConfig(42L);
        db.jdbc.update("UPDATE t_courier_cancellation SET lease_token='crashed-query-worker'");
        db.due(); restarted.recover();
        assertEquals("CONFIRMED",db.state());
        assertEquals("cancelled",db.jdbc.queryForObject("SELECT dispatch_status FROM t_takeout_delivery",String.class));
        assertNull(db.jdbc.queryForObject("SELECT zsq_liability_fee FROM t_takeout_delivery",java.math.BigDecimal.class));
        assertEquals("55.00/3.00",db.jdbc.queryForObject("SELECT CONCAT(paid,'/',refunded) FROM t_order",String.class));
        verify(remote,times(1)).cancelTakeawayOrderWithConfig(42L,"batch-A",true);
    }

    @Test void customerUnpaidOrderCommitsIndependentlyOfUnconfirmedCourier() {
        ZsqDeliveryService remote=mock(ZsqDeliveryService.class); Fixture db=new Fixture(remote); TakeoutDelivery d=original(db);
        db.jdbc.update("UPDATE t_order SET paid=0,refunded=0");
        Order order=new Order();
        order.setId(1);order.setShop_id(7);order.setOrder_no("unpaid");order.setDineInOrTakeOut("外卖");order.setTransac_status("unsettled");
        IOrderService orders=mock(IOrderService.class);
        when(orders.getOne(any())).thenReturn(order);when(orders.getById(1)).thenReturn(order);
        when(orders.update(any(Wrapper.class)))
                .thenAnswer(i->db.jdbc.update("UPDATE t_order SET transac_status='cancelled' WHERE id=1 AND transac_status='unsettled'")==1);
        ITakeoutDeliveryService deliveries=mock(ITakeoutDeliveryService.class);
        when(deliveries.getByOrderId(1)).thenReturn(d);
        TakeoutZsqIntegrationServiceImpl service=new TakeoutZsqIntegrationServiceImpl(deliveries,orders,
                mock(IShopTakeoutConfigService.class),mock(IShopService.class),
                mock(IUserAddressService.class),remote,new ObjectMapper(),
                mock(TakeoutDispatchAlertService.class),mock(ZsqSystemSettings.class),db.recovery);
        OrderController controller=new OrderController();
        ReflectionTestUtils.setField(controller,"orderService",orders);
        ReflectionTestUtils.setField(controller,"orderDetailService",mock(IOrderDetailService.class));
        ReflectionTestUtils.setField(controller,"shopService",mock(IShopService.class));
        ReflectionTestUtils.setField(controller,"takeoutDeliveryService",deliveries);
        ReflectionTestUtils.setField(controller,"takeoutZsqIntegrationService",service);
        MockHttpServletRequest request=new MockHttpServletRequest();
        request.setAttribute(UserIdentityInterceptor.ATTR_USER_OPENID,"owner");
        java.util.Map<String,Object> body=new java.util.HashMap<>();body.put("order_no","unpaid");body.put("shop_id",7);
        when(remote.cancelTakeawayOrderWithConfig(42L,"batch-A",true)).thenAnswer(i->{
            assertEquals("cancelled",db.jdbc.queryForObject("SELECT transac_status FROM t_order",String.class));
            return null;
        });
        R result=new TransactionTemplate(db.manager).execute(tx->controller.cancelOrder(body,request));
        assertEquals(0,result.get("code"));
        assertEquals("UNKNOWN",db.state());
        assertEquals("delivering",db.jdbc.queryForObject("SELECT dispatch_status FROM t_takeout_delivery",String.class));
        assertEquals("0.00/0.00",db.jdbc.queryForObject("SELECT CONCAT(paid,'/',refunded) FROM t_order",String.class));
    }

    @Test void rolledBackCustomerCancellationCannotContactProvider() {
        ZsqDeliveryService remote=mock(ZsqDeliveryService.class);
        Fixture db=new Fixture(remote); TakeoutDelivery d=original(db);
        new TransactionTemplate(db.manager).executeWithoutResult(tx->{
            assertEquals("REQUESTED",db.recovery.request(7,d,true).getCancellationState());
            verifyNoInteractions(remote);
            tx.setRollbackOnly();
        });
        assertEquals(0,db.jdbc.queryForObject("SELECT COUNT(*) FROM t_courier_cancellation",Integer.class));
        verifyNoInteractions(remote);
    }

    @Test void newDispatchGetsDistinctGenerationBeforeNetwork() {
        ZsqDeliveryService remote=mock(ZsqDeliveryService.class); Fixture db=new Fixture(remote); TakeoutDelivery d=original(db);
        ZsqCancelResult ok=new ZsqCancelResult();ok.setSuccess(true);ok.setLiabilityFeeYuan(new java.math.BigDecimal("2.50"));
        when(remote.cancelTakeawayOrderWithConfig(42L,"batch-A",true)).thenReturn(ok);
        db.recovery.request(7,d,true);d.setZsq_dispatch_status("cancelled");
        db.recovery.attach(java.util.Collections.singleton(d));assertNotNull(d.getCancellation());
        assertThrows(IllegalStateException.class,()->db.recovery.reserveDispatch(7,d));
        d.setDispatch_status(db.jdbc.queryForObject("SELECT dispatch_status FROM t_takeout_delivery",String.class));
        db.recovery.reserveDispatch(7,d);
        assertEquals(1,d.getZsq_dispatch_attempts());
        assertEquals(1,db.jdbc.queryForObject("SELECT zsq_dispatch_attempts FROM t_takeout_delivery",Integer.class));
        assertNull(db.jdbc.queryForObject("SELECT zsq_liability_fee FROM t_takeout_delivery",java.math.BigDecimal.class));
        db.recovery.attach(java.util.Collections.singleton(d));assertNull(d.getCancellation());
    }

    @Test void authorizedMerchantCompletionChangesOnlyFulfillmentAndOrderReceiving() {
        Fixture db=new Fixture(mock(ZsqDeliveryService.class));TakeoutDelivery d=original(db);
        assertFalse(db.recovery.updateMerchantStatus(8,d,"completed"));
        assertTrue(db.recovery.updateMerchantStatus(7,d,"completed"));
        assertEquals("completed/dispatched/42/batch-A",db.jdbc.queryForObject(
                "SELECT CONCAT_WS('/',dispatch_status,zsq_dispatch_status,zsq_open_order_id,zsq_parent_order_no) FROM t_takeout_delivery",String.class));
        assertEquals("off_order/55.00/3.00",db.jdbc.queryForObject(
                "SELECT CONCAT_WS('/',order_receiving,paid,refunded) FROM t_order",String.class));
        assertNotNull(db.jdbc.queryForObject("SELECT off_time FROM t_order",java.sql.Timestamp.class));
    }

    @Test void olderCustomerTransactionReusesOperationCommittedAfterItsSnapshot() {
        ZsqDeliveryService remote=mock(ZsqDeliveryService.class);Fixture db=new Fixture(remote);TakeoutDelivery d=original(db);
        ExecutorService other=Executors.newSingleThreadExecutor();
        try {
            new TransactionTemplate(db.manager).executeWithoutResult(tx->{
                assertEquals(0,db.jdbc.queryForObject("SELECT COUNT(*) FROM t_courier_cancellation",Integer.class));
                String id=java.util.concurrent.CompletableFuture.supplyAsync(()->db.recovery.request(7,d,true).getOperationId(),other).join();
                assertEquals(id,db.recovery.request(7,d,true).getOperationId());
            });
        } finally {other.shutdownNow();}
        verify(remote,times(1)).cancelTakeawayOrderWithConfig(42L,"batch-A",true);
    }

    @Test void restartedWorkersSendBoundFirstCancellationOnlyOnce() throws Exception {
        ZsqDeliveryService provider=mock(ZsqDeliveryService.class);Fixture db=new Fixture(provider);
        TakeoutDelivery d=new TakeoutDelivery();d.setOrder_id(1);d.setDispatch_status("accepted");d.setZsq_dispatch_status("pending");
        d.setZsq_dispatch_attempts(1);db.source(d);
        String id=db.recovery.request(7,d,false).getOperationId();
        assertEquals("WAIT_DISPATCH",db.state());
        db.recovery.attach(java.util.Collections.singleton(d));assertEquals(id,d.getCancellation().getOperationId());
        assertFalse(d.getCancellation().isCanRedispatch());
        d.setZsq_open_order_id(88L);d.setZsq_parent_order_no("new");d.setZsq_dispatch_status("dispatched");
        db.recovery.publishDispatch(d,true,()->db.jdbc.update("UPDATE t_takeout_delivery SET zsq_open_order_id=88,"
                + "zsq_parent_order_no='new',zsq_dispatch_status='dispatched'")==1);
        assertEquals("READY_TO_SEND",db.state());verifyNoInteractions(provider);
        CourierCancellationRecovery restarted=new CourierCancellationRecovery(db.jdbc,db.manager,provider,mock(TakeoutDeliveryStatusNotifier.class));
        ZsqCancelResult ok=new ZsqCancelResult();ok.setSuccess(true);
        when(provider.cancelTakeawayOrderWithConfig(88L,"new",true)).thenReturn(ok);
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            Future<?> first=pool.submit(restarted::recover), second=pool.submit(db.recovery::recover);
            first.get(15,TimeUnit.SECONDS);second.get(15,TimeUnit.SECONDS);
        } finally {pool.shutdownNow();}
        verify(provider,times(1)).cancelTakeawayOrderWithConfig(88L,"new",true);
        assertEquals("CONFIRMED",db.state());
    }

    @Test void cancelledOrderCannotStartANewDispatchGeneration() {
        Fixture db=new Fixture(mock(ZsqDeliveryService.class));TakeoutDelivery d=original(db);
        db.jdbc.update("UPDATE t_order SET transac_status='cancelled'");
        assertThrows(IllegalStateException.class,()->db.recovery.reserveDispatch(7,d));
        assertEquals("dispatched",db.jdbc.queryForObject("SELECT zsq_dispatch_status FROM t_takeout_delivery",String.class));
    }

    @Test void negativeAndNullResponsesRetainEvidenceAndScopedReadModel() {
        ZsqDeliveryService remote=mock(ZsqDeliveryService.class);
        Fixture db=new Fixture(remote); TakeoutDelivery d=original(db);
        when(remote.cancelTakeawayOrderWithConfig(42L,"batch-A",true)).thenReturn(null);
        ZsqCancelResult pending=db.recovery.request(7,d,true);
        assertEquals("UNKNOWN",pending.getCancellationState()); assertNull(pending.getLiabilityFeeYuan());
        db.recovery.attach(java.util.Collections.singleton(d));
        assertEquals(pending.getOperationId(),d.getCancellation().getOperationId());
        assertFalse(d.getCancellation().isCanRedispatch()); assertNull(d.getCancellation().getLastQueryAt());
        when(remote.getRiderTrackingWithConfig(42L)).thenReturn(tracking("TO_USER"));
        db.due();db.recovery.recover();
        assertEquals("平台未返回取消结果",db.jdbc.queryForObject("SELECT send_error FROM t_courier_cancellation",String.class));
        db.recovery.attach(java.util.Collections.singleton(d));
        assertNotNull(d.getCancellation().getLastQueryAt());
        TakeoutDelivery other=new TakeoutDelivery();other.setId(1L);other.setShop_id(8);other.setOrder_id(1);other.setZsq_open_order_id(42L);
        db.recovery.attach(java.util.Collections.singleton(other)); assertNull(other.getCancellation());
        assertEquals("delivering",db.jdbc.queryForObject("SELECT dispatch_status FROM t_takeout_delivery",String.class));
    }

    @Test void expiredWorkerCannotOverrideNewLeaseAndProviderReceiptRetainsFee() throws Exception {
        ZsqDeliveryService remote=mock(ZsqDeliveryService.class);
        Fixture db=new Fixture(remote); TakeoutDelivery d=original(db);
        when(remote.cancelTakeawayOrderWithConfig(42L,"batch-A",true)).thenThrow(new IllegalStateException("provider unavailable"));
        db.recovery.request(7,d,true);
        CountDownLatch started=new CountDownLatch(1), release=new CountDownLatch(1);
        when(remote.getRiderTrackingWithConfig(42L)).thenAnswer(i->{
            started.countDown();assertTrue(release.await(10,TimeUnit.SECONDS));return tracking("CANCELLED");
        }).thenReturn(tracking("TO_USER"));
        ExecutorService pool=Executors.newSingleThreadExecutor();
        try {
            db.due();Future<?> old=pool.submit(db.recovery::recover);assertTrue(started.await(10,TimeUnit.SECONDS));
            db.due();db.recovery.recover();release.countDown();old.get(10,TimeUnit.SECONDS);
            assertEquals("UNKNOWN",db.state());
        } finally { release.countDown();pool.shutdownNow(); }
        ZsqDeliveryService positive=mock(ZsqDeliveryService.class);Fixture another=new Fixture(positive);
        TakeoutDelivery original=original(another);
        ZsqCancelResult receipt=new ZsqCancelResult();receipt.setSuccess(true);
        receipt.setLiabilityFeeYuan(new java.math.BigDecimal("3.17"));
        receipt.setRawCancel(java.util.Collections.singletonMap("charge","3.17"));
        when(positive.cancelTakeawayOrderWithConfig(42L,"batch-A",true)).thenReturn(receipt);
        assertEquals("3.17",another.recovery.request(7,original,true).getLiabilityFeeYuan().toPlainString());
        assertEquals("3.17",another.jdbc.queryForObject("SELECT JSON_UNQUOTE(JSON_EXTRACT(zsq_cancel_json,'$.charge')) FROM t_takeout_delivery",String.class));
    }

    public static class CrashSender {
        public static void main(String[] args) {
            if (!args[0].matches("wi136_[0-9a-f]{32}")) throw new IllegalArgumentException("unexpected database");
            String url = "jdbc:mysql://127.0.0.1:" + System.getenv("WI136_MYSQL_PORT") + "/" + args[0]
                    + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
            DriverManagerDataSource source = new DriverManagerDataSource(url,"root","");
            JdbcTemplate jdbc = new JdbcTemplate(source);
            assertEquals(Paths.get(System.getenv("WI136_MYSQL_DATADIR")).normalize(),
                    Paths.get(jdbc.queryForObject("SELECT @@datadir",String.class)).normalize());
            ZsqDeliveryService remote = mock(ZsqDeliveryService.class);
            when(remote.cancelTakeawayOrderWithConfig(42L,"batch-A",true)).thenAnswer(i -> {
                jdbc.update("INSERT INTO test_provider_receipt VALUES(42)");
                Runtime.getRuntime().halt(23);
                return null;
            });
            CourierCancellationRecovery recovery = new CourierCancellationRecovery(jdbc,new DataSourceTransactionManager(source),remote,mock(TakeoutDeliveryStatusNotifier.class));
            TakeoutDelivery d = new TakeoutDelivery(); d.setId(1L); d.setShop_id(7); d.setOrder_id(1);
            d.setZsq_open_order_id(42L); d.setZsq_parent_order_no("batch-A");
            recovery.request(7,d,true);
        }
    }

    @Test void terminatedJvmLeavesDurableClaimAndFreshWorkerOnlyQueries() throws Exception {
        ZsqDeliveryService remote = mock(ZsqDeliveryService.class);
        Fixture db = new Fixture(remote); TakeoutDelivery d = original(db);
        db.jdbc.execute("CREATE TABLE test_provider_receipt(open_id BIGINT PRIMARY KEY)");
        // A manifest keeps the independently launched JVM command short on Windows.
        java.util.jar.Manifest manifest = new java.util.jar.Manifest();
        manifest.getMainAttributes().put(java.util.jar.Attributes.Name.MANIFEST_VERSION,"1.0");
        String classpath = java.util.Arrays.stream(System.getProperty("surefire.test.class.path").split(java.io.File.pathSeparator))
                .map(x -> new java.io.File(x).toURI().toASCIIString()).collect(java.util.stream.Collectors.joining(" "));
        manifest.getMainAttributes().put(java.util.jar.Attributes.Name.CLASS_PATH,classpath);
        java.nio.file.Path cp = java.nio.file.Files.createTempFile("wi136-test-cp-",".jar");
        java.nio.file.Path childLog = java.nio.file.Files.createTempFile("wi136-courier-sender-",".log");
        try {
            try (java.util.jar.JarOutputStream out = new java.util.jar.JarOutputStream(java.nio.file.Files.newOutputStream(cp),manifest)) {}
            String jvm = Paths.get(System.getProperty("java.home"),"bin","java").toString();
            Process sender = new ProcessBuilder(jvm,"-cp",cp.toString(),CrashSender.class.getName(),db.database)
                    .redirectErrorStream(true).redirectOutput(childLog.toFile()).start();
            try {
                assertTrue(sender.waitFor(30,TimeUnit.SECONDS));
                assertEquals(23,sender.exitValue(),new String(java.nio.file.Files.readAllBytes(childLog),StandardCharsets.UTF_8));
            } finally { if (sender.isAlive()) sender.destroyForcibly(); }
        } finally { java.nio.file.Files.deleteIfExists(cp); java.nio.file.Files.deleteIfExists(childLog); }
        assertEquals("REQUESTED",db.state());
        assertEquals(1,db.jdbc.queryForObject("SELECT COUNT(*) FROM test_provider_receipt",Integer.class));
        assertEquals("REQUESTED",db.recovery.request(7,d,true).getCancellationState());
        when(remote.getRiderTrackingWithConfig(42L)).thenReturn(tracking("CANCELLED"));
        db.due(); db.recovery.recover(); assertEquals("CONFIRMED",db.state());
        verify(remote,never()).cancelTakeawayOrderWithConfig(anyLong(),anyString(),anyBoolean());
    }

    @Test void commitsBeforeSendAndLateResultCannotOverwriteNewDelivery() throws Exception {
        ZsqDeliveryService remote=mock(ZsqDeliveryService.class);
        Fixture db=new Fixture(remote); TakeoutDelivery d=original(db);
        CountDownLatch sent=new CountDownLatch(1), release=new CountDownLatch(1);
        when(remote.cancelTakeawayOrderWithConfig(42L,"batch-A",true)).thenAnswer(i->{
            assertEquals("REQUESTED",db.state()); sent.countDown(); assertTrue(release.await(10,TimeUnit.SECONDS));
            ZsqCancelResult ok=new ZsqCancelResult();ok.setSuccess(true);return ok;
        });
        ExecutorService pool=Executors.newSingleThreadExecutor();
        try {
            Future<?> first=pool.submit(()->new TransactionTemplate(db.manager).execute(tx->db.recovery.request(7,d,true)));
            assertTrue(sent.await(10,TimeUnit.SECONDS));
            assertEquals("REQUESTED",db.recovery.request(7,d,true).getCancellationState());
            db.jdbc.update("UPDATE t_takeout_delivery SET zsq_parent_order_no='batch-B',zsq_dispatch_attempts=2");
            release.countDown(); first.get(10,TimeUnit.SECONDS);
        } finally { release.countDown();pool.shutdownNow(); }
        assertEquals("CONFIRMED",db.state());
        assertEquals("delivering",db.jdbc.queryForObject("SELECT dispatch_status FROM t_takeout_delivery",String.class));
        verify(remote,times(1)).cancelTakeawayOrderWithConfig(42L,"batch-A",true);
    }
}
