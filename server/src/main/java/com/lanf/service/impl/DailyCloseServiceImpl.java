package com.lanf.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.payment.support.PaymentChannelCatalog;
import com.lanf.security.JwtTokenService;
import com.lanf.service.*;
import com.lanf.payment.entity.PaymentMerchantConfigEntity;
import com.lanf.payment.mapper.PaymentMerchantConfigMapper;
import org.springframework.util.StringUtils;
import com.lanf.util.AdminNameResolver;
import com.lanf.util.AdminPasswordUtil;
import com.lanf.util.OrderNetRevenue;
import com.lanf.util.ShopBusinessWindowResolver;
import com.lanf.receivable.model.ReceivableWindowSummary;
import com.lanf.receivable.service.ReceivableService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 营业日关账与商业 Z 报表核心服务实现 (POS-SDC-301 ~ POS-SDC-304)
 */
@Service
public class DailyCloseServiceImpl extends ServiceImpl<DailyCloseSnapshotMapper, DailyCloseSnapshot>
        implements IDailyCloseService {

    private static final Logger log = LoggerFactory.getLogger(DailyCloseServiceImpl.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String PRECHECK_SUBJECT = "daily-precheck";
    private static final long PRECHECK_TTL_MILLIS = 5 * 60 * 1000L;
    private static final ZoneOffset BUSINESS_OFFSET = ZoneOffset.ofHours(8);

    @Autowired
    private DailyCloseSnapshotMapper snapshotMapper;
    @Autowired
    private DailyAdjustmentMapper adjustmentMapper;
    @Autowired
    private IDailyStatService dailyStatService;
    @Autowired
    private IOrderService orderService;
    @Autowired
    private IPaymentService paymentService;
    @Autowired
    private IShopService shopService;
    @Autowired
    private DrawerSessionMapper drawerSessionMapper;
    @Autowired
    private CashMovementMapper cashMovementMapper;
    @Autowired
    private PaymentLedgerMapper paymentLedgerMapper;
    @Autowired
    private IAdminService adminService;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JwtTokenService jwtTokenService;
    @Autowired(required = false)
    private PaymentMerchantConfigMapper paymentMerchantConfigMapper;
    @Autowired
    private com.lanf.payment.service.OrderLedgerConsistencyService orderLedgerConsistencyService;
    @Autowired
    private IMemberRechargeService memberRechargeService;
    @Autowired(required = false)
    private ReceivableService receivableService;
    @Autowired(required = false)
    private com.lanf.service.IDishShopStockService dishShopStockService;
    @Autowired(required = false)
    private com.lanf.service.IOrderDetailService orderDetailService;
    @Autowired(required = false)
    private com.lanf.kds.service.KdsOrderHook kdsOrderHook;
    @Autowired(required = false)
    private com.lanf.service.ITakeoutDeliveryService takeoutDeliveryService;
    @Autowired(required = false)
    private com.lanf.payment.service.CashierCollectionIntentService collectionIntentService;
    @Autowired(required = false)
    private com.lanf.security.SecurityAuditService securityAuditService;
    @Autowired(required = false)
    private javax.servlet.http.HttpServletRequest httpServletRequest;

    private java.time.Clock clock = java.time.Clock.system(java.time.ZoneId.of("Asia/Shanghai"));

    public void setClock(java.time.Clock clock) {
        this.clock = clock;
    }

    private LocalDateTime currentDateTime() {
        return clock != null ? LocalDateTime.now(clock) : LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai"));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Map<String, Object> precheck(Integer shopId, Integer adminId, String statDate) {
        return precheck(shopId, adminId, statDate, 30);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Map<String, Object> precheck(Integer shopId, Integer adminId, String statDate, Integer staleMinutesThreshold) {
        return precheckSnapshot(shopId, adminId, statDate, staleMinutesThreshold, null);
    }

    private Map<String, Object> precheckSnapshot(Integer shopId, Integer adminId, String statDate,
                                                Integer staleMinutesThreshold, DailyCloseSnapshot closedContext) {
        int thresholdMinutes = (staleMinutesThreshold != null && staleMinutesThreshold > 0) ? staleMinutesThreshold : 30;
        Shop shop = resolveShop(shopId);
        CloseSequenceContext sequence = resolveCloseSequence(shop);
        LocalDate settlementDay = closedContext == null
                ? resolveCloseSettlementDay(shop, statDate, sequence) : snapshotBusinessDay(closedContext);
        String businessDay = settlementDay.toString();
        Date[] win = settlementWindow(shop, businessDay, settlementDay);

        List<Map<String, Object>> blockers = new ArrayList<>();
        List<Map<String, Object>> warnings = new ArrayList<>();

        // 0. 检查日结时间窗口：不得营业期间日结和不能提前日结，只能在营业日切日前，营业结束时间后进行日结
        LocalDateTime now = currentDateTime();
        ShopBusinessWindowResolver.DailyCloseWindowCheck timeCheck =
                ShopBusinessWindowResolver.validateDailyCloseWindow(shop, settlementDay, now);
        if (!timeCheck.isAllowed()) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("code", timeCheck.getCode());
            b.put("message", timeCheck.getMessage());
            b.put("open_time", timeCheck.getOpenTime());
            b.put("close_time", timeCheck.getCloseTime());
            b.put("settle_time", timeCheck.getSettleTime());
            b.put("count", 1);
            blockers.add(b);
        }

        // 1. 检查是否存在活动钱箱会话 (OPEN 或 CLOSING)
        QueryWrapper<DrawerSession> openDrawerQ = new QueryWrapper<DrawerSession>()
                .eq("shop_id", shop.getId())
                .eq("business_day", businessDay)
                .in("state", DrawerSession.STATE_OPEN, DrawerSession.STATE_CLOSING);
        List<DrawerSession> openDrawers = drawerSessionMapper.selectList(openDrawerQ);
        if (!openDrawers.isEmpty()) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("code", "OPEN_DRAWER_SESSIONS");
            b.put("message", "当前门店仍有 " + openDrawers.size() + " 个钱箱处于开班或交班中状态，必须先完成交班关箱");
            b.put("count", openDrawers.size());
            List<Map<String, Object>> details = new ArrayList<>();
            for (DrawerSession ds : openDrawers) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("sessionId", ds.getId());
                d.put("terminalId", ds.getTerminal_id());
                d.put("drawerCode", ds.getDrawer_code());
                d.put("openedBy", ds.getOpened_by());
                d.put("openedAt", ds.getOpened_at());
                details.add(d);
            }
            b.put("details", details);
            blockers.add(b);
        }

        // 2. 检查是否有未完成就餐或未结账订单 (transac_status = 'unsettled')
        QueryWrapper<Order> openOrderQ = new QueryWrapper<Order>()
                .eq("shop_id", shop.getId())
                .eq("transac_status", "unsettled")
                .and(w -> w.eq("is_test", 0).or().isNull("is_test"))
                .ge("order_time", win[0]).lt("order_time", win[1]);
        int openOrderCount = orderService.count(openOrderQ);
        List<Order> openOrders = openOrderCount > 0 ? orderService.list(openOrderQ) : Collections.emptyList();

        // 识别超过指定分钟数未支付的打包/外卖单
        long nowMillis = System.currentTimeMillis();
        long staleCutoffMillis = nowMillis - (thresholdMinutes * 60 * 1000L);
        List<Map<String, Object>> stalePackTakeoutOrders = new ArrayList<>();
        BigDecimal stalePackTakeoutAmount = BigDecimal.ZERO;

        if (openOrders != null) {
            for (Order o : openOrders) {
                if (com.lanf.payment.support.PaymentDiningTypeUtil.isPackOrDeliveryType(o.getDineInOrTakeOut())) {
                    Date orderTime = o.getOrder_time();
                    if (orderTime != null && orderTime.getTime() <= staleCutoffMillis) {
                        double sett = o.getSett_amount() != null ? o.getSett_amount() : 0.0;
                        double fee = o.getService_fee() != null ? o.getService_fee() : 0.0;
                        double disc = o.getDiscount_amount() != null ? o.getDiscount_amount() : 0.0;
                        double payable = Math.max(0.0, sett + fee - disc);
                        stalePackTakeoutAmount = stalePackTakeoutAmount.add(BigDecimal.valueOf(payable));

                        long ageMinutes = Math.max(0L, (nowMillis - orderTime.getTime()) / (60 * 1000L));
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", o.getId());
                        item.put("order_no", o.getOrder_no());
                        item.put("order_time", orderTime);
                        item.put("sett_amount", o.getSett_amount());
                        item.put("payable_amount", Math.round(payable * 100.0) / 100.0);
                        item.put("dineInOrTakeOut", o.getDineInOrTakeOut());
                        item.put("age_minutes", ageMinutes);
                        stalePackTakeoutOrders.add(item);
                    }
                }
            }
        }

        Map<String, Object> voidablePackTakeoutSummary = new LinkedHashMap<>();
        voidablePackTakeoutSummary.put("count", stalePackTakeoutOrders.size());
        voidablePackTakeoutSummary.put("amount", stalePackTakeoutAmount.setScale(2, java.math.RoundingMode.HALF_UP).doubleValue());
        voidablePackTakeoutSummary.put("threshold_minutes", thresholdMinutes);
        voidablePackTakeoutSummary.put("can_one_click_void", !stalePackTakeoutOrders.isEmpty());
        voidablePackTakeoutSummary.put("orders", stalePackTakeoutOrders);

        if (openOrderCount > 0) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("code", "OPEN_ORDERS");
            StringBuilder msg = new StringBuilder();
            msg.append("当前营业日仍有 ").append(openOrderCount).append(" 笔未完成或未结账订单，请结账或撤单");
            if (!stalePackTakeoutOrders.isEmpty()) {
                msg.append("（其中含 ").append(stalePackTakeoutOrders.size())
                   .append(" 笔超过 ").append(thresholdMinutes).append(" 分钟未支付的打包/外卖单，可一键全部作废）");
            }
            b.put("message", msg.toString());
            b.put("count", openOrderCount);
            b.put("voidable_pack_takeout", voidablePackTakeoutSummary);
            blockers.add(b);
        }

        // 3. 检查是否有 PENDING 状态的待确认支付/退款流水 (t_payment_ledger)
        QueryWrapper<PaymentLedger> pendingLedgerQ = new QueryWrapper<PaymentLedger>()
                .eq("shop_id", shop.getId())
                .eq("status", "PENDING")
                .and(w -> w.eq("is_test", 0).or().isNull("is_test"))
                .ge("occurred_at", win[0]).lt("occurred_at", win[1]);
        Integer pendingCount = paymentLedgerMapper.selectCount(pendingLedgerQ);
        if (pendingCount != null && pendingCount > 0) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("code", "PENDING_PAYMENTS");
            b.put("message", "当前营业日存在 " + pendingCount + " 笔待确认第三方交易流水，请等待回调或手动核实");
            b.put("count", pendingCount);
            blockers.add(b);
        }

        // 4. 检查是否有长短款超 50 元但未审批的已关闭钱箱
        QueryWrapper<DrawerSession> unapprovedQ = new QueryWrapper<DrawerSession>()
                .eq("shop_id", shop.getId())
                .eq("business_day", businessDay)
                .eq("state", DrawerSession.STATE_CLOSED)
                .isNull("approved_by")
                .and(w -> w.gt("variance_fen", 5000).or().lt("variance_fen", -5000));
        List<DrawerSession> unapprovedSessions = drawerSessionMapper.selectList(unapprovedQ);
        if (!unapprovedSessions.isEmpty()) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("code", "UNAPPROVED_CASH_VARIANCES");
            b.put("message", "当前营业日存在 " + unapprovedSessions.size() + " 笔差额超过 50 元的长短款未获店长审批");
            b.put("count", unapprovedSessions.size());
            blockers.add(b);
        }

        // 5. 警告项：微小长短款或零销售
        QueryWrapper<DrawerSession> minorVarQ = new QueryWrapper<DrawerSession>()
                .eq("shop_id", shop.getId())
                .eq("business_day", businessDay)
                .eq("state", DrawerSession.STATE_CLOSED)
                .ne("variance_fen", 0)
                .le("variance_fen", 5000)
                .ge("variance_fen", -5000);
        Integer minorVarCount = drawerSessionMapper.selectCount(minorVarQ);
        if (minorVarCount != null && minorVarCount > 0) {
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("code", "MINOR_CASH_VARIANCE");
            w.put("message", "当前营业日存在 " + minorVarCount + " 笔 50 元以内的长短款微小差异");
            w.put("count", minorVarCount);
            warnings.add(w);
        }

        // 6. 全店关账阻断全局预检；具名商户的重复关账由 settle 按商户检查。
        DailyCloseSnapshot existed = closedContext != null ? closedContext : snapshotMapper.selectOne(
                new QueryWrapper<DailyCloseSnapshot>()
                        .eq("shop_id", shop.getId())
                        .eq("business_day", businessDay)
                        .eq("merchant_key", "ALL")
                        .eq("state", DailyCloseSnapshot.STATE_CLOSED)
                        .last("limit 1")
        );
        if (existed != null) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("code", "DAILY_ALREADY_SETTLED");
            b.put("message", "当前营业日已完成日结");
            b.put("count", 1);
            blockers.add(b);
        }

        // 7. 权威支付流水与订单渠道投影不一致时禁止日结，避免把差异固化到快照。
        List<Order> settledOrders = successfulOrders(shop.getId(), win);
        List<com.lanf.payment.service.OrderLedgerConsistencyService.Issue> consistencyIssues =
                orderLedgerConsistencyService.audit(settledOrders);
        if (!consistencyIssues.isEmpty()) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("code", "ORDER_LEDGER_MISMATCH");
            b.put("message", "当前营业日存在 " + consistencyIssues.size() + " 笔订单与权威资金流水不一致，必须先完成财务核对");
            b.put("count", consistencyIssues.size());
            Map<String, Integer> reasonSummary = new LinkedHashMap<>();
            consistencyIssues.forEach(issue -> issue.getReasonCodes()
                    .forEach(code -> reasonSummary.merge(code, 1, Integer::sum)));
            b.put("reason_summary", reasonSummary);
            b.put("details", consistencyIssues.stream().limit(50)
                    .map(com.lanf.payment.service.OrderLedgerConsistencyService.Issue::toMap)
                    .collect(Collectors.toList()));
            blockers.add(b);
        }

        // 8. 计算预览数据并执行反向台账核验（阻断非测试孤立支付台账混入日结；测试单资金保留在桥接与核验矩阵中透明提示）
        Map<String, Object> preview = calculateWindowSummary(shop, win, businessDay);
        if (preview != null && preview.get("financial_bridge") instanceof Map) {
            Map<?, ?> bridge = (Map<?, ?>) preview.get("financial_bridge");
            List<?> unlinkedFacts = bridge.get("unlinked_payment_facts") instanceof List
                    ? (List<?>) bridge.get("unlinked_payment_facts") : Collections.emptyList();
            List<Object> nonTestUnlinked = new ArrayList<>();
            long nonTestUnlinkedFen = 0L;
            for (Object item : unlinkedFacts) {
                if (item instanceof Map) {
                    Map<?, ?> fact = (Map<?, ?>) item;
                    if (!Boolean.TRUE.equals(fact.get("is_test"))) {
                        nonTestUnlinked.add(fact);
                        nonTestUnlinkedFen += toLong(fact.get("amount_fen"));
                    }
                } else if (item != null) {
                    nonTestUnlinked.add(item);
                }
            }
            if (!nonTestUnlinked.isEmpty() || nonTestUnlinkedFen != 0L) {
                Map<String, Object> b = new LinkedHashMap<>();
                b.put("code", "UNLINKED_PAYMENT_LEDGERS");
                b.put("message", String.format(Locale.ROOT,
                        "当前营业日存在 %d 笔未关联有效订单的支付台账（净额 ¥%.2f），请先核查孤立流水或异常订单后再日结",
                        Math.max(1, nonTestUnlinked.size()), nonTestUnlinkedFen / 100.0));
                b.put("count", Math.max(1, nonTestUnlinked.size()));
                b.put("unlinked_payment_net_fen", nonTestUnlinkedFen);
                b.put("details", nonTestUnlinked.size() > 50 ? nonTestUnlinked.subList(0, 50) : nonTestUnlinked);
                blockers.add(b);
            }
        }

        Map<String, Long> watermarks = windowWatermarks(shop.getId(), win);
        boolean canSettle = blockers.isEmpty();
        String precheckToken = null;
        String precheckExpiresAt = null;
        if (canSettle) {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("shop_id", shop.getId());
            claims.put("business_day", businessDay);
            claims.put("admin_id", adminId != null ? adminId : 0);
            claims.putAll(watermarks);
            claims.put("projection_fingerprint", windowProjectionFingerprint(shop.getId(), win));
            precheckToken = jwtTokenService.createToken(
                    UUID.randomUUID().toString(), PRECHECK_SUBJECT, PRECHECK_TTL_MILLIS, claims);
            precheckExpiresAt = OffsetDateTime.now(BUSINESS_OFFSET)
                    .plusNanos(PRECHECK_TTL_MILLIS * 1_000_000L)
                    .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("can_settle", canSettle);
        result.put("is_already_settled", existed != null);
        result.put("stat_date", businessDay);
        result.put("current_business_day", sequence.currentBusinessDay.toString());
        result.put("next_close_business_day", sequence.nextCloseBusinessDay.toString());
        result.put("pending_day_count", sequence.pendingDayCount);
        result.put("has_previous_unclosed_day",
                sequence.pendingDayCount > 0 && sequence.nextCloseBusinessDay.isBefore(sequence.currentBusinessDay));
        result.put("window_start", win[0]);
        result.put("window_end", win[1]);
        result.put("blockers", blockers);
        result.put("warnings", warnings);
        result.put("voidable_stale_pack_takeout", voidablePackTakeoutSummary);
        result.put("precheck_token", precheckToken);
        result.put("precheck_expires_at", precheckExpiresAt);
        result.put("watermarks", watermarks);
        result.put("preview", preview);
        if (existed != null) {
            result.put("existing_snapshot_no", existed.getSnapshot_no());
            result.put("closed_at", existed.getClosed_at());
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Map<String, Object> getDailyContext(Integer shopId, Integer adminId, String statDate, Integer staleMinutesThreshold) {
        return getDailyContext(shopId, adminId, statDate, staleMinutesThreshold, "ALL");
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Map<String, Object> getDailyContext(Integer shopId, Integer adminId, String statDate, Integer staleMinutesThreshold, String merchantKey) {
        int thresholdMinutes = (staleMinutesThreshold != null && staleMinutesThreshold > 0) ? staleMinutesThreshold : 30;
        Shop shop = resolveShop(shopId);
        CloseSequenceContext sequence = resolveCloseSequence(shop);
        LocalDate settlementDay = resolveRequestedCloseDay(shop, statDate, sequence);
        String businessDay = settlementDay.toString();
        Date[] win = settlementWindow(shop, businessDay, settlementDay);

        String requestedMerchant = (merchantKey == null || merchantKey.trim().isEmpty()) ? "ALL" : merchantKey.trim();
        DailyCloseSnapshot existed = snapshotMapper.selectOne(
                new QueryWrapper<DailyCloseSnapshot>()
                        .eq("shop_id", shop.getId())
                        .eq("business_day", businessDay)
                        .eq("merchant_key", requestedMerchant)
                        .eq("state", DailyCloseSnapshot.STATE_CLOSED)
        );

        if (existed == null || settlementDay.isAfter(sequence.currentBusinessDay)) {
            resolveCloseSettlementDay(shop, statDate, sequence);
        }

        Map<String, Object> precheckData = precheckSnapshot(shopId, adminId, businessDay, thresholdMinutes, existed);
        if (existed == null && !"ALL".equalsIgnoreCase(requestedMerchant)) {
            precheckData.put("preview", calculateWindowSummary(shop, win, businessDay, requestedMerchant));
        }
        Map<String, Object> result = new LinkedHashMap<>(precheckData);

        boolean isClosed = existed != null;
        result.put("stat_date", businessDay);
        result.put("is_already_settled", isClosed);
        result.put("settled", isClosed);
        result.put("financial_record_status", existed == null ? "UNSEALED" : hasRecordedBridge(existed) ? "RECORDED_CURRENT" : "LEGACY_RECORDED");

        Map<String, Object> summary = new LinkedHashMap<>();
        Map<String, Double> channelsMap = new LinkedHashMap<>();
        List<Map<String, Object>> channelDetails = new ArrayList<>();

        if (isClosed) {
            // 已日结：以不可变快照为权威，杜绝历史修改导致的数据漂移
            double netSales = existed.getNet_sales_fen() != null ? existed.getNet_sales_fen() / 100.0 : 0.0;
            double grossSales = existed.getTotal_sales_fen() != null ? existed.getTotal_sales_fen() / 100.0 : 0.0;
            double discountAmount = existed.getDiscount_amount_fen() != null ? existed.getDiscount_amount_fen() / 100.0 : 0.0;
            double refundAmount = existed.getRefund_amount_fen() != null ? existed.getRefund_amount_fen() / 100.0 : 0.0;
            double variance = existed.getTotal_cash_variance_fen() != null ? existed.getTotal_cash_variance_fen() / 100.0 : 0.0;

            summary.put("total_amount", netSales);
            summary.put("gross_sales", grossSales);
            summary.put("discount_amount", discountAmount);
            summary.put("refund_amount", refundAmount);
            summary.put("net_sales", netSales);
            summary.put("order_count", existed.getOrder_count() != null ? existed.getOrder_count() : 0);
            summary.put("drawer_session_count", existed.getDrawer_session_count() != null ? existed.getDrawer_session_count() : 0);
            summary.put("total_cash_variance", variance);
            summary.put("total_collections_fen", recordedAncillaryExcluded(existed) ? null : valueOrZero(existed.getTotal_collections_fen()));
            summary.put("gross_sales_fen", existed.getTotal_sales_fen() != null ? existed.getTotal_sales_fen() : 0L);
            summary.put("discount_amount_fen", existed.getDiscount_amount_fen() != null ? existed.getDiscount_amount_fen() : 0L);
            summary.put("refund_amount_fen", existed.getRefund_amount_fen() != null ? existed.getRefund_amount_fen() : 0L);
            summary.put("net_sales_fen", existed.getNet_sales_fen() != null ? existed.getNet_sales_fen() : 0L);
            summary.put("cash_variance_fen", existed.getTotal_cash_variance_fen() != null ? existed.getTotal_cash_variance_fen() : 0);
            summary.put("settled", true);
            summary.put("settled_at", existed.getClosed_at());

            // 补充原料成本
            DailyStat ds = dailyStatService.getOne(new QueryWrapper<DailyStat>()
                    .eq("stat_date", java.sql.Date.valueOf(settlementDay))
                    .eq("shop_id", shop.getId()));
            if (ds != null && ds.getMaterial_cost() != null) {
                summary.put("material_cost", ds.getMaterial_cost().doubleValue());
            } else {
                summary.put("material_cost", 0.0);
            }

            // 解析不可变渠道快照 JSON
            if (existed.getChannel_breakdown_json() != null && !existed.getChannel_breakdown_json().trim().isEmpty()) {
                try {
                    List<Map<String, Object>> parsed = objectMapper.readValue(
                            existed.getChannel_breakdown_json(),
                            new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, Object>>>() {}
                    );
                    if (parsed != null) {
                        for (Map<String, Object> row : parsed) {
                            String name = resolveChannelDisplayName(row);
                            row.putIfAbsent("name", name);
                            row.putIfAbsent("label", name);
                            if (row.get("channel") == null && row.get("code") != null) {
                                row.put("channel", row.get("code"));
                            }
                            if (row.get("code") == null && row.get("channel") != null) {
                                row.put("code", row.get("channel"));
                            }
                            channelDetails.add(row);
                            Number netFen = (Number) row.get("net_amount_fen");
                            double netYuan = netFen != null ? netFen.doubleValue() / 100.0 : 0.0;
                            if (name != null) {
                                channelsMap.put(name, netYuan);
                            }
                        }
                    }
                } catch (Exception e) {
                    log.warn("解析已结渠道快照 JSON 失败: {}", e.getMessage());
                }
            }

            // 兼容补充：如果快照 JSON 中未包含挂账渠道明细但存在挂账金额，自动补充挂账渠道
            boolean hasReceivableChannel = channelDetails.stream().anyMatch(r ->
                    PaymentChannelCatalog.RECEIVABLE.equals(r.get("code"))
                            || PaymentChannelCatalog.NAME_RECEIVABLE.equals(r.get("name"))
                            || PaymentChannelCatalog.NAME_RECEIVABLE.equals(r.get("label")));
            if (!hasReceivableChannel && existed.getReceivable_charged_fen() != null && existed.getReceivable_charged_fen() > 0) {
                long chargedFen = existed.getReceivable_charged_fen();
                Map<String, Object> creditRow = newChannelRow(PaymentChannelCatalog.RECEIVABLE);
                creditRow.put("net_amount_fen", chargedFen);
                channelDetails.add(creditRow);
                channelsMap.put(PaymentChannelCatalog.NAME_RECEIVABLE, chargedFen / 100.0);
            }

            // 调整记录
            List<DailyAdjustment> adjustments = adjustmentMapper.selectList(
                    new QueryWrapper<DailyAdjustment>()
                            .eq("snapshot_id", existed.getId())
                            .orderByAsc("id")
            );
            result.put("adjustments", adjustments);
            result.put("settled_at", existed.getClosed_at());
            result.put("closed_at", existed.getClosed_at());
            result.put("existing_snapshot_no", existed.getSnapshot_no());
            result.put("snapshot_no", existed.getSnapshot_no());
            result.put("close_state", "CLOSED");
            result.put("is_reopened", false);
            result.put("operator_name", AdminNameResolver.resolveDisplayName(existed.getOperator_id(), adminService));
        } else {
            DailyCloseSnapshot reopenedSnapshot = snapshotMapper.selectOne(
                    new QueryWrapper<DailyCloseSnapshot>()
                            .eq("shop_id", shop.getId())
                            .eq("business_day", businessDay)
                            .eq("state", DailyCloseSnapshot.STATE_REOPENED)
                            .orderByDesc("id")
                            .last("limit 1")
            );
            if (reopenedSnapshot != null) {
                result.put("close_state", "REOPENED");
                result.put("is_reopened", true);
                result.put("reopened_at", reopenedSnapshot.getReopened_at());
                result.put("reopened_by", reopenedSnapshot.getReopened_by());
                result.put("reopened_by_name", AdminNameResolver.resolveDisplayName(reopenedSnapshot.getReopened_by(), adminService));
                result.put("reopen_reason", reopenedSnapshot.getReopen_reason());
                result.put("reopened_snapshot_no", reopenedSnapshot.getSnapshot_no());
            } else {
                result.put("close_state", "UNSETTLED");
                result.put("is_reopened", false);
            }
            // 未日结：以 precheck 计算出的同一时间窗口 preview 为准
            Map<String, Object> preview = (Map<String, Object>) precheckData.get("preview");
            if (preview != null) {
                summary.putAll(preview);
                summary.put("settled", false);
                summary.put("settled_at", null);

                Object rawChannels = preview.get("channels");
                if (rawChannels instanceof List) {
                    List<Map<String, Object>> rows = (List<Map<String, Object>>) rawChannels;
                    for (Map<String, Object> row : rows) {
                        String name = resolveChannelDisplayName(row);
                        row.putIfAbsent("name", name);
                        row.putIfAbsent("label", name);
                        if (row.get("channel") == null && row.get("code") != null) {
                            row.put("channel", row.get("code"));
                        }
                        if (row.get("code") == null && row.get("channel") != null) {
                            row.put("code", row.get("channel"));
                        }
                        channelDetails.add(row);
                        Number netFen = (Number) row.get("net_amount_fen");
                        double netYuan = netFen != null ? netFen.doubleValue() / 100.0 : 0.0;
                        if (name != null) {
                            channelsMap.put(name, netYuan);
                        }
                    }
                }
            }
            result.put("adjustments", Collections.emptyList());
        }

        channelsMap.remove(null);

        // 统一顶层结构，满足前后端所有消费点
        if (existed != null) {
            summary.put("financial_bridge", recordedBridge(existed));
            summary.put("member_recharge_summary", recordedAncillarySummary(new MemberRechargeSummary(
                    existed.getMember_recharge_count() == null ? 0 : existed.getMember_recharge_count(),
                    valueOrZero(existed.getMember_recharge_fen()), valueOrZero(existed.getMember_recharge_gift_fen())).toMap(), existed));
            summary.put("receivable_summary", snapshotReceivableSummary(existed));
            summary.put("drawer_summary", fromJsonMap(existed.getDrawer_summary_json()));
            result.put("preview", summary);
            result.put("window_start", existed.getWindow_start());
            result.put("window_end", existed.getWindow_end());
        }
        Map<String, Object> verification = buildDailyVerification(summary, channelDetails);
        summary.put("verification", verification);
        result.put("verification", verification);
        result.put("drawer_summary", summary.get("drawer_summary"));
        result.put("financial_bridge", summary.get("financial_bridge"));
        result.put("summary", summary);
        result.put("income", summary.get("total_amount"));
        result.put("deduction", summary.get("discount_amount"));
        result.put("channels", channelsMap);
        result.put("channel_details", channelDetails);

        // 重开判定（仅最新已结营业日可重开）
        boolean canReopen = false;
        if (isClosed && "ALL".equalsIgnoreCase(requestedMerchant)) {
            List<DailyCloseSnapshot> snapshots = snapshotMapper.selectList(
                    new QueryWrapper<DailyCloseSnapshot>()
                            .eq("shop_id", shop.getId())
                            .eq("merchant_key", "ALL")
                            .orderByAsc("business_day"));
            LocalDate latestSnapshotDay = latestSnapshotDay(snapshots);
            canReopen = latestSnapshotDay != null && !settlementDay.isBefore(latestSnapshotDay);
        }
        result.put("can_reopen", canReopen);

        // 商户筛选与列表
        List<Map<String, Object>> availableMerchants = resolveAvailableMerchants(shop.getId());
        result.put("available_merchants", availableMerchants);
        String selectedKey = (merchantKey != null && !merchantKey.trim().isEmpty()) ? merchantKey.trim() : "ALL";
        if ("all".equalsIgnoreCase(selectedKey)) {
            selectedKey = "ALL";
        }
        if (existed != null) selectedKey = existed.getMerchant_key() == null ? "ALL" : existed.getMerchant_key();
        result.put("current_merchant_key", selectedKey);

        // 方案A：手续费与预计到账测算 (Fee & Net Receipt Calculation)
        double currentFeeRate = 0.006; // 默认 0.6%
        for (Map<String, Object> m : availableMerchants) {
            if (selectedKey.equalsIgnoreCase(String.valueOf(m.get("key")))) {
                if (m.get("fee_rate") instanceof Number) {
                    currentFeeRate = ((Number) m.get("fee_rate")).doubleValue();
                }
                break;
            }
        }

        double wxTotalYuan = channelsMap.getOrDefault("微信支付", 0.0);
        if (wxTotalYuan < 0) wxTotalYuan = 0.0;
        double estimatedFeeYuan = Math.round(wxTotalYuan * currentFeeRate * 100.0) / 100.0;
        double estimatedNetReceiptYuan = Math.round((wxTotalYuan - estimatedFeeYuan) * 100.0) / 100.0;

        Map<String, Object> feeSummary = new LinkedHashMap<>();
        feeSummary.put("fee_rate", currentFeeRate);
        feeSummary.put("fee_rate_percent", String.format("%.2f%%", currentFeeRate * 100.0));
        feeSummary.put("wechat_gross_yuan", wxTotalYuan);
        feeSummary.put("estimated_fee_yuan", estimatedFeeYuan);
        feeSummary.put("estimated_net_receipt_yuan", estimatedNetReceiptYuan);
        result.put("fee_summary", feeSummary);

        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.SERIALIZABLE)
    public Map<String, Object> settle(
            Integer shopId,
            Integer adminId,
            String statDate,
            String precheckToken,
            String password,
            boolean force,
            String idempotencyKey
    ) {
        return settle(shopId, adminId, statDate, precheckToken, password, force, idempotencyKey, "ALL");
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.SERIALIZABLE)
    public Map<String, Object> settle(
            Integer shopId,
            Integer adminId,
            String statDate,
            String precheckToken,
            String password,
            boolean force,
            String idempotencyKey,
            String merchantKey
    ) {
        Shop shop = resolveShop(shopId, true);
        CloseSequenceContext sequence = resolveCloseSequence(shop, true);
        LocalDate settlementDay = resolveRequestedCloseDay(shop, statDate, sequence);
        String businessDay = settlementDay.toString();
        Date[] win = settlementWindow(shop, businessDay, settlementDay);
        String normalizedIdempotencyKey = normalizeIdempotencyKey(idempotencyKey);

        String selectedMerchantKey = (merchantKey == null || merchantKey.trim().isEmpty()) ? "ALL" : merchantKey.trim();
        DailyCloseSnapshot existed = snapshotMapper.selectOne(
                new QueryWrapper<DailyCloseSnapshot>()
                        .eq("shop_id", shop.getId())
                        .eq("business_day", businessDay)
                        .eq("merchant_key", selectedMerchantKey)
                        .eq("state", DailyCloseSnapshot.STATE_CLOSED)
                        .last("limit 1 FOR UPDATE")
        );
        if (existed == null || settlementDay.isAfter(sequence.currentBusinessDay)) {
            resolveCloseSettlementDay(shop, statDate, sequence);
        }
        if (existed != null) {
            if (normalizedIdempotencyKey != null
                    && !normalizedIdempotencyKey.equals(existed.getSettle_idempotency_key())) {
                throw new ApiException(409, "DAILY_ALREADY_SETTLED", "该营业日已完成日结", existed.getSnapshot_no());
            }
            DailyStat ds = dailyStatService.getOne(
                    new QueryWrapper<DailyStat>()
                            .eq("stat_date", java.sql.Date.valueOf(settlementDay))
                            .eq("shop_id", shop.getId())
            );
            existed.setOperator_name(AdminNameResolver.resolveDisplayName(existed.getOperator_id(), adminService));
            existed.setReviewer_name(AdminNameResolver.resolveDisplayName(existed.getReviewer_id(), adminService));
            existed.setReopened_by_name(AdminNameResolver.resolveDisplayName(existed.getReopened_by(), adminService));
            if (ds != null) {
                ds.setOperator_name(AdminNameResolver.resolveDisplayName(ds.getOperator_id(), adminService));
            }
            Map<String, Object> resp = new LinkedHashMap<>();
            log.info("daily close idempotency hit shop={} businessDay={} idempotencyKey={} snapshot={}",
                    shop.getId(), businessDay, normalizedIdempotencyKey, existed.getSnapshot_no());
            resp.put("snapshot", existed);
            resp.put("dailyStat", ds);
            resp.put("idempotent", true);
            resp.put("financial_record_status", hasRecordedBridge(existed) ? "RECORDED_CURRENT" : "LEGACY_RECORDED");
            resp.put("message", "该营业日已完成日结关账，已幂等返回既有快照");
            return resp;
        }

        // 营业时段与日结时间窗口硬性阻断：不得营业期间日结，不能提前日结，只能在营业日切日前，营业结束时间后日结
        LocalDateTime now = currentDateTime();
        ShopBusinessWindowResolver.DailyCloseWindowCheck timeCheck =
                ShopBusinessWindowResolver.validateDailyCloseWindow(shop, settlementDay, now);
        if (!timeCheck.isAllowed()) {
            throw new ApiException(400, "DAILY_CLOSE_BLOCKED", timeCheck.getMessage());
        }

        validatePrecheckToken(precheckToken, shop.getId(), adminId, businessDay, win);

        // 2. 二次身份验证（若传入了密码则必须校验）
        if (password != null && !password.trim().isEmpty() && adminId != null) {
            Admin admin = adminService.getById(adminId);
            if (admin != null && !AdminPasswordUtil.matches(password, admin.getPassword())) {
                throw new ApiException(400, "AUTH_FAILED", "管理员二次密码验证失败，禁止关账");
            }
        }

        // 3. 执行日结预检，阻断项存在时严格拒绝
        Map<String, Object> precheckRes = precheck(shop.getId(), adminId, businessDay);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> blockers = (List<Map<String, Object>>) precheckRes.get("blockers");
        if (blockers != null && !blockers.isEmpty()) {
            String firstMsg = String.valueOf(blockers.get(0).get("message"));
            throw new ApiException(400, "DAILY_CLOSE_BLOCKED", "日结预检未通过：" + firstMsg);
        }

        // 4. 获取当前窗口内、当前支付商户的已结订单与销售合计
        List<Order> orders = successfulOrders(shop.getId(), win, selectedMerchantKey);

        double totalAmountYuan = orders.stream().mapToDouble(OrderNetRevenue::netRevenueYuan).sum();
        double discountAmountYuan = orders.stream().mapToDouble(o ->
                o.getDiscount_amount() != null ? o.getDiscount_amount() : 0).sum();
        double refundAmountYuan = orders.stream().mapToDouble(o ->
                o.getRefund_amount() != null ? o.getRefund_amount() : 0).sum();

        long totalSalesFen = grossSalesFen(totalAmountYuan, discountAmountYuan, refundAmountYuan);
        long discountAmountFen = Math.round(discountAmountYuan * 100);
        long refundAmountFen = Math.round(refundAmountYuan * 100);
        long netSalesFen = Math.round(totalAmountYuan * 100);
        MemberRechargeSummary rechargeSummary = ("ALL".equalsIgnoreCase(selectedMerchantKey) || "default".equalsIgnoreCase(selectedMerchantKey))
                ? rechargeSummary(shop.getId(), win) : MemberRechargeSummary.empty();
        ReceivableWindowSummary receivableSummary = ("ALL".equalsIgnoreCase(selectedMerchantKey) || "default".equalsIgnoreCase(selectedMerchantKey))
                ? receivableSummary(shop.getId(), win) : ReceivableWindowSummary.empty();

        // Confirmed immutable ledger is the only source for tender channels.
        List<PaymentLedger> settledLedgers = succeededPaymentLedgers(shop.getId(), win, selectedMerchantKey);
        long paymentCollectionsFen = settledLedgers.stream()
                .map(PaymentLedger::getAmount_fen).filter(Objects::nonNull)
                .mapToLong(Integer::longValue).sum();
        Map<String, String> paymentMethodByOrderNo = paymentMethodByOrderNo(orders);
        Map<String, Map<String, Object>> structuredChannels = new LinkedHashMap<>();
        for (PaymentLedger ledger : settledLedgers) {
            String code = PaymentChannelCatalog.reportingCode(
                    ledger.getChannel(), paymentMethodByOrderNo.get(ledger.getOrder_no()));
            Map<String, Object> row = structuredChannels.computeIfAbsent(code, ignored -> newChannelRow(code));
            long amountFen = ledger.getAmount_fen() != null ? ledger.getAmount_fen() : 0L;
            if (PaymentLedger.ENTRY_TYPE_REFUND.equals(ledger.getEntry_type())) {
                row.put("refund_count", ((Integer) row.get("refund_count")) + 1);
                row.put("refund_amount_fen", ((Long) row.get("refund_amount_fen")) + Math.abs(amountFen));
            } else if (PaymentLedger.ENTRY_TYPE_REVERSAL.equals(ledger.getEntry_type())) {
                row.put("success_count", Math.max(0, ((Integer) row.get("success_count")) - 1));
                row.put("refund_amount_fen", ((Long) row.get("refund_amount_fen")) + Math.abs(amountFen));
            } else {
                row.put("success_count", ((Integer) row.get("success_count")) + 1);
                row.put("gross_amount_fen", ((Long) row.get("gross_amount_fen")) + Math.max(0L, amountFen));
            }
            row.put("net_amount_fen", ((Long) row.get("net_amount_fen")) + amountFen);
        }
        long creditOrderCount = orders.stream()
                .filter(DailyCloseServiceImpl::isReceivableOrder)
                .count();
        if (creditOrderCount > 0) {
            long creditNetFen = Math.round(orders.stream()
                    .filter(DailyCloseServiceImpl::isReceivableOrder)
                    .mapToDouble(OrderNetRevenue::netRevenueYuan).sum() * 100);
            String code = PaymentChannelCatalog.RECEIVABLE;
            Map<String, Object> row = structuredChannels.computeIfAbsent(code, ignored -> newChannelRow(code));
            row.put("success_count", ((Integer) row.get("success_count")) + (int) creditOrderCount);
            row.put("gross_amount_fen", ((Long) row.get("gross_amount_fen")) + creditNetFen);
            row.put("net_amount_fen", ((Long) row.get("net_amount_fen")) + creditNetFen);
        }

        // 6. 钱箱会话与长短款累计 (仅 ALL 与 default 核算物理钱箱)
        boolean includePhysicalDrawer = "ALL".equalsIgnoreCase(selectedMerchantKey) || "default".equalsIgnoreCase(selectedMerchantKey);
        int totalVarianceFen = 0;
        int totalOpeningFloatFen = 0;
        int totalCountedCashFen = 0;
        List<Map<String, Object>> drawerSessions = new ArrayList<>();
        int sessionCount = 0;
        if (includePhysicalDrawer) {
            QueryWrapper<DrawerSession> sessionQ = new QueryWrapper<DrawerSession>()
                    .eq("shop_id", shop.getId())
                    .eq("business_day", businessDay);
            List<DrawerSession> sessions = drawerSessionMapper.selectList(sessionQ);
            sessionCount = sessions.size();
            for (DrawerSession s : sessions) {
                if (s.getVariance_fen() != null) totalVarianceFen += s.getVariance_fen();
                if (s.getOpening_float_fen() != null) totalOpeningFloatFen += s.getOpening_float_fen();
                if (s.getCounted_cash_fen() != null) totalCountedCashFen += s.getCounted_cash_fen();
                Map<String, Object> sessionRow = new LinkedHashMap<>();
                sessionRow.put("session_id", s.getId());
                sessionRow.put("terminal_id", s.getTerminal_id());
                sessionRow.put("drawer_code", s.getDrawer_code());
                sessionRow.put("operator_id", s.getOpened_by());
                Admin sessionAdmin = s.getOpened_by() != null ? adminService.getById(s.getOpened_by()) : null;
                sessionRow.put("operator_name", AdminNameResolver.resolveDisplayName(sessionAdmin));
                sessionRow.put("expected_cash_fen", s.getExpected_cash_fen());
                sessionRow.put("counted_cash_fen", s.getCounted_cash_fen());
                sessionRow.put("variance_fen", s.getVariance_fen());
                drawerSessions.add(sessionRow);
            }
        }

        Map<String, Object> drawerSummary = new LinkedHashMap<>();
        drawerSummary.put("sessions_count", sessionCount);
        drawerSummary.put("opening_float_fen", totalOpeningFloatFen);
        drawerSummary.put("counted_cash_fen", totalCountedCashFen);
        drawerSummary.put("total_variance_fen", totalVarianceFen);
        drawerSummary.put("sessions", drawerSessions);

        // 7. 账本截止水位
        QueryWrapper<PaymentLedger> ledgerMaxQ = new QueryWrapper<PaymentLedger>()
                .eq("shop_id", shop.getId())
                .orderByDesc("id").last("limit 1");
        PaymentLedger maxLedger = paymentLedgerMapper.selectOne(ledgerMaxQ);
        Long cutoffLedgerId = maxLedger != null ? maxLedger.getId() : 0L;

        QueryWrapper<CashMovement> moveMaxQ = new QueryWrapper<CashMovement>()
                .eq("shop_id", shop.getId())
                .orderByDesc("id").last("limit 1");
        CashMovement maxMove = cashMovementMapper.selectOne(moveMaxQ);
        Long cutoffMoveId = maxMove != null ? maxMove.getId() : 0L;

        Map<String, Long> closeWatermarks = windowWatermarks(shop.getId(), win);
        Long cutoffOrderId = closeWatermarks.get("order_id");
        Long cutoffRechargeId = closeWatermarks.get("member_recharge_id");
        Long cutoffReceivableLedgerId = closeWatermarks.get("receivable_ledger_id");
        cutoffLedgerId = closeWatermarks.get("payment_ledger_id");
        cutoffMoveId = closeWatermarks.get("cash_event_id");



        // 8. 生成快照编号与 SHA-256 数据防篡改哈希 (包含 merchant_key 维度)
        DailyCloseSnapshot reopenedSnapshot = snapshotMapper.selectOne(
                new QueryWrapper<DailyCloseSnapshot>()
                        .eq("shop_id", shop.getId())
                        .eq("business_day", businessDay)
                        .eq("merchant_key", selectedMerchantKey)
                        .eq("state", DailyCloseSnapshot.STATE_REOPENED)
                        .last("limit 1")
        );
        boolean isReclose = reopenedSnapshot != null
                && DailyCloseSnapshot.STATE_REOPENED.equals(reopenedSnapshot.getState());
        String snapshotNo = isReclose && reopenedSnapshot.getSnapshot_no() != null
                ? reopenedSnapshot.getSnapshot_no()
                : "DSN" + businessDay.replace("-", "") + String.format("%04d", shop.getId())
                + (System.currentTimeMillis() % 10000);
        String channelJson = toJson(new ArrayList<>(structuredChannels.values()));
        String drawerJson = toJson(drawerSummary);

        Long totalCollectionsFen = ancillaryExcluded(selectedMerchantKey) ? null : paymentCollectionsFen + receivableSummary.getCollectedFen()
                + rechargeSummary.getPrincipalFen();
        String canonicalData = String.format("%s|%d|%s|%s|%d|%d|%d|%d|%d|%d|%d|%d|%d|%d|%d|%d|%d",
                snapshotNo, shop.getId(), businessDay, selectedMerchantKey, totalSalesFen, netSalesFen, orders.size(), cutoffLedgerId,
                cutoffRechargeId, rechargeSummary.getPrincipalFen(), rechargeSummary.getGiftFen(),
                rechargeSummary.getSuccessCount(), cutoffReceivableLedgerId, receivableSummary.getChargedFen(),
                receivableSummary.getCollectedFen(), receivableSummary.getReversedFen(), totalCollectionsFen);
        String bridgeJson = strictFinancialJson(com.lanf.util.FinancialProjectionBridge.observe(shop.getId(), businessDay,
                selectedMerchantKey, win, orders, settledLedgers, receivableSummary, rechargeSummary));
        String snapshotHash = sha256Hex(canonicalData + "|" + bridgeJson);

        DailyCloseSnapshot snapshot = DailyCloseSnapshot.builder()
                .id(isReclose ? reopenedSnapshot.getId() : null)
                .snapshot_no(snapshotNo)
                .shop_id(shop.getId())
                .merchant_key(selectedMerchantKey)
                .business_day(businessDay)
                .window_start(win[0])
                .window_end(win[1])
                .state(DailyCloseSnapshot.STATE_CLOSED)
                .cutoff_ledger_id(cutoffLedgerId)
                .cutoff_movement_id(cutoffMoveId)
                .cutoff_order_id(cutoffOrderId)
                .cutoff_recharge_id(cutoffRechargeId)
                .cutoff_receivable_ledger_id(cutoffReceivableLedgerId)
                .total_sales_fen(totalSalesFen)
                .discount_amount_fen(discountAmountFen)
                .refund_amount_fen(refundAmountFen)
                .net_sales_fen(netSalesFen)
                .order_count(orders.size())
                .drawer_session_count(sessionCount)
                .total_cash_variance_fen(totalVarianceFen)
                .member_recharge_fen(ancillaryExcluded(selectedMerchantKey) ? null : rechargeSummary.getPrincipalFen())
                .member_recharge_gift_fen(ancillaryExcluded(selectedMerchantKey) ? null : rechargeSummary.getGiftFen())
                .member_recharge_count(ancillaryExcluded(selectedMerchantKey) ? null : (int) rechargeSummary.getSuccessCount())
                .receivable_charged_fen(ancillaryExcluded(selectedMerchantKey) ? null : receivableSummary.getChargedFen())
                .receivable_collected_fen(ancillaryExcluded(selectedMerchantKey) ? null : receivableSummary.getCollectedFen())
                .receivable_writeoff_fen(ancillaryExcluded(selectedMerchantKey) ? null : receivableSummary.getWriteoffFen())
                .receivable_reversed_fen(ancillaryExcluded(selectedMerchantKey) ? null : receivableSummary.getReversedFen())
                .receivable_outstanding_fen(ancillaryExcluded(selectedMerchantKey) ? null : receivableSummary.getOutstandingFen())
                .total_collections_fen(totalCollectionsFen)
                .financial_bridge_json(bridgeJson)
                .channel_breakdown_json(channelJson)
                .drawer_summary_json(drawerJson)
                .snapshot_hash(snapshotHash)
                .settle_idempotency_key(normalizedIdempotencyKey)
                .operator_id(adminId != null ? adminId : 1)
                .reviewer_id(adminId)
                .reopened_at(isReclose ? reopenedSnapshot.getReopened_at() : null)
                .reopened_by(isReclose ? reopenedSnapshot.getReopened_by() : null)
                .reopen_reason(isReclose ? reopenedSnapshot.getReopen_reason() : null)
                .closed_at(new Date())
                .created_at(isReclose ? reopenedSnapshot.getCreated_at() : null)
                .build();
        if (isReclose) {
            snapshotMapper.updateById(snapshot);
        } else {
            snapshotMapper.insert(snapshot);
        }

        // 9. 原子同步更新或插入 t_daily_stat（仅在全店或主商户维度更新）
        DailyStat dailyStat = null;
        if ("ALL".equalsIgnoreCase(selectedMerchantKey) || "default".equalsIgnoreCase(selectedMerchantKey)) {
            Date statDateVal = java.sql.Date.valueOf(settlementDay);
            QueryWrapper<DailyStat> dsq = new QueryWrapper<DailyStat>()
                    .eq("stat_date", statDateVal)
                    .eq("shop_id", shop.getId());
            dailyStat = dailyStatService.getOne(dsq);
            if (dailyStat == null) {
                dailyStat = new DailyStat();
                dailyStat.setStat_date(statDateVal);
                dailyStat.setShop_id(shop.getId());
            }
            dailyStat.setTotal_amount(BigDecimal.valueOf(totalAmountYuan));
            dailyStat.setDiscount_amount(BigDecimal.valueOf(discountAmountYuan));
            dailyStat.setRefund_amount(BigDecimal.valueOf(refundAmountYuan));
            dailyStat.setSettled_at(new Date());
            dailyStat.setOperator_id(adminId);
            dailyStat.setSnapshot_id(snapshot.getId());
            dailyStatService.saveOrUpdate(dailyStat);
            dailyStat.setOperator_name(AdminNameResolver.resolveDisplayName(dailyStat.getOperator_id(), adminService));
        }

        snapshot.setOperator_name(AdminNameResolver.resolveDisplayName(snapshot.getOperator_id(), adminService));
        snapshot.setReviewer_name(AdminNameResolver.resolveDisplayName(snapshot.getReviewer_id(), adminService));

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("snapshot", snapshot);
        resp.put("dailyStat", dailyStat);
        resp.put("idempotent", false);
        resp.put("financial_record_status", "RECORDED_CURRENT");
        resp.put("message", "日结关账成功");
        return resp;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Map<String, Object> generateZReport(Integer shopId, String statDate) {
        return generateZReport(shopId, statDate, "ALL");
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Map<String, Object> generateZReport(Integer shopId, String statDate, String merchantKey) {
        Shop shop = resolveShop(shopId);
        LocalDate settlementDay;
        if (statDate == null || statDate.trim().isEmpty()) {
            settlementDay = resolveCloseSequence(shop).nextCloseBusinessDay;
        } else {
            settlementDay = resolveSettlementDay(shop, statDate);
        }
        String businessDay = settlementDay.toString();
        Date[] win = settlementWindow(shop, businessDay, settlementDay);

        String selectedMerchantKey = (merchantKey == null || merchantKey.trim().isEmpty()) ? "ALL" : merchantKey.trim();
        QueryWrapper<DailyCloseSnapshot> snapQ = new QueryWrapper<DailyCloseSnapshot>()
                .eq("shop_id", shop.getId())
                .eq("business_day", businessDay)
                .eq("state", DailyCloseSnapshot.STATE_CLOSED);
        snapQ.eq("merchant_key", "ALL".equalsIgnoreCase(selectedMerchantKey) ? "ALL" : selectedMerchantKey);
        DailyCloseSnapshot snapshot = snapshotMapper.selectOne(snapQ.last("limit 1"));

        List<DailyAdjustment> adjustments = new ArrayList<>();
        if (snapshot != null) {
            adjustments = adjustmentMapper.selectList(
                    new QueryWrapper<DailyAdjustment>()
                            .eq("snapshot_id", snapshot.getId())
                            .orderByAsc("id")
            );
        }

        Map<String, Object> report = new LinkedHashMap<>();
        boolean isClosed = snapshot != null;
        report.put("report_type", isClosed ? "Z_REPORT" : "X_REPORT");
        report.put("is_closed", isClosed);
        report.put("financial_record_status", snapshot == null ? "UNSEALED" : hasRecordedBridge(snapshot) ? "RECORDED_CURRENT" : "LEGACY_RECORDED");
        report.put("shop_id", shop.getId());
        report.put("shop_name", shop.getName() != null ? shop.getName() : "连锁收银门店");
        report.put("business_day", businessDay);
        report.put("window_start", win[0]);
        report.put("window_end", win[1]);

        if (isClosed) {
            report.put("window_start", snapshot.getWindow_start());
            report.put("window_end", snapshot.getWindow_end());
            report.put("merchant_key", snapshot.getMerchant_key());
            report.put("close_state", "CLOSED");
            report.put("is_reopened", false);
            report.put("snapshot_no", snapshot.getSnapshot_no());
            report.put("closed_at", snapshot.getClosed_at());
            report.put("operator_id", snapshot.getOperator_id());
            report.put("operator_name", AdminNameResolver.resolveDisplayName(snapshot.getOperator_id(), adminService));
            report.put("reviewer_id", snapshot.getReviewer_id());
            report.put("reviewer_name", AdminNameResolver.resolveDisplayName(snapshot.getReviewer_id(), adminService));
            report.put("reopened_by", snapshot.getReopened_by());
            report.put("reopened_by_name", AdminNameResolver.resolveDisplayName(snapshot.getReopened_by(), adminService));
            report.put("snapshot_hash", snapshot.getSnapshot_hash());

            double totalSales = snapshot.getTotal_sales_fen() / 100.0;
            double discount = snapshot.getDiscount_amount_fen() / 100.0;
            double refund = snapshot.getRefund_amount_fen() / 100.0;
            double netSales = snapshot.getNet_sales_fen() / 100.0;

            Map<String, Object> sales = new LinkedHashMap<>();
            sales.put("total_sales", totalSales);
            sales.put("discount_amount", discount);
            sales.put("refund_amount", refund);
            sales.put("net_sales", netSales);
            sales.put("order_count", snapshot.getOrder_count());
            sales.put("gross_sales_fen", snapshot.getTotal_sales_fen());
            sales.put("discount_amount_fen", snapshot.getDiscount_amount_fen());
            sales.put("refund_amount_fen", snapshot.getRefund_amount_fen());
            sales.put("net_sales_fen", snapshot.getNet_sales_fen());
            report.put("sales_summary", sales);
            MemberRechargeSummary rechargeSummary = new MemberRechargeSummary(
                    snapshot.getMember_recharge_count() != null ? snapshot.getMember_recharge_count() : 0,
                    valueOrZero(snapshot.getMember_recharge_fen()),
                    valueOrZero(snapshot.getMember_recharge_gift_fen()));
            report.put("member_recharge_summary", recordedAncillarySummary(rechargeSummary.toMap(), snapshot));
            report.put("receivable_summary", snapshotReceivableSummary(snapshot));
            report.put("total_collections_fen", recordedAncillaryExcluded(snapshot) ? null : valueOrZero(snapshot.getTotal_collections_fen()));
            report.put("financial_bridge", recordedBridge(snapshot));

            // 渠道明细从快照解析
            report.put("channels", fromJsonValue(snapshot.getChannel_breakdown_json()));
            report.put("drawer_summary", fromJsonMap(snapshot.getDrawer_summary_json()));
            report.put("total_cash_variance", snapshot.getTotal_cash_variance_fen() / 100.0);
            report.put("watermarks", snapshotWatermarks(snapshot));
        } else {
            DailyCloseSnapshot reopenedSnapshot = snapshotMapper.selectOne(
                    new QueryWrapper<DailyCloseSnapshot>()
                            .eq("shop_id", shop.getId())
                            .eq("business_day", businessDay)
                            .eq("state", DailyCloseSnapshot.STATE_REOPENED)
                            .orderByDesc("id")
                            .last("limit 1")
            );
            if (reopenedSnapshot != null) {
                report.put("close_state", "REOPENED");
                report.put("is_reopened", true);
                report.put("reopened_at", reopenedSnapshot.getReopened_at());
                report.put("reopened_by", reopenedSnapshot.getReopened_by());
                report.put("reopened_by_name", AdminNameResolver.resolveDisplayName(reopenedSnapshot.getReopened_by(), adminService));
                report.put("reopen_reason", reopenedSnapshot.getReopen_reason());
                report.put("reopened_snapshot_no", reopenedSnapshot.getSnapshot_no());
            } else {
                report.put("close_state", "UNSETTLED");
                report.put("is_reopened", false);
            }
            // 实时预览 (X 报表)
            Map<String, Object> live = calculateWindowSummary(shop, win, businessDay, selectedMerchantKey);
            report.put("snapshot_no", "X-PREVIEW-" + businessDay);
            report.put("closed_at", null);
            report.put("operator_id", null);
            report.put("snapshot_hash", null);
            report.put("sales_summary", live);
            report.put("channels", live.get("channels"));
            report.put("drawer_summary", live.get("drawer_summary"));
            report.put("total_cash_variance", live.get("total_cash_variance"));
            report.put("watermarks", windowWatermarks(shop.getId(), win));
            report.put("member_recharge_summary", live.get("member_recharge_summary"));
            report.put("receivable_summary", live.get("receivable_summary"));
            report.put("total_collections_fen", live.get("total_collections_fen"));
            report.put("financial_bridge", live.get("financial_bridge"));
        }

        // 调整项
        List<Map<String, Object>> adjList = new ArrayList<>();
        double totalAdjustment = 0;
        for (DailyAdjustment a : adjustments) {
            Map<String, Object> am = new LinkedHashMap<>();
            am.put("adjustment_no", a.getAdjustment_no());
            am.put("type", a.getAdjustment_type());
            double amt = a.getAmount_fen() / 100.0;
            am.put("amount", amt);
            am.put("reason", a.getReason());
            am.put("operator_id", a.getOperator_id());
            am.put("operator_name", AdminNameResolver.resolveDisplayName(a.getOperator_id(), adminService));
            am.put("created_at", a.getCreated_at());
            adjList.add(am);
            totalAdjustment += amt;
        }
        report.put("adjustments", adjList);
        report.put("total_adjustment", totalAdjustment);
        double originalNet = 0d;
        if (isClosed) {
            originalNet = snapshot.getNet_sales_fen() / 100.0;
        } else if (report.get("sales_summary") instanceof Map) {
            Object liveNet = ((Map<?, ?>) report.get("sales_summary")).get("net_sales");
            if (liveNet instanceof Number) {
                originalNet = ((Number) liveNet).doubleValue();
            }
        }
        report.put("adjusted_net_sales", Math.round((originalNet + totalAdjustment) * 100.0) / 100.0);

        // 财务交叉验证结果（5 项核心恒等式互验）
        Map<String, Object> zVerifySource = new LinkedHashMap<>();
        if (report.get("sales_summary") instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> ss = (Map<String, Object>) report.get("sales_summary");
            zVerifySource.putAll(ss);
        }
        zVerifySource.put("financial_bridge", report.get("financial_bridge"));
        zVerifySource.put("member_recharge_summary", report.get("member_recharge_summary"));
        zVerifySource.put("receivable_summary", report.get("receivable_summary"));
        zVerifySource.put("total_collections_fen", report.get("total_collections_fen"));
        zVerifySource.put("cash_variance_fen", isClosed
                ? (snapshot.getTotal_cash_variance_fen() != null ? snapshot.getTotal_cash_variance_fen() : 0)
                : zVerifySource.getOrDefault("cash_variance_fen", 0));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> zChannels = report.get("channels") instanceof List
                ? (List<Map<String, Object>>) report.get("channels") : Collections.emptyList();
        report.put("verification", buildDailyVerification(zVerifySource, zChannels));

        // 生成热敏小票打印文本格式
        report.put("printable_text", buildPrintableZReportText(report));
        return report;
    }

    @Override
    public Map<String, Object> listZReports(Integer shopId, String dateFrom, String dateTo, Long cursor, Integer limit) {
        Shop shop = resolveShop(shopId);
        int pageSize = limit == null ? 20 : Math.max(1, Math.min(limit, 100));
        CloseSequenceContext sequence = resolveCloseSequence(shop);
        LocalDate sequenceStart = sequence.hasHistory
                ? Collections.min(sequence.snapshotByDay.keySet())
                : sequence.currentBusinessDay;
        LocalDate lowerBound = parseOptionalDate(dateFrom, sequenceStart);
        if (lowerBound.isBefore(sequenceStart)) {
            lowerBound = sequenceStart;
        }
        LocalDate upperBound = parseOptionalDate(dateTo, sequence.currentBusinessDay);
        if (upperBound.isAfter(sequence.currentBusinessDay)) {
            upperBound = sequence.currentBusinessDay;
        }
        LocalDate pageStart = resolveZReportPageStart(shop.getId(), cursor, upperBound, lowerBound);

        List<LocalDate> pageDays = new ArrayList<>();
        LocalDate day = pageStart;
        while (!day.isBefore(lowerBound) && pageDays.size() <= pageSize) {
            pageDays.add(day);
            day = day.minusDays(1);
        }
        boolean hasMore = pageDays.size() > pageSize;
        if (hasMore) {
            pageDays = new ArrayList<>(pageDays.subList(0, pageSize));
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (LocalDate businessDay : pageDays) {
            DailyCloseSnapshot snapshot = sequence.snapshotByDay.get(businessDay);
            items.add(buildZReportListItem(businessDay, snapshot, sequence));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("current_business_day", sequence.currentBusinessDay.toString());
        result.put("next_close_business_day", sequence.nextCloseBusinessDay.toString());
        result.put("pending_day_count", sequence.pendingDayCount);
        result.put("items", items);
        result.put("has_more", hasMore);
        result.put("next_cursor", hasMore && !pageDays.isEmpty()
                ? Long.valueOf(pageDays.get(pageDays.size() - 1).format(DateTimeFormatter.BASIC_ISO_DATE))
                : null);
        return result;
    }

    private LocalDate resolveZReportPageStart(
            Integer shopId, Long cursor, LocalDate upperBound, LocalDate lowerBound) {
        if (cursor == null) {
            return upperBound;
        }
        LocalDate cursorDay = parseBusinessDayCursor(cursor);
        if (cursorDay == null) {
            DailyCloseSnapshot legacySnapshot = snapshotMapper.selectById(cursor);
            if (legacySnapshot == null || !Objects.equals(shopId, legacySnapshot.getShop_id())) {
                return lowerBound.minusDays(1);
            }
            cursorDay = snapshotBusinessDay(legacySnapshot);
            if (cursorDay == null) {
                return lowerBound.minusDays(1);
            }
        }
        LocalDate pageStart = cursorDay.minusDays(1);
        return pageStart.isAfter(upperBound) ? upperBound : pageStart;
    }

    private static LocalDate parseBusinessDayCursor(Long cursor) {
        String raw = String.valueOf(cursor);
        if (raw.length() != 8) {
            return null;
        }
        try {
            return LocalDate.parse(raw, DateTimeFormatter.BASIC_ISO_DATE);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static LocalDate parseOptionalDate(String raw, LocalDate fallback) {
        String normalized = normalizeDate(raw);
        return normalized == null || normalized.isEmpty() ? fallback : LocalDate.parse(normalized);
    }

    private Map<String, Object> buildZReportListItem(
            LocalDate businessDay, DailyCloseSnapshot snapshot, CloseSequenceContext sequence) {
        boolean closed = snapshot != null && DailyCloseSnapshot.STATE_CLOSED.equals(snapshot.getState());
        String closeState = closed
                ? DailyCloseSnapshot.STATE_CLOSED
                : snapshot != null && DailyCloseSnapshot.STATE_REOPENED.equals(snapshot.getState())
                ? DailyCloseSnapshot.STATE_REOPENED
                : "PENDING";
        boolean isNext = !closed && businessDay.equals(sequence.nextCloseBusinessDay);

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", snapshot != null ? snapshot.getId() : null);
        item.put("snapshot_no", snapshot != null ? snapshot.getSnapshot_no() : null);
        item.put("snapshot_hash", snapshot != null ? snapshot.getSnapshot_hash() : null);
        item.put("business_day", businessDay.toString());
        item.put("close_state", closeState);
        item.put("can_close", isNext);
        item.put("is_next_close_business_day", isNext);
        item.put("closed_at", snapshot != null ? snapshot.getClosed_at() : null);
        item.put("net_sales_fen", snapshot != null ? snapshot.getNet_sales_fen() : null);
        item.put("order_count", snapshot != null ? snapshot.getOrder_count() : null);
        item.put("financial_record_status", snapshot == null ? "UNSEALED" : hasRecordedBridge(snapshot) ? "RECORDED_CURRENT" : "LEGACY_RECORDED");
        item.put("member_recharge_summary", snapshot != null
                ? recordedAncillarySummary(new MemberRechargeSummary(
                snapshot.getMember_recharge_count() != null ? snapshot.getMember_recharge_count() : 0,
                valueOrZero(snapshot.getMember_recharge_fen()),
                valueOrZero(snapshot.getMember_recharge_gift_fen())).toMap(), snapshot)
                : MemberRechargeSummary.empty().toMap());
        item.put("receivable_summary", snapshot != null
                ? snapshotReceivableSummary(snapshot)
                : ReceivableWindowSummary.empty().toMap());
        item.put("total_collections_fen", snapshot != null
                ? (recordedAncillaryExcluded(snapshot) ? null : valueOrZero(snapshot.getTotal_collections_fen())) : null);
        item.put("operator_id", snapshot != null ? snapshot.getOperator_id() : null);
        item.put("operator_name", snapshot != null
                ? AdminNameResolver.resolveDisplayName(snapshot.getOperator_id(), adminService) : null);
        item.put("watermarks", snapshot != null ? snapshotWatermarks(snapshot) : null);
        return item;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DailyAdjustment recordAdjustment(
            Integer shopId,
            Integer adminId,
            Long snapshotId,
            String adjustmentType,
            int amountFen,
            Long orderId,
            Long paymentLedgerId,
            String reason,
            Integer approvedBy
    ) {
        DailyCloseSnapshot snapshot = snapshotMapper.selectById(snapshotId);
        if (snapshot == null) {
            throw new ApiException(404, "SNAPSHOT_NOT_FOUND", "指定的日结快照不存在");
        }
        if (!Objects.equals(shopId, snapshot.getShop_id())) {
            throw new ApiException(404, "SNAPSHOT_NOT_FOUND", "指定的日结快照不存在");
        }
        if (!DailyCloseSnapshot.STATE_CLOSED.equals(snapshot.getState())) {
            throw new ApiException(400, "INVALID_STATE", "只能对已关账 (CLOSED) 的营业日进行日结后调整");
        }

        String adjNo = "ADJ" + snapshot.getBusiness_day().replace("-", "") + (System.currentTimeMillis() % 100000);
        DailyAdjustment adj = DailyAdjustment.builder()
                .adjustment_no(adjNo)
                .snapshot_id(snapshot.getId())
                .shop_id(snapshot.getShop_id())
                .business_day(snapshot.getBusiness_day())
                .adjustment_type(adjustmentType != null ? adjustmentType : DailyAdjustment.TYPE_POST_CLOSE_REFUND)
                .amount_fen(amountFen)
                .order_id(orderId)
                .payment_ledger_id(paymentLedgerId)
                .reason(reason != null ? reason : "日结后业务补录或跨日退款")
                .operator_id(adminId != null ? adminId : 1)
                .approved_by(approvedBy)
                .created_at(new Date())
                .build();
        adjustmentMapper.insert(adj);
        return adj;
    }

    @Override
    public Map<String, Object> getAdjustments(Integer shopId, String statDate) {
        Shop shop = resolveShop(shopId);
        LocalDate settlementDay = resolveSettlementDay(shop, statDate);
        String businessDay = settlementDay.toString();

        DailyCloseSnapshot snapshot = snapshotMapper.selectOne(
                new QueryWrapper<DailyCloseSnapshot>()
                        .eq("shop_id", shop.getId())
                        .eq("business_day", businessDay)
                        .eq("state", DailyCloseSnapshot.STATE_CLOSED)
                        .last("limit 1")
        );
        if (snapshot == null) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("is_closed", false);
            empty.put("business_day", businessDay);
            empty.put("adjustments", Collections.emptyList());
            return empty;
        }

        List<DailyAdjustment> adjustments = adjustmentMapper.selectList(
                new QueryWrapper<DailyAdjustment>()
                        .eq("snapshot_id", snapshot.getId())
                        .orderByAsc("id")
        );
        double originalNet = snapshot.getNet_sales_fen() / 100.0;
        double adjTotal = adjustments.stream().mapToDouble(a -> a.getAmount_fen() / 100.0).sum();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("is_closed", true);
        res.put("snapshot_no", snapshot.getSnapshot_no());
        res.put("business_day", businessDay);
        res.put("original_net_sales", originalNet);
        res.put("adjustment_total", adjTotal);
        res.put("adjusted_net_sales", originalNet + adjTotal);
        res.put("adjustments", adjustments);
        return res;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reopen(
            Integer shopId,
            Integer adminId,
            String statDate,
            String password,
            String reason
    ) {
        Shop shop = resolveShop(shopId, true);
        LocalDate settlementDay = resolveSettlementDay(shop, statDate);
        String businessDay = settlementDay.toString();

        if (password == null || password.trim().isEmpty()) {
            throw new ApiException(400, "PASSWORD_REQUIRED", "重开日结必须提供店长/主管密码进行二次认证");
        }
        if (adminId != null) {
            Admin admin = adminService.getById(adminId);
            if (admin != null && !AdminPasswordUtil.matches(password, admin.getPassword())) {
                throw new ApiException(400, "AUTH_FAILED", "密码验证失败，无权执行日结重开");
            }
        }

        DailyCloseSnapshot snapshot = snapshotMapper.selectOne(
                new QueryWrapper<DailyCloseSnapshot>()
                        .eq("shop_id", shop.getId())
                        .eq("business_day", businessDay)
                        .eq("merchant_key", "ALL")
                        .eq("state", DailyCloseSnapshot.STATE_CLOSED)
                        .last("limit 1 FOR UPDATE")
        );
        if (snapshot == null) {
            throw new ApiException(404, "SNAPSHOT_NOT_FOUND", "当前营业日未执行过日结关账，无需重开");
        }

        List<DailyCloseSnapshot> snapshots = snapshotMapper.selectList(
                new QueryWrapper<DailyCloseSnapshot>()
                        .eq("shop_id", shop.getId())
                        .eq("merchant_key", "ALL")
                        .orderByAsc("business_day")
                        .last("FOR UPDATE"));
        LocalDate latestSnapshotDay = latestSnapshotDay(snapshots);
        if (latestSnapshotDay != null && settlementDay.isBefore(latestSnapshotDay)) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("requested_business_day", businessDay);
            details.put("latest_business_day", latestSnapshotDay.toString());
            throw new ApiException(409, "DAILY_REOPEN_OUT_OF_SEQUENCE",
                    "只能重开最后一个已日结营业日，请先处理后续营业日", details);
        }

        snapshot.setState(DailyCloseSnapshot.STATE_REOPENED);
        snapshot.setReopened_at(new Date());
        snapshot.setReopened_by(adminId);
        snapshot.setReopen_reason(reason != null ? reason : "管理员申请重开日结调整");
        snapshotMapper.updateById(snapshot);

        // 重置 t_daily_stat 状态为未结算
        Date statDateVal = java.sql.Date.valueOf(settlementDay);
        DailyStat ds = dailyStatService.getOne(
                new QueryWrapper<DailyStat>()
                        .eq("stat_date", statDateVal)
                        .eq("shop_id", shop.getId())
        );
        if (ds != null) {
            boolean updated = dailyStatService.update(new UpdateWrapper<DailyStat>()
                    .eq("id", ds.getId())
                    .eq("shop_id", shop.getId())
                    .set("settled_at", null));
            if (!updated) {
                throw new IllegalStateException("日结重开时未能更新对应日报状态");
            }
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("reopened", true);
        res.put("business_day", businessDay);
        res.put("snapshot_no", snapshot.getSnapshot_no());
        res.put("reopen_reason", snapshot.getReopen_reason());
        res.put("reopened_by", adminId);
        res.put("reopened_by_name", AdminNameResolver.resolveDisplayName(adminId, adminService));
        return res;
    }

    // ==========================================
    // 内部辅助方法
    // ==========================================

    private Map<String, Object> calculateWindowSummary(Shop shop, Date[] win, String businessDay) {
        return calculateWindowSummary(shop, win, businessDay, "ALL");
    }

    private Map<String, Object> calculateWindowSummary(Shop shop, Date[] win, String businessDay, String merchantKey) {
        List<Order> orders = successfulOrders(shop.getId(), win, merchantKey);

        double totalAmount = orders.stream().mapToDouble(OrderNetRevenue::netRevenueYuan).sum();
        double discountAmount = orders.stream().mapToDouble(o ->
                o.getDiscount_amount() != null ? o.getDiscount_amount() : 0).sum();
        double refundAmount = orders.stream().mapToDouble(o ->
                o.getRefund_amount() != null ? o.getRefund_amount() : 0).sum();

        // 钱箱
        QueryWrapper<DrawerSession> sessionQ = new QueryWrapper<DrawerSession>()
                .eq("shop_id", shop.getId())
                .eq("business_day", businessDay);
        List<DrawerSession> sessions = drawerSessionMapper.selectList(sessionQ);
        int totalVarianceFen = 0;
        for (DrawerSession s : sessions) {
            if (s.getVariance_fen() != null) totalVarianceFen += s.getVariance_fen();
        }

        List<PaymentLedger> ledgers = succeededPaymentLedgers(shop.getId(), win, merchantKey);
        long paymentCollectionsFen = ledgers.stream()
                .map(PaymentLedger::getAmount_fen).filter(Objects::nonNull)
                .mapToLong(Integer::longValue).sum();
        Map<String, String> paymentMethodByOrderNo = paymentMethodByOrderNo(orders);
        Map<String, Map<String, Object>> channelRows = new LinkedHashMap<>();
        for (PaymentLedger ledger : ledgers) {
            String code = PaymentChannelCatalog.reportingCode(
                    ledger.getChannel(), paymentMethodByOrderNo.get(ledger.getOrder_no()));
            Map<String, Object> row = channelRows.computeIfAbsent(code, ignored -> newChannelRow(code));
            int amountFen = ledger.getAmount_fen() != null ? ledger.getAmount_fen() : 0;
            if (PaymentLedger.ENTRY_TYPE_REFUND.equals(ledger.getEntry_type())) {
                row.put("refund_count", ((Integer) row.get("refund_count")) + 1);
                row.put("refund_amount_fen", ((Long) row.get("refund_amount_fen")) + Math.abs((long) amountFen));
            } else if (PaymentLedger.ENTRY_TYPE_REVERSAL.equals(ledger.getEntry_type())) {
                row.put("success_count", Math.max(0, ((Integer) row.get("success_count")) - 1));
                row.put("refund_amount_fen", ((Long) row.get("refund_amount_fen")) + Math.abs((long) amountFen));
            } else {
                row.put("success_count", ((Integer) row.get("success_count")) + 1);
                row.put("gross_amount_fen", ((Long) row.get("gross_amount_fen")) + Math.max(0L, (long) amountFen));
            }
            row.put("net_amount_fen", ((Long) row.get("net_amount_fen")) + amountFen);
        }
        long creditOrderCount = orders.stream()
                .filter(DailyCloseServiceImpl::isReceivableOrder)
                .count();
        if (creditOrderCount > 0) {
            long creditNetFen = Math.round(orders.stream()
                    .filter(DailyCloseServiceImpl::isReceivableOrder)
                    .mapToDouble(OrderNetRevenue::netRevenueYuan).sum() * 100);
            String code = PaymentChannelCatalog.RECEIVABLE;
            Map<String, Object> row = channelRows.computeIfAbsent(code, ignored -> newChannelRow(code));
            row.put("success_count", ((Integer) row.get("success_count")) + (int) creditOrderCount);
            row.put("gross_amount_fen", ((Long) row.get("gross_amount_fen")) + creditNetFen);
            row.put("net_amount_fen", ((Long) row.get("net_amount_fen")) + creditNetFen);

        }

        long netSalesFen = Math.round(totalAmount * 100);
        long discountAmountFen = Math.round(discountAmount * 100);
        long refundAmountFen = Math.round(refundAmount * 100);
        long grossSalesFen = grossSalesFen(totalAmount, discountAmount, refundAmount);
        boolean shopWideAncillary = "ALL".equalsIgnoreCase(merchantKey) || "default".equalsIgnoreCase(merchantKey);
        MemberRechargeSummary rechargeSummary = shopWideAncillary ? rechargeSummary(shop.getId(), win) : MemberRechargeSummary.empty();
        ReceivableWindowSummary receivableSummary = shopWideAncillary ? receivableSummary(shop.getId(), win) : ReceivableWindowSummary.empty();

        long totalOpeningFloatFen = 0L;
        long totalCountedCashFen = 0L;
        for (DrawerSession s : sessions) {
            if (s.getOpening_float_fen() != null) totalOpeningFloatFen += s.getOpening_float_fen();
            if (s.getCounted_cash_fen() != null) totalCountedCashFen += s.getCounted_cash_fen();
        }
        Map<String, Object> drawerSummary = new LinkedHashMap<>();
        drawerSummary.put("sessions_count", sessions.size());
        drawerSummary.put("opening_float_fen", totalOpeningFloatFen);
        drawerSummary.put("counted_cash_fen", totalCountedCashFen);
        drawerSummary.put("cash_variance_fen", totalVarianceFen);

        Map<String, Object> live = new LinkedHashMap<>();
        live.put("total_amount", totalAmount);
        live.put("gross_sales", grossSalesFen / 100.0);
        live.put("discount_amount", discountAmount);
        live.put("refund_amount", refundAmount);
        live.put("net_sales", totalAmount);
        live.put("order_count", orders.size());
        live.put("drawer_session_count", sessions.size());
        live.put("drawer_summary", drawerSummary);
        live.put("total_cash_variance", totalVarianceFen / 100.0);
        live.put("gross_sales_fen", grossSalesFen);
        live.put("discount_amount_fen", discountAmountFen);
        live.put("refund_amount_fen", refundAmountFen);
        live.put("net_sales_fen", netSalesFen);
        live.put("cash_variance_fen", totalVarianceFen);
        live.put("channels", new ArrayList<>(channelRows.values()));
        live.put("member_recharge_summary", ancillarySummary(rechargeSummary.toMap(), merchantKey));
        live.put("receivable_summary", ancillarySummary(receivableSummary.toMap(), merchantKey));
        live.put("total_collections_fen", ancillaryExcluded(merchantKey) ? null : paymentCollectionsFen + receivableSummary.getCollectedFen()
                + rechargeSummary.getPrincipalFen());
        live.put("financial_bridge", com.lanf.util.FinancialProjectionBridge.observe(shop.getId(), businessDay,
                merchantKey, win, orders, ledgers, receivableSummary, rechargeSummary));
        return live;
    }

    private static long grossSalesFen(double net, double discount, double refund) {
        return Math.round(net * 100) + Math.round(discount * 100) + Math.round(refund * 100);
    }

    private List<Order> successfulOrders(Integer shopId, Date[] win) {
        return successfulOrders(shopId, win, "ALL");
    }

    private List<Order> successfulOrders(Integer shopId, Date[] win, String merchantKey) {
        QueryWrapper<Order> query = new QueryWrapper<Order>()
                .eq("shop_id", shopId)
                .eq("transac_status", "success")
                .and(w -> w.eq("is_test", 0).or().isNull("is_test"))
                .and(w -> w.ge("pay_time", win[0]).lt("pay_time", win[1])
                        .or(ow -> ow.isNull("pay_time").ge("order_time", win[0]).lt("order_time", win[1])))
                .and(qw -> qw.in("order_receiving", "rec_order", "off_order").or().isNull("order_receiving"));
        if (!"ALL".equalsIgnoreCase(merchantKey)) {
            if ("default".equalsIgnoreCase(merchantKey)) {
                query.and(qw -> qw.isNull("merchant_key").or().eq("merchant_key", "").or().eq("merchant_key", "default"));
            } else {
                query.eq("merchant_key", merchantKey);
            }
        }
        return orderService.list(query);
    }

    private List<PaymentLedger> succeededPaymentLedgers(Integer shopId, Date[] win, String merchantKey) {
        // Reporting classification is not evidence that a confirmed financial event disappeared.
        List<PaymentLedger> ledgers = paymentLedgerMapper.selectList(new QueryWrapper<PaymentLedger>()
                .eq("shop_id", shopId)
                .eq("status", PaymentLedger.STATUS_SUCCEEDED)
                .ge("occurred_at", win[0]).lt("occurred_at", win[1])
                .orderByAsc("id"));
        if (!"ALL".equalsIgnoreCase(merchantKey)) {
            return ledgers.stream().filter(l -> merchantKey.equalsIgnoreCase(
                    (l.getMerchant_key() == null || l.getMerchant_key().trim().isEmpty())
                            ? "default" : l.getMerchant_key().trim())).collect(Collectors.toList());
        }
        return ledgers;
    }

    /**
     * 5 项日结财务交叉核验引擎：确保销售恒等式、订单与关联台账、孤立台账、渠道合计、总收款与钱箱五维互验透明可追溯。
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> buildDailyVerification(
            Map<String, Object> summary, List<Map<String, Object>> channelDetails) {
        long grossFen = toLong(summary.get("gross_sales_fen"));
        long discountFen = toLong(summary.get("discount_amount_fen"));
        long refundFen = toLong(summary.get("refund_amount_fen"));
        long netFen = toLong(summary.get("net_sales_fen"));
        long cashVarianceFen = toLong(summary.get("cash_variance_fen"));
        Long totalCollectionsFen = summary.get("total_collections_fen") instanceof Number
                ? ((Number) summary.get("total_collections_fen")).longValue() : null;

        Map<String, Object> bridge = summary.get("financial_bridge") instanceof Map
                ? (Map<String, Object>) summary.get("financial_bridge") : Collections.emptyMap();
        boolean hasBridge = !bridge.isEmpty() && !"NOT_RECORDED".equals(String.valueOf(bridge.get("status")));
        long ledgerNetFen = hasBridge ? toLong(bridge.get("payment_ledger_net_fen")) : 0L;
        long receivableSalesFen = hasBridge ? toLong(bridge.get("eligible_receivable_sales_fen")) : 0L;
        long linkedNonGiftFen = hasBridge ? toLong(bridge.get("linked_payment_excluding_gift_fen")) : 0L;
        long unlinkedNetFen = hasBridge ? toLong(bridge.get("unlinked_payment_net_fen")) : 0L;
        long salesVsLinkedDiffFen = hasBridge ? toLong(bridge.get("sales_vs_linked_settlement_difference_fen")) : 0L;
        List<Object> unlinkedFacts = bridge.get("unlinked_payment_facts") instanceof List
                ? (List<Object>) bridge.get("unlinked_payment_facts") : Collections.emptyList();

        Map<String, Object> rechargeMap = summary.get("member_recharge_summary") instanceof Map
                ? (Map<String, Object>) summary.get("member_recharge_summary") : Collections.emptyMap();
        long rechargePrincipalFen = toLong(rechargeMap.get("principal_fen"));
        Map<String, Object> receivableMap = summary.get("receivable_summary") instanceof Map
                ? (Map<String, Object>) summary.get("receivable_summary") : Collections.emptyMap();
        long receivableCollectedFen = toLong(receivableMap.get("collected_fen"));

        long channelSumFen = 0L;
        int channelCountSum = 0;
        if (channelDetails != null) {
            for (Map<String, Object> row : channelDetails) {
                channelSumFen += toLong(row.get("net_amount_fen"));
                channelCountSum += (int) toLong(row.get("success_count"));
            }
        }

        List<Map<String, Object>> checks = new ArrayList<>();

        // 1. 销售恒等式：gross - discount - refund == net
        long expectedNetFen = grossFen - discountFen - refundFen;
        checks.add(verificationRow(
                "SALES_IDENTITY",
                "销售恒等式",
                "理论销售总额 - 商家折扣 - 退款金额 = 订单净销售额",
                expectedNetFen,
                netFen,
                expectedNetFen - netFen,
                expectedNetFen == netFen,
                expectedNetFen == netFen ? "销售原额、折扣、退款与净销售额完全一致" : "理论销售扣减折扣退款后与净销售额存在差额"
        ));

        // 2. 订单净销 vs 关联资金台账 + 新增挂账
        long orderNetMinusAr = netFen - receivableSalesFen;
        boolean check2Pass = !hasBridge || salesVsLinkedDiffFen == 0L;
        checks.add(verificationRow(
                "ORDER_VS_LINKED_LEDGER",
                "订单净销与关联台账核对",
                "订单净销售额 - 新增挂账 = 关联订单的非赠送金台账净额",
                orderNetMinusAr,
                hasBridge ? linkedNonGiftFen : orderNetMinusAr,
                hasBridge ? salesVsLinkedDiffFen : 0L,
                check2Pass,
                !hasBridge ? "历史快照未记录 bridge 明细（跳过）"
                        : (check2Pass ? "订单实收与关联资金台账完全平账" : "存在订单金额与关联支付台账不平")
        ));

        // 3. 无孤立/未关联有效订单的支付台账
        boolean check3Pass = !hasBridge || (unlinkedNetFen == 0L && unlinkedFacts.isEmpty());
        String check3Detail = !hasBridge ? "历史快照未记录 bridge 明细（跳过）"
                : (check3Pass ? "窗口内全部支付台账均已关联有效订单"
                : String.format(Locale.ROOT, "发现 %d 笔未关联有效订单的支付台账（净额 ¥%.2f），导致渠道合计与订单净销出现差额",
                Math.max(1, unlinkedFacts.size()), unlinkedNetFen / 100.0));
        checks.add(verificationRow(
                "NO_UNLINKED_LEDGER",
                "孤立/未关联支付台账检查",
                "未关联有效订单的支付台账净额 = 0",
                unlinkedNetFen,
                0L,
                unlinkedNetFen,
                check3Pass,
                check3Detail
        ));

        // 4. 渠道明细合计 vs 支付台账净额 + 新增挂账
        long expectedChannelSum = hasBridge ? (ledgerNetFen + receivableSalesFen) : netFen;
        long chDiff = channelSumFen - expectedChannelSum;
        boolean check4Pass = (channelDetails == null || channelDetails.isEmpty()) || chDiff == 0L;
        checks.add(verificationRow(
                "CHANNELS_VS_LEDGER_AND_AR",
                "渠道明细合计校验",
                "∑各渠道实收净额 = 支付台账净额 + 新增挂账销售额",
                channelSumFen,
                expectedChannelSum,
                chDiff,
                check4Pass,
                check4Pass ? "渠道明细逐行加总与支付台账及挂账完全吻合"
                        : String.format(Locale.ROOT, "渠道明细合计（¥%.2f）与目标基准（¥%.2f）存在差额 ¥%.2f",
                        channelSumFen / 100.0, expectedChannelSum / 100.0, chDiff / 100.0)
        ));

        // 5. 当日总收款恒等式 & 钱箱现金平账
        long expectedCollections = ledgerNetFen + rechargePrincipalFen + receivableCollectedFen;
        long collDiff = (totalCollectionsFen != null && hasBridge) ? (totalCollectionsFen - expectedCollections) : 0L;
        boolean check5Pass = collDiff == 0L && cashVarianceFen == 0L;
        String check5Detail = check5Pass
                ? "当日总收款（支付台账+会员充值+挂账回款）及钱箱盘点均平账"
                : (cashVarianceFen != 0L
                ? String.format(Locale.ROOT, "物理钱箱存在长短款差异 ¥%.2f", cashVarianceFen / 100.0)
                : String.format(Locale.ROOT, "总收款与分项加总存在差额 ¥%.2f", collDiff / 100.0));
        checks.add(verificationRow(
                "COLLECTIONS_AND_DRAWER",
                "总收款恒等式与钱箱平账",
                "当日总收款 = 支付台账 + 会员充值本金 + 挂账回款，且钱箱差异 = 0",
                totalCollectionsFen != null ? totalCollectionsFen : expectedCollections,
                expectedCollections,
                collDiff != 0L ? collDiff : cashVarianceFen,
                check5Pass,
                check5Detail
        ));

        int passedCount = 0;
        for (Map<String, Object> c : checks) {
            if (Boolean.TRUE.equals(c.get("passed"))) {
                passedCount++;
            }
        }
        int failedCount = checks.size() - passedCount;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", failedCount == 0 ? "PASS" : "DISCREPANCY");
        out.put("all_passed", failedCount == 0);
        out.put("passed_count", passedCount);
        out.put("failed_count", failedCount);
        out.put("channel_sum_fen", channelSumFen);
        out.put("channel_count_sum", channelCountSum);
        out.put("channel_vs_net_sales_diff_fen", channelSumFen - netFen);
        out.put("unlinked_payment_net_fen", unlinkedNetFen);
        out.put("unlinked_payment_facts", unlinkedFacts);
        out.put("sales_vs_linked_diff_fen", salesVsLinkedDiffFen);
        out.put("checks", checks);
        return out;
    }

    private static Map<String, Object> verificationRow(
            String code, String title, String formula,
            long leftFen, long rightFen, long diffFen,
            boolean passed, String detail) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("code", code);
        row.put("title", title);
        row.put("formula", formula);
        row.put("left_fen", leftFen);
        row.put("right_fen", rightFen);
        row.put("diff_fen", diffFen);
        row.put("passed", passed);
        row.put("detail", detail);
        return row;
    }

    private static long toLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value != null) {
            try {
                return Long.parseLong(String.valueOf(value).trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return 0L;
    }

    private static String resolveChannelDisplayName(Map<String, Object> row) {
        if (row == null) {
            return "其他支付";
        }
        Object label = row.get("label");
        if (label != null && !String.valueOf(label).trim().isEmpty()) {
            return String.valueOf(label).trim();
        }
        Object name = row.get("name");
        if (name != null && !String.valueOf(name).trim().isEmpty()) {
            return String.valueOf(name).trim();
        }
        Object code = row.get("code") != null ? row.get("code") : row.get("channel");
        if (code != null && !String.valueOf(code).trim().isEmpty()) {
            String resolved = PaymentChannelCatalog.reportingLabel(String.valueOf(code).trim());
            if (resolved != null && !resolved.trim().isEmpty()) {
                return resolved.trim();
            }
        }
        return "其他支付";
    }

    private static boolean isReceivableOrder(Order o) {
        if (o == null || o.getPayment_method() == null) return false;
        String m = o.getPayment_method().trim();
        return ReceivableService.PAYMENT_METHOD_RECEIVABLE.equals(m)
                || PaymentChannelCatalog.RECEIVABLE.equalsIgnoreCase(m);
    }

    private static Map<String, Object> newChannelRow(String code) {
        Map<String, Object> row = new LinkedHashMap<>();
        String label = PaymentChannelCatalog.reportingLabel(code);
        row.put("code", code);
        row.put("channel", code);
        row.put("name", label);
        row.put("label", label);
        row.put("success_count", 0);
        row.put("refund_count", 0);
        row.put("gross_amount_fen", 0L);
        row.put("refund_amount_fen", 0L);
        row.put("net_amount_fen", 0L);
        return row;
    }

    private MemberRechargeSummary rechargeSummary(Integer shopId, Date[] win) {
        MemberRechargeSummary summary = memberRechargeService.summarizeSuccessfulByWindow(shopId, win[0], win[1]);
        return summary != null ? summary : MemberRechargeSummary.empty();
    }

    private ReceivableWindowSummary receivableSummary(Integer shopId, Date[] win) {
        return receivableService != null
                ? receivableService.summarizeWindow("1", shopId, win[0], win[1])
                : ReceivableWindowSummary.empty();
    }

    private static String normalizeIdempotencyKey(String value) {
        if (value == null || value.trim().isEmpty()) return null;
        String normalized = value.trim();
        if (normalized.length() > 64) {
            throw new ApiException(400, "INVALID_IDEMPOTENCY_KEY", "idempotency_key 长度不能超过 64 个字符");
        }
        return normalized;
    }

    private static Map<String, String> paymentMethodByOrderNo(List<Order> orders) {
        Map<String, String> methods = new HashMap<>();
        if (orders == null) return methods;
        for (Order order : orders) {
            if (order != null && order.getOrder_no() != null) {
                methods.put(order.getOrder_no(), order.getPayment_method());
            }
        }
        return methods;
    }

    private void validatePrecheckToken(
            String token, Integer shopId, Integer adminId, String businessDay, Date[] win) {
        if (token == null || token.trim().isEmpty()) {
            log.warn("daily precheck rejected reason=missing shop={} businessDay={}", shopId, businessDay);
            throw new ApiException(409, "PRECHECK_EXPIRED", "日结预检凭据缺失，请重新执行预检");
        }
        final Claims claims;
        try {
            claims = jwtTokenService.parseToken(token.trim());
        } catch (ExpiredJwtException ex) {
            log.warn("daily precheck rejected reason=expired shop={} businessDay={}", shopId, businessDay);
            throw new ApiException(409, "PRECHECK_EXPIRED", "日结预检凭据已过期，请重新执行预检");
        } catch (RuntimeException ex) {
            log.warn("daily precheck rejected reason=invalid shop={} businessDay={}", shopId, businessDay);
            throw new ApiException(409, "PRECHECK_EXPIRED", "日结预检凭据无效，请重新执行预检");
        }
        if (!PRECHECK_SUBJECT.equals(claims.getSubject())
                || !Objects.equals(shopId, intClaim(claims, "shop_id"))
                || !Objects.equals(businessDay, claims.get("business_day", String.class))
                || (adminId != null && !Objects.equals(adminId, intClaim(claims, "admin_id")))) {
            throw new ApiException(409, "PRECHECK_EXPIRED", "日结预检凭据与当前操作人、门店或营业日不匹配");
        }
        String fingerprint = claims.get("projection_fingerprint", String.class);
        if (fingerprint == null || !fingerprint.equals(windowProjectionFingerprint(shopId, win))) {
            throw new ApiException(409, "WATERMARK_CHANGED", "预检后财务事实已变化或凭据缺少财务指纹，请重新预检");
        }
        Map<String, Long> current = windowWatermarks(shopId, win);
        for (String key : Arrays.asList("payment_ledger_id", "cash_event_id", "order_id",
                "member_recharge_id", "member_recharge_success_count", "receivable_ledger_id")) {
            Long claimed = longClaim(claims, key);
            // Rolling deployments may still have an unexpired precheck token issued before the
            // receivable watermark was introduced. It is safe only while no receivable ledger
            // exists; once a receivable event is present, the current non-zero watermark rejects it.
            if ("receivable_ledger_id".equals(key) && claimed == null) {
                claimed = 0L;
            }
            if (!Objects.equals(current.get(key), claimed)) {
                log.warn("daily precheck rejected reason=watermark_changed shop={} businessDay={} key={}",
                        shopId, businessDay, key);
                throw new ApiException(409, "WATERMARK_CHANGED", "预检后财务数据已变化，请重新预检后再日结", current);
            }
        }
    }

    // V078 introduced this dedicated seal-only field. Legacy records have no recorded bridge;
    // their stored numbers remain facts and must never acquire new null-attribution semantics.
    private static boolean hasRecordedBridge(DailyCloseSnapshot snapshot) {
        return snapshot.getFinancial_bridge_json() != null && !snapshot.getFinancial_bridge_json().trim().isEmpty();
    }

    private static boolean recordedAncillaryExcluded(DailyCloseSnapshot snapshot) {
        return hasRecordedBridge(snapshot) && ancillaryExcluded(snapshot.getMerchant_key());
    }

    private static Map<String, Object> recordedAncillarySummary(Map<String, Object> values, DailyCloseSnapshot snapshot) {
        if (hasRecordedBridge(snapshot)) return ancillarySummary(values, snapshot.getMerchant_key());
        Map<String, Object> result = new LinkedHashMap<>(values);
        result.put("status", "LEGACY_RECORDED");
        if (ancillaryExcluded(snapshot.getMerchant_key())) result.put("attribution_warning", "LEGACY_STORED_FACTS_NOT_RECLASSIFIED");
        return result;
    }

    private String printedFinancialFen(Object value) {
        return value == null ? "未提供" : String.format(java.util.Locale.ROOT, "¥%.2f", toDouble(value) / 100.0);
    }

    private static boolean ancillaryExcluded(String merchantKey) {
        return merchantKey != null && !merchantKey.trim().isEmpty()
                && !"ALL".equalsIgnoreCase(merchantKey) && !"default".equalsIgnoreCase(merchantKey);
    }

    private static Map<String, Object> ancillarySummary(Map<String, Object> values, String merchantKey) {
        Map<String, Object> result = new LinkedHashMap<>(values);
        if (ancillaryExcluded(merchantKey)) {
            result.replaceAll((key, value) -> null);
            result.put("status", "NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT");
        } else result.put("status", "OBSERVED_SHOP_SCOPE");
        return result;
    }

    private String strictFinancialJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception failure) {
            throw new ApiException(500, "FINANCIAL_FACT_SERIALIZATION_FAILED", "财务事实无法完整记录，禁止封账");
        }
    }

    private Map<String, Object> recordedBridge(DailyCloseSnapshot snapshot) {
        if (snapshot.getFinancial_bridge_json() == null || snapshot.getFinancial_bridge_json().trim().isEmpty()) {
            return Collections.<String, Object>singletonMap("status", "NOT_RECORDED");
        }
        return fromJsonMap(snapshot.getFinancial_bridge_json());
    }

    private String windowProjectionFingerprint(Integer shopId, Date[] win) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("shop_id", shopId);
        facts.put("window", Arrays.asList(win[0].getTime(), win[1].getTime()));
        List<Order> rows = orderService.list(new QueryWrapper<Order>().eq("shop_id", shopId)
                .and(w -> w.ge("pay_time", win[0]).lt("pay_time", win[1])
                        .or(ow -> ow.isNull("pay_time").ge("order_time", win[0]).lt("order_time", win[1])))
                .orderByAsc("id"));
        List<Object> orderFacts = new ArrayList<>();
        for (Order o : rows) orderFacts.add(Arrays.asList(o.getId(), o.getOrder_no(), o.getMerchantId(),
                o.getMerchant_key(), o.getTransac_status(), o.getOrder_receiving(), o.getIs_test(),
                o.getPay_time(), o.getOrder_time(), o.getSett_amount(), o.getService_fee(), o.getDiscount_amount(),
                o.getRefund_amount(), o.getPay_amount_gift(), o.getPay_amount_balance(), o.getPay_amount_cash(),
                o.getPay_amount_wechat(), o.getPay_amount_alipay(), o.getPayment_method()));
        facts.put("orders", orderFacts);
        facts.put("ledgers", paymentLedgerMapper.selectList(new QueryWrapper<PaymentLedger>()
                .eq("shop_id", shopId).ge("occurred_at", win[0]).lt("occurred_at", win[1]).orderByAsc("id")));
        facts.put("cash", cashMovementMapper.selectList(new QueryWrapper<CashMovement>()
                .eq("shop_id", shopId).ge("occurred_at", win[0]).lt("occurred_at", win[1]).orderByAsc("id")));
        facts.put("recharges", memberRechargeService.list(new QueryWrapper<MemberRecharge>().eq("shop_id", shopId)
                .and(w -> w.ge("pay_time", win[0]).lt("pay_time", win[1])
                        .or(ow -> ow.isNull("pay_time").ge("created_at", win[0]).lt("created_at", win[1])))
                .orderByAsc("id")));
        facts.put("receivable", receivableSummary(shopId, win).toMap());
        String businessDay = win[0].toInstant().atOffset(BUSINESS_OFFSET).toLocalDate().toString();
        facts.put("drawers", drawerSessionMapper.selectList(new QueryWrapper<DrawerSession>()
                .eq("shop_id", shopId).eq("business_day", businessDay).orderByAsc("id")));
        return sha256Hex(strictFinancialJson(facts));
    }

    private Map<String, Long> windowWatermarks(Integer shopId, Date[] win) {
        PaymentLedger ledger = paymentLedgerMapper.selectOne(new QueryWrapper<PaymentLedger>()
                .eq("shop_id", shopId)
                .ge("occurred_at", win[0]).lt("occurred_at", win[1])
                .orderByDesc("id").last("LIMIT 1"));
        CashMovement movement = cashMovementMapper.selectOne(new QueryWrapper<CashMovement>()
                .eq("shop_id", shopId)
                .ge("occurred_at", win[0]).lt("occurred_at", win[1])
                .orderByDesc("id").last("LIMIT 1"));
        Order order = orderService.getOne(new QueryWrapper<Order>()
                .eq("shop_id", shopId)
                .and(w -> w.ge("pay_time", win[0]).lt("pay_time", win[1])
                        .or(ow -> ow.isNull("pay_time").ge("order_time", win[0]).lt("order_time", win[1])))
                .orderByDesc("id").last("LIMIT 1"), false);
        MemberRecharge recharge = memberRechargeService.getOne(new QueryWrapper<MemberRecharge>()
                .eq("shop_id", shopId)
                .and(w -> w.ge("pay_time", win[0]).lt("pay_time", win[1])
                        .or(ow -> ow.isNull("pay_time").ge("created_at", win[0]).lt("created_at", win[1])))
                .orderByDesc("id").last("LIMIT 1"), false);
        int successfulRechargeCount = memberRechargeService.count(new QueryWrapper<MemberRecharge>()
                .eq("shop_id", shopId).eq("status", "success")
                .ge("pay_time", win[0]).lt("pay_time", win[1]));
        ReceivableWindowSummary receivable = receivableSummary(shopId, win);
        Map<String, Long> watermarks = new LinkedHashMap<>();
        watermarks.put("payment_ledger_id", ledger != null && ledger.getId() != null ? ledger.getId() : 0L);
        watermarks.put("cash_event_id", movement != null && movement.getId() != null ? movement.getId() : 0L);
        watermarks.put("order_id", order != null && order.getId() != null ? order.getId().longValue() : 0L);
        watermarks.put("member_recharge_id", recharge != null && recharge.getId() != null ? recharge.getId() : 0L);
        watermarks.put("member_recharge_success_count", (long) successfulRechargeCount);
        watermarks.put("receivable_ledger_id", receivable.getCutoffLedgerId());
        return watermarks;
    }

    private static Integer intClaim(Claims claims, String key) {
        Object value = claims.get(key);
        return value instanceof Number ? ((Number) value).intValue() : null;
    }

    private static Long longClaim(Claims claims, String key) {
        Object value = claims.get(key);
        return value instanceof Number ? ((Number) value).longValue() : null;
    }

    private String buildPrintableZReportText(Map<String, Object> report) {
        StringBuilder sb = new StringBuilder();
        String line = "--------------------------------\n";
        String doubleLine = "================================\n";

        sb.append(doubleLine);
        sb.append("         ").append(report.get("report_type")).append(" 营业日结清单\n");
        sb.append(doubleLine);
        sb.append("门店: ").append(report.get("shop_name")).append("\n");
        sb.append("营业日: ").append(report.get("business_day")).append("\n");
        sb.append("快照编号: ").append(report.get("snapshot_no")).append("\n");
        if (report.get("closed_at") != null) {
            sb.append("关账时间: ").append(report.get("closed_at")).append("\n");
        }
        if (report.get("operator_name") != null) {
            sb.append("操作人:   ").append(report.get("operator_name")).append("\n");
        }
        sb.append(line);

        @SuppressWarnings("unchecked")
        Map<String, Object> sales = (Map<String, Object>) report.get("sales_summary");
        if (sales != null) {
            sb.append("【销售概况】\n");
            sb.append(String.format("总营业额:        ¥%.2f\n", toDouble(sales.get("total_amount") != null ? sales.get("total_amount") : sales.get("total_sales"))));
            sb.append(String.format("优惠折扣:        -¥%.2f\n", toDouble(sales.get("discount_amount"))));
            sb.append(String.format("退款总额:        -¥%.2f\n", toDouble(sales.get("refund_amount"))));
            sb.append(String.format("净销售额:        ¥%.2f\n", toDouble(sales.get("net_sales"))));
            sb.append("实际收款合计:    ").append(printedFinancialFen(report.get("total_collections_fen"))).append("\n");
            sb.append(String.format("成交笔数:        %s 笔\n", sales.get("order_count")));
            sb.append(line);
        }

        Object receivableValue = report.get("receivable_summary");
        if (receivableValue instanceof Map) {
            Map<?, ?> receivable = (Map<?, ?>) receivableValue;
            sb.append("【挂账与应收】\n");
            sb.append("新增挂账:    ").append(printedFinancialFen(receivable.get("charged_fen"))).append("\n");
            sb.append("应收回款:    ").append(printedFinancialFen(receivable.get("collected_fen"))).append("\n");
            sb.append("坏账核销:    ").append(printedFinancialFen(receivable.get("writeoff_fen"))).append("\n");
            sb.append("挂账撤销:    ").append(printedFinancialFen(receivable.get("reversed_fen"))).append("\n");
            sb.append("期末应收余额:    ").append(printedFinancialFen(receivable.get("outstanding_fen"))).append("\n");
            sb.append(line);
        }

        Object rechargeValue = report.get("member_recharge_summary");
        if (rechargeValue instanceof Map) {
            Map<?, ?> recharge = (Map<?, ?>) rechargeValue;
            sb.append("【会员充值】\n");
            sb.append("充值本金实收:    ").append(printedFinancialFen(recharge.get("principal_fen"))).append("\n");
            sb.append("活动赠送:    ").append(printedFinancialFen(recharge.get("gift_fen"))).append("\n");
            sb.append("会员入账合计:    ").append(printedFinancialFen(recharge.get("credited_total_fen"))).append("\n");
            sb.append("充值成功笔数:    ").append(recharge.get("success_count") == null ? "未提供" : recharge.get("success_count") + " 笔").append("\n");
            sb.append(line);
        }

        Object channels = report.get("channels");
        if (channels instanceof Map && !((Map<?, ?>) channels).isEmpty()) {
            sb.append("【多渠道实收】\n");
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) channels).entrySet()) {
                sb.append(String.format("%-12s ¥%.2f\n", channelName(entry.getKey()), toDouble(entry.getValue())));
            }
            sb.append(line);
        } else if (channels instanceof List && !((List<?>) channels).isEmpty()) {
            sb.append("【多渠道实收】\n");
            for (Object value : (List<?>) channels) {
                if (!(value instanceof Map)) continue;
                Map<?, ?> row = (Map<?, ?>) value;
                sb.append(String.format("%-12s ¥%.2f\n",
                        String.valueOf(row.get("label")), toDouble(row.get("net_amount_fen")) / 100.0));
            }
            sb.append(line);
        }

        sb.append("【现金对账与长短款】\n");
        sb.append(String.format("累计长短款:      %s¥%.2f\n",
                toDouble(report.get("total_cash_variance")) >= 0 ? "+" : "",
                toDouble(report.get("total_cash_variance"))));

        Double adjTotal = toDouble(report.get("total_adjustment"));
        if (adjTotal != null && Math.abs(adjTotal) > 0.001) {
            sb.append(line);
            sb.append("【日后调整】\n");
            sb.append(String.format("后续调整累计:    ¥%.2f\n", adjTotal));
            sb.append(String.format("调整后净销售:    ¥%.2f\n", toDouble(report.get("adjusted_net_sales"))));
        }

        sb.append(doubleLine);
        if (report.get("snapshot_hash") != null) {
            sb.append("防伪哈希: ").append(String.valueOf(report.get("snapshot_hash")).substring(0, 16)).append("...\n");
        }
        sb.append("系统生成 · 财务归档凭据\n");
        sb.append(doubleLine);
        return sb.toString();
    }

    private String channelName(Object codeValue) {
        String code = codeValue != null ? String.valueOf(codeValue) : null;
        if ("wxpay".equalsIgnoreCase(code) || "wechat".equalsIgnoreCase(code)) return "微信支付";
        if ("alipay".equalsIgnoreCase(code)) return "支付宝";
        if ("cash".equalsIgnoreCase(code)) return "现金收银";
        if ("member".equalsIgnoreCase(code) || "balance".equalsIgnoreCase(code)) return "会员余额";
        return code != null ? code : "其他支付";
    }

    private double toDouble(Object obj) {
        if (obj == null) return 0.0;
        if (obj instanceof Number) return ((Number) obj).doubleValue();
        try {
            return Double.parseDouble(String.valueOf(obj));
        } catch (Exception e) {
            return 0.0;
        }
    }

    private Shop resolveShop(Integer shopId) {
        return resolveShop(shopId, false);
    }

    private Shop resolveShop(Integer shopId, boolean forUpdate) {
        if (shopId == null || shopId <= 0) {
            throw new ApiException(4001, "SHOP_CONTEXT_MISSING", "缺少已授权的门店上下文");
        }
        Shop shop = forUpdate
                ? shopService.getOne(new QueryWrapper<Shop>().eq("id", shopId).last("FOR UPDATE"), false)
                : shopService.getById(shopId);
        if (shop == null) {
            throw new ApiException(404, "SHOP_NOT_FOUND", "门店不存在");
        }
        return shop;
    }

    private LocalDate resolveSettlementDay(Shop shop, String date) {
        if (date == null || date.trim().isEmpty()) {
            return ShopBusinessWindowResolver.operationalBusinessDay(shop, LocalDateTime.now());
        }
        String s = date.trim();
        if (s.length() >= 10 && s.charAt(4) == '-' && s.charAt(7) == '-') {
            s = s.substring(0, 10);
        }
        return LocalDate.parse(s);
    }

    /**
     * 日结序列从门店第一张快照开始建立。上线前没有任何快照的门店允许以首次显式日结日
     * 作为兼容锚点；一旦存在快照，后续只能处理最早缺口或最早 REOPENED 营业日。
     */
    private CloseSequenceContext resolveCloseSequence(Shop shop) {
        return resolveCloseSequence(shop, false);
    }

    private CloseSequenceContext resolveCloseSequence(Shop shop, boolean forUpdate) {
        LocalDate currentBusinessDay = ShopBusinessWindowResolver.operationalBusinessDay(shop, LocalDateTime.now());
        QueryWrapper<DailyCloseSnapshot> query = new QueryWrapper<DailyCloseSnapshot>()
                        .eq("shop_id", shop.getId())
                        .le("business_day", currentBusinessDay.toString())
                        .orderByAsc("business_day");
        if (forUpdate) {
            query.last("FOR UPDATE");
        }
        List<DailyCloseSnapshot> snapshots = snapshotMapper.selectList(query);
        if (snapshots == null || snapshots.isEmpty()) {
            return new CloseSequenceContext(currentBusinessDay, currentBusinessDay, 1,
                    false, Collections.emptyMap());
        }

        NavigableMap<LocalDate, DailyCloseSnapshot> byDay = new TreeMap<>();
        for (DailyCloseSnapshot snapshot : snapshots) {
            LocalDate day = snapshotBusinessDay(snapshot);
            if (day != null && !day.isAfter(currentBusinessDay)) {
                // Every historical day anchors the sequence, but only ALL seals the shop-wide day.
                byDay.putIfAbsent(day, null);
                if ("ALL".equalsIgnoreCase(snapshot.getMerchant_key())) {
                    byDay.put(day, snapshot);
                }
            }
        }
        if (byDay.isEmpty()) {
            return new CloseSequenceContext(currentBusinessDay, currentBusinessDay, 1,
                    false, Collections.emptyMap());
        }

        LocalDate cursor = byDay.firstKey();
        int pending = 0;
        LocalDate firstPending = null;
        while (!cursor.isAfter(currentBusinessDay)) {
            DailyCloseSnapshot snapshot = byDay.get(cursor);
            boolean closed = snapshot != null && DailyCloseSnapshot.STATE_CLOSED.equals(snapshot.getState());
            if (!closed) {
                pending++;
                if (firstPending == null) {
                    firstPending = cursor;
                }
            }
            cursor = cursor.plusDays(1);
        }
        LocalDate next = firstPending != null ? firstPending : currentBusinessDay;
        return new CloseSequenceContext(currentBusinessDay, next, pending, true, byDay);
    }

    private LocalDate resolveRequestedCloseDay(Shop shop, String requestedDate, CloseSequenceContext sequence) {
        return requestedDate == null || requestedDate.trim().isEmpty()
                ? (sequence.hasHistory ? sequence.nextCloseBusinessDay : sequence.currentBusinessDay)
                : resolveSettlementDay(shop, requestedDate);
    }

    private LocalDate resolveCloseSettlementDay(
            Shop shop, String requestedDate, CloseSequenceContext sequence) {
        LocalDate requested = resolveRequestedCloseDay(shop, requestedDate, sequence);
        DailyCloseSnapshot existingSnapshot = sequence.snapshotByDay.get(requested);
        boolean existingClosed = existingSnapshot != null
                && DailyCloseSnapshot.STATE_CLOSED.equals(existingSnapshot.getState());
        if (requested.isAfter(sequence.currentBusinessDay)
                || (sequence.hasHistory && !requested.equals(sequence.nextCloseBusinessDay) && !existingClosed)) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("expected_business_day", sequence.nextCloseBusinessDay.toString());
            details.put("requested_business_day", requested.toString());
            details.put("current_business_day", sequence.currentBusinessDay.toString());
            throw new ApiException(409, "DAILY_CLOSE_OUT_OF_SEQUENCE",
                    "必须按营业日顺序日结，请先完成 " + sequence.nextCloseBusinessDay, details);
        }
        return requested;
    }

    private static LocalDate latestSnapshotDay(List<DailyCloseSnapshot> snapshots) {
        LocalDate latest = null;
        if (snapshots != null) {
            for (DailyCloseSnapshot snapshot : snapshots) {
                LocalDate day = snapshotBusinessDay(snapshot);
                if (day != null && (latest == null || day.isAfter(latest))) {
                    latest = day;
                }
            }
        }
        return latest;
    }

    private static LocalDate snapshotBusinessDay(DailyCloseSnapshot snapshot) {
        if (snapshot == null || snapshot.getBusiness_day() == null) {
            return null;
        }
        try {
            return LocalDate.parse(snapshot.getBusiness_day());
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static final class CloseSequenceContext {
        private final LocalDate currentBusinessDay;
        private final LocalDate nextCloseBusinessDay;
        private final int pendingDayCount;
        private final boolean hasHistory;
        private final Map<LocalDate, DailyCloseSnapshot> snapshotByDay;

        private CloseSequenceContext(
                LocalDate currentBusinessDay,
                LocalDate nextCloseBusinessDay,
                int pendingDayCount,
                boolean hasHistory,
                Map<LocalDate, DailyCloseSnapshot> snapshotByDay) {
            this.currentBusinessDay = currentBusinessDay;
            this.nextCloseBusinessDay = nextCloseBusinessDay;
            this.pendingDayCount = pendingDayCount;
            this.hasHistory = hasHistory;
            this.snapshotByDay = snapshotByDay;
        }
    }

    private Date[] settlementWindow(Shop shop, String date, LocalDate settlementDay) {
        if (date == null || date.trim().isEmpty()) {
            return ShopBusinessWindowResolver.operationalWindow(shop);
        }
        return ShopBusinessWindowResolver.settlementWindowFor(shop, settlementDay);
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> fromJsonMap(String json) {
        if (json == null || json.trim().isEmpty()) return Collections.emptyMap();
        try {
            return objectMapper.readValue(json, Map.class);
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    private Object fromJsonValue(String json) {
        if (json == null || json.trim().isEmpty()) return Collections.emptyList();
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private static long valueOrZero(Long value) {
        return value != null ? value : 0L;
    }

    private static String normalizeDate(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        return value.length() >= 10 ? value.substring(0, 10) : value;
    }

    private static Map<String, Long> snapshotWatermarks(DailyCloseSnapshot snapshot) {
        Map<String, Long> watermarks = new LinkedHashMap<>();
        watermarks.put("payment_ledger_id", valueOrZero(snapshot.getCutoff_ledger_id()));
        watermarks.put("cash_event_id", valueOrZero(snapshot.getCutoff_movement_id()));
        watermarks.put("order_id", valueOrZero(snapshot.getCutoff_order_id()));
        watermarks.put("member_recharge_id", valueOrZero(snapshot.getCutoff_recharge_id()));
        watermarks.put("receivable_ledger_id", valueOrZero(snapshot.getCutoff_receivable_ledger_id()));
        return watermarks;
    }

    private static Map<String, Object> snapshotReceivableSummary(DailyCloseSnapshot snapshot) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("charged_fen", valueOrZero(snapshot.getReceivable_charged_fen()));
        summary.put("collected_fen", valueOrZero(snapshot.getReceivable_collected_fen()));
        summary.put("writeoff_fen", valueOrZero(snapshot.getReceivable_writeoff_fen()));
        summary.put("reversed_fen", valueOrZero(snapshot.getReceivable_reversed_fen()));
        summary.put("outstanding_fen", valueOrZero(snapshot.getReceivable_outstanding_fen()));
        summary.put("cutoff_ledger_id", valueOrZero(snapshot.getCutoff_receivable_ledger_id()));
        return recordedAncillarySummary(summary, snapshot);
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            return UUID.randomUUID().toString().replace("-", "");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> voidStalePackTakeoutOrders(Integer shopId, Integer adminId, String statDate, Integer minutesThreshold) {
        int thresholdMinutes = (minutesThreshold != null && minutesThreshold > 0) ? minutesThreshold : 30;
        Shop shop = resolveShop(shopId);
        CloseSequenceContext sequence = resolveCloseSequence(shop);
        LocalDate settlementDay = resolveCloseSettlementDay(shop, statDate, sequence);
        String businessDay = settlementDay.toString();
        Date[] win = settlementWindow(shop, businessDay, settlementDay);

        long nowMillis = System.currentTimeMillis();
        long staleCutoffMillis = nowMillis - (thresholdMinutes * 60 * 1000L);

        // 查询当前营业日内未结账的订单
        QueryWrapper<Order> q = new QueryWrapper<Order>()
                .eq("shop_id", shop.getId())
                .eq("transac_status", "unsettled")
                .ge("order_time", win[0]).lt("order_time", win[1]);
        List<Order> openOrders = orderService.list(q);

        List<Order> toVoidOrders = new ArrayList<>();
        if (openOrders != null) {
            for (Order o : openOrders) {
                // 仅筛选打包/外卖，且订单创建时间超过阈值
                if (com.lanf.payment.support.PaymentDiningTypeUtil.isPackOrDeliveryType(o.getDineInOrTakeOut())) {
                    Date orderTime = o.getOrder_time();
                    if (orderTime != null && orderTime.getTime() <= staleCutoffMillis) {
                        toVoidOrders.add(o);
                    }
                }
            }
        }

        List<String> voidedOrderNos = new ArrayList<>();
        BigDecimal voidedAmount = BigDecimal.ZERO;

        for (Order order : toVoidOrders) {
            String orderNo = order.getOrder_no();
            boolean updated = orderService.update(new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<Order>()
                    .eq("id", order.getId())
                    .eq("shop_id", shop.getId())
                    .eq("transac_status", "unsettled")
                    .set("transac_status", "cancelled")
                    .set("order_receiving", "cancelled"));

            if (updated) {
                voidedOrderNos.add(orderNo);
                double sett = order.getSett_amount() != null ? order.getSett_amount() : 0.0;
                double fee = order.getService_fee() != null ? order.getService_fee() : 0.0;
                double disc = order.getDiscount_amount() != null ? order.getDiscount_amount() : 0.0;
                double payable = Math.max(0.0, sett + fee - disc);
                voidedAmount = voidedAmount.add(BigDecimal.valueOf(payable));

                // 1. 回退库存
                restoreStockForOrder(order.getId(), shop.getId());

                // 2. 取消配送单
                if (takeoutDeliveryService != null) {
                    try {
                        takeoutDeliveryService.markCancelledIfPresent(orderNo);
                    } catch (Exception ex) {
                        log.warn("作废订单时标记配送取消失败 orderNo={}: {}", orderNo, ex.getMessage());
                    }
                }

                // 3. 通知 KDS 厨显作废工单
                if (kdsOrderHook != null) {
                    try {
                        kdsOrderHook.afterOrderCancelled(order);
                    } catch (Exception ex) {
                        log.warn("作废订单时通知 KDS 异常 orderNo={}: {}", orderNo, ex.getMessage());
                    }
                }

                // 4. 清理收款意向占用
                if (collectionIntentService != null) {
                    try {
                        collectionIntentService.cancelAllForOrder(shop.getId(), orderNo);
                    } catch (Exception ex) {
                        log.warn("作废订单时清理收款意向异常 orderNo={}: {}", orderNo, ex.getMessage());
                    }
                }
            }
        }

        // 5. 记录安全审计日志
        if (securityAuditService != null && !voidedOrderNos.isEmpty()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("voided_count", voidedOrderNos.size());
            details.put("voided_amount", voidedAmount.setScale(2, java.math.RoundingMode.HALF_UP).doubleValue());
            details.put("threshold_minutes", thresholdMinutes);
            details.put("business_day", businessDay);
            details.put("order_nos", voidedOrderNos);
            try {
                securityAuditService.recordPrivilegedAction(
                        httpServletRequest,
                        shop.getId(),
                        "order",
                        "BATCH_VOID_STALE_TAKEOUT",
                        "COUNT:" + voidedOrderNos.size(),
                        adminId,
                        details,
                        "一键作废超过 " + thresholdMinutes + " 分钟未支付打包/外卖单共 " + voidedOrderNos.size() + " 笔"
                );
            } catch (Exception ex) {
                log.warn("记录一键作废打包外卖单审计日志异常: {}", ex.getMessage());
            }
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("voided_count", voidedOrderNos.size());
        res.put("voided_amount", voidedAmount.setScale(2, java.math.RoundingMode.HALF_UP).doubleValue());
        res.put("threshold_minutes", thresholdMinutes);
        res.put("voided_order_nos", voidedOrderNos);
        return res;
    }

    private void restoreStockForOrder(Integer orderId, Integer shopId) {
        if (orderId == null || dishShopStockService == null || orderDetailService == null) {
            return;
        }
        try {
            List<OrderDetail> details = orderDetailService.list(
                    new QueryWrapper<OrderDetail>().eq("mId", orderId));
            if (details != null) {
                for (OrderDetail od : details) {
                    if (com.lanf.order.OrderDetailLineStatus.isRefunded(od.getLine_status())) {
                        continue;
                    }
                    try {
                        dishShopStockService.restoreForDetail(od, shopId);
                    } catch (RuntimeException ex) {
                        log.warn("一键作废订单回退库存跳过，明细 id={} name={}: {}", od.getId(), od.getName(), ex.getMessage());
                    }
                }
            }
        } catch (Exception ex) {
            log.warn("一键作废订单查询明细回退库存异常 orderId={}: {}", orderId, ex.getMessage());
        }
    }

    private List<Map<String, Object>> resolveAvailableMerchants(Integer shopId) {
        List<Map<String, Object>> list = new ArrayList<>();
        Map<String, Object> allOpt = new LinkedHashMap<>();
        allOpt.put("key", "ALL");
        allOpt.put("name", "全部商户");
        allOpt.put("mch_id", "");
        list.add(allOpt);

        Set<String> seenKeys = new HashSet<>();
        if (paymentMerchantConfigMapper != null && shopId != null) {
            try {
                QueryWrapper<PaymentMerchantConfigEntity> qw = new QueryWrapper<PaymentMerchantConfigEntity>()
                        .in("shop_id", Arrays.asList(shopId, 0))
                        .eq("channel", "wechat")
                        .orderByAsc("shop_id", "id");
                List<PaymentMerchantConfigEntity> rows = paymentMerchantConfigMapper.selectList(qw);
                if (rows != null) {
                    for (PaymentMerchantConfigEntity row : rows) {
                        String mk = row.getMerchant_key();
                        if (StringUtils.hasText(mk) && seenKeys.add(mk.trim())) {
                            Map<String, Object> opt = new LinkedHashMap<>();
                            opt.put("key", mk.trim());
                            String displayName = "default".equalsIgnoreCase(mk) ? "门店主商户" : ("small_amount".equalsIgnoreCase(mk) ? "小额商户" : mk);
                            if (StringUtils.hasText(row.getMch_id())) {
                                displayName += " (" + row.getMch_id() + ")";
                            }
                            opt.put("name", displayName);
                            opt.put("mch_id", row.getMch_id() != null ? row.getMch_id() : "");
                            double feeRate = (row.getFee_rate() != null) ? row.getFee_rate().doubleValue() : 0.006;
                            opt.put("fee_rate", feeRate);
                            list.add(opt);
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("获取门店微信商户配置列表异常 shopId={}: {}", shopId, e.getMessage());
            }
        }

        if (!seenKeys.contains("default")) {
            Map<String, Object> defOpt = new LinkedHashMap<>();
            defOpt.put("key", "default");
            defOpt.put("name", "门店主商户");
            defOpt.put("mch_id", "");
            defOpt.put("fee_rate", 0.006);
            list.add(defOpt);
        }
        return list;
    }

}
