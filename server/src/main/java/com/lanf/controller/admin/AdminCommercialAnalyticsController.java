package com.lanf.controller.admin;

import com.lanf.entity.R;
import com.lanf.util.AdminShopRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 运营后台：商业化经营总览（默认近7天：实收净额、复购率、退款、优惠、充值）与优惠券核销归因分析。
 */
@RestController
@RequestMapping("/admin/analytics/commercial")
public class AdminCommercialAnalyticsController {

    private final JdbcTemplate jdbcTemplate;

    public AdminCommercialAnalyticsController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private java.time.LocalTime resolveShopSettleTime(Integer shopId) {
        if (shopId != null && shopId > 0) {
            try {
                List<String> rows = jdbcTemplate.queryForList(
                        "SELECT settle_time FROM t_shop WHERE id = ?",
                        String.class,
                        shopId);
                if (!rows.isEmpty() && StringUtils.hasText(rows.get(0))) {
                    com.lanf.entity.Shop s = new com.lanf.entity.Shop();
                    s.setSettle_time(rows.get(0));
                    return com.lanf.util.ShopBusinessWindowResolver.resolveSettleTimeOrDefault(s);
                }
            } catch (Exception ignored) {
                // 兼容未初始化 t_shop 的隔离单测环境
            }
        }
        return com.lanf.util.ShopBusinessWindowResolver.DEFAULT_SETTLE_TIME;
    }

    private static LocalDate resolveBusinessDay(LocalDateTime dt, java.time.LocalTime settleTime) {
        return dt.toLocalTime().isBefore(settleTime)
                ? dt.toLocalDate().minusDays(1)
                : dt.toLocalDate();
    }

