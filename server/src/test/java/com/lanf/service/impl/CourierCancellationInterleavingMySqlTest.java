package com.lanf.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.config.ZsqSystemSettings;
import com.lanf.entity.Order;
import com.lanf.entity.ShopTakeoutConfig;
import com.lanf.entity.TakeoutDelivery;
import com.lanf.integration.remote.dto.ZsqCancelResult;
import com.lanf.integration.remote.dto.ZsqCreateOrderResult;
import com.lanf.integration.service.ZsqDeliveryService;
import com.lanf.integration.web.dto.ZsqRiderTrackingResponse;
import com.lanf.integration.web.dto.ZsqTakeawayDispatchResult;
import com.lanf.mapper.TakeoutDeliveryMapper;
import com.lanf.service.*;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Collections;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierCancellationInterleavingMySqlTest {
    private final ZsqDeliveryService remote = mock(ZsqDeliveryService.class);
    private final CourierCancellationRecoveryMySqlTest.Fixture db = new CourierCancellationRecoveryMySqlTest.Fixture(remote);
    private final IOrderService orders = mock(IOrderService.class);

    private TakeoutDelivery source(Long open, String parent, String phase) {
        Order order = new Order();
        order.setId(1); order.setShop_id(7); order.setDineInOrTakeOut("外卖"); order.setSett_amount(10D);
        when(orders.getById(1)).thenReturn(order);
        TakeoutDelivery d = new TakeoutDelivery();
        d.setOrder_id(1); d.setZsq_open_order_id(open); d.setZsq_parent_order_no(parent);
        d.setDispatch_status("accepted"); d.setZsq_dispatch_status(phase);
        db.source(d);
        return d;
    }

    @Test void staleMerchantUpdateCannotReplaceConfirmedOrNewerBatch() {
        TakeoutDelivery stale = source(42L,"A","dispatched");
        ZsqCancelResult ok = new ZsqCancelResult(); ok.setSuccess(true);
        when(remote.cancelTakeawayOrderWithConfig(42L,"A",true)).thenReturn(ok);
        db.recovery.request(7,stale,true);
        MybatisConfiguration config = new MybatisConfiguration();
        config.setEnvironment(new Environment("fixture",new JdbcTransactionFactory(),db.jdbc.getDataSource()));
        config.addMapper(TakeoutDeliveryMapper.class);
        try (SqlSession sql = new MybatisSqlSessionFactoryBuilder().build(config).openSession(true)) {
            TakeoutDeliveryServiceImpl merchant = spy(new TakeoutDeliveryServiceImpl());
            ReflectionTestUtils.setField(merchant,"baseMapper",sql.getMapper(TakeoutDeliveryMapper.class));
            ReflectionTestUtils.setField(merchant,"orderService",orders);
            ReflectionTestUtils.setField(merchant,"deliveryStatusNotifier",mock(TakeoutDeliveryStatusNotifier.class));
            ReflectionTestUtils.setField(merchant,"cancellationRecovery",db.recovery);
            doReturn(stale).when(merchant).getByOrderId(1);
            doReturn(stale).when(merchant).getById(1L);
            merchant.updateDispatchStatus(1,"delivering",7);
            assertEquals("cancelled",db.jdbc.queryForObject("SELECT dispatch_status FROM t_takeout_delivery",String.class),
                    "stale merchant write must preserve confirmed cancellation");
            db.jdbc.update("UPDATE t_takeout_delivery SET zsq_dispatch_attempts=2,zsq_parent_order_no='B',dispatch_status='accepted'");
            assertFalse(merchant.updateDispatchStatus(1,"completed",7));
            assertEquals("B",db.jdbc.queryForObject("SELECT zsq_parent_order_no FROM t_takeout_delivery",String.class));
            assertEquals("accepted",db.jdbc.queryForObject("SELECT dispatch_status FROM t_takeout_delivery",String.class));
        }
    }

    @Test void lateSenderErrorSurvivesQueryLease() throws Exception {
        lateSenderError(false);
    }

    @Test void lateSenderErrorSurvivesConfirmedOutcome() throws Exception {
        lateSenderError(true);
    }

    private void lateSenderError(boolean confirmFirst) throws Exception {
        TakeoutDelivery d = source(42L,"A","dispatched");
        CountDownLatch sending=new CountDownLatch(1),fail=new CountDownLatch(1),querying=new CountDownLatch(1),finish=new CountDownLatch(1);
        when(remote.cancelTakeawayOrderWithConfig(42L,"A",true)).thenAnswer(i->{
            sending.countDown();assertTrue(fail.await(15,TimeUnit.SECONDS));throw new IllegalStateException("original send indeterminate");
        });
        when(remote.getRiderTrackingWithConfig(42L)).thenAnswer(i->{
            querying.countDown();assertTrue(finish.await(15,TimeUnit.SECONDS));
            ZsqRiderTrackingResponse t=new ZsqRiderTrackingResponse();t.setOpenOrderId(42L);
            ZsqRiderTrackingResponse.EffectiveState e=new ZsqRiderTrackingResponse.EffectiveState();
            e.setPhase("CANCELLED");e.setParentOrderNo("A");t.setEffectiveState(e);return t;
        });
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            Future<?> sender=pool.submit(()->db.recovery.request(7,d,true));
            assertTrue(sending.await(15,TimeUnit.SECONDS));db.due();
            Future<?> query=pool.submit(db.recovery::recover);assertTrue(querying.await(15,TimeUnit.SECONDS));
            String lease=db.jdbc.queryForObject("SELECT lease_token FROM t_courier_cancellation",String.class);
            if(confirmFirst){finish.countDown();query.get(15,TimeUnit.SECONDS);}
            fail.countDown();sender.get(15,TimeUnit.SECONDS);
            assertEquals("original send indeterminate",db.jdbc.queryForObject("SELECT send_error FROM t_courier_cancellation",String.class),
                    "original send error must survive concurrent query");
            if(!confirmFirst)assertEquals(lease,db.jdbc.queryForObject("SELECT lease_token FROM t_courier_cancellation",String.class));
            finish.countDown();query.get(15,TimeUnit.SECONDS);assertEquals("CONFIRMED",db.state());
        } finally {fail.countDown();finish.countDown();pool.shutdownNow();}
    }

    @Test void customerCancellationDuringFirstDispatchBindsReturnedCourierExactlyOnce() throws Exception {
        TakeoutDelivery initial=source(null,null,"none");
        ITakeoutDeliveryService deliveries=mock(ITakeoutDeliveryService.class);
        when(deliveries.getByOrderId(1)).thenAnswer(i->db.jdbc.queryForObject("SELECT * FROM t_takeout_delivery WHERE id=1",(rs,n)->{
            TakeoutDelivery d=new TakeoutDelivery();d.setId(1L);d.setOrder_id(1);d.setShop_id(7);
            d.setZsq_open_order_id((Long)rs.getObject("zsq_open_order_id"));d.setZsq_parent_order_no(rs.getString("zsq_parent_order_no"));
            d.setZsq_dispatch_attempts(rs.getInt("zsq_dispatch_attempts"));d.setDispatch_status(rs.getString("dispatch_status"));
            d.setZsq_dispatch_status(rs.getString("zsq_dispatch_status"));d.setReceiver_phone("13800138000");d.setAddress_full("fixture");return d;
        }));
        when(deliveries.updateById(any())).thenAnswer(i->{
            TakeoutDelivery d=i.getArgument(0);return db.jdbc.update("UPDATE t_takeout_delivery SET zsq_open_order_id=?,"
                    + "zsq_parent_order_no=?,dispatch_status=?,zsq_dispatch_status=? WHERE id=1",d.getZsq_open_order_id(),
                    d.getZsq_parent_order_no(),d.getDispatch_status(),d.getZsq_dispatch_status())==1;
        });
        IShopTakeoutConfigService configs=mock(IShopTakeoutConfigService.class);
        ShopTakeoutConfig config=new ShopTakeoutConfig();config.setZsq_from_address_id(1L);when(configs.resolveForShop(7)).thenReturn(config);
        TakeoutZsqIntegrationServiceImpl service=new TakeoutZsqIntegrationServiceImpl(deliveries,orders,configs,mock(IShopService.class),
                mock(IUserAddressService.class),remote,new ObjectMapper(),mock(TakeoutDispatchAlertService.class),mock(ZsqSystemSettings.class),db.recovery);
        CountDownLatch reserved=new CountDownLatch(1),complete=new CountDownLatch(1);
        when(remote.createTakeawayAndDispatchWithConfig(any())).thenAnswer(i->{
            reserved.countDown();assertTrue(complete.await(15,TimeUnit.SECONDS));ZsqTakeawayDispatchResult r=new ZsqTakeawayDispatchResult();
            ZsqCreateOrderResult created=new ZsqCreateOrderResult();created.setId(77L);r.setOrder(created);
            r.setDispatch(Collections.singletonMap("parentOrderNo","first"));return r;
        });
        ZsqCancelResult ok=new ZsqCancelResult();ok.setSuccess(true);
        when(remote.cancelTakeawayOrderWithConfig(77L,"first",true)).thenReturn(ok);
        ExecutorService pool=Executors.newSingleThreadExecutor();
        try {
            Future<?> dispatch=pool.submit(()->service.dispatchToZsq(1,false));assertTrue(reserved.await(15,TimeUnit.SECONDS));
            ZsqCancelResult pending=new TransactionTemplate(db.manager).execute(tx->service.cancelZsqForOrder(1,"用户取消",false));
            assertNotNull(pending.getOperationId(),"in-flight first dispatch must retain customer cancellation intent");
            assertEquals("REQUESTED",pending.getCancellationState());assertFalse(pending.isSuccess());
            assertEquals(pending.getOperationId(),service.cancelZsqForOrder(1,"用户取消",false).getOperationId());
            verify(remote,never()).cancelTakeawayOrderWithConfig(anyLong(),anyString(),anyBoolean());
            complete.countDown();dispatch.get(15,TimeUnit.SECONDS);db.due();db.recovery.recover();
            assertEquals("CONFIRMED",db.state());assertEquals(77L,db.jdbc.queryForObject("SELECT open_order_id FROM t_courier_cancellation",Long.class));
            assertEquals(pending.getOperationId(),db.jdbc.queryForObject("SELECT id FROM t_courier_cancellation",String.class));
            verify(remote,times(1)).cancelTakeawayOrderWithConfig(77L,"first",true);
        } finally {complete.countDown();pool.shutdownNow();}
    }
}
