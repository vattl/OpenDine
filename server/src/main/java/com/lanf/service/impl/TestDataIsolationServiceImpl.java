package com.lanf.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.dto.TestDataIsolateDTO;
import com.lanf.dto.TestDataOperationRequest;
import com.lanf.dto.TestDataPreviewDTO;
import com.lanf.entity.CashMovement;
import com.lanf.entity.Order;
import com.lanf.entity.PaymentLedger;
import com.lanf.entity.TestDataIsolationLog;
import com.lanf.common.ApiException;
import com.lanf.mapper.CashMovementMapper;
import com.lanf.mapper.OrderMapper;
import com.lanf.mapper.PaymentLedgerMapper;
import com.lanf.mapper.TestDataIsolationLogMapper;
import com.lanf.service.ITestDataIsolationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
public class TestDataIsolationServiceImpl implements ITestDataIsolationService {

    @Autowired
    private OrderMapper orderMapper;

    @Autowired
    private PaymentLedgerMapper paymentLedgerMapper;

    @Autowired
    private CashMovementMapper cashMovementMapper;

    @Autowired
    private TestDataIsolationLogMapper isolationLogMapper;

    @Autowired(required = false)
    private ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public TestDataPreviewDTO previewCandidates(Integer shopId, TestDataOperationRequest request) {
        if (shopId == null) {
            throw new ApiException(400, "SHOP_ID_REQUIRED", "门店ID不能为空");
        }
        List<Order> candidates = findCandidateOrders(shopId, request);
        if (candidates.isEmpty()) {
            return TestDataPreviewDTO.builder()
                    .candidateOrderCount(0)
                    .totalAmountFen(0L)
                    .cashAmountFen(0L)
                    .wechatAmountFen(0L)
                    .alipayAmountFen(0L)
                    .memberCardAmountFen(0L)
                    .otherAmountFen(0L)
                    .memberBalanceDeductedFen(0L)
                    .memberPointsDeducted(0)
                    .affectedCashMovementsCount(0)
                    .affectedLedgersCount(0)
                    .candidateOrders(Collections.emptyList())
                    .build();
        }

        List<Long> orderIds = candidates.stream().map(o -> o.getId().longValue()).collect(Collectors.toList());
        List<PaymentLedger> ledgers = paymentLedgerMapper.selectList(new QueryWrapper<PaymentLedger>()
                .eq("shop_id", shopId)
                .in("order_id", orderIds)
                .eq("status", PaymentLedger.STATUS_SUCCEEDED));

        Map<Long, List<PaymentLedger>> ledgersByOrderId = ledgers.stream()
                .collect(Collectors.groupingBy(PaymentLedger::getOrder_id));

        long totalAmountFen = 0L;
        long cashAmountFen = 0L;
        long wechatAmountFen = 0L;
        long alipayAmountFen = 0L;
        long memberCardAmountFen = 0L;
        long otherAmountFen = 0L;
        long memberBalanceDeductedFen = 0L;

        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        List<TestDataPreviewDTO.CandidateOrderItem> items = new ArrayList<>();

        for (Order o : candidates) {
            long oTotalFen = o.getSett_amount() != null ? Math.round(o.getSett_amount() * 100) : 0L;
            totalAmountFen += oTotalFen;

            List<PaymentLedger> orderLedgers = ledgersByOrderId.get(o.getId().longValue());
            if (orderLedgers != null && !orderLedgers.isEmpty()) {
                for (PaymentLedger pl : orderLedgers) {
                    int fen = pl.getAmount_fen() != null ? pl.getAmount_fen() : 0;
                    String ch = pl.getChannel() != null ? pl.getChannel().toUpperCase() : "";
                    if (ch.contains("CASH")) {
                        cashAmountFen += fen;
                    } else if (ch.contains("WECHAT")) {
                        wechatAmountFen += fen;
                    } else if (ch.contains("ALIPAY")) {
                        alipayAmountFen += fen;
                    } else if (ch.contains("BALANCE") || ch.contains("GIFT") || ch.contains("MEMBER")) {
                        memberCardAmountFen += fen;
                        memberBalanceDeductedFen += fen;
                    } else {
                        otherAmountFen += fen;
                    }
                }
            } else {
                // Fallback to order's payment_method if ledgers not yet backfilled
                String pm = o.getPayment_method() != null ? o.getPayment_method().toUpperCase() : "";
                if (pm.contains("CASH")) {
                    cashAmountFen += oTotalFen;
                } else if (pm.contains("WECHAT") || pm.contains("WX")) {
                    wechatAmountFen += oTotalFen;
                } else if (pm.contains("ALIPAY") || pm.contains("ALI")) {
                    alipayAmountFen += oTotalFen;
                } else if (pm.contains("MEMBER") || pm.contains("CARD") || pm.contains("BALANCE")) {
                    memberCardAmountFen += oTotalFen;
                    memberBalanceDeductedFen += oTotalFen;
                } else {
                    otherAmountFen += oTotalFen;
                }
            }

            String matchReason = determineMatchReason(o);
            items.add(TestDataPreviewDTO.CandidateOrderItem.builder()
                    .orderId(o.getId().longValue())
                    .orderNo(o.getOrder_no())
                    .tableName(o.getTable_number())
                    .totalAmountFen(oTotalFen)
                    .paymentMethod(o.getPayment_method())
                    .orderTime(o.getOrder_time() != null ? sdf.format(o.getOrder_time()) : "")
                    .isTest(o.getIs_test() != null ? o.getIs_test() : 0)
                    .reason(matchReason)
                    .build());
        }

        int cashMovementsCount = cashMovementMapper.selectCount(new QueryWrapper<CashMovement>()
                .eq("shop_id", shopId)
                .in("order_id", orderIds));

        return TestDataPreviewDTO.builder()
                .candidateOrderCount(candidates.size())
                .totalAmountFen(totalAmountFen)
                .cashAmountFen(cashAmountFen)
                .wechatAmountFen(wechatAmountFen)
                .alipayAmountFen(alipayAmountFen)
                .memberCardAmountFen(memberCardAmountFen)
                .otherAmountFen(otherAmountFen)
                .memberBalanceDeductedFen(memberBalanceDeductedFen)
                .memberPointsDeducted(0)
                .affectedCashMovementsCount(cashMovementsCount)
                .affectedLedgersCount(ledgers.size())
                .candidateOrders(items)
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TestDataIsolateDTO isolateTestData(Integer shopId, TestDataOperationRequest request, Integer operatorId, String operatorName) {
        if (shopId == null) {
            throw new ApiException(400, "SHOP_ID_REQUIRED", "门店ID不能为空");
        }
        // Classification must never synthesize a financial refund from a phone or channel label.
        if (request != null && Boolean.TRUE.equals(request.getRollbackMemberAssets())) {
            throw new ApiException(409, "MEMBER_ASSET_ROLLBACK_REQUIRES_REFUND",
                    "测试标记不执行会员资产退款，请使用经核验的退款流程");
        }
        List<Order> candidates = findCandidateOrders(shopId, request);
        if (candidates.isEmpty()) {
            return TestDataIsolateDTO.builder()
                    .isolatedOrderCount(0)
                    .isolatedAmountFen(0L)
                    .isolatedCashFen(0L)
                    .memberAssetsRollbacked(false)
                    .rollbackedMemberBalanceFen(0L)
                    .rollbackedMemberPoints(0)
                    .affectedOrderIds(Collections.emptyList())
                    .message("未检索到符合条件的待隔离测试订单")
                    .build();
        }

        List<Long> orderIds = candidates.stream().map(o -> o.getId().longValue()).collect(Collectors.toList());

        // 1. 批量软标记 t_order.is_test = 1
        Order updateOrder = new Order();
        updateOrder.setIs_test(1);
        orderMapper.update(updateOrder, new QueryWrapper<Order>()
                .eq("shop_id", shopId)
                .in("id", orderIds));

        // 2. 批量软标记 t_payment_ledger.is_test = 1
        PaymentLedger updateLedger = new PaymentLedger();
        updateLedger.setIs_test(1);
        paymentLedgerMapper.update(updateLedger, new QueryWrapper<PaymentLedger>()
                .eq("shop_id", shopId)
                .in("order_id", orderIds));

        // 3. 批量软标记 t_cash_movement.is_test = 1
        CashMovement updateMovement = new CashMovement();
        updateMovement.setIs_test(1);
        cashMovementMapper.update(updateMovement, new QueryWrapper<CashMovement>()
                .eq("shop_id", shopId)
                .in("order_id", orderIds));

        // This operation changes classification only; settled principal/gift/wallet/clearing facts stay intact.
        boolean rollbackAssets = false;
        long rollbackedBalanceFen = 0L;
        int rollbackedPoints = 0;

        // 5. 统计隔离总金额与现金金额
        long totalAmountFen = candidates.stream()
                .mapToLong(o -> o.getSett_amount() != null ? Math.round(o.getSett_amount() * 100) : 0L)
                .sum();
        long cashFen = calculateCashFen(orderIds, shopId);

        // 6. 记录审计日志
        String orderIdsJson = "[]";
        try {
            orderIdsJson = objectMapper.writeValueAsString(orderIds);
        } catch (JsonProcessingException e) {
            log.warn("Failed to serialize orderIds to json", e);
        }

        TestDataIsolationLog auditLog = TestDataIsolationLog.builder()
                .shop_id(shopId)
                .action_type(TestDataIsolationLog.ACTION_ISOLATE)
                .operator_id(operatorId)
                .operator_name(operatorName != null ? operatorName : "ADMIN")
                .affected_order_count(candidates.size())
                .affected_amount_fen(totalAmountFen)
                .affected_cash_fen(cashFen)
                .rollback_member_assets(rollbackAssets ? 1 : 0)
                .order_ids_json(orderIdsJson)
                .remark(request != null && request.getRemark() != null ? request.getRemark() : "批量一键财务软隔离测试数据")
                .created_at(new Date())
                .build();
        isolationLogMapper.insert(auditLog);

        return TestDataIsolateDTO.builder()
                .isolatedOrderCount(candidates.size())
                .isolatedAmountFen(totalAmountFen)
                .isolatedCashFen(cashFen)
                .memberAssetsRollbacked(rollbackAssets)
                .rollbackedMemberBalanceFen(rollbackedBalanceFen)
                .rollbackedMemberPoints(rollbackedPoints)
                .affectedOrderIds(orderIds)
                .auditLogId(auditLog.getId())
                .message("成功隔离 " + candidates.size() + " 笔测试订单，已从日结与交班财务统计中剔除")
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TestDataIsolateDTO restoreTestData(Integer shopId, TestDataOperationRequest request, Integer operatorId, String operatorName) {
        if (shopId == null) {
            throw new ApiException(400, "SHOP_ID_REQUIRED", "门店ID不能为空");
        }
        if (request == null || request.getOrderIds() == null || request.getOrderIds().isEmpty()) {
            throw new ApiException(400, "ORDER_IDS_REQUIRED", "请指定待恢复的订单ID列表");
        }

        List<Long> orderIds = request.getOrderIds();
        List<Order> orders = orderMapper.selectList(new QueryWrapper<Order>()
                .eq("shop_id", shopId)
                .in("id", orderIds));

        if (orders.isEmpty()) {
            return TestDataIsolateDTO.builder()
                    .isolatedOrderCount(0)
                    .isolatedAmountFen(0L)
                    .isolatedCashFen(0L)
                    .affectedOrderIds(Collections.emptyList())
                    .message("未找到对应订单")
                    .build();
        }

        // 1. 恢复 t_order.is_test = 0
        Order updateOrder = new Order();
        updateOrder.setIs_test(0);
        orderMapper.update(updateOrder, new QueryWrapper<Order>()
                .eq("shop_id", shopId)
                .in("id", orderIds));

        // 2. 恢复 t_payment_ledger.is_test = 0
        PaymentLedger updateLedger = new PaymentLedger();
        updateLedger.setIs_test(0);
        paymentLedgerMapper.update(updateLedger, new QueryWrapper<PaymentLedger>()
                .eq("shop_id", shopId)
                .in("order_id", orderIds));

        // 3. 恢复 t_cash_movement.is_test = 0
        CashMovement updateMovement = new CashMovement();
        updateMovement.setIs_test(0);
        cashMovementMapper.update(updateMovement, new QueryWrapper<CashMovement>()
                .eq("shop_id", shopId)
                .in("order_id", orderIds));

        long totalAmountFen = orders.stream()
                .mapToLong(o -> o.getSett_amount() != null ? Math.round(o.getSett_amount() * 100) : 0L)
                .sum();
        long cashFen = calculateCashFen(orderIds, shopId);

        String orderIdsJson = "[]";
        try {
            orderIdsJson = objectMapper.writeValueAsString(orderIds);
        } catch (JsonProcessingException e) {
            log.warn("Failed to serialize orderIds to json", e);
        }

        TestDataIsolationLog auditLog = TestDataIsolationLog.builder()
                .shop_id(shopId)
                .action_type(TestDataIsolationLog.ACTION_RESTORE)
                .operator_id(operatorId)
                .operator_name(operatorName != null ? operatorName : "ADMIN")
                .affected_order_count(orders.size())
                .affected_amount_fen(totalAmountFen)
                .affected_cash_fen(cashFen)
                .rollback_member_assets(0)
                .order_ids_json(orderIdsJson)
                .remark(request.getRemark() != null ? request.getRemark() : "恢复已隔离的测试数据")
                .created_at(new Date())
                .build();
        isolationLogMapper.insert(auditLog);

        return TestDataIsolateDTO.builder()
                .isolatedOrderCount(orders.size())
                .isolatedAmountFen(totalAmountFen)
                .isolatedCashFen(cashFen)
                .memberAssetsRollbacked(false)
                .affectedOrderIds(orderIds)
                .auditLogId(auditLog.getId())
                .message("成功恢复 " + orders.size() + " 笔测试订单至正常财务统计")
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TestDataIsolateDTO markSingleOrder(Integer shopId, TestDataOperationRequest request, Integer operatorId, String operatorName) {
        if (shopId == null) {
            throw new ApiException(400, "SHOP_ID_REQUIRED", "门店ID不能为空");
        }
        if (request == null || request.getOrderId() == null) {
            throw new ApiException(400, "ORDER_ID_REQUIRED", "订单ID不能为空");
        }

        Long orderId = request.getOrderId();
        int targetIsTest = request.getTargetIsTest() != null && request.getTargetIsTest() == 1 ? 1 : 0;

        Order order = orderMapper.selectOne(new QueryWrapper<Order>()
                .eq("shop_id", shopId)
                .eq("id", orderId));
        if (order == null) {
            throw new ApiException(404, "ORDER_NOT_FOUND", "订单不存在: " + orderId);
        }

        // 1. 更新订单
        Order updateOrder = new Order();
        updateOrder.setId(order.getId());
        updateOrder.setIs_test(targetIsTest);
        orderMapper.updateById(updateOrder);

        // 2. 更新 ledger
        PaymentLedger updateLedger = new PaymentLedger();
        updateLedger.setIs_test(targetIsTest);
        paymentLedgerMapper.update(updateLedger, new QueryWrapper<PaymentLedger>()
                .eq("shop_id", shopId)
                .eq("order_id", orderId));

        // 3. 更新 cash movement
        CashMovement updateMovement = new CashMovement();
        updateMovement.setIs_test(targetIsTest);
        cashMovementMapper.update(updateMovement, new QueryWrapper<CashMovement>()
                .eq("shop_id", shopId)
                .eq("order_id", orderId));

        long oTotalFen = order.getSett_amount() != null ? Math.round(order.getSett_amount() * 100) : 0L;
        long cashFen = calculateCashFen(Collections.singletonList(orderId), shopId);

        // 4. 审计日志
        TestDataIsolationLog auditLog = TestDataIsolationLog.builder()
                .shop_id(shopId)
                .action_type(TestDataIsolationLog.ACTION_MARK_SINGLE)
                .operator_id(operatorId)
                .operator_name(operatorName != null ? operatorName : "ADMIN")
                .affected_order_count(1)
                .affected_amount_fen(oTotalFen)
                .affected_cash_fen(cashFen)
                .rollback_member_assets(0)
                .order_ids_json("[" + orderId + "]")
                .remark(request.getRemark() != null ? request.getRemark() : (targetIsTest == 1 ? "单笔标记为测试订单" : "单笔恢复为正常订单"))
                .created_at(new Date())
                .build();
        isolationLogMapper.insert(auditLog);

        return TestDataIsolateDTO.builder()
                .isolatedOrderCount(1)
                .isolatedAmountFen(oTotalFen)
                .isolatedCashFen(cashFen)
                .affectedOrderIds(Collections.singletonList(orderId))
                .auditLogId(auditLog.getId())
                .message(targetIsTest == 1 ? "已成功标记为测试订单并排除财务统计" : "已成功恢复为正常订单并纳入财务统计")
                .build();
    }

    @Override
    public List<TestDataIsolationLog> listIsolationLogs(Integer shopId, Integer limit) {
        if (shopId == null) {
            return Collections.emptyList();
        }
        int max = (limit != null && limit > 0 && limit <= 100) ? limit : 20;
        return isolationLogMapper.selectList(new QueryWrapper<TestDataIsolationLog>()
                .eq("shop_id", shopId)
                .orderByDesc("id")
                .last("LIMIT " + max));
    }

    // ------------------------------------------------------------------------
    // Helper Methods
    // ------------------------------------------------------------------------

    private List<Order> findCandidateOrders(Integer shopId, TestDataOperationRequest request) {
        QueryWrapper<Order> q = new QueryWrapper<Order>().eq("shop_id", shopId);

        if (request != null && request.getOrderIds() != null && !request.getOrderIds().isEmpty()) {
            q.in("id", request.getOrderIds());
            return orderMapper.selectList(q);
        }

        if (request != null && StringUtils.hasText(request.getOrderNoKeyword())) {
            q.like("order_no", request.getOrderNoKeyword().trim());
        }
        if (request != null && StringUtils.hasText(request.getTableNumber())) {
            q.eq("table_number", request.getTableNumber().trim());
        }
        if (request != null && StringUtils.hasText(request.getStartDate())) {
            q.ge("order_time", request.getStartDate().trim());
        }
        if (request != null && StringUtils.hasText(request.getEndDate())) {
            q.le("order_time", request.getEndDate().trim());
        }

        // If no explicit filter is given, apply heuristic test detection rules
        if ((request == null || !StringUtils.hasText(request.getOrderNoKeyword()))
                && (request == null || !StringUtils.hasText(request.getTableNumber()))
                && (request == null || (!StringUtils.hasText(request.getStartDate()) && !StringUtils.hasText(request.getEndDate())))) {
            q.and(sub -> sub.likeRight("order_no", "TEST")
                    .or().likeRight("order_no", "CS")
                    .or().eq("table_number", "T-99")
                    .or().like("table_number", "测试"));
            q.and(sub -> sub.eq("is_test", 0).or().isNull("is_test"));
        }

        q.orderByDesc("id").last("LIMIT 500");
        return orderMapper.selectList(q);
    }

    private String determineMatchReason(Order o) {
        if (o.getOrder_no() != null && (o.getOrder_no().startsWith("TEST") || o.getOrder_no().startsWith("CS"))) {
            return "单号匹配测试前缀 (" + o.getOrder_no() + ")";
        }
        if (o.getTable_number() != null && (o.getTable_number().equals("T-99") || o.getTable_number().contains("测试"))) {
            return "测试专用桌台 (" + o.getTable_number() + ")";
        }
        return "手动选定或时间范围筛选";
    }

    private long calculateCashFen(List<Long> orderIds, Integer shopId) {
        List<PaymentLedger> ledgers = paymentLedgerMapper.selectList(new QueryWrapper<PaymentLedger>()
                .eq("shop_id", shopId)
                .in("order_id", orderIds)
                .eq("status", PaymentLedger.STATUS_SUCCEEDED));
        long cashFen = 0L;
        for (PaymentLedger pl : ledgers) {
            String ch = pl.getChannel() != null ? pl.getChannel().toUpperCase() : "";
            if (ch.contains("CASH")) {
                cashFen += pl.getAmount_fen() != null ? pl.getAmount_fen() : 0;
            }
        }
        return cashFen;
    }
}