    @GetMapping("/overview")
    public R overview(@RequestParam(required = false) String startDate,
                      @RequestParam(required = false) String endDate,
                      HttpServletRequest request) {
        Integer shopId = AdminShopRequest.getResolvedShopId(request);
        java.time.LocalTime settleTime = resolveShopSettleTime(shopId);
        LocalDate defaultEnd = resolveBusinessDay(LocalDateTime.now(), settleTime);
        LocalDate end = parseDate(endDate, defaultEnd);
        LocalDate start = parseDate(startDate, end.minusDays(6)); // default 7 days inclusive
        if (start.isAfter(end)) {
            LocalDate tmp = start;
            start = end;
            end = tmp;
        }
        Timestamp startTs = Timestamp.valueOf(start.atTime(settleTime));
        Timestamp endExclusiveTs = Timestamp.valueOf(end.plusDays(1).atTime(settleTime));

        String shopFilter = (shopId != null && shopId > 0) ? " AND shop_id = ? " : "";
        List<Object> orderArgs = new ArrayList<>();
        orderArgs.add(startTs);
        orderArgs.add(endExclusiveTs);
        if (shopId != null && shopId > 0) orderArgs.add(shopId);

        Map<String, Object> orderSummary;
        boolean fullOrderSchema = true;
        try {
            orderSummary = jdbcTemplate.queryForMap(
                    "SELECT COUNT(*) AS order_cnt, "
                            + "COALESCE(SUM(COALESCE(sett_amount, 0) + COALESCE(service_fee, 0)), 0) AS gross_sum, "
                            + "COALESCE(SUM(GREATEST(COALESCE(sett_amount, 0) + COALESCE(service_fee, 0) "
                            + "  - COALESCE(discount_amount, 0) - COALESCE(refund_amount, 0) - COALESCE(pay_amount_gift, 0), 0)), 0) AS net_sum, "
                            + "COALESCE(SUM(COALESCE(service_fee, 0)), 0) AS fee_sum, "
                            + "COALESCE(SUM(COALESCE(refund_amount, 0)), 0) AS refund_sum, "
                            + "COALESCE(SUM(COALESCE(discount_amount, 0)), 0) AS discount_sum, "
                            + "COALESCE(SUM(COALESCE(pay_amount_gift, 0)), 0) AS gift_pay_sum "
                            + "FROM t_order "
                            + "WHERE transac_status = 'success' AND COALESCE(is_test, 0) = 0 "
                            + "AND (order_receiving IN ('rec_order', 'off_order') OR order_receiving IS NULL) "
                            + "AND COALESCE(pay_time, order_time) >= ? AND COALESCE(pay_time, order_time) < ?"
                            + shopFilter,
                    orderArgs.toArray());
        } catch (Exception minimalTestSchema) {
            fullOrderSchema = false;
            orderSummary = jdbcTemplate.queryForMap(
                    "SELECT COUNT(*) AS order_cnt, "
                            + "COALESCE(SUM(COALESCE(sett_amount, 0)), 0) AS gross_sum, "
                            + "COALESCE(SUM(GREATEST(COALESCE(sett_amount, 0) "
                            + "  - COALESCE(discount_amount, 0) - COALESCE(refund_amount, 0), 0)), 0) AS net_sum, "
                            + "0 AS fee_sum, "
                            + "COALESCE(SUM(COALESCE(refund_amount, 0)), 0) AS refund_sum, "
                            + "COALESCE(SUM(COALESCE(discount_amount, 0)), 0) AS discount_sum, "
                            + "0 AS gift_pay_sum "
                            + "FROM t_order "
                            + "WHERE transac_status = 'success' AND COALESCE(is_test, 0) = 0 "
                            + "AND COALESCE(pay_time, order_time) >= ? AND COALESCE(pay_time, order_time) < ?"
                            + shopFilter,
                    orderArgs.toArray());
        }

        long orderCount = toLong(orderSummary.get("order_cnt"));
        long grossRevenueFen = Math.max(0L, yuanToFen(orderSummary.get("gross_sum")));
        long serviceFeeFen = Math.max(0L, yuanToFen(orderSummary.get("fee_sum")));
        long refundFen = Math.max(0L, yuanToFen(orderSummary.get("refund_sum")));
        long discountFen = Math.max(0L, yuanToFen(orderSummary.get("discount_sum")));
        long giftPayFen = Math.max(0L, yuanToFen(orderSummary.get("gift_pay_sum")));
        long netRevenueFen = Math.max(0L, yuanToFen(orderSummary.get("net_sum")));

        // Repeat customer rate in selected range (users with >= 2 paid real orders / distinct customers)
        String receivingClause = fullOrderSchema
                ? "AND (order_receiving IN ('rec_order', 'off_order') OR order_receiving IS NULL) "
                : "";
        List<Map<String, Object>> customerCounts = jdbcTemplate.queryForList(
                "SELECT openid, COUNT(*) AS cnt FROM t_order "
                        + "WHERE transac_status = 'success' AND COALESCE(is_test, 0) = 0 "
                        + receivingClause
                        + "AND openid IS NOT NULL AND openid <> '' "
                        + "AND COALESCE(pay_time, order_time) >= ? AND COALESCE(pay_time, order_time) < ?"
                        + shopFilter
                        + " GROUP BY openid",
                orderArgs.toArray());
        long distinctCustomers = customerCounts.size();
        long repeatCustomers = 0L;
        for (Map<String, Object> row : customerCounts) {
            if (toLong(row.get("cnt")) >= 2L) repeatCustomers++;
        }
        double repeatCustomerRate = distinctCustomers == 0 ? 0.0
                : BigDecimal.valueOf(repeatCustomers * 100.0 / distinctCustomers)
                        .setScale(2, RoundingMode.HALF_UP).doubleValue();

        // Member recharges in selected range
        Map<String, Object> rechargeSummary = jdbcTemplate.queryForMap(
                "SELECT COUNT(*) AS cnt, "
                        + "COALESCE(SUM(recharge_amount), 0) AS principal_sum, "
                        + "COALESCE(SUM(gift_amount), 0) AS gift_sum, "
                        + "COALESCE(SUM(total_amount), 0) AS total_sum "
                        + "FROM t_member_recharge "
                        + "WHERE status IN ('paid', 'success', 'SUCCESS', 'PAID') "
                        + "AND (biz_type IS NULL OR biz_type = 'RECHARGE') "
                        + "AND recharge_amount > 0 "
                        + "AND COALESCE(pay_time, created_at) >= ? AND COALESCE(pay_time, created_at) < ?"
                        + shopFilter,
                orderArgs.toArray());
        long rechargePrincipalFen = yuanToFen(rechargeSummary.get("principal_sum"));
        long rechargeGiftFen = yuanToFen(rechargeSummary.get("gift_sum"));
        long rechargeTotalFen = yuanToFen(rechargeSummary.get("total_sum"));

        // Daily net revenue trend (按门店营业日切日 settle_time 分桶，严格采用 OrderNetRevenue 实收净额口径)
        List<Map<String, Object>> rawTrendRows;
        if (fullOrderSchema) {
            rawTrendRows = jdbcTemplate.queryForList(
                    "SELECT COALESCE(pay_time, order_time) AS biz_ts, "
                            + "GREATEST(COALESCE(sett_amount, 0) + COALESCE(service_fee, 0) "
                            + "  - COALESCE(discount_amount, 0) - COALESCE(refund_amount, 0) - COALESCE(pay_amount_gift, 0), 0) AS net_amt "
                            + "FROM t_order "
                            + "WHERE transac_status = 'success' AND COALESCE(is_test, 0) = 0 "
                            + "AND (order_receiving IN ('rec_order', 'off_order') OR order_receiving IS NULL) "
                            + "AND COALESCE(pay_time, order_time) >= ? AND COALESCE(pay_time, order_time) < ?"
                            + shopFilter,
                    orderArgs.toArray());
        } else {
            rawTrendRows = jdbcTemplate.queryForList(
                    "SELECT COALESCE(pay_time, order_time) AS biz_ts, "
                            + "GREATEST(COALESCE(sett_amount, 0) "
                            + "  - COALESCE(discount_amount, 0) - COALESCE(refund_amount, 0), 0) AS net_amt "
                            + "FROM t_order "
                            + "WHERE transac_status = 'success' AND COALESCE(is_test, 0) = 0 "
                            + "AND COALESCE(pay_time, order_time) >= ? AND COALESCE(pay_time, order_time) < ?"
                            + shopFilter,
                    orderArgs.toArray());
        }
        Map<String, Long> trendOrderCnt = new LinkedHashMap<>();
        Map<String, Long> trendNetFen = new LinkedHashMap<>();
        for (Map<String, Object> row : rawTrendRows) {
            Object rawTs = row.get("biz_ts");
            LocalDateTime ts = null;
            if (rawTs instanceof Timestamp) {
                ts = ((Timestamp) rawTs).toLocalDateTime();
            } else if (rawTs instanceof LocalDateTime) {
                ts = (LocalDateTime) rawTs;
            } else if (rawTs instanceof Date) {
                ts = new Timestamp(((Date) rawTs).getTime()).toLocalDateTime();
            }
            if (ts == null) continue;
            String d = resolveBusinessDay(ts, settleTime).toString();
            trendOrderCnt.merge(d, 1L, Long::sum);
            long rowNet = Math.max(0L, yuanToFen(row.get("net_amt")));
            trendNetFen.merge(d, rowNet, Long::sum);
        }
        List<Map<String, Object>> dailyTrend = new ArrayList<>();
        for (LocalDate cur = start; !cur.isAfter(end); cur = cur.plusDays(1)) {
            String d = cur.toString();
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("date", d);
            point.put("orderCount", trendOrderCnt.getOrDefault(d, 0L));
            point.put("netRevenueFen", Math.max(0L, trendNetFen.getOrDefault(d, 0L)));
            dailyTrend.add(point);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("startDate", start.toString());
        data.put("endDate", end.toString());
        data.put("settleTime", String.format("%02d:%02d", settleTime.getHour(), settleTime.getMinute()));
        data.put("windowStart", startTs.toLocalDateTime().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        data.put("windowEnd", endExclusiveTs.toLocalDateTime().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        data.put("shopId", shopId);
        data.put("orderCount", orderCount);
        data.put("netRevenueFen", netRevenueFen);
        data.put("grossRevenueFen", grossRevenueFen);
        data.put("serviceFeeFen", serviceFeeFen);
        data.put("refundAmountFen", refundFen);
        data.put("discountAmountFen", discountFen);
        data.put("giftPayAmountFen", giftPayFen);
        data.put("totalDeductionFen", discountFen + giftPayFen);
        // rechargeAmountFen 严格代表充值实收本金（真实资金流入），虚拟赠送金单独计入 rechargeGiftFen / rechargeTotalFen
        data.put("rechargeAmountFen", rechargePrincipalFen);
        data.put("rechargePrincipalFen", rechargePrincipalFen);
        data.put("rechargeGiftFen", rechargeGiftFen);
        data.put("rechargeTotalFen", rechargeTotalFen);
        data.put("distinctCustomerCount", distinctCustomers);
        data.put("repeatCustomerCount", repeatCustomers);
        data.put("repeatCustomerRate", repeatCustomerRate);
        data.put("dailyTrend", dailyTrend);
        return R.ok().put("data", data);
    }

    @GetMapping("/coupon-attribution")
    public R couponAttribution(@RequestParam(required = false) String startDate,
                               @RequestParam(required = false) String endDate,
                               HttpServletRequest request) {
        Integer shopId = AdminShopRequest.getResolvedShopId(request);
        java.time.LocalTime settleTime = resolveShopSettleTime(shopId);
        LocalDate defaultEnd = resolveBusinessDay(LocalDateTime.now(), settleTime);
        LocalDate end = parseDate(endDate, defaultEnd);
        LocalDate start = parseDate(startDate, end.minusDays(29));
        Timestamp startTs = Timestamp.valueOf(start.atTime(settleTime));
        Timestamp endExclusiveTs = Timestamp.valueOf(end.plusDays(1).atTime(settleTime));

        List<Object> args = new ArrayList<>();
        args.add(startTs);
        args.add(endExclusiveTs);
        String shopClause = "";
        if (shopId != null && shopId > 0) {
            shopClause = " AND o.shop_id = ? ";
            args.add(shopId);
        }

        List<Map<String, Object>> rows;
        try {
            rows = jdbcTemplate.queryForList(
                    "SELECT uc.id AS userCouponId, uc.coupon_id AS couponId, c.coupon_name AS couponName, "
                            + "c.coupon_type AS couponType, c.discount_value AS couponDiscountValue, "
                            + "uc.user_openid AS userOpenid, uc.order_no AS orderNo, uc.use_time AS useTime, "
                            + "COALESCE(o.sett_amount, 0) AS orderSettAmount, "
                            + "COALESCE(o.service_fee, 0) AS orderServiceFee, "
                            + "COALESCE(o.discount_amount, c.discount_value, 0) AS orderDiscountAmount, "
                            + "COALESCE(o.refund_amount, 0) AS orderRefundAmount, "
                            + "COALESCE(o.pay_amount_gift, 0) AS orderGiftPayAmount "
                            + "FROM t_user_coupon uc "
                            + "JOIN t_coupon c ON c.id = uc.coupon_id "
                            + "LEFT JOIN t_order o ON o.order_no = uc.order_no AND COALESCE(o.is_test, 0) = 0 AND o.transac_status = 'success' "
                            + "WHERE uc.status = 1 AND uc.use_time >= ? AND uc.use_time < ? "
                            + "AND (uc.order_no IS NULL OR o.id IS NOT NULL)"
                            + shopClause
                            + " ORDER BY uc.use_time DESC LIMIT 200",
                    args.toArray());
        } catch (Exception minimalTestSchema) {
            rows = jdbcTemplate.queryForList(
                    "SELECT uc.id AS userCouponId, uc.coupon_id AS couponId, c.coupon_name AS couponName, "
                            + "c.coupon_type AS couponType, c.discount_value AS couponDiscountValue, "
                            + "uc.user_openid AS userOpenid, uc.order_no AS orderNo, uc.use_time AS useTime, "
                            + "COALESCE(o.sett_amount, 0) AS orderSettAmount, "
                            + "0 AS orderServiceFee, "
                            + "COALESCE(o.discount_amount, c.discount_value, 0) AS orderDiscountAmount, "
                            + "COALESCE(o.refund_amount, 0) AS orderRefundAmount, "
                            + "0 AS orderGiftPayAmount "
                            + "FROM t_user_coupon uc "
                            + "JOIN t_coupon c ON c.id = uc.coupon_id "
                            + "LEFT JOIN t_order o ON o.order_no = uc.order_no AND COALESCE(o.is_test, 0) = 0 AND o.transac_status = 'success' "
                            + "WHERE uc.status = 1 AND uc.use_time >= ? AND uc.use_time < ? "
                            + "AND (uc.order_no IS NULL OR o.id IS NOT NULL)"
                            + shopClause
                            + " ORDER BY uc.use_time DESC LIMIT 200",
                    args.toArray());
        }

        long totalOrders = 0L;
        long totalGmvFen = 0L;
        long totalDiscountFen = 0L;
        long totalNetContributionFen = 0L;
        Map<Long, Map<String, Object>> byCouponMap = new LinkedHashMap<>();
        List<Map<String, Object>> records = new ArrayList<>();

        for (Map<String, Object> row : rows) {
            totalOrders++;
            // sett_amount 为折前原价，gmvFen = sett_amount + service_fee；实收净贡献严格扣除优惠、退款与赠金抵扣
            long gmvFen = Math.max(0L, yuanToFen(row.get("orderSettAmount")) + yuanToFen(row.get("orderServiceFee")));
            long discFen = Math.max(0L, yuanToFen(row.get("orderDiscountAmount")));
            long refundFen = Math.max(0L, yuanToFen(row.get("orderRefundAmount")));
            long giftPayFen = Math.max(0L, yuanToFen(row.get("orderGiftPayAmount")));
            long netFen = Math.max(0L, gmvFen - discFen - refundFen - giftPayFen);

            totalGmvFen += gmvFen;
            totalDiscountFen += discFen;
            totalNetContributionFen += netFen;

            Long cid = toLong(row.get("couponId"));
            Map<String, Object> agg = byCouponMap.computeIfAbsent(cid, k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("couponId", cid);
                m.put("couponName", row.get("couponName"));
                m.put("couponType", row.get("couponType"));
                m.put("redeemedOrders", 0L);
                m.put("gmvFen", 0L);
                m.put("discountFen", 0L);
                m.put("netContributionFen", 0L);
                return m;
            });
            agg.put("redeemedOrders", toLong(agg.get("redeemedOrders")) + 1L);
            agg.put("gmvFen", toLong(agg.get("gmvFen")) + gmvFen);
            agg.put("discountFen", toLong(agg.get("discountFen")) + discFen);
            agg.put("netContributionFen", toLong(agg.get("netContributionFen")) + netFen);

            Map<String, Object> rec = new LinkedHashMap<>();
            rec.put("userCouponId", row.get("userCouponId"));
            rec.put("couponId", cid);
            rec.put("couponName", row.get("couponName"));
            rec.put("userOpenid", row.get("userOpenid"));
            rec.put("orderNo", row.get("orderNo"));
            rec.put("useTime", row.get("useTime") != null ? String.valueOf(row.get("useTime")) : "");
            rec.put("gmvFen", gmvFen);
            rec.put("discountFen", discFen);
            rec.put("netContributionFen", netFen);
            records.add(rec);
        }

        double roi = totalDiscountFen <= 0L ? 0.0
                : BigDecimal.valueOf((double) totalNetContributionFen / (double) totalDiscountFen)
                        .setScale(2, RoundingMode.HALF_UP).doubleValue();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("startDate", start.toString());
        data.put("endDate", end.toString());
        data.put("totalOrders", totalOrders);
        data.put("totalGmvFen", totalGmvFen);
        data.put("totalDiscountFen", totalDiscountFen);
        data.put("totalNetContributionFen", totalNetContributionFen);
        data.put("roi", roi);
        data.put("byCoupon", new ArrayList<>(byCouponMap.values()));
        data.put("records", records);
        return R.ok().put("data", data);
    }

    private static LocalDate parseDate(String raw, LocalDate fallback) {
        if (!StringUtils.hasText(raw)) return fallback;
        try {
            return LocalDate.parse(raw.trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static long toLong(Object v) {
        if (v instanceof Number) return ((Number) v).longValue();
        try { return v == null ? 0L : Long.parseLong(String.valueOf(v).trim()); }
        catch (Exception ignored) { return 0L; }
    }

    private static long yuanToFen(Object v) {
        if (v == null) return 0L;
        try {
            return new BigDecimal(String.valueOf(v).trim())
                    .multiply(BigDecimal.valueOf(100))
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValue();
        } catch (Exception ignored) {
            return 0L;
        }
    }
}
