package com.lanf.controller.cashier;

import com.lanf.common.ApiException;
import com.lanf.controller.admin.AdminReportController;
import com.lanf.entity.R;
import com.lanf.entity.Shop;
import com.lanf.report.service.ReportOrderAggregate;
import com.lanf.service.IDailyCloseService;
import com.lanf.service.IShopService;
import com.lanf.util.AdminShopRequest;
import com.lanf.util.ShopBusinessWindowResolver;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/cashier/report")
@org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass("com.lanf.controller.cashier.CashierAuthController")
@ConditionalOnProperty(prefix = "opendine.v2.cashier-compatibility", name = "enabled", havingValue = "true")
public class CashierV2ReportCompatibilityController {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter REPORT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_BUSINESS_DAYS = 92;

    private final AdminReportController reports;
    private final IShopService shops;
    private final IDailyCloseService dailyClose;
    private final ReportOrderAggregate reportOrders;

    public CashierV2ReportCompatibilityController(AdminReportController reports, IShopService shops,
            IDailyCloseService dailyClose, ReportOrderAggregate reportOrders) {
        this.reports = reports;
        this.shops = shops;
        this.dailyClose = dailyClose;
        this.reportOrders = reportOrders;
    }

    @GetMapping("/daily-dashboard")
    public R dailyDashboard(HttpServletRequest request) {
        return reports.scopedOperationalDashboard(request);
    }

    @GetMapping("/overview")
    public R overview(HttpServletRequest request, @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate,
            @RequestParam(defaultValue = "true") boolean includeStoredBalance) {
        Integer shopId = AdminShopRequest.getExplicitResolvedShopId(request);
        if (shopId == null) {
            return R.error(4001, "请选择门店并提交一致的门店参数");
        }
        Shop shop = shops.getById(shopId);
        if (shop == null) {
            return R.error(400, "门店不存在或无权访问");
        }

        LocalDateTime now = LocalDateTime.now(BUSINESS_ZONE);
        LocalDate start;
        LocalDate end;
        try {
            start = startDate != null ? LocalDate.parse(startDate)
                    : endDate != null ? LocalDate.parse(endDate)
                    : ShopBusinessWindowResolver.completedSettlementDay(shop, now);
            end = endDate != null ? LocalDate.parse(endDate) : start;
        } catch (DateTimeParseException invalidDate) {
            return R.error(400, "营业日格式应为 yyyy-MM-dd");
        }
        long elapsedDays = ChronoUnit.DAYS.between(start, end);
        if (elapsedDays < 0 || elapsedDays >= MAX_BUSINESS_DAYS) {
            return R.error(400, "请选择最多 92 天的连续营业日");
        }

        Date[] window = ShopBusinessWindowResolver.settlementWindowRange(shop, start, end);
        Map<String, Object> close = start.equals(end)
                ? dailyClose.generateZReport(shopId, start.toString()) : Collections.emptyMap();
        boolean settled = Boolean.TRUE.equals(close.get("is_closed"));
        String windowStart = formatTime(settled && close.get("window_start") instanceof Date
                ? (Date) close.get("window_start") : window[0]);
        String windowEnd = formatTime(settled && close.get("window_end") instanceof Date
                ? (Date) close.get("window_end") : window[1]);

        Sales sales;
        if (start.equals(end)) {
            Map<?, ?> summary = section(close, "sales_summary");
            sales = new Sales(yuanRequired(summary.get("net_sales_fen")), yuanRequired(summary.get("gross_sales_fen")),
                    yuanRequired(summary.get("discount_amount_fen")), yuanRequired(summary.get("refund_amount_fen")),
                    requiredLong(summary.get("order_count")));
        } else {
            List<String> row = reportOrders.rowForShop(shopId, start + "~" + end, windowStart, windowEnd);
            BigDecimal net = new BigDecimal(row.get(3));
            BigDecimal discount = new BigDecimal(row.get(4));
            BigDecimal refund = new BigDecimal(row.get(6));
            sales = new Sales(net, net.add(discount).add(refund), discount, refund, Long.parseLong(row.get(1)));
        }

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("shopId", shopId);
        metadata.put("shopName", shop.getName());
        metadata.put("businessDay", start.toString());
        metadata.put("endBusinessDay", end.toString());
        metadata.put("windowStart", windowStart);
        metadata.put("windowEnd", windowEnd);
        metadata.put("windowEndExclusive", true);
        metadata.put("generatedAt", REPORT_TIME.format(now));
        metadata.put("isSettled", start.equals(end) ? settled : null);
        metadata.put("reportType", "BUSINESS_OVERVIEW");
        metadata.put("snapshotNo", settled ? close.get("snapshot_no") : null);
        metadata.put("operatorName", settled ? close.get("operator_name") : null);
        metadata.put("salesSource", start.equals(end) ? (settled ? "SEALED_DAILY_CLOSE" : "LIVE_DAILY_CLOSE")
                : "PAID_ORDER_AGGREGATE");

        Map<?, ?> bridge = section(close, "financial_bridge");
        Long walletPrincipal = exactLong(bridge.get("wallet_principal_tender_fen"));
        Long walletGift = exactLong(bridge.get("wallet_gift_tender_fen"));
        Long collections = exactLong(close.get("total_collections_fen"));
        if (!includeStoredBalance && collections != null) {
            collections = walletPrincipal == null || walletGift == null
                    ? null : Math.subtractExact(Math.subtractExact(collections, walletPrincipal), walletGift);
        }
        Map<String, Object> revenue = new LinkedHashMap<>();
        revenue.put("revenue", sales.net);
        revenue.put("grossTotal", sales.gross);
        revenue.put("discountTotal", sales.discount);
        revenue.put("discountRate", sales.gross.signum() == 0 ? null
                : sales.discount.movePointRight(2).divide(sales.gross, 2, RoundingMode.HALF_UP) + "%");
        revenue.put("orderCount", sales.orderCount);
        revenue.put("storedConsume", yuan(walletPrincipal));
        revenue.put("receivableAmount", yuan(exactLong(bridge.get("eligible_receivable_sales_fen"))));

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("avgOrderAmount", sales.orderCount == 0 ? null
                : sales.net.divide(BigDecimal.valueOf(sales.orderCount), 2, RoundingMode.HALF_UP));
        kpis.put("refundAmount", sales.refund);
        Map<String, Object> reconciliation = new LinkedHashMap<>();
        reconciliation.put("totalCollections", yuan(collections));
        reconciliation.put("includeStoredBalance", includeStoredBalance);
        reconciliation.put("status", collections == null ? "UNAVAILABLE" : settled ? "RECORDED" : "OBSERVED");

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("metadata", metadata);
        data.put("revenue", revenue);
        data.put("operationalKpis", kpis);
        data.put("reconciliation", reconciliation);
        List<String> unavailable = new ArrayList<>(Arrays.asList("unsettled", "discounts", "dishSales", "member",
                "reconciliation.channelGroups", "printableText"));
        if (!start.equals(end)) {
            unavailable.add("recordedCloseTotals");
        }
        data.put("unavailable", unavailable);
        data.put("printableText", null);
        return R.ok().put("data", data).put("overview", data);
    }

