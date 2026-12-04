package com.lanf.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.config.ZsqSystemSettings;
import com.lanf.entity.Order;
import com.lanf.entity.ShopTakeoutConfig;
import com.lanf.entity.TakeoutDelivery;
import com.lanf.integration.exception.ZsqApiException;
import com.lanf.integration.remote.dto.ZsqCancelResult;
import com.lanf.integration.service.ZsqDeliveryService;
import com.lanf.integration.web.dto.ZsqRiderTrackingResponse;
import com.lanf.integration.web.dto.ZsqTakeawayDispatchResult;
import com.lanf.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierReusedDispatchMySqlTest {
    private final ZsqDeliveryService provider = mock(ZsqDeliveryService.class);
    private final CourierCancellationRecoveryMySqlTest.Fixture db = new CourierCancellationRecoveryMySqlTest.Fixture(provider);
    private final CountDownLatch entered = new CountDownLatch(1), reply = new CountDownLatch(1);

    private TakeoutZsqIntegrationServiceImpl service(boolean losePublication) {
        TakeoutDelivery d=new TakeoutDelivery();
        d.setOrder_id(1); d.setShop_id(7); d.setZsq_open_order_id(42L); d.setZsq_parent_order_no("old-parent");
        d.setDispatch_status("dispatch_failed"); d.setZsq_dispatch_status("failed"); db.source(d);
        IOrderService orders=mock(IOrderService.class);
        Order o=new Order();o.setId(1);o.setShop_id(7);o.setDineInOrTakeOut("外卖");o.setSett_amount(10D);
        when(orders.getById(1)).thenReturn(o);
        ITakeoutDeliveryService deliveries=mock(ITakeoutDeliveryService.class);
        when(deliveries.getByOrderId(1)).thenAnswer(i->db.jdbc.queryForObject("SELECT * FROM t_takeout_delivery WHERE id=1",(rs,n)->{
            TakeoutDelivery row=new TakeoutDelivery();row.setId(1L);row.setOrder_id(1);row.setShop_id(7);
            row.setZsq_open_order_id((Long)rs.getObject("zsq_open_order_id"));row.setZsq_parent_order_no(rs.getString("zsq_parent_order_no"));
            row.setZsq_dispatch_attempts(rs.getInt("zsq_dispatch_attempts"));row.setDispatch_status(rs.getString("dispatch_status"));
            row.setZsq_dispatch_status(rs.getString("zsq_dispatch_status"));row.setReceiver_phone("13800138000");row.setAddress_full("fixture");return row;
        }));
        when(deliveries.updateById(any())).thenAnswer(i->{
            TakeoutDelivery row=i.getArgument(0);
            if (losePublication && "dispatched".equals(row.getZsq_dispatch_status())) throw new AssertionError("sender stopped before publication");
            return db.jdbc.update("UPDATE t_takeout_delivery SET zsq_open_order_id=?,zsq_parent_order_no=?,dispatch_status=?,zsq_dispatch_status=? WHERE id=1",
                    row.getZsq_open_order_id(),row.getZsq_parent_order_no(),row.getDispatch_status(),row.getZsq_dispatch_status())==1;
        });
        IShopTakeoutConfigService configs=mock(IShopTakeoutConfigService.class);ShopTakeoutConfig config=new ShopTakeoutConfig();
        config.setZsq_from_address_id(1L);when(configs.resolveForShop(7)).thenReturn(config);
        return new TakeoutZsqIntegrationServiceImpl(deliveries,orders,configs,mock(IShopService.class),mock(IUserAddressService.class),
                provider,new ObjectMapper(),mock(TakeoutDispatchAlertService.class),mock(ZsqSystemSettings.class),db.recovery);
    }

    private String cancelDuringDispatch(TakeoutZsqIntegrationServiceImpl service) throws Exception {
        ExecutorService executor=Executors.newSingleThreadExecutor();
        try {
            Future<?> run=executor.submit(()->service.dispatchToZsq(1,false));
            assertTrue(entered.await(15,TimeUnit.SECONDS));
            ZsqCancelResult pending=new TransactionTemplate(db.manager).execute(tx->service.cancelZsqForOrder(1,"用户取消",false));
            assertNotNull(pending.getOperationId());
            reply.countDown();assertThrows(ExecutionException.class,()->run.get(15,TimeUnit.SECONDS));
            return pending.getOperationId();
        } finally {reply.countDown();executor.shutdownNow();}
    }

    private ZsqRiderTrackingResponse tracking(String parent) {
        Map<String,Object> log=new HashMap<>();log.put("id",101L);log.put("title","配送下单");log.put("openOrderId",42L);log.put("deliveryParentOrderNo",parent);
        ZsqRiderTrackingResponse t=new ZsqRiderTrackingResponse();t.setOpenOrderId(42L);t.setOrderLogs(Collections.singletonList(log));
        ZsqRiderTrackingResponse.EffectiveState state=new ZsqRiderTrackingResponse.EffectiveState();
        state.setSource("ORDER_LOG");state.setEffectiveLogId(101L);state.setPhase("WAITING_RIDER");state.setParentOrderNo(parent);t.setEffectiveState(state);return t;
    }

    @Test void initialDispatchLossBeforeCancellationStillExplainsMissingId() throws Exception {
        verifyInitialLoss(false);
    }

    @Test void initialDispatchLossAfterCancellationStillExplainsMissingId() throws Exception {
        verifyInitialLoss(true);
    }

    private void verifyInitialLoss(boolean cancelBeforeLoss) throws Exception {
        TakeoutZsqIntegrationServiceImpl service=service(false);
        db.jdbc.update("UPDATE t_takeout_delivery SET zsq_open_order_id=NULL,zsq_parent_order_no=NULL WHERE id=1");
        when(provider.createTakeawayAndDispatchWithConfig(any())).thenAnswer(i->{
            entered.countDown();assertTrue(reply.await(15,TimeUnit.SECONDS));throw new AssertionError("worker stopped during initial dispatch");
        });
        if(cancelBeforeLoss) {
            cancelDuringDispatch(service);
        } else {
            reply.countDown();
            assertThrows(AssertionError.class,()->service.dispatchToZsq(1,false));
            assertNotNull(service.cancelZsqForOrder(1,"取消",false).getOperationId());
        }
        CourierCancellationRecovery restarted=new CourierCancellationRecovery(db.jdbc,db.manager,provider,mock(TakeoutDeliveryStatusNotifier.class));
        assertEquals(1,db.jdbc.queryForObject("SELECT COUNT(*) FROM t_courier_cancellation WHERE next_query_at BETWEEN requested_at+INTERVAL 59 SECOND AND requested_at+INTERVAL 61 SECOND",Integer.class));
        db.due();restarted.recover();restarted.recover();
        TakeoutDelivery current=new TakeoutDelivery();current.setId(1L);current.setOrder_id(1);current.setShop_id(7);current.setZsq_dispatch_attempts(1);
        restarted.attach(Collections.singletonList(current));
        assertNotNull(current.getCancellation().getReconciliationNote());
        assertTrue(current.getCancellation().getReconciliationNote().contains("编号"));
        verify(provider,times(1)).createTakeawayAndDispatchWithConfig(any());
        verify(provider,never()).getRiderTrackingWithConfig(anyLong());
        verify(provider,never()).cancelTakeawayOrderWithConfig(anyLong(),any(),anyBoolean());
    }

    @Test void knownReuseAfterTransportLossIsQueriedButAnotherParentCannotAuthorizeSend() throws Exception {
        TakeoutZsqIntegrationServiceImpl service=service(false);
        when(provider.dispatchOpenOrderWithConfig(eq(42L),any())).thenAnswer(i->{entered.countDown();assertTrue(reply.await(15,TimeUnit.SECONDS));throw new IllegalStateException("transport lost");});
        String id=cancelDuringDispatch(service);
        when(provider.getRiderTrackingWithConfig(42L)).thenReturn(tracking("unattributed"));
        db.due();db.recovery.recover();
        ZsqCancelResult status=service.cancelZsqForOrder(1,"重复",false);
        assertNotNull(status.getLastQueryAt(),"known reuse target must receive a read-only lookup");
        assertEquals(id,status.getOperationId());assertEquals("UNKNOWN",status.getCancellationState());
        assertTrue(status.getMessage().contains("核对"));verify(provider).getRiderTrackingWithConfig(42L);
        verify(provider,never()).cancelTakeawayOrderWithConfig(anyLong(),any(),anyBoolean());
    }

    @Test void missingReuseReplacedByUnidentifiedCreateNeverQueriesOrCancelsOldOpenOrder() throws Exception {
        TakeoutZsqIntegrationServiceImpl service=service(false);
        when(provider.dispatchOpenOrderWithConfig(eq(42L),any())).thenThrow(new ZsqApiException(404,"订单不存在","fixture"));
        when(provider.createTakeawayAndDispatchWithConfig(any())).thenAnswer(i->{entered.countDown();assertTrue(reply.await(15,TimeUnit.SECONDS));throw new IllegalStateException("new order response lost");});
        String id=cancelDuringDispatch(service);db.due();db.recovery.recover();
        ZsqCancelResult status=service.cancelZsqForOrder(1,"重复",false);
        assertEquals(id,status.getOperationId());assertTrue(status.getMessage().contains("编号"),"missing platform ID requires an explicit reconciliation reason");
        verify(provider,never()).getRiderTrackingWithConfig(anyLong());verify(provider,never()).cancelTakeawayOrderWithConfig(anyLong(),any(),anyBoolean());
    }

    @Test void onlyPersistedProviderBatchReceiptMatchingCurrentLookupCanReleaseFirstCancel() throws Exception {
        TakeoutZsqIntegrationServiceImpl service=service(true);
        when(provider.dispatchOpenOrderWithConfig(eq(42L),any())).thenAnswer(i->{
            entered.countDown();assertTrue(reply.await(15,TimeUnit.SECONDS));ZsqTakeawayDispatchResult result=new ZsqTakeawayDispatchResult();
            result.setDispatch(Collections.singletonMap("parentOrderNo","receipt-parent"));return result;
        });
        String id=cancelDuringDispatch(service);
        when(provider.getRiderTrackingWithConfig(42L)).thenReturn(tracking("wrong-parent"),tracking("receipt-parent"));
        ZsqCancelResult ok=new ZsqCancelResult();ok.setSuccess(true);when(provider.cancelTakeawayOrderWithConfig(42L,"receipt-parent",true)).thenReturn(ok);
        db.due();db.recovery.recover();verify(provider,never()).cancelTakeawayOrderWithConfig(anyLong(),any(),anyBoolean());
        db.due();db.recovery.recover();
        assertEquals("CONFIRMED",db.state(),"matching durable receipt must restore the original cancellation after publication loss");
        assertEquals(id,db.jdbc.queryForObject("SELECT id FROM t_courier_cancellation",String.class));
        verify(provider,times(1)).cancelTakeawayOrderWithConfig(42L,"receipt-parent",true);
    }
}
