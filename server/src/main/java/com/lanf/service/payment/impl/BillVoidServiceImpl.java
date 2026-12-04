package com.lanf.service.payment.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.lanf.payment.support.PaymentChannelCatalog;
import com.lanf.util.ExactMoney;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.kds.service.KdsOrderHook;
import com.lanf.mapper.*;
import com.lanf.payment.service.CashierCollectionIntentService;
import com.lanf.receivable.entity.ReceivableClaim;
import com.lanf.receivable.mapper.ReceivableClaimMapper;
import com.lanf.receivable.service.ReceivableService;
import com.lanf.entity.DailyAdjustment;
import com.lanf.mapper.DailyAdjustmentMapper;
import com.lanf.service.*;
import com.lanf.service.payment.BillVoidCalculator;
import com.lanf.service.payment.BillVoidService;
import com.lanf.service.payment.model.BillVoidDetailResponse;
import com.lanf.service.payment.model.BillVoidPreviewResponse;
import com.lanf.service.payment.model.BillVoidSubmitRequest;
import com.lanf.service.payment.model.BillVoidSubmitResponse;
import com.lanf.service.payment.support.FinancialCompletionProof;
import com.lanf.util.AdminNameResolver;
import com.lanf.util.UserWalletSplitUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

@Service
public class BillVoidServiceImpl implements BillVoidService {

    private static final Logger log = LoggerFactory.getLogger(BillVoidServiceImpl.class);

    @Autowired
    private IOrderService orderService;

    @Autowired
    private ITableService tableService;

    @Autowired
    private IUserService userService;

    @Autowired
    private OrderVoidMapper orderVoidMapper;

    @Autowired
    private OrderVoidStepMapper orderVoidStepMapper;

    @Autowired
    private FinancialAdjustmentMapper financialAdjustmentMapper;

    @Autowired
    private PaymentLedgerService paymentLedgerService;

    @Autowired
    private WalletRefundAuthority walletRefundAuthority;

    @Autowired(required = false)
    private DrawerSessionService drawerSessionService;

    @Autowired(required = false)
    private IShopService shopService;

    @Autowired(required = false)
    private DailyCloseSnapshotMapper dailyCloseSnapshotMapper;

    @Autowired
    private UserCouponMapper userCouponMapper;

    @Autowired(required = false)
    private ReceivableClaimMapper receivableClaimMapper;

    @Autowired(required = false)
    private ReceivableService receivableService;

    @Autowired
    private KdsOrderHook kdsOrderHook;

    @Autowired
    private ITakeoutDeliveryService takeoutDeliveryService;

    @Autowired
    private CourierCancellationRecovery courierCancellationRecovery;

    @Autowired
    private CashierCollectionIntentService collectionIntentService;

    @Autowired(required = false)
    private IAdminService adminService;

    @Autowired(required = false)
    private DailyAdjustmentMapper dailyAdjustmentMapper;

    @Autowired(required = false)
    private com.lanf.payment.channel.wechat.WechatJsapiChannel wechatJsapiChannel;

    @Autowired
    private com.lanf.payment.service.PaymentRefundLedger paymentRefundLedger;

    @Autowired(required = false)
    private IOrderDetailService orderDetailService;

    @Autowired(required = false)
    private IDishShopStockService dishShopStockService;

    @Autowired(required = false)
    private com.lanf.marketing.mapper.FirstOrderRedemptionMapper firstOrderRedemptionMapper;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private static String safeTruncate(String str, int maxLen) {
        if (str == null) return null;
        return str.length() > maxLen ? str.substring(0, maxLen) : str;
    }