    private static String formatTime(Date date) {
        return REPORT_TIME.format(date.toInstant().atZone(BUSINESS_ZONE));
    }

    private static Map<?, ?> section(Map<String, Object> report, String key) {
        Object value = report.get(key);
        return value instanceof Map ? (Map<?, ?>) value : Collections.emptyMap();
    }

    private static Long exactLong(Object value) {
        if (!(value instanceof Number)) return null;
        try {
            return new BigDecimal(value.toString()).longValueExact();
        } catch (ArithmeticException | NumberFormatException invalidNumber) {
            return null;
        }
    }

    private static long requiredLong(Object value) {
        Long exact = exactLong(value);
        if (exact == null) {
            throw new ApiException(503, "SHOP_REPORT_UNAVAILABLE", "门店营业概况暂不可用");
        }
        return exact;
    }

    private static BigDecimal yuanRequired(Object value) {
        return BigDecimal.valueOf(requiredLong(value), 2);
    }

    private static BigDecimal yuan(Long fen) {
        return fen == null ? null : BigDecimal.valueOf(fen, 2);
    }

    private static final class Sales {
        private final BigDecimal net;
        private final BigDecimal gross;
        private final BigDecimal discount;
        private final BigDecimal refund;
        private final long orderCount;

        private Sales(BigDecimal net, BigDecimal gross, BigDecimal discount, BigDecimal refund, long orderCount) {
            this.net = net;
            this.gross = gross;
            this.discount = discount;
            this.refund = refund;
            this.orderCount = orderCount;
        }
    }
}
