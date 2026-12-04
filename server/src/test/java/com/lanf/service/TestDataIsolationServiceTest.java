package com.lanf.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.dto.TestDataIsolateDTO;
import com.lanf.dto.TestDataOperationRequest;
import com.lanf.dto.TestDataPreviewDTO;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.service.impl.DrawerSessionServiceImpl;
import com.lanf.service.impl.TestDataIsolationServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class TestDataIsolationServiceTest {

    @Mock
    private OrderMapper orderMapper;

    @Mock
    private PaymentLedgerMapper paymentLedgerMapper;

    @Mock
    private CashMovementMapper cashMovementMapper;

    @Mock
    private TestDataIsolationLogMapper isolationLogMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private IUserService userService;

    @InjectMocks
    private TestDataIsolationServiceImpl testDataIsolationService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(testDataIsolationService, "orderMapper", orderMapper);
        ReflectionTestUtils.setField(testDataIsolationService, "paymentLedgerMapper", paymentLedgerMapper);
        ReflectionTestUtils.setField(testDataIsolationService, "cashMovementMapper", cashMovementMapper);
        ReflectionTestUtils.setField(testDataIsolationService, "isolationLogMapper", isolationLogMapper);

    }

    @Test
    void bulkIsolation_trueRefundFlagRejectsBeforeAnyPersistence() {
        TestDataOperationRequest request = new TestDataOperationRequest();
        request.setRollbackMemberAssets(true);
        com.lanf.common.ApiException error = assertThrows(com.lanf.common.ApiException.class,
                () -> testDataIsolationService.isolateTestData(1, request, 1, "ADMIN"));
        assertEquals("MEMBER_ASSET_ROLLBACK_REQUIRES_REFUND", error.getErrorCode());
        org.springframework.http.ResponseEntity<R> response = new com.lanf.config.GlobalApiExceptionHandler().onApiException(error);
        assertEquals(409, response.getStatusCodeValue());
        assertEquals("MEMBER_ASSET_ROLLBACK_REQUIRES_REFUND", response.getBody().get("error"));
        verifyNoInteractions(orderMapper, paymentLedgerMapper, cashMovementMapper, isolationLogMapper,
                userMapper, userService);
    }

    @Test
    void testPreviewCandidates_DetectsTestOrdersAndMetrics() {
        Order o1 = new Order();
        o1.setId(101);
        o1.setOrder_no("TEST-20261105-0001");
        o1.setTable_number("T-99");
        o1.setSett_amount(68.00);
        o1.setPayment_method("CASH");
        o1.setOrder_time(new Date());
        o1.setIs_test(0);

        Order o2 = new Order();
        o2.setId(102);
        o2.setOrder_no("CS-20261105-0002");
        o2.setTable_number("12");
        o2.setSett_amount(86.50);
        o2.setPayment_method("WECHAT");
        o2.setOrder_time(new Date());
        o2.setIs_test(0);

        when(orderMapper.selectList(any())).thenReturn(Arrays.asList(o1, o2));

        PaymentLedger l1 = PaymentLedger.builder()
                .id(1L).order_id(101L).channel("CASH").amount_fen(6800).status("SUCCEEDED").build();
        PaymentLedger l2 = PaymentLedger.builder()
                .id(2L).order_id(102L).channel("WECHAT").amount_fen(8650).status("SUCCEEDED").build();
        when(paymentLedgerMapper.selectList(any())).thenReturn(Arrays.asList(l1, l2));
        when(cashMovementMapper.selectCount(any())).thenReturn(1);

        TestDataOperationRequest request = new TestDataOperationRequest();
        TestDataPreviewDTO preview = testDataIsolationService.previewCandidates(1, request);

        assertNotNull(preview);
        assertEquals(2, preview.getCandidateOrderCount());
        assertEquals(15450L, preview.getTotalAmountFen());
        assertEquals(6800L, preview.getCashAmountFen());
        assertEquals(8650L, preview.getWechatAmountFen());
        assertEquals(2, preview.getCandidateOrders().size());
        assertEquals(1, preview.getAffectedCashMovementsCount());
    }

    @Test
    void bulkIsolation_omittedAndFalseFlagsConserveAssetsAcrossRepeatedRestoreCycles() {
        Order order = new Order();
        order.setId(201);
        order.setOrder_no("TEST-ASSET-CONSERVATION");
        order.setSett_amount(120.0);
        order.setPayment_method("MEMBER_CARD");
        order.setMember_phone("13800138000");
        order.setIs_test(0);
        when(orderMapper.selectList(any())).thenReturn(Collections.singletonList(order));
        when(paymentLedgerMapper.selectList(any())).thenReturn(Arrays.asList(
                PaymentLedger.builder().id(1L).order_id(201L).channel("BALANCE_PRINCIPAL").amount_fen(8000).status("SUCCEEDED").build(),
                PaymentLedger.builder().id(2L).order_id(201L).channel("BALANCE_GIFT").amount_fen(4000).status("SUCCEEDED").build()));
        for (Boolean flag : Arrays.asList(null, false, null)) {
            TestDataOperationRequest request = new TestDataOperationRequest();
            request.setRollbackMemberAssets(flag);
            request.setOrderIds(Collections.singletonList(201L));
            TestDataIsolateDTO result = testDataIsolationService.isolateTestData(1, request, 1, "ADMIN");
            assertFalse(result.getMemberAssetsRollbacked());
            assertEquals(0L, result.getRollbackedMemberBalanceFen());
            assertEquals(0, result.getRollbackedMemberPoints());
            testDataIsolationService.restoreTestData(1, request, 1, "ADMIN");
        }
        verifyNoInteractions(userMapper, userService);
        assertEquals(120.0, order.getSett_amount());
        ArgumentCaptor<Order> orders = ArgumentCaptor.forClass(Order.class);
        verify(orderMapper, times(6)).update(orders.capture(), any());
        assertTrue(orders.getAllValues().stream().allMatch(patch -> patch.getSett_amount() == null
                && patch.getMember_phone() == null && patch.getPayment_method() == null));
        ArgumentCaptor<PaymentLedger> ledgers = ArgumentCaptor.forClass(PaymentLedger.class);
        verify(paymentLedgerMapper, times(6)).update(ledgers.capture(), any());
        assertTrue(ledgers.getAllValues().stream().allMatch(patch -> patch.getAmount_fen() == null
                && patch.getChannel() == null && patch.getStatus() == null));
        ArgumentCaptor<CashMovement> movements = ArgumentCaptor.forClass(CashMovement.class);
        verify(cashMovementMapper, times(6)).update(movements.capture(), any());
        assertTrue(movements.getAllValues().stream().allMatch(patch -> patch.getAmount_fen() == null
                && patch.getMovement_type() == null));
        ArgumentCaptor<TestDataIsolationLog> logs = ArgumentCaptor.forClass(TestDataIsolationLog.class);
        verify(isolationLogMapper, times(6)).insert(logs.capture());
        assertTrue(logs.getAllValues().stream().allMatch(row -> row.getRollback_member_assets() == 0));
    }

    @Test
    void bulkIsolation_requestDefaultsToClassificationOnly() {
        assertFalse(new TestDataOperationRequest().getRollbackMemberAssets());
        assertFalse(TestDataOperationRequest.builder().build().getRollbackMemberAssets());
    }

    @Test
    void testRestoreTestData_UnmarksEntities() {
        Order o = new Order();
        o.setId(301);
        o.setOrder_no("TEST-RESTORE-001");
        o.setSett_amount(50.00);
        o.setIs_test(1);

        when(orderMapper.selectList(any())).thenReturn(Collections.singletonList(o));

        TestDataOperationRequest req = new TestDataOperationRequest();
        req.setOrderIds(Collections.singletonList(301L));
        req.setRemark("误隔离撤销恢复");

        TestDataIsolateDTO res = testDataIsolationService.restoreTestData(1, req, 1, "ADMIN");

        assertNotNull(res);
        assertEquals(1, res.getIsolatedOrderCount());
        verify(orderMapper, times(1)).update(any(Order.class), any());
        verify(paymentLedgerMapper, times(1)).update(any(PaymentLedger.class), any());
        verify(cashMovementMapper, times(1)).update(any(CashMovement.class), any());
        verify(isolationLogMapper, times(1)).insert(any(TestDataIsolationLog.class));
    }

    @Test
    void testMarkSingleOrder_ToggleIsTest() {
        Order o = new Order();
        o.setId(401);
        o.setOrder_no("SINGLE-001");
        o.setSett_amount(30.00);
        o.setIs_test(0);

        when(orderMapper.selectOne(any())).thenReturn(o);

        TestDataOperationRequest req = new TestDataOperationRequest();
        req.setOrderId(401L);
        req.setRollbackMemberAssets(true);
        req.setTargetIsTest(1);

        TestDataIsolateDTO res = testDataIsolationService.markSingleOrder(1, req, 2, "CASHIER");

        assertNotNull(res);
        assertEquals(1, res.getIsolatedOrderCount());
        verify(orderMapper, times(1)).updateById(any(Order.class));
        verify(paymentLedgerMapper, times(1)).update(any(PaymentLedger.class), any());
        verify(cashMovementMapper, times(1)).update(any(CashMovement.class), any());
    }

    @Test
    void testDrawerSessionService_CalculateExpectedCashIncludesActualTaggedMovement() {
        // Labels classify sales; real physical cash remains authoritative.
        DrawerSessionServiceImpl drawerService = new DrawerSessionServiceImpl();
        CashMovementMapper mockMovementMapper = mock(CashMovementMapper.class);
        ReflectionTestUtils.setField(drawerService, "cashMovementMapper", mockMovementMapper);

        // Opening float 10000, normal sale 5000, real tagged cash sale 3000.
        CashMovement mFloat = CashMovement.builder().id(1L).amount_fen(10000).movement_type(CashMovement.TYPE_OPENING_FLOAT).is_test(0).build();
        CashMovement mSale = CashMovement.builder().id(2L).amount_fen(5000).movement_type(CashMovement.TYPE_CASH_SALE).is_test(0).build();

        ArgumentCaptor<QueryWrapper<CashMovement>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        when(mockMovementMapper.selectList(captor.capture())).thenReturn(Arrays.asList(mFloat, mSale, CashMovement.builder().id(3L).amount_fen(3000).movement_type(CashMovement.TYPE_CASH_SALE).is_test(1).build()));

        int expectedCash = drawerService.calculateExpectedCashFen(88L);
        assertEquals(18000, expectedCash);

        // Cash authority must not filter actual movements by a sales-classification label.
        QueryWrapper<CashMovement> capturedWrapper = captor.getValue();
        assertNotNull(capturedWrapper);
        String sqlSegment = capturedWrapper.getCustomSqlSegment();
        assertFalse(sqlSegment.contains("is_test") || capturedWrapper.getExpression().getNormal().toString().contains("is_test"),
                "actual tagged money must remain in expected cash");
    }
}
