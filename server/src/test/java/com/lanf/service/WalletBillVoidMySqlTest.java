package com.lanf.service;
import com.lanf.entity.*;
import com.lanf.entity.Order;
import com.lanf.mapper.*;
import com.lanf.service.payment.impl.BillVoidServiceImpl;
import com.lanf.service.payment.model.*;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
/** Real wallet/clearing/payment SQL with actual bill-void financial orchestration. Other work-order persistence is mocked explicitly. */
public class WalletBillVoidMySqlTest {
    WalletRefundConservationMySqlTest fixture;
    BillVoidServiceImpl service;
    IOrderService orders;
    Order order;
    OrderVoidMapper voids;
    @BeforeAll static void start() throws Exception {
        WalletRefundConservationMySqlTest.start();
    }
    @AfterAll static void stop(){
        WalletRefundConservationMySqlTest.stop();
    }
    @BeforeEach void setup() throws Exception {
        fixture=new WalletRefundConservationMySqlTest();
        fixture.schema();
        fixture.settle();
        order=fixture.order();
        order.setTransac_status("success");
        order.setRevision(1);
        service=new BillVoidServiceImpl();
        orders=mock(IOrderService.class);
        voids=mock(OrderVoidMapper.class);
        OrderVoidStepMapper steps=mock(OrderVoidStepMapper.class);
        ReflectionTestUtils.setField(service,"orderService",orders);
        ReflectionTestUtils.setField(service,"paymentLedgerService",WalletRefundConservationMySqlTest.ledger);
        ReflectionTestUtils.setField(service,"walletRefundAuthority",WalletRefundConservationMySqlTest.authority);
        ReflectionTestUtils.setField(service,"orderVoidMapper",voids);
        ReflectionTestUtils.setField(service,"orderVoidStepMapper",steps);
        ReflectionTestUtils.setField(service,"dailyCloseSnapshotMapper",mock(DailyCloseSnapshotMapper.class));
        ReflectionTestUtils.setField(service,"tableService",mock(ITableService.class));
        when(orders.getOne(any())).thenReturn(order);
        when(orders.updateById(any())).thenAnswer(i->{
            Order o=i.getArgument(0);
            return WalletRefundConservationMySqlTest.db.update("UPDATE t_order SET transac_status=? WHERE id=1",o.getTransac_status())==1;
        }
        );
        when(voids.insert(any())).thenAnswer(i->{
            ((OrderVoid)i.getArgument(0)).setId(1L);
            return 1;
        }
        );
        when(voids.updateById(any())).thenReturn(1);
        when(steps.insert(any())).thenAnswer(i->{
            ((OrderVoidStep)i.getArgument(0)).setId(2L);
            return 1;
        }
        );
        when(steps.updateById(any())).thenReturn(1);
    }
    BillVoidSubmitRequest request(){
        BillVoidSubmitRequest r=new BillVoidSubmitRequest();
        r.setOrderNo("same-order");
        r.setReason("synthetic wallet source conservation");
        r.setOrderVersion(1);
        return r;
    }
    @Test void supportedPreviewAndSubmitRestoreActualSourceWalletAndGift(){
        BillVoidPreviewResponse p=service.preview(3,1,"same-order");
        assertTrue(p.getCanVoid());
        assertEquals(100d,p.getRemainingRefundAmount());
        BillVoidPreviewResponse.ChannelRefundPreview principal=p.getChannelRefunds().stream().filter(c->"balance_principal".equals(c.getChannel())).findFirst().get();
        BillVoidPreviewResponse.ChannelRefundPreview gift=p.getChannelRefunds().stream().filter(c->"gift".equals(c.getChannel())).findFirst().get();
        assertEquals(80d,principal.getPrincipalAmount());
        assertEquals(0d,principal.getGiftAmount());
        assertEquals(0d,gift.getPrincipalAmount());
        assertEquals(20d,gift.getGiftAmount());
        BillVoidSubmitResponse result=WalletRefundConservationMySqlTest.tx.execute(s->{
            fixture.lock();
            return service.submitVoid(3,1,request());
        }
        );
        assertEquals("COMPLETED",result.getStatus());
        assertTrue(result.getCompletedSteps().contains("WALLET_REFUND"));
        fixture.sums(12000,3000);
        assertEquals(new BigDecimal("0.00"),WalletRefundConservationMySqlTest.db.queryForObject("SELECT SUM(total_amount) FROM t_member_cross_shop_clearing",BigDecimal.class));
        assertEquals(2,WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_payment_ledger WHERE entry_type='REFUND'",Integer.class));
    }
    @Test void provenanceConflictPreviewAndSubmitAgreeBeforeMoney(){
        WalletRefundConservationMySqlTest.db.update("UPDATE t_payment_ledger SET amount_fen=amount_fen+1 WHERE channel='GIFT'");
        assertFalse(service.preview(3,1,"same-order").getCanVoid());
        assertThrows(RuntimeException.class,()->WalletRefundConservationMySqlTest.tx.execute(s->{
            fixture.lock();
            return service.submitVoid(3,1,request());
        }
        ));
        fixture.sums(4000,1000);
        verify(voids,never()).insert(any());
        assertEquals(0,WalletRefundConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_wallet_refund",Integer.class));
    }
}