    @Override
    public BillVoidPreviewResponse preview(Integer shopId, Integer adminId, String orderNo) {
        if (!StringUtils.hasText(orderNo)) {
            throw new ApiException(400, "ORDER_NO_REQUIRED", "订单号不能为空");
        }
        Order order = orderService.getOne(new QueryWrapper<Order>()
                .eq(shopId != null, "shop_id", shopId)
                .eq("order_no", orderNo.trim())
                .last("LIMIT 1"));
        if (order == null) {
            throw new ApiException(404, "ORDER_NOT_FOUND", "未找到指定订单: " + orderNo);
        }

        int effectiveShopId = order.getShop_id() != null ? order.getShop_id() : (shopId != null ? shopId : 0);

        List<PaymentLedger> ledgers = paymentLedgerService.list(new QueryWrapper<PaymentLedger>()
                .eq("shop_id", effectiveShopId)
                .eq("order_no", order.getOrder_no())
                .orderByAsc("id"));

        // 挂账应收查询
        Long chargedFen = null;
        Long collectedFen = null;
        ReceivableClaim claim = null;
        if (receivableClaimMapper != null) {
            claim = receivableClaimMapper.selectOne(new QueryWrapper<ReceivableClaim>()
                    .eq("shop_id", effectiveShopId)
                    .eq("order_no", order.getOrder_no())
                    .last("LIMIT 1"));
        }

        List<String> claimBlockers = new ArrayList<>();
        try {
            validateReceivableClaim(order, claim);
            if (claim != null && receivableService == null) {
                throw new ApiException(409, "VOID_RECEIVABLE_REQUIRES_REVIEW", "权威应收撤销服务不可用");
            }
            if (claim != null) {
                chargedFen = claim.getOriginalAmountFen();
                collectedFen = chargedFen - claim.getOutstandingFen();
            }
        } catch (ApiException ex) {
            claimBlockers.add(ex.getMessage());
        }

        BillVoidCalculator.VoidPlan plan = BillVoidCalculator.calculate(
                order,
                ledgers,
                chargedFen,
                collectedFen,
                1.0
        );

        String statDate = null;
        try {
            validateFinancialFacts(order, ledgers, plan);
            statDate = resolveLedgerBusinessDay(order, ledgers);
            validateFinancialCapabilities(order, ledgers, plan, statDate);
            validateAssetAdmission(order);
        } catch (ApiException ex) {
            plan.getBlockers().add(ex.getMessage());
        }
        plan.getBlockers().addAll(claimBlockers);
        if (!plan.getBlockers().isEmpty()) {
            plan.setCanVoid(false);
            plan.setDirectVoidWithoutRefund(false);
        }

        // 钱箱活跃会话检查
        boolean hasActiveDrawer = false;
        Long currentDrawerSessionId = null;
        if (drawerSessionService != null) {
            DrawerSession activeSession = drawerSessionService.getActiveSession(effectiveShopId, null, null);
            if (activeSession != null) {
                hasActiveDrawer = true;
                currentDrawerSessionId = activeSession.getId();
            }
        }

        // 营业日封账检查
        boolean isDailyClosed = false;
        if (dailyCloseSnapshotMapper != null && StringUtils.hasText(statDate)) {
            DailyCloseSnapshot snapshot = dailyCloseSnapshotMapper.selectOne(new QueryWrapper<DailyCloseSnapshot>()
                    .eq("shop_id", effectiveShopId)
                    .eq("business_day", statDate)
                    .eq("state", DailyCloseSnapshot.STATE_CLOSED)
                    .last("LIMIT 1"));
            isDailyClosed = (snapshot != null);
        }

        List<BillVoidPreviewResponse.ChannelRefundPreview> channelPreviews = new ArrayList<>();
        for (Map.Entry<String, BillVoidCalculator.ChannelVoidPlan> entry : plan.getChannelPlans().entrySet()) {
            BillVoidCalculator.ChannelVoidPlan cp = entry.getValue();
            boolean isOnline = isOnlineChannel(cp.getChannel());
            channelPreviews.add(BillVoidPreviewResponse.ChannelRefundPreview.builder()
                    .channel(cp.getChannel())
                    .channelName(resolveChannelName(cp.getChannel()))
                    .originalPaidAmount(fenToYuan(cp.getOriginalPaidFen()))
                    .alreadyRefundedAmount(fenToYuan(cp.getAlreadyRefundedFen() + cp.getAlreadyReversedFen()))
                    .remainingRefundAmount(fenToYuan(cp.getRemainingRefundableFen()))
                    .isOnline(isOnline)
                    .principalAmount(cp.getPrincipalFen() != null ? fenToYuan(cp.getPrincipalFen()) : null)
                    .giftAmount(cp.getGiftFen() != null ? fenToYuan(cp.getGiftFen()) : null)
                    .build());
        }

        BillVoidPreviewResponse.ReceivableVoidPreview recPreview = null;
        if (plan.getReceivablePlan() != null) {
            BillVoidCalculator.ReceivableVoidPlan rp = plan.getReceivablePlan();
            recPreview = BillVoidPreviewResponse.ReceivableVoidPreview.builder()
                    .chargedAmount(fenToYuan(rp.getChargedFen()))
                    .collectedAmount(fenToYuan(rp.getCollectedFen()))
                    .outstandingAmount(fenToYuan(rp.getOutstandingFen()))
                    .refundFromCollectedAmount(fenToYuan(rp.getRefundFromCollectedFen()))
                    .revokeOutstandingAmount(fenToYuan(rp.getRevokeOutstandingFen()))
                    .build();
        }

        return BillVoidPreviewResponse.builder()
                .orderNo(order.getOrder_no())
                .orderId(order.getId())
                .shopId(effectiveShopId)
                .orderVersion(order.getRevision() != null ? order.getRevision() : 0)
                .tableNumber(order.getTable_number())
                .transacStatus(order.getTransac_status())
                .originalPaidAmount(fenToYuan(plan.getTotalOriginalPaidFen()))
                .alreadyRefundedAmount(fenToYuan(plan.getTotalAlreadyRefundedFen() + plan.getTotalAlreadyReversedFen()))
                .remainingRefundAmount(fenToYuan(plan.getTotalRemainingRefundableFen()))
                .canVoid(plan.isCanVoid())
                .directVoidWithoutRefund(plan.isDirectVoidWithoutRefund())
                .hasActiveDrawer(hasActiveDrawer)
                .currentDrawerSessionId(currentDrawerSessionId)
                .isDailyClosed(isDailyClosed)
                .statDate(statDate)
                .blockers(plan.getBlockers())
                .requireOfflineConfirm(plan.getChannelPlans().containsKey("cash")
                        && plan.getChannelPlans().get("cash").getRemainingRefundableFen() > 0)
                .channelRefunds(channelPreviews)
                .receivableDetail(recPreview)
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BillVoidSubmitResponse submitVoid(Integer shopId, Integer adminId, BillVoidSubmitRequest request) {
        if (request == null || !StringUtils.hasText(request.getOrderNo())) {
            throw new ApiException(400, "ORDER_NO_REQUIRED", "订单号不能为空");
        }
        if (!StringUtils.hasText(request.getReason())) {
            throw new ApiException(400, "REASON_REQUIRED", "作废原因必填");
        }

        // 1. 行级悲观锁锁定原订单
        Order order = orderService.getOne(new QueryWrapper<Order>()
                .eq(shopId != null, "shop_id", shopId)
                .eq("order_no", request.getOrderNo().trim())
                .last("LIMIT 1 FOR UPDATE"));
        if (order == null) {
            throw new ApiException(404, "ORDER_NOT_FOUND", "未找到指定订单: " + request.getOrderNo());
        }

        // 2. 乐观锁防并发检查
        int currentRevision = order.getRevision() != null ? order.getRevision() : 0;
        if (request.getOrderVersion() != null && !Objects.equals(request.getOrderVersion(), currentRevision)) {
            throw new ApiException(409, "ORDER_VERSION_CONFLICT", "订单已被其他人修改，当前版本为 " + currentRevision + "，请刷新后重试");
        }

        int effectiveShopId = order.getShop_id() != null ? order.getShop_id() : (shopId != null ? shopId : 0);

        // 3. 幂等检查：是否已存在作废工单
        OrderVoid existingVoid = orderVoidMapper.selectOne(new QueryWrapper<OrderVoid>()
                .eq("shop_id", effectiveShopId)
                .eq("order_no", order.getOrder_no())
                .ne("status", OrderVoid.STATUS_CANCELLED)
                .orderByDesc("id")
                .last("LIMIT 1"));

        if (existingVoid != null) {
            if (OrderVoid.STATUS_COMPLETED.equals(existingVoid.getStatus())) {
                verifyCompletedVoid(order, existingVoid, true);
                return BillVoidSubmitResponse.builder()
                        .voidNo(existingVoid.getVoid_no())
                        .orderNo(order.getOrder_no())
                        .status(OrderVoid.STATUS_COMPLETED)
                        .message("该订单已于 " + existingVoid.getCompleted_at() + " 完成作废，无需重复操作")
                        .totalRefundAmount(fenToYuan(existingVoid.getRefund_amount_fen()))
                        .completedSteps(Collections.singletonList("ALL_COMPLETED"))
                        .pendingSteps(Collections.emptyList())
                        .failedSteps(Collections.emptyList())
                        .build();
            } else if (OrderVoid.STATUS_PROCESSING.equals(existingVoid.getStatus())) {
                throw new ApiException(409, "VOID_ALREADY_IN_PROGRESS", "该订单当前正处于作废处理中，请稍后查询结果");
            }
        }

        if (existingVoid != null) {
            throw new ApiException(409, "VOID_REQUIRES_REVIEW", "已有未闭合作废工单，须先核实资金结果，禁止重新退款");
        }

        // 4. 加载流水与资金计算
        List<PaymentLedger> ledgers = paymentLedgerService.list(new QueryWrapper<PaymentLedger>()
                .eq("shop_id", effectiveShopId)
                .eq("order_no", order.getOrder_no())
                .orderByAsc("id"));

        Long chargedFen = null;
        Long collectedFen = null;
        ReceivableClaim claim = null;
        if (receivableClaimMapper != null) {
            claim = receivableClaimMapper.selectOne(new QueryWrapper<ReceivableClaim>()
                    .eq("shop_id", effectiveShopId)
                    .eq("order_no", order.getOrder_no())
                    .last("LIMIT 1 FOR UPDATE"));
        }

        validateReceivableClaim(order, claim);
        if (claim != null && receivableService == null) {
            throw new ApiException(409, "VOID_RECEIVABLE_REQUIRES_REVIEW", "权威应收撤销服务不可用");
        }
        if (claim != null) {
            chargedFen = claim.getOriginalAmountFen();
            collectedFen = chargedFen - claim.getOutstandingFen();
        }

        BillVoidCalculator.VoidPlan plan = BillVoidCalculator.calculate(
                order,
                ledgers,
                chargedFen,
                collectedFen,
                1.0
        );

        if (!plan.isCanVoid()) {
            throw new ApiException(409, "VOID_BLOCKED", String.join("; ", plan.getBlockers()));
        }

        validateFinancialFacts(order, ledgers, plan);
        validateFinancialCapabilities(order, ledgers, plan, resolveLedgerBusinessDay(order, ledgers));
        validateAssetAdmission(order);

        // 5. 线下退款人工确认门禁
        BillVoidCalculator.ChannelVoidPlan cashPlan = plan.getChannelPlans().get("cash");
        long cashRefundFen = (cashPlan != null) ? cashPlan.getRemainingRefundableFen() : 0L;
        if (cashRefundFen > 0 && !Boolean.TRUE.equals(request.getOfflineConfirmed())) {
            throw new ApiException(400, "OFFLINE_CONFIRMATION_REQUIRED", "涉及现金退款 ¥" + fenToYuan(cashRefundFen) + "，须先明确确认已线下退款给顾客");
        }

        // 6. 退款流水归当前实际处理营业日，历史支付日仍由不可变原流水保留。
        String businessDay = resolveRefundBusinessDay(effectiveShopId);
        if (!StringUtils.hasText(businessDay)) {
            businessDay = new java.text.SimpleDateFormat("yyyy-MM-dd").format(new Date());
        }
        String operatorName = resolveOperatorName(adminId);
        String voidNo = "VOID_" + effectiveShopId + "_" + order.getOrder_no() + "_" + System.currentTimeMillis();

        com.lanf.order.RefundStockAction stockAction = StringUtils.hasText(request.getStockAction())
                ? com.lanf.order.RefundStockAction.from(request.getStockAction(), com.lanf.order.RefundStockAction.RESTORE)
                : null;
        String snapshotJson = serializeSnapshot(order, ledgers, plan, stockAction);

        OrderVoid orderVoid = OrderVoid.builder()
                .void_no(voidNo)
                .order_id(order.getId())
                .order_no(order.getOrder_no())
                .shop_id(effectiveShopId)
                .status(OrderVoid.STATUS_PROCESSING)
                .reason(request.getReason().trim())
                .operator_id(adminId)
                .operator_name(operatorName)
                .order_version(currentRevision)
                .original_amount_fen(plan.getTotalOriginalPaidFen())
                .refund_amount_fen(plan.getTotalRemainingRefundableFen())
                .snapshot_json(snapshotJson)
                .created_at(new Date())
                .build();
        requireRow(orderVoidMapper.insert(orderVoid), "作废工单写入失败");

        List<String> completedSteps = new ArrayList<>();
        List<String> pendingSteps = new ArrayList<>();
        List<String> failedSteps = new ArrayList<>();
        int stepSeq = 1;

        try {
            // 步骤 A: 现金退款与钱箱流水绑定
            if (cashRefundFen > 0) {
                String stepKey = voidNo + "_CASH_REFUND";
                OrderVoidStep step = createStep(orderVoid, stepSeq++, OrderVoidStep.STEP_CASH_REFUND,
                        stepKey, "cash", cashRefundFen);
                try {
                    PaymentLedger cashRev = paymentLedgerService.recordRefund(
                            order,
                            PaymentLedger.CHANNEL_CASH,
                            (int) cashRefundFen,
                            adminId,
                            stepKey,
                            businessDay,
                            com.lanf.service.payment.support.FinancialCompletionProof.cashOriginal(order, ledgers, cashRefundFen),
                            null
                    );
                    requireRefundLedger(cashRev, order, PaymentLedger.CHANNEL_CASH, (int) cashRefundFen);
                    if (drawerSessionService != null) {
                        CashMovement cashMovement = drawerSessionService.recordCashRefund(
                                effectiveShopId,
                                null,
                                null,
                                order,
                                cashRev,
                                (int) cashRefundFen,
                                adminId,
                                "账单作废现金退款: " + request.getReason()
                        );
                        if (cashMovement == null || cashMovement.getId() == null) {
                            throw new IllegalStateException("现金退款未写入钱箱流水");
                        }
                    }
                    markStepSuccess(step, "现金退款已写入流水与钱箱");
                    completedSteps.add(OrderVoidStep.STEP_CASH_REFUND);
                } catch (Exception ex) {
                    markStepFailed(step, ex.getMessage());
                    failedSteps.add(OrderVoidStep.STEP_CASH_REFUND);
                    throw ex;
                }
            }

            long walletPrincipal = remainingChannel(plan, "balance_principal");
            long walletGift = remainingChannel(plan, "gift");
            if (walletPrincipal + walletGift > 0) {
                String stepKey = walletRefundAuthority.requestKey(order, "WVOID_", 0);
                OrderVoidStep step = createStep(orderVoid, stepSeq++, OrderVoidStep.STEP_WALLET_REFUND,
                        stepKey, "balance", walletPrincipal + walletGift);
                if (!walletRefundAuthority.refund(order, Math.toIntExact(walletPrincipal), Math.toIntExact(walletGift), stepKey, businessDay)) {
                    throw new IllegalStateException("钱包作废退款凭证已存在但作废步骤未闭合，须人工核实");
                }
                markStepSuccess(step, "已按原支付来源退回本金及赠送金，并冲抵原门店清算");
                completedSteps.add(OrderVoidStep.STEP_WALLET_REFUND);
            }

            // 步骤 C: 微信原路在线退款（异步受理工单）
            BillVoidCalculator.ChannelVoidPlan wechatPlan = plan.getChannelPlans().get("wechat");
            long wechatRefundFen = (wechatPlan != null) ? wechatPlan.getRemainingRefundableFen() : 0L;
            if (wechatRefundFen > 0) {
                String stepKey = "BILL_VOID_WECHAT_" + effectiveShopId + "_" + order.getId() + "_" + orderVoid.getId();
                OrderVoidStep step = createStep(orderVoid, stepSeq++, OrderVoidStep.STEP_WECHAT_REFUND,
                        stepKey, "wechat", wechatRefundFen);
                if (wechatJsapiChannel != null) {
                    try {
                        int totalFen = Math.toIntExact(wechatPlan.getOriginalPaidFen());
                        String refundReason = "账单作废原路退款: " + request.getReason().trim();
                        com.lanf.entity.R refundResult = wechatJsapiChannel.domesticRefund(order, (int) wechatRefundFen, totalFen, refundReason, stepKey);
                        if (refundResult != null && Integer.valueOf(0).equals(refundResult.get("code"))) {
                            step.setStatus(OrderVoidStep.STATUS_PROCESSING);
                            step.setResult_json("微信退款已向支付渠道发起申请，等待到账及原账单关联资产确认");
                            requireRow(orderVoidStepMapper.updateById(step), "作废步骤状态更新失败");
                            pendingSteps.add(OrderVoidStep.STEP_WECHAT_REFUND);
                        } else {
                            String errMsg = (refundResult != null && refundResult.get("msg") != null)
                                    ? refundResult.get("msg").toString() : "微信原路退款请求失败";
                            markStepFailed(step, errMsg);
                            failedSteps.add(OrderVoidStep.STEP_WECHAT_REFUND);
                        }
                    } catch (Exception ex) {
                        markStepFailed(step, ex.getMessage());
                        failedSteps.add(OrderVoidStep.STEP_WECHAT_REFUND);
                    }
                } else {
                    throw new IllegalStateException("微信退款通道未配置，无法确认资金退回");
                }
            }

            // 步骤 I: 终态核对与状态流转
            String finalStatus;
            String finalMsg;
            if (!failedSteps.isEmpty()) {
                finalStatus = OrderVoid.STATUS_MANUAL_INTERVENTION;
                finalMsg = "作废过程中部分步骤失败，转入待人工处理: " + String.join(", ", failedSteps);
                orderVoid.setStatus(finalStatus);
                orderVoid.setFailure_reason(finalMsg);
                requireRow(orderVoidMapper.updateById(orderVoid), "作废工单状态更新失败");
            } else if (!pendingSteps.isEmpty()) {
                finalStatus = OrderVoid.STATUS_PROCESSING;
                finalMsg = "账单作废已受理，等待渠道确认及关联资产核验";
                orderVoid.setStatus(finalStatus);
                requireRow(orderVoidMapper.updateById(orderVoid), "作废工单状态更新失败");
            } else {
                finishVoid(orderVoid, order, stepSeq, completedSteps);
                finalStatus = OrderVoid.STATUS_COMPLETED;
                finalMsg = "账单作废及必需资产步骤已确认完成";
            }

            return BillVoidSubmitResponse.builder()
                    .voidNo(voidNo)
                    .orderNo(order.getOrder_no())
                    .status(finalStatus)
                    .message(finalMsg)
                    .totalRefundAmount(fenToYuan(plan.getTotalRemainingRefundableFen()))
                    .completedSteps(completedSteps)
                    .pendingSteps(pendingSteps)
                    .failedSteps(failedSteps)
                    .build();

        } catch (Exception e) {
            log.error("账单作废执行异常 voidNo={}, orderNo={}: {}", voidNo, order.getOrder_no(), e.getMessage(), e);
            try {
                orderVoid.setStatus(OrderVoid.STATUS_MANUAL_INTERVENTION);
                orderVoid.setFailure_reason(safeTruncate(e.getMessage(), 1000));
                requireRow(orderVoidMapper.updateById(orderVoid), "作废工单状态更新失败");
            } catch (Exception updateEx) {
                log.warn("写入作废工单失败状态异常 voidNo={}: {}", voidNo, updateEx.getMessage());
            }
            throw (e instanceof ApiException) ? (ApiException) e : new ApiException(500, "BILL_VOID_FAILED", "作废执行失败，须按原工单及退款凭据核实");
        }
    }

    @Override
    public BillVoidDetailResponse getVoidDetail(Integer shopId, String voidNo) {
        if (!StringUtils.hasText(voidNo)) {
            throw new ApiException(400, "VOID_NO_REQUIRED", "作废编号不能为空");
        }
        OrderVoid orderVoid;
        try {
            orderVoid = orderVoidMapper.selectOne(new QueryWrapper<OrderVoid>()
                    .eq(shopId != null, "shop_id", shopId)
                    .eq("void_no", voidNo.trim())
                    .last("LIMIT 1"));
        } catch (RuntimeException ex) {
            log.warn("Bill void detail lookup unavailable causeType={}", ex.getClass().getSimpleName());
            throw new ApiException(503, "VOID_DETAIL_UNAVAILABLE", "作废工单暂时无法读取，请稍后重试");
        }
        if (orderVoid == null) {
            throw new ApiException(404, "VOID_NOT_FOUND", "未找到指定作废工单: " + voidNo);
        }

        boolean completed = OrderVoid.STATUS_COMPLETED.equals(orderVoid.getStatus());
        String diagnostic = orderVoid.getFailure_reason();
        List<OrderVoidStep> steps;
        try {
            steps = orderVoidStepMapper.selectList(new QueryWrapper<OrderVoidStep>()
                    .eq("void_id", orderVoid.getId())
                    .orderByAsc("step_no"));
        } catch (RuntimeException ex) {
            log.warn("Bill void detail steps unavailable voidId={} causeType={}",
                    orderVoid.getId(), ex.getClass().getSimpleName());
            steps = Collections.emptyList();
            diagnostic = unavailableDetailDiagnostic(completed);
        }
        if (completed) {
            try {
                Order order = orderService.getOne(new QueryWrapper<Order>()
                        .eq("shop_id", orderVoid.getShop_id())
                        .eq("order_no", orderVoid.getOrder_no())
                        .eq("id", orderVoid.getOrder_id())
                        .last("LIMIT 1"));
                if (order == null) {
                    throw new IllegalStateException("历史订单不可用");
                }
                verifyCompletedVoid(order, orderVoid, false);
            } catch (RuntimeException ex) {
                log.warn("Bill void detail proof unavailable voidId={} causeType={}",
                        orderVoid.getId(), ex.getClass().getSimpleName());
                diagnostic = unavailableDetailDiagnostic(true);
            }
        }

        return BillVoidDetailResponse.builder()
                .voidNo(orderVoid.getVoid_no())
                .orderNo(orderVoid.getOrder_no())
                .orderId(orderVoid.getOrder_id())
                .shopId(orderVoid.getShop_id())
                .status(orderVoid.getStatus())
                .reason(orderVoid.getReason())
                .operatorName(orderVoid.getOperator_name())
                .originalAmount(fenToYuan(orderVoid.getOriginal_amount_fen()))
                .refundAmount(fenToYuan(orderVoid.getRefund_amount_fen()))
                .failureReason(diagnostic)
                .createdAt(orderVoid.getCreated_at())
                .completedAt(orderVoid.getCompleted_at())
                .steps(steps)
                .build();
    }

    private static String unavailableDetailDiagnostic(boolean completed) {
        return completed
                ? "LEGACY_COMPLETION_INCONSISTENT: 历史完成记录暂时无法核验，请人工核对"
                : "VOID_DETAIL_UNAVAILABLE: 工单详情暂时无法核验，请人工核对";
    }

    private static String resolveLedgerBusinessDay(Order order, List<PaymentLedger> ledgers) {
        String day = null;
        if (ledgers != null) for (PaymentLedger row : ledgers) {
            if (row == null || !PaymentLedger.STATUS_SUCCEEDED.equals(row.getStatus())
                    || !PaymentLedger.ENTRY_TYPE_PAYMENT.equals(row.getEntry_type()) || !StringUtils.hasText(row.getBusiness_day())) continue;
            String candidate = row.getBusiness_day();
            try { LocalDate.parse(candidate); }
            catch (Exception ex) { throw new ApiException(409, "VOID_FINANCIAL_FACTS_INVALID", "支付营业日无效"); }
            if (day != null && !day.equals(candidate)) {
                throw new ApiException(409, "VOID_FINANCIAL_FACTS_INVALID", "同账单跨营业日支付须先核实分期调整");
            }
            day = candidate;
        }
        return day != null ? day : resolveStatDate(order);
    }

    private String resolveRefundBusinessDay(Integer shopId) {
        Shop shop = shopService != null ? shopService.getById(shopId) : null;
        return shop != null ? com.lanf.util.ShopBusinessWindowResolver.operationalBusinessDay(shop).toString()
                : LocalDate.now().toString();
    }

    private static void requireRow(int count, String message) {
        if (count != 1) throw new ApiException(500, "BILL_VOID_PERSISTENCE_FAILED", message);
    }

    private static void requireRefundLedger(PaymentLedger row, Order order, String channel, int amount) {
        if (row == null || row.getId() == null || !PaymentLedger.STATUS_SUCCEEDED.equals(row.getStatus())
                || !PaymentLedger.ENTRY_TYPE_REFUND.equals(row.getEntry_type())
                || !channel.equals(row.getChannel()) || !Objects.equals(row.getAmount_fen(), -amount)
                || !Objects.equals(row.getShop_id(), order.getShop_id())
                || !Objects.equals(row.getOrder_no(), order.getOrder_no())) {
            throw new IllegalStateException("退款未返回匹配的权威成功流水");
        }
    }

    private void validateFinancialFacts(Order order, List<PaymentLedger> ledgers, BillVoidCalculator.VoidPlan plan) {
        if (ledgers == null) throw new ApiException(409, "VOID_FINANCIAL_FACTS_INVALID", "缺少权威支付流水");
        for (PaymentLedger row : ledgers) {
            if (row == null || !Objects.equals(row.getShop_id(), order.getShop_id())
                    || !Objects.equals(row.getOrder_no(), order.getOrder_no())
                    || (row.getOrder_id() != null && !Objects.equals(row.getOrder_id(), order.getId().longValue()))) {
                throw new ApiException(409, "VOID_FINANCIAL_FACTS_INVALID", "支付流水归属不匹配");
            }
            if (!PaymentLedger.STATUS_SUCCEEDED.equals(row.getStatus())
                    && !PaymentLedger.STATUS_FAILED.equals(row.getStatus())
                    && !PaymentLedger.STATUS_PENDING.equals(row.getStatus())) {
                throw new ApiException(409, "VOID_FINANCIAL_FACTS_INVALID", "支付流水结果未确认");
            }
            if (!PaymentLedger.STATUS_SUCCEEDED.equals(row.getStatus())) continue;
            boolean payment = PaymentLedger.ENTRY_TYPE_PAYMENT.equals(row.getEntry_type());
            boolean refund = PaymentLedger.ENTRY_TYPE_REFUND.equals(row.getEntry_type())
                    || PaymentLedger.ENTRY_TYPE_REVERSAL.equals(row.getEntry_type());
            if ((!payment && !refund) || !StringUtils.hasText(row.getChannel()) || row.getAmount_fen() == null
                    || (payment && row.getAmount_fen() <= 0) || (refund && row.getAmount_fen() >= 0)) {
                throw new ApiException(409, "VOID_FINANCIAL_FACTS_INVALID", "支付流水金额或类型不合法");
            }
        }
        resolveLedgerBusinessDay(order, ledgers);
        validateChannelCoverage(order, plan);
        for (BillVoidCalculator.ChannelVoidPlan cp : plan.getChannelPlans().values()) {
            if (cp.getAlreadyRefundedFen() + cp.getAlreadyReversedFen() > cp.getOriginalPaidFen()
                    || cp.getOriginalPaidFen() > Integer.MAX_VALUE || cp.getRemainingRefundableFen() > Integer.MAX_VALUE) {
                throw new ApiException(409, "VOID_FINANCIAL_FACTS_INVALID", "渠道退款超额或超出安全金额范围");
            }
        }
        if (plan.getTotalRemainingRefundableFen() > Integer.MAX_VALUE) {
            throw new ApiException(409, "VOID_FINANCIAL_FACTS_INVALID", "退款总额超出安全金额范围");
        }
        if (plan.getTotalOriginalPaidFen() == 0 && ("success".equalsIgnoreCase(order.getTransac_status())
                || "settled".equalsIgnoreCase(order.getTransac_status()))
                && !"receivable".equalsIgnoreCase(order.getPayment_method())) {
            throw new ApiException(409, "VOID_FINANCIAL_FACTS_INVALID", "已支付订单缺少成功支付流水，不能确认资金闭合");
        }
    }

    private static void validateReceivableClaim(Order order, ReceivableClaim claim) {
        if (claim == null) {
            if ("receivable".equalsIgnoreCase(order.getPayment_method())) {
                throw new ApiException(409, "VOID_RECEIVABLE_REQUIRES_REVIEW", "缺少权威应收单，不能确认授信已释放");
            }
            return;
        }
        String merchant = StringUtils.hasText(order.getMerchantId()) ? order.getMerchantId().trim() : "1";
        if (claim.getOriginalAmountFen() == null || claim.getOriginalAmountFen() <= 0
                || claim.getOutstandingFen() == null || claim.getOutstandingFen() <= 0
                || !Objects.equals(claim.getOriginalAmountFen(), claim.getOutstandingFen())
                || !ReceivableClaim.STATUS_OPEN.equals(claim.getStatus())
                || claim.getId() == null || claim.getId() <= 0
                || claim.getAccountId() == null || claim.getAccountId() <= 0
                || order.getId() == null || order.getId() <= 0
                || claim.getOrderId() == null || !Objects.equals(claim.getOrderId(), order.getId().longValue())
                || !StringUtils.hasText(claim.getOrderNo()) || !Objects.equals(claim.getOrderNo(), order.getOrder_no())
                || claim.getShopId() == null || claim.getShopId() <= 0 || !Objects.equals(claim.getShopId(), order.getShop_id())
                || !StringUtils.hasText(claim.getMerchantId()) || !merchant.equals(claim.getMerchantId())) {
            throw new ApiException(409, "VOID_RECEIVABLE_REQUIRES_REVIEW", "应收单金额、归属或可撤销状态未核实，须先处理原应收单");
        }
    }

    private static long remainingChannel(BillVoidCalculator.VoidPlan plan, String channel) {
        BillVoidCalculator.ChannelVoidPlan component = plan.getChannelPlans().get(channel);
        return component == null ? 0L : component.getRemainingRefundableFen();
    }

    private void validateFinancialCapabilities(Order order, List<PaymentLedger> ledgers, BillVoidCalculator.VoidPlan plan, String originalDay) {
        for (BillVoidCalculator.ChannelVoidPlan cp : plan.getChannelPlans().values()) {
            if (cp.getRemainingRefundableFen() <= 0) continue;
            if ("cash".equals(cp.getChannel())) {
                if (drawerSessionService == null) throw new ApiException(409, "VOID_FINANCIAL_CAPABILITY_MISSING", "现金退款钱箱流水服务不可用");
            } else if ("wechat".equals(cp.getChannel())) {
                if (wechatJsapiChannel == null) throw new ApiException(409, "VOID_FINANCIAL_CAPABILITY_MISSING", "微信原路退款通道不可用");
            } else if ("balance_principal".equals(cp.getChannel()) || "gift".equals(cp.getChannel())) {
                if (walletRefundAuthority == null) throw new ApiException(409, "VOID_REFUND_CHANNEL_UNSUPPORTED", "钱包原支付来源核实服务不可用");
            } else {
                throw new ApiException(409, "VOID_REFUND_CHANNEL_UNSUPPORTED", "该渠道缺少可验证的资金及清算逆操作: " + cp.getChannel());
            }
        }
        long p = remainingChannel(plan, "balance_principal"), g = remainingChannel(plan, "gift");
        com.lanf.service.payment.support.FinancialCompletionProof.validateFacts(order,ledgers);
        com.lanf.service.payment.support.FinancialCompletionProof.manualRemaining(order,ledgers);
        long cashProof=com.lanf.service.payment.support.FinancialCompletionProof.cashRemaining(order,ledgers,drawerSessionService);
        if(cashProof!=remainingChannel(plan,"cash"))throw new ApiException(409,"VOID_REQUIRES_REVIEW","现金退款实际钱箱凭据与剩余款不一致，须人工核实");
        com.lanf.service.payment.support.FinancialCompletionProof.walletRemaining(order,ledgers,p,g,walletRefundAuthority);
        com.lanf.service.payment.support.FinancialCompletionProof.onlineRemaining(order,ledgers,remainingChannel(plan,"wechat"),paymentRefundLedger);
        if (plan.getTotalRemainingRefundableFen() > 0) {
            if (dailyCloseSnapshotMapper == null) throw new ApiException(409, "VOID_FINANCIAL_CAPABILITY_MISSING", "营业日封账查询服务不可用");
            String day = originalDay;
            if (StringUtils.hasText(day) && dailyCloseSnapshotMapper.selectOne(new QueryWrapper<DailyCloseSnapshot>()
                    .eq("shop_id", order.getShop_id()).eq("business_day", day)
                    .eq("state", DailyCloseSnapshot.STATE_CLOSED).last("LIMIT 1")) != null
                    && dailyAdjustmentMapper == null) {
                throw new ApiException(409, "VOID_FINANCIAL_CAPABILITY_MISSING", "已封账营业日调整服务不可用");
            }
        }
    }

    private static void validateChannelCoverage(Order order, BillVoidCalculator.VoidPlan plan) {
        Map<String, Long> projected = new LinkedHashMap<>();
        try {
            projected.put("cash", ExactMoney.optionalFen(order.getPay_amount_cash()));
            projected.put(PaymentChannelCatalog.ledgerChannel(order.getPayment_method(), PaymentLedger.CHANNEL_WECHAT)
                    .toLowerCase(Locale.ROOT), ExactMoney.optionalFen(order.getPay_amount_wechat()));
            projected.put(PaymentChannelCatalog.ledgerChannel(order.getPayment_method(), PaymentLedger.CHANNEL_ALIPAY)
                    .toLowerCase(Locale.ROOT), ExactMoney.optionalFen(order.getPay_amount_alipay()));
            projected.put("balance_principal", Math.max(ExactMoney.optionalFen(order.getPay_amount_balance()),
                    ExactMoney.optionalFen(order.getBalance_pay_principal())));
            projected.put("gift", Math.max(ExactMoney.optionalFen(order.getPay_amount_gift()),
                    ExactMoney.optionalFen(order.getBalance_pay_gift_wallet())));
        } catch (IllegalArgumentException invalid) {
            throw new ApiException(409, "VOID_FINANCIAL_FACTS_INVALID", "订单支付渠道金额无效");
        }
        for (Map.Entry<String, Long> channel : projected.entrySet()) {
            BillVoidCalculator.ChannelVoidPlan facts = plan.getChannelPlans().get(channel.getKey());
            if (channel.getValue() > (facts == null ? 0L : facts.getOriginalPaidFen())) {
                throw new ApiException(409, "VOID_FINANCIAL_FACTS_INVALID", "订单支付渠道缺少足额原款凭据");
            }
        }
    }

    /** A stored COMPLETED label is not authority to conceal outstanding money or assets. */
    private void verifyCompletedFinancialProof(Order order, boolean lockReceivable) {
        if(paymentLedgerService==null)throw new IllegalStateException("原支付流水权威未注入");
        List<PaymentLedger> rows=paymentLedgerService.list(new QueryWrapper<PaymentLedger>().eq("shop_id",order.getShop_id()).eq("order_no",order.getOrder_no()).orderByAsc("id"));
        if(rows==null)throw new IllegalStateException("原支付流水查询未返回结果");
        ReceivableClaim claim = receivableClaimMapper == null ? null : receivableClaimMapper.selectOne(
                new QueryWrapper<ReceivableClaim>()
                        .eq("shop_id", order.getShop_id())
                        .eq("order_no", order.getOrder_no())
                        .last(lockReceivable ? "LIMIT 1 FOR UPDATE" : "LIMIT 1"));
        if (claim != null) validateReversedReceivable(order, claim);
        else if ("receivable".equalsIgnoreCase(order.getPayment_method()))
            throw new IllegalStateException("历史完成作废缺少应收凭据");
        BillVoidCalculator.VoidPlan plan=BillVoidCalculator.calculate(order,rows,null,null,1.0);
        validateFinancialFacts(order,rows,plan);
        if(plan.getTotalRemainingRefundableFen()>0)throw new ApiException(409,"VOID_REQUIRES_REVIEW","历史完成作废仍有真实剩余款项，须人工核实");
        verifyClearedMoney(order, rows);
    }

    private static void validateReversedReceivable(Order order, ReceivableClaim claim) {
        String merchant = StringUtils.hasText(order.getMerchantId()) ? order.getMerchantId().trim() : "1";
        if (claim.getId() == null || claim.getId() <= 0 || claim.getAccountId() == null || claim.getAccountId() <= 0
                || claim.getOriginalAmountFen() == null || claim.getOriginalAmountFen() <= 0
                || !Long.valueOf(0).equals(claim.getOutstandingFen()) || !"REVERSED".equals(claim.getStatus())
                || !merchant.equals(claim.getMerchantId()) || !Objects.equals(order.getShop_id(), claim.getShopId())
                || !Objects.equals(order.getOrder_no(), claim.getOrderNo())
                || !Objects.equals(order.getId().longValue(), claim.getOrderId())) {
            throw new IllegalStateException("作废应收账本终态未核实");
        }
    }

    private void verifyClearedMoney(Order order, List<PaymentLedger> rows) {
        FinancialCompletionProof.terminalFacts(order, rows);
        FinancialCompletionProof.walletRemaining(order, rows, 0, 0, walletRefundAuthority);
        FinancialCompletionProof.onlineRemaining(order, rows, 0, paymentRefundLedger);
        FinancialCompletionProof.cashReturned(order, rows, drawerSessionService);
    }

    private String originalBusinessDay(OrderVoid record, Order order) {
        if (StringUtils.hasText(record.getSnapshot_json())) {
            try {
                com.fasterxml.jackson.databind.JsonNode saved = objectMapper.readTree(record.getSnapshot_json()).get("originalBusinessDay");
                if (saved != null && saved.isTextual()) return LocalDate.parse(saved.asText()).toString();
            } catch (Exception ex) {
                throw new IllegalStateException("作废原始营业日快照无法读取", ex);
            }
        }
        return resolveStatDate(order);
    }

    private void verifyHistoricalAdjustment(OrderVoid record, Order order) {
        if (record.getRefund_amount_fen() == null || record.getRefund_amount_fen() <= 0) return;
        String day = originalBusinessDay(record, order);
        if (day == null) throw new IllegalStateException("历史退款原营业日缺失");
        DailyCloseSnapshot closed = dailyCloseSnapshotMapper.selectOne(new QueryWrapper<DailyCloseSnapshot>()
                .eq("shop_id", order.getShop_id()).eq("business_day", day)
                .eq("state", DailyCloseSnapshot.STATE_CLOSED).last("LIMIT 1"));
        String adjustmentNo = "ADJ_VOID_" + record.getId();
        List<FinancialAdjustment> financial = financialAdjustmentMapper.selectList(new QueryWrapper<FinancialAdjustment>()
                .eq("void_no", record.getVoid_no()));
        List<DailyAdjustment> daily = dailyAdjustmentMapper.selectList(new QueryWrapper<DailyAdjustment>()
                .eq("adjustment_no", adjustmentNo));
        if (financial.isEmpty() && daily.isEmpty()) {
            if (closed == null || (closed.getClosed_at() != null && record.getCompleted_at() != null
                    && closed.getClosed_at().after(record.getCompleted_at()))) return;
            throw new IllegalStateException("历史封账退款缺少跨期调整");
        }
        if (financial.size() != 1 || daily.size() != 1) throw new IllegalStateException("跨期调整缺失或重复");
        FinancialAdjustment adjustment = financial.get(0);
        DailyAdjustment report = daily.get(0);
        DailyCloseSnapshot source = dailyCloseSnapshotMapper.selectById(report.getSnapshot_id());
        if (source == null || !Objects.equals(source.getShop_id(), order.getShop_id())
                || !day.equals(source.getBusiness_day()) || !Objects.equals(report.getShop_id(), order.getShop_id())
                || !Objects.equals(report.getOrder_id(), order.getId().longValue()) || !day.equals(report.getBusiness_day())
                || !Objects.equals(report.getAmount_fen(), Math.toIntExact(-record.getRefund_amount_fen()))
                || !DailyAdjustment.TYPE_POST_CLOSE_REFUND.equals(report.getAdjustment_type())
                || !Objects.equals(adjustment.getShop_id(), order.getShop_id())
                || !Objects.equals(adjustment.getOrder_id(), order.getId())
                || !Objects.equals(adjustment.getOrder_no(), order.getOrder_no())
                || !Objects.equals(adjustment.getAdjustment_no(), adjustmentNo)
                || !Objects.equals(adjustment.getVoid_no(), record.getVoid_no())
                || !Objects.equals(adjustment.getMerchant_key(), order.getMerchant_key() != null ? order.getMerchant_key() : "ALL")
                || !"void".equals(adjustment.getChannel())
                || adjustment.getOriginal_stat_date() == null || adjustment.getAdjusted_stat_date() == null
                || !day.equals(new java.text.SimpleDateFormat("yyyy-MM-dd").format(adjustment.getOriginal_stat_date()))
                || !Objects.equals(adjustment.getAmount_fen(), -record.getRefund_amount_fen())
                || !FinancialAdjustment.TYPE_REFUND_ADJUSTMENT.equals(adjustment.getAdjustment_type())) {
            throw new IllegalStateException("历史跨期调整归属或金额不一致");
        }
    }

    private void recordClosedDayAdjustment(OrderVoid record, Order order) {
        String day = originalBusinessDay(record, order);
        if (record.getRefund_amount_fen() == null || record.getRefund_amount_fen() <= 0 || !StringUtils.hasText(day)) return;
        if (dailyCloseSnapshotMapper == null) throw new IllegalStateException("营业日封账查询服务不可用");
        DailyCloseSnapshot closed = dailyCloseSnapshotMapper.selectOne(new QueryWrapper<DailyCloseSnapshot>()
                .eq("shop_id", order.getShop_id()).eq("business_day", day)
                .eq("state", DailyCloseSnapshot.STATE_CLOSED).last("LIMIT 1"));
        if (closed == null) return;
        if (dailyAdjustmentMapper == null) throw new IllegalStateException("已封账营业日调整服务不可用");
        Date now = new Date();
        String adjustmentNo = "ADJ_VOID_" + record.getId();
        if (financialAdjustmentMapper.selectCount(new QueryWrapper<FinancialAdjustment>()
                .eq("shop_id", order.getShop_id()).eq("void_no", record.getVoid_no())) > 0
                || dailyAdjustmentMapper.selectCount(new QueryWrapper<DailyAdjustment>()
                .eq("shop_id", order.getShop_id()).eq("adjustment_no", adjustmentNo)) > 0) {
            throw new ApiException(409, "VOID_FINANCIAL_FACTS_INVALID", "该作废工单已存在跨期调整，须核实后处理，禁止重复冲抵");
        }
        Date original;
        try { original = new java.text.SimpleDateFormat("yyyy-MM-dd").parse(day); }
        catch (java.text.ParseException ex) { throw new IllegalStateException("原营业日无效", ex); }
        requireRow(financialAdjustmentMapper.insert(FinancialAdjustment.builder()
                .adjustment_no(adjustmentNo).order_id(order.getId()).order_no(order.getOrder_no())
                .shop_id(order.getShop_id()).merchant_key(order.getMerchant_key() != null ? order.getMerchant_key() : "ALL")
                .original_stat_date(original).adjusted_stat_date(java.sql.Date.valueOf(resolveRefundBusinessDay(order.getShop_id()))).channel("void")
                .adjustment_type(FinancialAdjustment.TYPE_REFUND_ADJUSTMENT).amount_fen(-record.getRefund_amount_fen())
                .reason("跨期账单作废负向冲抵: " + record.getReason()).void_no(record.getVoid_no()).created_at(now).build()), "跨期调整流水写入失败");
        requireRow(dailyAdjustmentMapper.insert(DailyAdjustment.builder()
                .adjustment_no(adjustmentNo).snapshot_id(closed.getId()).shop_id(order.getShop_id()).business_day(day)
                .adjustment_type(DailyAdjustment.TYPE_POST_CLOSE_REFUND).amount_fen(Math.toIntExact(-record.getRefund_amount_fen()))
                .order_id(order.getId().longValue()).reason("账单作废跨期冲抵: " + record.getReason())
                .operator_id(record.getOperator_id()).created_at(now).build()), "封账调整流水写入失败");
    }

    private OrderVoidStep createStep(OrderVoid orderVoid, int seq, String stepType,
                                     String idempotencyKey, String channel, long amountFen) {
        OrderVoidStep step = OrderVoidStep.builder()
                .void_id(orderVoid.getId())
                .void_no(orderVoid.getVoid_no())
                .step_no(seq)
                .step_type(stepType)
                .status(OrderVoidStep.STATUS_PROCESSING)
                .idempotency_key(idempotencyKey)
                // Persist intent in the caller transaction BEFORE transport. No FK/read from REQUIRES_NEW reservation.
                .out_refund_no(OrderVoidStep.STEP_WECHAT_REFUND.equals(stepType)
                        ? com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo(orderVoid.getOrder_no(), idempotencyKey) : null)
                .target_channel(channel)
                .amount_fen(amountFen)
                .retry_count(0)
                .created_at(new Date())
                .build();
        requireRow(orderVoidStepMapper.insert(step), "作废步骤写入失败");
        return step;
    }

    private void markStepSuccess(OrderVoidStep step, String result) {
        step.setStatus(OrderVoidStep.STATUS_SUCCESS);
        step.setResult_json(result);
        step.setExecuted_at(new Date());
        requireRow(orderVoidStepMapper.updateById(step), "作废步骤状态更新失败");
    }

    private void markStepFailed(OrderVoidStep step, String errMsg) {
        step.setStatus(OrderVoidStep.STATUS_FAILED);
        step.setError_message(safeTruncate(errMsg, 1000));
        step.setExecuted_at(new Date());
        try {
            requireRow(orderVoidStepMapper.updateById(step), "作废步骤状态更新失败");
        } catch (Exception ex) {
            log.warn("updateById OrderVoidStep failed: {}", ex.getMessage());
        }
    }

    private void validateAssetAdmission(Order order) {
        TakeoutDelivery delivery = billVoidDelivery(order);
        if (delivery != null && !deliveryTerminal(delivery)
                && (!"submitted".equals(delivery.getDispatch_status())
                    || com.lanf.util.TakeoutRefundGate.hasDeliveryStarted(delivery)
                    || delivery.getCancellation() != null)) {
            throw new ApiException(409, "VOID_DELIVERY_REQUIRES_REVIEW", "配送须先通过现有配送流程确认终态");
        }
        if (collectionIntentService != null
                && collectionIntentService.hasCollectionBlockingVoid(order.getShop_id(), order.getOrder_no(), true)) {
            throw new ApiException(409, "VOID_COLLECTION_REQUIRES_REVIEW", "存在待核实的收款意向，须先核实入账");
        }
    }

    private TakeoutDelivery billVoidDelivery(Order order) {
        if (takeoutDeliveryService == null || !"外卖".equals(order.getDineInOrTakeOut())) return null;
        TakeoutDelivery delivery = takeoutDeliveryService.getByOrderId(order.getId());
        if (delivery == null || !Objects.equals(delivery.getOrder_id(), order.getId())
                || !Objects.equals(delivery.getShop_id(), order.getShop_id())
                || !Objects.equals(delivery.getOrder_no(), order.getOrder_no())) {
            throw new ApiException(409, "VOID_DELIVERY_REQUIRES_REVIEW", "缺少同门店原订单配送凭据");
        }
        // A batch can be unresolved before a provider order ID or dispatch marker exists.
        if (delivery.getCancellation() == null && courierCancellationRecovery != null) {
            courierCancellationRecovery.attach(Collections.singletonList(delivery));
        }
        return delivery;
    }

    /** Delivery remains an independent authority. A delivered order is returned to finance without recancelling a rider. */
    private static boolean deliveryTerminal(TakeoutDelivery delivery) {
        if ("pending".equals(delivery.getZsq_dispatch_status())) return false;
        if (delivery.getCancellation() != null
                && !"CONFIRMED".equals(delivery.getCancellation().getCancellationState())) return false;
        return "completed".equals(delivery.getDispatch_status())
                || ("cancelled".equals(delivery.getDispatch_status())
                    && (delivery.getZsq_open_order_id() == null || delivery.getCancellation() != null
                        || "rider_cancelled".equals(delivery.getZsq_dispatch_status())));
    }

    private void finishVoid(OrderVoid record, Order order, int stepNo, List<String> completed) {
        List<PaymentLedger> rows = paymentLedgerService.list(new QueryWrapper<PaymentLedger>()
                .eq("shop_id", order.getShop_id()).eq("order_no", order.getOrder_no()).orderByAsc("id"));
        BillVoidCalculator.VoidPlan money = BillVoidCalculator.calculate(order, rows, null, null, 1.0);
        validateFinancialFacts(order, rows, money);
        if (!money.isCanVoid() || money.getTotalRemainingRefundableFen() != 0) {
            throw new ApiException(409, "VOID_REQUIRES_REVIEW", "原支付资金未完成结算");
        }

        verifyClearedMoney(order, rows);
        validateAssetAdmission(order);
        ReceivableClaim claim = receivableClaimMapper == null ? null : receivableClaimMapper.selectOne(
                new QueryWrapper<ReceivableClaim>().eq("shop_id", order.getShop_id()).eq("order_no", order.getOrder_no())
                        .last("LIMIT 1 FOR UPDATE"));
        if (claim == null && "receivable".equalsIgnoreCase(order.getPayment_method())) {
            throw new IllegalStateException("作废前缺少原应收凭据");
        }
        if (claim != null && ReceivableClaim.STATUS_OPEN.equals(claim.getStatus())) {
            validateReceivableClaim(order, claim);
            String key = record.getVoid_no() + "_RECEIVABLE_REVOKE";
            OrderVoidStep step = createStep(record, stepNo++, OrderVoidStep.STEP_RECEIVABLE_REVOKE,
                    key, "receivable", claim.getOutstandingFen());
            com.lanf.receivable.entity.ReceivableLedger reversal = receivableService.reverse(order.getShop_id(),
                    record.getOperator_id(), order.getMerchantId(), claim.getId(), key, "账单作废撤销挂账应收");
            if (reversal == null || reversal.getId() == null) throw new IllegalStateException("缺少授信撤销凭据");
            markStepSuccess(step, "应收已通过权威账本撤销");
            completed.add(OrderVoidStep.STEP_RECEIVABLE_REVOKE);
        } else if (claim != null) {
            validateReversedReceivable(order, claim);
        }

        boolean cancelOrder = !"cancelled".equals(order.getTransac_status())
                || !"cancelled".equals(order.getOrder_receiving());
        if (cancelOrder) {
            order.setTransac_status("cancelled");
            order.setOrder_receiving("cancelled");
            String remark = order.getRemark() != null ? order.getRemark().trim() : "";
            order.setRemark(safeTruncate(remark + " 【已作废: " + record.getReason() + "】", 250));
            order.setRevision(order.getRevision() != null ? order.getRevision() + 1 : 1);
        }
        if (userCouponMapper != null) {
            List<UserCoupon> used = userCouponMapper.selectList(new QueryWrapper<UserCoupon>()
                    .eq("order_no", order.getOrder_no()).last("FOR UPDATE"));
            if (used == null) throw new IllegalStateException("优惠券核销事实不可用");
            if (!used.isEmpty()) {
                OrderVoidStep step = createStep(record, stepNo++, OrderVoidStep.STEP_COUPON_RESTORE,
                        record.getVoid_no() + "_COUPON_RESTORE", "coupon", 0L);
                for (UserCoupon coupon : used) {
                    requireRow(userCouponMapper.update(null, new UpdateWrapper<UserCoupon>()
                            .eq("id", coupon.getId()).eq("order_no", order.getOrder_no()).eq("status", 1)
                            .set("order_no", null).set("use_time", null).set("status", 0)), "优惠券核销解除失败");
                }
                markStepSuccess(step, "已解除原订单优惠券核销");
                completed.add(OrderVoidStep.STEP_COUPON_RESTORE);
            }
        }
        if (StringUtils.hasText(order.getTable_number())) {
            OrderVoidStep step = createStep(record, stepNo++, OrderVoidStep.STEP_TABLE_RELEASE,
                    record.getVoid_no() + "_TABLE_RELEASE", "table", 0L);
            recalculateTableOccupancy(order, order.getShop_id());
            markStepSuccess(step, "已核对原订单的桌台占用");
            completed.add(OrderVoidStep.STEP_TABLE_RELEASE);
        }
        TakeoutDelivery delivery = billVoidDelivery(order);
        if (delivery != null && !deliveryTerminal(delivery)) {
            takeoutDeliveryService.markCancelledIfPresent(order.getOrder_no());
        }
        if (collectionIntentService != null) {
            collectionIntentService.cancelAllForOrder(order.getShop_id(), order.getOrder_no());
        }
        if (kdsOrderHook != null) {
            OrderVoidStep step = createStep(record, stepNo, OrderVoidStep.STEP_KDS_CANCEL,
                    record.getVoid_no() + "_KDS_CANCEL", "kds", 0L);
            kdsOrderHook.cancelForBillVoid(order);
            markStepSuccess(step, "云端厨显作废已确认");
            completed.add(OrderVoidStep.STEP_KDS_CANCEL);
        }
        applyFullOrderDishStockVoid(order, record);
        restoreFirstOrderEligibilityOnVoid(order);
        verifyAssetResults(order, true);
        if (cancelOrder && !orderService.updateById(order)) throw new IllegalStateException("作废订单状态更新失败");
        recordClosedDayAdjustment(record, order);
        record.setStatus(OrderVoid.STATUS_COMPLETED);
        record.setCompleted_at(new Date());
        requireRow(orderVoidMapper.updateById(record), "作废工单状态更新失败");
    }

    private void verifyCompletedVoid(Order order, OrderVoid record, boolean lockReceivable) {
        try {
            if (!Objects.equals(record.getOrder_id(), order.getId()) || !Objects.equals(record.getShop_id(), order.getShop_id())
                    || !Objects.equals(record.getOrder_no(), order.getOrder_no()) || !"cancelled".equals(order.getTransac_status())) {
                throw new IllegalStateException("历史工单与作废订单不一致");
            }
            verifyCompletedFinancialProof(order, lockReceivable);
            verifyAssetResults(order, false);
            if (kdsOrderHook != null) kdsOrderHook.verifyCloudCancellation(order);
            verifyHistoricalAdjustment(record, order);
        } catch (RuntimeException discrepancy) {
            log.warn("Bill void proof unavailable voidId={} causeType={}", record.getId(), discrepancy.getClass().getSimpleName());
            throw new ApiException(409, "VOID_REQUIRES_REVIEW", "历史工单的资金或关联资产未能核验，请人工核对");
        }
    }

    private void verifyAssetResults(Order order, boolean lockedCompletion) {
        if (userCouponMapper != null
                && userCouponMapper.selectCount(new QueryWrapper<UserCoupon>().eq("order_no", order.getOrder_no())) != 0) {
            throw new IllegalStateException("原订单仍关联优惠券");
        }
        TakeoutDelivery delivery = billVoidDelivery(order);
        if (delivery != null && !deliveryTerminal(delivery)) throw new IllegalStateException("配送终态未核实");
        if (collectionIntentService != null
                && collectionIntentService.hasCollectionBlockingVoid(order.getShop_id(), order.getOrder_no(), false)) {
            throw new IllegalStateException("原订单收款意向未闭合");
        }
        if (StringUtils.hasText(order.getTable_number())) {
            Table table = tableService.getOne(new QueryWrapper<Table>().eq("shop_id", order.getShop_id())
                    .eq("number", order.getTable_number().trim()).last(lockedCompletion ? "LIMIT 1 FOR UPDATE" : "LIMIT 1"));
            if (table != null && Objects.equals(order.getOrder_no(), table.getOrder_no())) {
                throw new IllegalStateException("桌台仍关联原订单");
            }
        }
    }

    private void recalculateTableOccupancy(Order voidOrder, int shopId) {
        Table table = tableService.getOne(new QueryWrapper<Table>().eq("shop_id", shopId)
                .eq("number", voidOrder.getTable_number().trim()).last("LIMIT 1 FOR UPDATE"));
        if (table == null) return;
        // A delayed confirmation may find this table already allocated to a newer order.
        if (StringUtils.hasText(table.getOrder_no()) && !Objects.equals(table.getOrder_no(), voidOrder.getOrder_no())) return;

        List<Order> activeOrders = orderService.list(new QueryWrapper<Order>().eq("shop_id", shopId)
                .eq("table_number", voidOrder.getTable_number().trim())
                .ne("order_no", voidOrder.getOrder_no()).in("transac_status", "unsettled", "unpay").orderByAsc("id"));
        if (activeOrders == null) throw new IllegalStateException("桌台当前订单查询失败");
        long amount = 0;
        for (Order active : activeOrders) amount = ExactMoney.add(amount, ExactMoney.optionalFen(active.getSett_amount()));
        boolean free = activeOrders.isEmpty();
        if (free && !Objects.equals(table.getOrder_no(), voidOrder.getOrder_no())) return;

        UpdateWrapper<Table> projection = new UpdateWrapper<Table>().eq("id", table.getId()).eq("shop_id", shopId)
                .eq("number", voidOrder.getTable_number().trim())
                .set("status", free ? 0 : 1).set("amount", ExactMoney.yuan(amount))
                .set("order_no", free ? null : activeOrders.get(0).getOrder_no());
        if (free) projection.set("out_time", null);
        if (!tableService.update(projection)) throw new IllegalStateException("桌台占用更新失败");
    }

    private User findPayerUser(Order order) {
        if (order == null) return null;
        if (StringUtils.hasText(order.getOpenid())) {
            return userService.getOne(new QueryWrapper<User>().eq("openid", order.getOpenid().trim()).last("LIMIT 1"));
        }
        return null;
    }

    private static String resolveStatDate(Order order) {
        if (order == null) return null;
        Date t = order.getPay_time() != null ? order.getPay_time() : order.getOrder_time();
        if (t == null) return null;
        return new java.text.SimpleDateFormat("yyyy-MM-dd").format(t);
    }

    private String resolveOperatorName(Integer adminId) {
        if (adminId == null || adminService == null) return "收银员";
        String resolved = AdminNameResolver.resolveDisplayName(adminId, adminService);
        return StringUtils.hasText(resolved) ? resolved : "管理员(" + adminId + ")";
    }

    private String serializeSnapshot(Order order, List<PaymentLedger> ledgers, BillVoidCalculator.VoidPlan plan,
                                     com.lanf.order.RefundStockAction stockAction) {
        try {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("order", order);
            map.put("ledgers", ledgers);
            map.put("originalBusinessDay", resolveLedgerBusinessDay(order, ledgers));
            map.put("plan", plan);
            if (stockAction != null) {
                map.put("stockAction", stockAction.name());
            }
            return objectMapper.writeValueAsString(map);
        } catch (Exception ex) {
            throw new IllegalStateException("作废资金快照无法持久化", ex);
        }
    }

    private com.lanf.order.RefundStockAction extractStockActionFromSnapshot(OrderVoid record) {
        if (record == null || !StringUtils.hasText(record.getSnapshot_json())) {
            return null;
        }
        try {
            com.fasterxml.jackson.databind.JsonNode root = objectMapper.readTree(record.getSnapshot_json());
            com.fasterxml.jackson.databind.JsonNode node = root != null ? root.get("stockAction") : null;
            if (node == null || node.isNull() || !StringUtils.hasText(node.asText())) {
                return null;
            }
            return com.lanf.order.RefundStockAction.from(node.asText(), com.lanf.order.RefundStockAction.RESTORE);
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 全单退单明细与库存逆操作：当调用方指定了 stockAction（RESTORE / NO_RESTORE / OUT_OF_STOCK）时，
     * 遍历所有有效菜品明细，执行对应库存策略并将明细软标记为 refunded。
     */
    private void applyFullOrderDishStockVoid(Order order, OrderVoid record) {
        com.lanf.order.RefundStockAction stockAction = extractStockActionFromSnapshot(record);
        if (stockAction == null || order == null || order.getId() == null || orderDetailService == null) {
            return;
        }
        List<OrderDetail> details = orderDetailService.list(new QueryWrapper<OrderDetail>()
                .eq("mId", order.getId())
                .orderByAsc("id"));
        if (details == null || details.isEmpty()) {
            return;
        }
        String operator = record != null && record.getOperator_id() != null
                ? "bill_void_admin:" + record.getOperator_id()
                : "bill_void";
        String reason = record != null && StringUtils.hasText(record.getReason())
                ? record.getReason().trim()
                : "全单退单";
        for (OrderDetail detail : details) {
            if (detail == null || !com.lanf.order.OrderDetailQueryHelper.isActiveLine(detail)) {
                continue;
            }
            int qty = com.lanf.order.OrderDetailQuantityParser.parsePositive(detail.getQuantity());
            if (dishShopStockService != null && order.getShop_id() != null && qty > 0) {
                dishShopStockService.handleRefundStock(detail, order.getShop_id(), qty, stockAction, operator, reason);
            }
            int prevRefunded = detail.getRefunded_quantity() != null ? detail.getRefunded_quantity() : 0;
            detail.setRefunded_quantity(prevRefunded + qty);
            detail.setLine_status(com.lanf.order.OrderDetailLineStatus.REFUNDED);
            orderDetailService.updateById(detail);
        }
    }

    /**
     * 全单退单后幂等恢复首单核销资格（USED -> RESTORED），异常不阻断主流程。
     */
    private void restoreFirstOrderEligibilityOnVoid(Order order) {
        if (firstOrderRedemptionMapper == null || order == null || order.getId() == null) {
            return;
        }
        try {
            UpdateWrapper<com.lanf.marketing.entity.FirstOrderRedemption> uw = new UpdateWrapper<>();
            uw.eq("order_id", order.getId())
                    .eq("status", "USED")
                    .set("status", "RESTORED")
                    .set("restored_reason", "full_refund")
                    .set("restored_at", java.time.LocalDateTime.now());
            firstOrderRedemptionMapper.update(null, uw);
        } catch (Exception e) {
            log.warn("[first-order] 全单退单资格恢复失败（不影响退单）: {}", e.getMessage());
        }
    }

    private static Double fenToYuan(Long fen) {
        if (fen == null) return 0.0;
        return BigDecimal.valueOf(fen).divide(BigDecimal.valueOf(100), 2, BigDecimal.ROUND_HALF_UP).doubleValue();
    }

    private static boolean isOnlineChannel(String channel) {
        if (channel == null) return false;
        String s = channel.toLowerCase();
        return s.contains("wechat") || s.contains("wx") || s.contains("alipay");
    }

    private static String resolveChannelName(String channel) {
        if (channel == null) return "未知渠道";
        switch (channel.toLowerCase()) {
            case "wechat":
            case "wechat_qr":
                return "微信支付";
            case "alipay":
            case "alipay_qr":
                return "支付宝";
            case "cash":
                return "现金支付";
            case "balance":
            case "balance_principal":
            case "gift":
                return "会员余额";
            case "receivable":
                return "挂账应收";
            default:
                return channel;
        }
    }

    /** Sum only immutable succeeded refund rows of this exact request and original payment. */
    private static boolean hasExactRequestMoney(com.lanf.payment.service.PaymentRefundLedger.Entry origin,
                                                List<PaymentLedger> confirmedLedgers) {
        long linkedFen = 0;
        for (PaymentLedger fact : confirmedLedgers) {
            if (!origin.outRefundNo.equals(fact.getProvider_transaction_id())) continue;
            if (!PaymentLedger.STATUS_SUCCEEDED.equals(fact.getStatus())
                    || !PaymentLedger.ENTRY_TYPE_REFUND.equals(fact.getEntry_type())
                    || !PaymentLedger.CHANNEL_WECHAT.equals(fact.getChannel())
                    || !origin.originalLedgerId.equals(fact.getOriginal_ledger_id())
                    || fact.getAmount_fen() == null || fact.getAmount_fen() >= 0) return false;
            linkedFen = Math.addExact(linkedFen, Math.negateExact(fact.getAmount_fen().longValue()));
            if (linkedFen > origin.requestedFen) return false;
        }
        return linkedFen == origin.requestedFen;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void onPaymentRefundSettled(String orderNo, String channel, long refundedFen) {
        if (!StringUtils.hasText(orderNo) || !PaymentLedger.CHANNEL_WECHAT.equalsIgnoreCase(channel) || refundedFen <= 0) return;
        // Match submission's order -> void lock order; immutable ledgers are read under the order lock.
        Order confirmedOrder = orderService.getOne(new QueryWrapper<Order>()
                .eq("order_no", orderNo.trim()).last("LIMIT 1 FOR UPDATE"));
        if (confirmedOrder == null) return;
        OrderVoid voidRecord = orderVoidMapper.selectOne(new QueryWrapper<OrderVoid>()
                .eq("shop_id", confirmedOrder.getShop_id()).eq("order_no", orderNo.trim())
                .eq("status", OrderVoid.STATUS_PROCESSING).orderByDesc("id").last("LIMIT 1 FOR UPDATE"));
        if (voidRecord == null || !Objects.equals(confirmedOrder.getShop_id(), voidRecord.getShop_id())
                || !Objects.equals(confirmedOrder.getOrder_no(), voidRecord.getOrder_no())
                || (voidRecord.getOrder_id() != null && !Objects.equals(confirmedOrder.getId(), voidRecord.getOrder_id()))) return;

        List<PaymentLedger> confirmedLedgers = paymentLedgerService.list(new QueryWrapper<PaymentLedger>()
                .eq("shop_id", voidRecord.getShop_id()).eq("order_no", orderNo.trim()).orderByAsc("id"));
        BillVoidCalculator.VoidPlan confirmedPlan = BillVoidCalculator.calculate(confirmedOrder, confirmedLedgers, null, null, 1.0);
        validateFinancialFacts(confirmedOrder, confirmedLedgers, confirmedPlan);
        if (!confirmedPlan.isCanVoid() || confirmedPlan.getTotalOriginalPaidFen() <= 0
                || confirmedPlan.getTotalRemainingRefundableFen() != 0) return;

        List<OrderVoidStep> steps = orderVoidStepMapper.selectList(new QueryWrapper<OrderVoidStep>()
                .eq("void_id", voidRecord.getId())
                .eq("step_type", OrderVoidStep.STEP_WECHAT_REFUND)
                .eq("status", OrderVoidStep.STATUS_PROCESSING));
        if (steps == null || steps.isEmpty()) return;
        for (OrderVoidStep step : steps) {
            if (!StringUtils.hasText(step.getIdempotency_key()) || !StringUtils.hasText(step.getOut_refund_no())) {
                log.warn("作废退款步骤缺少原申请关联，保留差异 voidId={}", voidRecord.getId());
                return;
            }
            if (paymentRefundLedger == null) throw new IllegalStateException("退款申请权威服务不可用");
            com.lanf.payment.service.PaymentRefundLedger.Entry origin = paymentRefundLedger.findByOutRefundNo(step.getOut_refund_no());
            if (origin == null || !origin.isSuccessful() || origin.appliedFen != origin.requestedFen
                    || origin.shopId != voidRecord.getShop_id() || !orderNo.trim().equals(origin.orderNo)
                    || !step.getIdempotency_key().equals(origin.idempotencyKey) || step.getAmount_fen() == null
                    || step.getAmount_fen().longValue() != origin.requestedFen || origin.originalLedgerId == null) return;
            if (!hasExactRequestMoney(origin, confirmedLedgers)) return;
        }
        BillVoidCalculator.ChannelVoidPlan confirmedWechatFacts = confirmedPlan.getChannelPlans().get("wechat");
        if (confirmedWechatFacts == null || confirmedWechatFacts.getOriginalPaidFen() <= 0 || refundedFen > confirmedWechatFacts.getOriginalPaidFen()) return;
        // The exact request-bound full sum above is authoritative; callback amounts can be full-request replays.
        for (OrderVoidStep step : steps) {
            if (!"wechat".equalsIgnoreCase(step.getTarget_channel()) || step.getAmount_fen() == null
                    || step.getAmount_fen() <= 0 || step.getAmount_fen() > confirmedWechatFacts.getOriginalPaidFen()
                    || !OrderVoidStep.STATUS_PROCESSING.equals(step.getStatus())) return;
        }
        for (OrderVoidStep step : steps) {
            markStepSuccess(step, "微信退款已到账并完成权威流水记录: ¥" + fenToYuan(step.getAmount_fen()));
        }

        int remainingPending = orderVoidStepMapper.selectCount(new QueryWrapper<OrderVoidStep>()
                .eq("void_id", voidRecord.getId())
                .in("status", OrderVoidStep.STATUS_PENDING, OrderVoidStep.STATUS_PROCESSING));
        int failedCount = orderVoidStepMapper.selectCount(new QueryWrapper<OrderVoidStep>()
                .eq("void_id", voidRecord.getId())
                .eq("status", OrderVoidStep.STATUS_FAILED));

        if (failedCount > 0) {
            voidRecord.setStatus(OrderVoid.STATUS_MANUAL_INTERVENTION);
            voidRecord.setFailure_reason("存在失败步骤，需人工介入处理");
            requireRow(orderVoidMapper.updateById(voidRecord), "作废工单状态更新失败");
        } else if (remainingPending == 0) {
            int nextStep = orderVoidStepMapper.selectList(new QueryWrapper<OrderVoidStep>()
                    .eq("void_id", voidRecord.getId())).stream()
                    .map(OrderVoidStep::getStep_no).filter(Objects::nonNull)
                    .max(Integer::compareTo).orElse(0) + 1;
            finishVoid(voidRecord, confirmedOrder, nextStep, new ArrayList<>());
        }
    }

    /** Order/channel alone is not an originating-request authority. Retain old callers as explicit discrepancies. */
    @Override
    @Deprecated
    public void onPaymentRefundFailed(String orderNo, String channel, String errorMessage) {
        log.warn("未提供原退款申请的作废失败通知已阻止 orderNo={}", orderNo);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void onProviderRefundFailed(String outRefundNo, String errorMessage) {
        if (!StringUtils.hasText(outRefundNo)) return;
        if (paymentRefundLedger == null) throw new IllegalStateException("退款申请权威服务不可用");
        com.lanf.payment.service.PaymentRefundLedger.Entry origin = paymentRefundLedger.findByOutRefundNo(outRefundNo.trim());
        if (origin == null || !origin.authenticatedClosed || origin.providerRefundId == null
                || origin.originalLedgerId == null || origin.appliedFen != 0) return;
        // Same order-first lock order as submission and successful settlement. No independent financial commit.
        Order order = orderService.getOne(new QueryWrapper<Order>().eq("shop_id", origin.shopId)
                .eq("order_no", origin.orderNo).last("LIMIT 1 FOR UPDATE"));
        if (order == null) throw new IllegalStateException("原退款订单不存在");
        com.lanf.payment.service.PaymentRefundLedger.OriginalPayment original = paymentRefundLedger.originalPayment(
                origin.shopId, origin.orderNo, origin.expectedTransactionId);
        if (!origin.originalLedgerId.equals(original.id) || !original.orderId.equals(order.getId().longValue()))
            throw new IllegalStateException("退款申请与原订单归属冲突");
        List<OrderVoidStep> candidates = orderVoidStepMapper.selectList(new QueryWrapper<OrderVoidStep>()
                .eq("idempotency_key", origin.idempotencyKey).eq("out_refund_no", origin.outRefundNo)
                .eq("step_type", OrderVoidStep.STEP_WECHAT_REFUND).eq("target_channel", "wechat")
                .eq("amount_fen", origin.requestedFen).in("status", OrderVoidStep.STATUS_PROCESSING, OrderVoidStep.STATUS_FAILED));
        if (candidates == null || candidates.size() != 1) {
            log.warn("退款终态无唯一作废来源关联，保留差异 outRefundNo={}", origin.outRefundNo);
            return;
        }
        OrderVoidStep candidate = candidates.get(0);
        // SQL collations can be case-insensitive; authority comparisons remain exact in Java.
        if (!origin.idempotencyKey.equals(candidate.getIdempotency_key()) || !origin.outRefundNo.equals(candidate.getOut_refund_no())) return;
        OrderVoid record = orderVoidMapper.selectOne(new QueryWrapper<OrderVoid>().eq("id", candidate.getVoid_id())
                .eq("shop_id", origin.shopId).eq("order_id", order.getId()).eq("order_no", origin.orderNo)
                .eq("status", OrderVoid.STATUS_PROCESSING).last("LIMIT 1 FOR UPDATE"));
        if (record == null) return;
        List<OrderVoidStep> locked = orderVoidStepMapper.selectList(new QueryWrapper<OrderVoidStep>()
                .eq("id", candidate.getId()).eq("void_id", record.getId()).eq("idempotency_key", origin.idempotencyKey)
                .eq("out_refund_no", origin.outRefundNo).eq("step_type", OrderVoidStep.STEP_WECHAT_REFUND)
                .eq("target_channel", "wechat").eq("amount_fen", origin.requestedFen)
                .in("status", OrderVoidStep.STATUS_PROCESSING, OrderVoidStep.STATUS_FAILED).last("FOR UPDATE"));
        if (locked == null || locked.size() != 1) throw new IllegalStateException("作废退款来源关联发生冲突");
        OrderVoidStep step = locked.get(0);
        com.lanf.payment.service.PaymentRefundLedger.Entry confirmedClosed=paymentRefundLedger.lockAuthenticatedClosedForFinalization(origin.outRefundNo);
        if(confirmedClosed==null)return;
        if(!origin.idempotencyKey.equals(confirmedClosed.idempotencyKey)||!origin.originalLedgerId.equals(confirmedClosed.originalLedgerId))
            throw new IllegalStateException("退款关闭来源关联发生变更，须核实");
        if (!OrderVoidStep.STATUS_FAILED.equals(step.getStatus())) {
            step.setStatus(OrderVoidStep.STATUS_FAILED);
            step.setError_message(safeTruncate(errorMessage, 1000));
            step.setExecuted_at(new Date());
            requireRow(orderVoidStepMapper.updateById(step), "作废退款失败步骤更新失败");
        }
        record.setStatus(OrderVoid.STATUS_MANUAL_INTERVENTION);
        record.setFailure_reason(safeTruncate("线上退款失败: " + errorMessage, 1000));
        requireRow(orderVoidMapper.updateById(record), "作废工单状态更新失败");
    }
}
