package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.lanf.integration.amap.AmapAiQueryClient;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.service.IDailyCloseService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;

/**
 * WI-153: AI 经营助手受控只读经营数据查询引擎。
 * 所有查询严格限定在当前授权 TenantContext 的 legacyShopId / tenantId 边界内，绝不执行任何写入。
 */
@Service("merchantReadQueryService")
public class MerchantReadQueryService {
    private final JdbcTemplate jdbc;

    @Autowired(required = false)
    private IDailyCloseService dailyCloseService;

    @Autowired(required = false)
    private AmapAiQueryClient amapAiQueryClient;

    @Autowired(required = false)
    private com.lanf.service.StockPrepForecastService stockPrepForecastService;

    @Autowired(required = false)
    private com.lanf.service.IAdminShopAccessService adminShopAccessService;

    @Autowired(required = false)
    private AgentSkillRegistry agentSkillRegistry;

    public MerchantReadQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 单门店硬隔离守卫：每次只读查询必须绑定唯一授权门店，严禁跨门店读取。
     */
    private void verifySingleStoreAccess(TenantContext ctx) {
        CapabilityRegistry.requireScope(ctx);
        Integer shopId = ctx.getLegacyShopId();
        if (shopId != null && shopId > 0 && adminShopAccessService != null && ctx.getAdminId() != null) {
            boolean isSuper = adminShopAccessService.isSuperAdmin(ctx.getAdminId());
            if (!isSuper) {
                Set<Integer> allowed = adminShopAccessService.listAccessibleShopIds(ctx.getAdminId());
                if (allowed == null || !allowed.contains(shopId)) {
                    throw new org.springframework.web.server.ResponseStatusException(
                            org.springframework.http.HttpStatus.FORBIDDEN, "禁止跨门店读取未授权门店数据");
                }
            }
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.lanf.ai.service.IDishFoodProfileService dishFoodProfileService;

    @SuppressWarnings("unchecked")
    public Map<String, Object> executeRead(TenantContext ctx, String actionId, JsonNode args) {
        verifySingleStoreAccess(ctx);
        Map<String, Object> res;
        switch (actionId) {
            case "store.profile.read":
                res = readStoreProfile(ctx);
                break;
            case "report.overview.read":
                res = readReportOverview(ctx, args);
                break;
            case "daily.close.read":
                res = readDailyClose(ctx, args);
                break;
            case "dish.catalog.search":
                res = searchDishCatalog(ctx, args);
                break;
            case "dish.aiProfile.read":
                res = readDishAiProfiles(ctx, args);
                break;
            case "inventory.stock.read":
                res = readInventoryStock(ctx, args);
                break;
            case "report.topDishes.read":
                res = readTopDishes(ctx, args);
                break;
            case "order.recent.read":
                res = readRecentOrders(ctx, args);
                break;
            case "weather.forecast.read":
                res = readWeatherForecast(ctx, args);
                break;
            case "map.poi.search":
                res = searchMapPoi(ctx, args);
                break;
            case "prep.forecast.read":
                res = readPrepForecast(ctx, args);
                break;
            case "member.summary.read":
                res = readMemberSummary(ctx, args);
                break;
            case "table.live.read":
                res = readTableLive(ctx, args);
                break;
            case "skill.load.read":
                res = readAgentSkill(args);
                break;
            default:
                Map<String, Object> fallback = new LinkedHashMap<>();
                fallback.put("summary", "未找到对应的只读查询实现：" + actionId);
                return fallback;
        }
        if (res != null && res.get("data") instanceof Map) {
            Map<String, Object> copyData = new LinkedHashMap<>((Map<String, Object>) res.get("data"));
            Map<String, Object> scope = new LinkedHashMap<>();
            scope.put("saasStoreId", ctx.getSaasStoreId());
            scope.put("legacyShopId", ctx.getLegacyShopId());
            scope.put("singleStoreStrict", true);
            copyData.put("_storeScope", scope);
            res.put("data", copyData);
        }
        return res;
    }

    private Map<String, Object> readAgentSkill(JsonNode args) {
        if (agentSkillRegistry == null || agentSkillRegistry.isEmpty()) {
            return wrap("当前未配置可用专家 Skill。", Collections.emptyMap());
        }
        String skillId = args != null && args.hasNonNull("skillId") ? args.path("skillId").asText("").trim() : "";
        String section = args != null && args.hasNonNull("section") ? args.path("section").asText("core").trim() : "core";
        Map<String, Object> loaded = agentSkillRegistry.loadSkillSection(skillId, section);
        if (loaded == null) {
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("availableSkills", agentSkillRegistry.listCatalog());
            return wrap("未找到指定 Skill：" + skillId + "，请从可用 Skill 目录中选择。", fallback);
        }
        String summary = "已按需加载专家 Skill「" + loaded.get("name") + "」（" + loaded.get("skillId")
                + " v" + loaded.get("version") + "，章节=" + loaded.get("section") + "），请严格结合门店真实数据运用其中方法论。";
        return wrap(summary, loaded);
    }

    private Map<String, Object> readWeatherForecast(TenantContext ctx, JsonNode args) {
        if (amapAiQueryClient == null) {
            return wrap("天气查询服务未初始化。", Collections.emptyMap());
        }
        String city = args != null && args.hasNonNull("city") ? args.path("city").asText("").trim() : "";
        String extensions = args != null && args.hasNonNull("extensions") ? args.path("extensions").asText("all").trim() : "all";
        ShopLocation shopLoc = resolveShopLocation(ctx);
        return amapAiQueryClient.queryWeather(
                city,
                extensions,
                shopLoc != null ? shopLoc.lng : null,
                shopLoc != null ? shopLoc.lat : null,
                shopLoc != null ? shopLoc.address : null,
                shopLoc != null ? shopLoc.name : null);
    }

    private Map<String, Object> searchMapPoi(TenantContext ctx, JsonNode args) {
        if (amapAiQueryClient == null) {
            return wrap("地图搜索服务未初始化。", Collections.emptyMap());
        }
        String keywords = args != null && args.hasNonNull("keywords") ? args.path("keywords").asText("").trim() : "";
        String city = args != null && args.hasNonNull("city") ? args.path("city").asText("").trim() : "";
        boolean aroundShop = args != null && args.path("aroundShop").asBoolean(false);
        int radius = args != null && args.has("radiusMeters") ? args.path("radiusMeters").asInt(2000) : 2000;
        ShopLocation shopLoc = resolveShopLocation(ctx);
        Double lng = shopLoc != null ? shopLoc.lng : null;
        Double lat = shopLoc != null ? shopLoc.lat : null;
        if ((aroundShop && (lng == null || lat == null)) || !StringUtils.hasText(city)) {
            AmapAiQueryClient.GeoInfo geo = shopLoc != null
                    ? amapAiQueryClient.resolveShopGeo(lng, lat, shopLoc.address)
                    : null;
            if (geo != null) {
                if (lng == null && geo.lng != null) lng = geo.lng;
                if (lat == null && geo.lat != null) lat = geo.lat;
                if (!StringUtils.hasText(city)) {
                    city = StringUtils.hasText(geo.city) ? geo.city : geo.adcode;
                }
            }
        }
        if (aroundShop && (lng == null || lat == null)) {
            aroundShop = false;
        }
        return amapAiQueryClient.searchPoi(keywords, city, lng, lat, aroundShop, radius);
    }

    private ShopLocation resolveShopLocation(TenantContext ctx) {
        Integer shopId = ctx != null ? ctx.getLegacyShopId() : null;
        if (shopId == null || shopId <= 0) {
            return null;
        }
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT name, address, longitude, latitude FROM t_shop WHERE id = ? LIMIT 1", shopId);
            if (!rows.isEmpty()) {
                Map<String, Object> row = rows.get(0);
                ShopLocation loc = new ShopLocation();
                loc.name = row.get("name") != null ? String.valueOf(row.get("name")).trim() : "";
                loc.address = row.get("address") != null ? String.valueOf(row.get("address")).trim() : "";
                loc.lng = parseCoord(row.get("longitude"));
                loc.lat = parseCoord(row.get("latitude"));
                return loc;
            }
        } catch (Exception ignored) {
            // 兼容精简测试库缺少 address/longitude/latitude 列的情况
        }
        return null;
    }

    private static Double parseCoord(Object raw) {
        if (raw == null) return null;
        try {
            double v = raw instanceof Number ? ((Number) raw).doubleValue() : Double.parseDouble(String.valueOf(raw).trim());
            return (Double.isFinite(v) && Math.abs(v) > 0.0001) ? v : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static final class ShopLocation {
        String name;
        String address;
        Double lng;
        Double lat;
    }

    private Map<String, Object> readStoreProfile(TenantContext ctx) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("saasStoreId", ctx.getSaasStoreId());
        data.put("legacyShopId", ctx.getLegacyShopId());
        data.put("sourceMode", ctx.getSourceMode());
        data.put("timezone", ctx.getTimezone());
        data.put("settleTime", ctx.getSettleTime());
        ShopLocation shopLoc = resolveShopLocation(ctx);
        String addrSuffix = "";
        if (shopLoc != null) {
            if (StringUtils.hasText(shopLoc.name)) {
                data.put("shopName", shopLoc.name);
            }
            if (StringUtils.hasText(shopLoc.address)) {
                data.put("address", shopLoc.address);
                addrSuffix = "，门店地址：" + shopLoc.address;
            }
            if (shopLoc.lng != null && shopLoc.lat != null) {
                data.put("longitude", shopLoc.lng);
                data.put("latitude", shopLoc.lat);
            }
        }
        String summary = String.format(Locale.ROOT,
                "当前授权门店 #%d%s（POS 门店ID: %s），数据模式：%s，时区：%s，日结切换时间：%s%s。",
                ctx.getSaasStoreId(),
                (shopLoc != null && StringUtils.hasText(shopLoc.name)) ? (" " + shopLoc.name) : "",
                ctx.getLegacyShopId() != null ? ctx.getLegacyShopId() : "未绑定",
                ctx.getSourceMode(), ctx.getTimezone(), ctx.getSettleTime(), addrSuffix);
        return wrap(summary, data);
    }

    private Map<String, Object> readReportOverview(TenantContext ctx, JsonNode args) {
        Integer shopId = ctx.getLegacyShopId();
        if (shopId == null || shopId <= 0) {
            return wrap("当前 SaaS 门店尚未绑定 POS 门店，暂无实时营业数据。", Collections.emptyMap());
        }
        ZoneId zone = resolveZone(ctx);
        LocalTime settleTime = resolveShopSettleTime(shopId, ctx);
        LocalDate today = resolveBusinessDay(LocalDateTime.now(zone), settleTime);
        LocalDate[] range = resolveDateRange(args, today);
        LocalDate startDate = range[0];
        LocalDate endDate = range[1];
        String fromDate = startDate.toString();
        String toDate = endDate.toString();

        Timestamp startTs = Timestamp.valueOf(startDate.atTime(settleTime));
        Timestamp endTs = Timestamp.valueOf(endDate.plusDays(1).atTime(settleTime));
        String settleLabel = String.format(Locale.ROOT, "%02d:%02d", settleTime.getHour(), settleTime.getMinute());

        Map<String, Object> row = queryOrderRevenueSummaryCompat(shopId, startTs, endTs);

        long orderCount = toLong(row.get("orderCount"));
        double gross = toDouble(row.get("grossTotal"));
        double discount = toDouble(row.get("discountTotal"));
        double refund = toDouble(row.get("refundTotal"));
        double giftPay = toDouble(row.get("giftPayTotal"));
        // 严格对齐 OrderNetRevenue / AdminReportController / AdminCommercialAnalyticsController 实收净额口径：
        // 实收净额 = GREATEST(sett_amount + service_fee - discount_amount - refund_amount - pay_amount_gift, 0)
        double netSales = Math.max(0.0, toDouble(row.get("netTotal")));
        double avgTicket = orderCount > 0 ? netSales / orderCount : 0.0;
        long spanDays = Math.max(1L, java.time.temporal.ChronoUnit.DAYS.between(startDate, endDate) + 1L);
        double dailyAvgSales = netSales / spanDays;

        Map<String, Object> channels = new LinkedHashMap<>();
        String channelNote = "";
        try {
            Map<String, Object> ch = jdbc.queryForMap(
                    "SELECT COALESCE(SUM(COALESCE(pay_amount_wechat, 0)), 0) AS wechat, "
                            + "COALESCE(SUM(COALESCE(pay_amount_alipay, 0)), 0) AS alipay, "
                            + "COALESCE(SUM(COALESCE(pay_amount_balance, 0)), 0) AS balance, "
                            + "COALESCE(SUM(COALESCE(pay_amount_cash, 0)), 0) AS cash, "
                            + "COALESCE(SUM(COALESCE(pay_amount_gift, 0)), 0) AS gift "
                            + "FROM t_order "
                            + "WHERE shop_id = ? AND transac_status = 'success' "
                            + "AND COALESCE(is_test, 0) = 0 "
                            + "AND (order_receiving IN ('rec_order', 'off_order') OR order_receiving IS NULL) "
                            + "AND COALESCE(pay_time, order_time) >= ? AND COALESCE(pay_time, order_time) < ?",
                    shopId, startTs, endTs);
            double wechat = toDouble(ch.get("wechat"));
            double alipay = toDouble(ch.get("alipay"));
            double balance = toDouble(ch.get("balance"));
            double cash = toDouble(ch.get("cash"));
            double gift = toDouble(ch.get("gift"));
            channels.put("wechatYuan", round2(wechat));
            channels.put("alipayYuan", round2(alipay));
            channels.put("balanceYuan", round2(balance));
            channels.put("cashYuan", round2(cash));
            channels.put("giftDeductionYuan", round2(gift));
            if (wechat + alipay + balance + cash + gift > 0.001) {
                List<String> parts = new ArrayList<>();
                if (wechat > 0) parts.add(String.format(Locale.ROOT, "微信 ¥%.2f", wechat));
                if (alipay > 0) parts.add(String.format(Locale.ROOT, "支付宝 ¥%.2f", alipay));
                if (balance > 0) parts.add(String.format(Locale.ROOT, "储值本金 ¥%.2f", balance));
                if (cash > 0) parts.add(String.format(Locale.ROOT, "现金 ¥%.2f", cash));
                if (gift > 0) parts.add(String.format(Locale.ROOT, "赠金抵扣(非实收) ¥%.2f", gift));
                if (!parts.isEmpty()) {
                    channelNote = "；渠道分布：" + String.join(" / ", parts);
                }
            }
        } catch (Exception ignored) {
            // 兼容精简测试库缺少分渠道实收列的情况
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("fromDate", fromDate);
        data.put("toDate", toDate);
        data.put("settleTime", settleLabel);
        data.put("spanDays", spanDays);
        data.put("orderCount", orderCount);
        data.put("netSalesYuan", round2(netSales));
        data.put("grossReferenceYuan", round2(gross));
        data.put("discountYuan", round2(discount));
        data.put("giftDeductionYuan", round2(giftPay));
        data.put("refundYuan", round2(refund));
        data.put("avgTicketYuan", round2(avgTicket));
        data.put("dailyAvgSalesYuan", round2(dailyAvgSales));
        if (!channels.isEmpty()) {
            data.put("channels", channels);
        }

        String periodLabel = fromDate.equals(toDate) ? fromDate : (fromDate + " ~ " + toDate);
        String dailyNote = spanDays > 1
                ? String.format(Locale.ROOT, "，日均实收 ¥%.2f（%d 天）", dailyAvgSales, spanDays)
                : "";
        String giftNote = giftPay > 0.001 ? String.format(Locale.ROOT, "，储值赠金抵扣 -¥%.2f", giftPay) : "";
        String summary = String.format(Locale.ROOT,
                "【营业概览 %s（营业日 %s 切日）】有效成交 %d 单，实收净额 ¥%.2f（已扣优惠 -¥%.2f%s、退款 -¥%.2f；折前原价备查 ¥%.2f）%s，实收客单价 ¥%.2f%s。",
                periodLabel, settleLabel, orderCount, netSales, discount, giftNote, refund, gross, dailyNote, avgTicket, channelNote);
        return wrap(summary, data);
    }

    private Map<String, Object> queryOrderRevenueSummaryCompat(Integer shopId, Timestamp startTs, Timestamp endTs) {
        try {
            return jdbc.queryForMap(
                    "SELECT COUNT(*) AS orderCount, "
                            + "COALESCE(SUM(COALESCE(sett_amount, 0) + COALESCE(service_fee, 0)), 0) AS grossTotal, "
                            + "COALESCE(SUM(GREATEST(COALESCE(sett_amount, 0) + COALESCE(service_fee, 0) "
                            + "  - COALESCE(discount_amount, 0) - COALESCE(refund_amount, 0) - COALESCE(pay_amount_gift, 0), 0)), 0) AS netTotal, "
                            + "COALESCE(SUM(COALESCE(discount_amount, 0)), 0) AS discountTotal, "
                            + "COALESCE(SUM(COALESCE(refund_amount, 0)), 0) AS refundTotal, "
                            + "COALESCE(SUM(COALESCE(pay_amount_gift, 0)), 0) AS giftPayTotal "
                            + "FROM t_order "
                            + "WHERE shop_id = ? AND transac_status = 'success' "
                            + "AND COALESCE(is_test, 0) = 0 "
                            + "AND (order_receiving IN ('rec_order', 'off_order') OR order_receiving IS NULL) "
                            + "AND COALESCE(pay_time, order_time) >= ? AND COALESCE(pay_time, order_time) < ?",
                    shopId, startTs, endTs);
        } catch (Exception minimalTestSchema) {
            return jdbc.queryForMap(
                    "SELECT COUNT(*) AS orderCount, "
                            + "COALESCE(SUM(COALESCE(sett_amount, 0)), 0) AS grossTotal, "
                            + "COALESCE(SUM(GREATEST(COALESCE(sett_amount, 0) "
                            + "  - COALESCE(discount_amount, 0) - COALESCE(refund_amount, 0), 0)), 0) AS netTotal, "
                            + "COALESCE(SUM(COALESCE(discount_amount, 0)), 0) AS discountTotal, "
                            + "COALESCE(SUM(COALESCE(refund_amount, 0)), 0) AS refundTotal, "
                            + "0 AS giftPayTotal "
                            + "FROM t_order "
                            + "WHERE shop_id = ? AND transac_status = 'success' "
                            + "AND COALESCE(is_test, 0) = 0 "
                            + "AND COALESCE(pay_time, order_time) >= ? AND COALESCE(pay_time, order_time) < ?",
                    shopId, startTs, endTs);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readDailyClose(TenantContext ctx, JsonNode args) {
        Integer shopId = ctx.getLegacyShopId();
        if (shopId == null || shopId <= 0 || dailyCloseService == null) {
            return wrap("当前门店未绑定 POS 或日结服务不可用，无法查询日结快照。", Collections.emptyMap());
        }
        String statDate = textArg(args, "statDate");
        Map<String, Object> daily = dailyCloseService.getDailyContext(shopId, ctx.getAdminId(),
                StringUtils.hasText(statDate) ? statDate : null, 30);
        Map<String, Object> summaryMap = daily.get("summary") instanceof Map
                ? (Map<String, Object>) daily.get("summary") : Collections.emptyMap();
        Map<String, Object> verification = daily.get("verification") instanceof Map
                ? (Map<String, Object>) daily.get("verification") : Collections.emptyMap();

        String bizDay = String.valueOf(daily.getOrDefault("stat_date", statDate != null ? statDate : "--"));
        String closeState = String.valueOf(daily.getOrDefault("close_state", "UNSETTLED"));
        double netSales = toDouble(summaryMap.getOrDefault("net_sales", summaryMap.get("total_amount")));
        long orderCount = toLong(summaryMap.get("order_count"));
        boolean allPassed = Boolean.TRUE.equals(verification.get("all_passed"));
        long diffFen = toLong(verification.get("channel_vs_net_sales_diff_fen"));
        long unlinkedFen = toLong(verification.get("unlinked_payment_net_fen"));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("statDate", bizDay);
        data.put("closeState", closeState);
        data.put("snapshotNo", daily.get("snapshot_no"));
        data.put("orderCount", orderCount);
        data.put("netSalesYuan", round2(netSales));
        data.put("allChecksPassed", allPassed);
        data.put("channelVsNetSalesDiffYuan", round2(diffFen / 100.0));
        data.put("unlinkedPaymentNetYuan", round2(unlinkedFen / 100.0));

        String verifyDesc = allPassed
                ? "5 项财务交叉核验全部通过（平账）"
                : String.format(Locale.ROOT, "存在财务交叉核验异常（渠道-订单差额 ¥%.2f，孤立流水 ¥%.2f）",
                        diffFen / 100.0, unlinkedFen / 100.0);
        String summary = String.format(Locale.ROOT,
                "【日结核查 %s】状态：%s，有效订单 %d 单，订单净销售额 ¥%.2f；%s。",
                bizDay, closeState, orderCount, netSales, verifyDesc);
        return wrap(summary, data);
    }

    private Map<String, Object> searchDishCatalog(TenantContext ctx, JsonNode args) {
        Integer shopId = ctx.getLegacyShopId();
        if (shopId == null || shopId <= 0) {
            return wrap("当前门店未绑定 POS 门店，无法检索菜品目录。", Collections.emptyMap());
        }
        String keyword = textArg(args, "keyword");
        int limit = args != null && args.path("limit").isInt()
                ? Math.max(1, Math.min(20, args.path("limit").asInt())) : 10;

        List<Map<String, Object>> rows;
        try {
            if (StringUtils.hasText(keyword)) {
                rows = jdbc.queryForList(
                        "SELECT d.id AS dishId, COALESCE(s.name_override, d.name) AS name, "
                                + "COALESCE(s.unitprice, d.unitprice, 0) AS unitPrice, "
                                + "COALESCE(s.stock, -1) AS stock, "
                                + "CASE WHEN COALESCE(s.sold_out, 0) = 1 THEN 0 ELSE COALESCE(s.onsale_override, d.onsale, 1) END AS onSale "
                                + "FROM t_dish d JOIN t_dish_shop s ON s.dish_id = d.id "
                                + "WHERE s.shop_id = ? AND (d.name LIKE ? OR COALESCE(s.name_override, '') LIKE ?) "
                                + "ORDER BY d.id ASC LIMIT ?",
                        shopId, "%" + keyword + "%", "%" + keyword + "%", limit);
            } else {
                rows = jdbc.queryForList(
                        "SELECT d.id AS dishId, COALESCE(s.name_override, d.name) AS name, "
                                + "COALESCE(s.unitprice, d.unitprice, 0) AS unitPrice, "
                                + "COALESCE(s.stock, -1) AS stock, "
                                + "CASE WHEN COALESCE(s.sold_out, 0) = 1 THEN 0 ELSE COALESCE(s.onsale_override, d.onsale, 1) END AS onSale "
                                + "FROM t_dish d JOIN t_dish_shop s ON s.dish_id = d.id "
                                + "WHERE s.shop_id = ? ORDER BY d.id ASC LIMIT ?",
                        shopId, limit);
            }
        } catch (Exception legacyTestSchema) {
            if (StringUtils.hasText(keyword)) {
                rows = jdbc.queryForList(
                        "SELECT d.id AS dishId, d.name, COALESCE(s.unitprice, d.unitprice, 0) AS unitPrice, "
                                + "COALESCE(s.stock, -1) AS stock, COALESCE(s.onsale, d.onsale, 1) AS onSale "
                                + "FROM t_dish d JOIN t_dish_shop s ON s.dish_id = d.id "
                                + "WHERE s.shop_id = ? AND d.name LIKE ? "
                                + "ORDER BY d.id ASC LIMIT ?",
                        shopId, "%" + keyword + "%", limit);
            } else {
                rows = jdbc.queryForList(
                        "SELECT d.id AS dishId, d.name, COALESCE(s.unitprice, d.unitprice, 0) AS unitPrice, "
                                + "COALESCE(s.stock, -1) AS stock, COALESCE(s.onsale, d.onsale, 1) AS onSale "
                                + "FROM t_dish d JOIN t_dish_shop s ON s.dish_id = d.id "
                                + "WHERE s.shop_id = ? ORDER BY d.id ASC LIMIT ?",
                        shopId, limit);
            }
        }

        List<Map<String, Object>> items = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        sb.append("检索到 ").append(rows.size()).append(" 个菜品");
        if (StringUtils.hasText(keyword)) sb.append("（关键字「").append(keyword).append("」）");
        sb.append("：");
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> r = rows.get(i);
            long dishId = toLong(r.get("dishId"));
            String name = String.valueOf(r.get("name"));
            double price = toDouble(r.get("unitPrice"));
            long priceFen = Math.round(price * 100.0);
            long stock = toLong(r.get("stock"));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("dishId", dishId);
            item.put("name", name);
            item.put("priceYuan", round2(price));
            item.put("priceFen", priceFen);
            item.put("stock", stock);
            item.put("onSale", toLong(r.get("onSale")) == 1);
            items.add(item);
            if (i < 6) {
                sb.append("\n· #").append(dishId).append(" ").append(name)
                        .append("：¥").append(String.format(Locale.ROOT, "%.2f", price))
                        .append("（").append(priceFen).append("分）");
                if (stock >= 0) sb.append("，库存 ").append(stock);
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("keyword", keyword);
        data.put("count", items.size());
        data.put("items", items);
        return wrap(sb.toString(), data);
    }

    private Map<String, Object> readInventoryStock(TenantContext ctx, JsonNode args) {
        Integer shopId = ctx.getLegacyShopId();
        if (shopId == null || shopId <= 0) {
            return wrap("当前门店未绑定 POS 门店，无法查询原料库存。", Collections.emptyMap());
        }
        String keyword = textArg(args, "keyword");
        boolean lowOnly = args != null && args.path("lowStockOnly").asBoolean(false);

        List<Map<String, Object>> materials = queryShopMaterialsCompat(shopId, keyword, lowOnly, 25);
        Map<Long, Double> latestPriceByMaterial = queryLatestStockInPrices(shopId);
        for (Map<String, Object> m : materials) {
            long mid = toLong(m.get("materialId"));
            Double unitPrice = latestPriceByMaterial.get(mid);
            if (unitPrice != null && unitPrice > 0) {
                m.put("unitPriceYuan", round2(unitPrice));
                m.put("stockValueYuan", round2(toDouble(m.get("stockQty")) * unitPrice));
            }
        }

        List<Map<String, Object>> suppliers = Collections.emptyList();
        List<Map<String, Object>> warehouses = Collections.emptyList();
        try {
            suppliers = jdbc.queryForList(
                    "SELECT id AS supplierId, name FROM t_inventory_supplier WHERE shop_id = ? ORDER BY id ASC LIMIT 10",
                    shopId);
            warehouses = jdbc.queryForList(
                    "SELECT id AS warehouseId, name FROM t_inventory_warehouse WHERE shop_id = ? ORDER BY id ASC LIMIT 10",
                    shopId);
        } catch (Exception ignored) {
        }

        StringBuilder sb = new StringBuilder();
        sb.append("【本门店原料库存】共查到 ").append(materials.size()).append(" 项原料");
        if (lowOnly) sb.append("（仅低库存预警）");
        for (int i = 0; i < Math.min(8, materials.size()); i++) {
            Map<String, Object> m = materials.get(i);
            sb.append("\n· #").append(m.get("materialId")).append(" ").append(m.get("name"))
                    .append("：库存 ").append(m.get("stockQty")).append(" ").append(m.getOrDefault("unit", ""))
                    .append("（预警线 ").append(m.get("minStockQty")).append("）");
            if (m.get("unitPriceYuan") != null) {
                sb.append("，近期进价 ¥").append(m.get("unitPriceYuan")).append("/").append(m.getOrDefault("unit", ""));
            }
        }
        sb.append("\n本门店可用供应商 ").append(suppliers.size()).append(" 家，仓库 ").append(warehouses.size()).append(" 个。");

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("materials", materials);
        data.put("suppliers", suppliers);
        data.put("warehouses", warehouses);
        return wrap(sb.toString(), data);
    }

    private List<Map<String, Object>> queryShopMaterialsCompat(Integer shopId, String keyword, boolean lowOnly, int limit) {
        try {
            StringBuilder sql = new StringBuilder(
                    "SELECT id AS materialId, name, unit, COALESCE(stock, 0) AS stockQty, "
                            + "COALESCE(alert_threshold, 0) AS minStockQty FROM t_material WHERE shop_id = ?");
            List<Object> params = new ArrayList<>();
            params.add(shopId);
            if (StringUtils.hasText(keyword)) {
                sql.append(" AND name LIKE ?");
                params.add("%" + keyword + "%");
            }
            if (lowOnly) {
                sql.append(" AND COALESCE(alert_threshold, 0) > 0 AND COALESCE(stock, 0) <= COALESCE(alert_threshold, 0)");
            }
            sql.append(" ORDER BY id ASC LIMIT ?");
            params.add(limit);
            return jdbc.queryForList(sql.toString(), params.toArray());
        } catch (Exception h2TestFallback) {
            StringBuilder sql = new StringBuilder(
                    "SELECT id AS materialId, name, unit, COALESCE(stock_qty, 0) AS stockQty, "
                            + "COALESCE(min_stock_qty, 0) AS minStockQty FROM t_material WHERE shop_id = ?");
            List<Object> params = new ArrayList<>();
            params.add(shopId);
            if (StringUtils.hasText(keyword)) {
                sql.append(" AND name LIKE ?");
                params.add("%" + keyword + "%");
            }
            if (lowOnly) {
                sql.append(" AND COALESCE(stock_qty, 0) <= COALESCE(min_stock_qty, 0)");
            }
            sql.append(" ORDER BY id ASC LIMIT ?");
            params.add(limit);
            return jdbc.queryForList(sql.toString(), params.toArray());
        }
    }

    private Map<Long, Double> queryLatestStockInPrices(Integer shopId) {
        Map<Long, Double> out = new LinkedHashMap<>();
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT material_id AS materialId, price, total_amount AS totalAmount, quantity "
                            + "FROM t_stock_in WHERE shop_id = ? ORDER BY id DESC LIMIT 200",
                    shopId);
            for (Map<String, Object> r : rows) {
                long mid = toLong(r.get("materialId"));
                if (mid <= 0 || out.containsKey(mid)) continue;
                double price = toDouble(r.get("price"));
                if (price <= 0) {
                    double qty = toDouble(r.get("quantity"));
                    double total = toDouble(r.get("totalAmount"));
                    if (qty > 0 && total > 0) price = total / qty;
                }
                if (price > 0) out.put(mid, price);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private Map<String, Object> readTopDishes(TenantContext ctx, JsonNode args) {
        Integer shopId = ctx.getLegacyShopId();
        if (shopId == null || shopId <= 0) {
            return wrap("当前门店未绑定 POS 门店，无法查询菜品销量排行。", Collections.emptyMap());
        }
        LocalTime settleTime = resolveShopSettleTime(shopId, ctx);
        LocalDate today = resolveBusinessDay(LocalDateTime.now(resolveZone(ctx)), settleTime);
        LocalDate[] range = resolveDateRange(args, today);
        String fromDate = range[0].toString();
        String toDate = range[1].toString();
        Timestamp startTs = Timestamp.valueOf(range[0].atTime(settleTime));
        Timestamp endTs = Timestamp.valueOf(range[1].plusDays(1).atTime(settleTime));

        int limit = args != null && args.path("limit").isInt()
                ? Math.max(1, Math.min(20, args.path("limit").asInt())) : 10;
        String sortBy = "quantity".equalsIgnoreCase(textArg(args, "sortBy")) ? "quantity" : "sales";
        String order = "asc".equalsIgnoreCase(textArg(args, "order")) ? "ASC" : "DESC";
        String orderExpr = "quantity".equals(sortBy) ? "netQty " + order + ", netSalesTotal DESC" : "netSalesTotal " + order + ", netQty DESC";

        List<Map<String, Object>> rows;
        try {
            rows = jdbc.queryForList(
                    "SELECT od.name AS dishName, "
                            + "COALESCE(SUM(GREATEST(COALESCE(od.quantity, 0) - COALESCE(od.refunded_quantity, 0), 0)), 0) AS netQty, "
                            + "COALESCE(SUM(CASE WHEN COALESCE(od.quantity, 0) > 0 "
                            + "  THEN COALESCE(od.total_price, 0) * GREATEST(COALESCE(od.quantity, 0) - COALESCE(od.refunded_quantity, 0), 0) / COALESCE(od.quantity, 1) "
                            + "  ELSE COALESCE(od.total_price, 0) END), 0) AS grossTotal, "
                            + "COALESCE(SUM((CASE WHEN COALESCE(od.quantity, 0) > 0 "
                            + "  THEN COALESCE(od.total_price, 0) * GREATEST(COALESCE(od.quantity, 0) - COALESCE(od.refunded_quantity, 0), 0) / COALESCE(od.quantity, 1) "
                            + "  ELSE COALESCE(od.total_price, 0) END) * "
                            + "  (CASE WHEN COALESCE(o.sett_amount, 0) > 0 "
                            + "    THEN LEAST(1.0, GREATEST(0.0, (COALESCE(o.sett_amount, 0) + COALESCE(o.service_fee, 0) "
                            + "      - COALESCE(o.discount_amount, 0) - COALESCE(o.refund_amount, 0) - COALESCE(o.pay_amount_gift, 0)) / o.sett_amount)) "
                            + "    ELSE 1.0 END)), 0) AS netSalesTotal "
                            + "FROM t_order_detail od "
                            + "INNER JOIN t_order o ON od.mId = o.id "
                            + "WHERE o.shop_id = ? AND o.transac_status = 'success' "
                            + "AND COALESCE(o.is_test, 0) = 0 "
                            + "AND (o.order_receiving IN ('rec_order', 'off_order') OR o.order_receiving IS NULL) "
                            + "AND COALESCE(o.pay_time, o.order_time) >= ? AND COALESCE(o.pay_time, o.order_time) < ? "
                            + "GROUP BY od.name "
                            + "HAVING netQty > 0 "
                            + "ORDER BY " + orderExpr + " LIMIT ?",
                    shopId, startTs, endTs, limit);
        } catch (Exception minimalTestSchema) {
            rows = jdbc.queryForList(
                    "SELECT od.name AS dishName, "
                            + "COALESCE(SUM(GREATEST(COALESCE(od.quantity, 0) - COALESCE(od.refunded_quantity, 0), 0)), 0) AS netQty, "
                            + "COALESCE(SUM(CASE WHEN COALESCE(od.quantity, 0) > 0 "
                            + "  THEN COALESCE(od.total_price, 0) * GREATEST(COALESCE(od.quantity, 0) - COALESCE(od.refunded_quantity, 0), 0) / COALESCE(od.quantity, 1) "
                            + "  ELSE COALESCE(od.total_price, 0) END), 0) AS grossTotal, "
                            + "COALESCE(SUM((CASE WHEN COALESCE(od.quantity, 0) > 0 "
                            + "  THEN COALESCE(od.total_price, 0) * GREATEST(COALESCE(od.quantity, 0) - COALESCE(od.refunded_quantity, 0), 0) / COALESCE(od.quantity, 1) "
                            + "  ELSE COALESCE(od.total_price, 0) END) * "
                            + "  (CASE WHEN COALESCE(o.sett_amount, 0) > 0 "
                            + "    THEN LEAST(1.0, GREATEST(0.0, (COALESCE(o.sett_amount, 0) "
                            + "      - COALESCE(o.discount_amount, 0) - COALESCE(o.refund_amount, 0)) / o.sett_amount)) "
                            + "    ELSE 1.0 END)), 0) AS netSalesTotal "
                            + "FROM t_order_detail od "
                            + "INNER JOIN t_order o ON od.mId = o.id "
                            + "WHERE o.shop_id = ? AND o.transac_status = 'success' "
                            + "AND COALESCE(o.is_test, 0) = 0 "
                            + "AND COALESCE(o.pay_time, o.order_time) >= ? AND COALESCE(o.pay_time, o.order_time) < ? "
                            + "GROUP BY od.name "
                            + "HAVING netQty > 0 "
                            + "ORDER BY " + orderExpr + " LIMIT ?",
                    shopId, startTs, endTs, limit);
        }

        String periodLabel = fromDate.equals(toDate) ? fromDate : (fromDate + " ~ " + toDate);
        String rankTitle = "ASC".equals(order) ? "低销量菜品" : "热销菜品 TOP " + rows.size();
        StringBuilder sb = new StringBuilder();
        if (rows.isEmpty()) {
            sb.append("【菜品排行 ").append(periodLabel).append("】该时段暂无有效菜品销售记录。");
        } else {
            sb.append("【").append(rankTitle).append(" · ").append(periodLabel).append("】");
            for (int i = 0; i < rows.size(); i++) {
                Map<String, Object> r = rows.get(i);
                sb.append("\n").append(i + 1).append(". ").append(r.get("dishName"))
                        .append("：净销量 ").append(toLong(r.get("netQty"))).append(" 份，菜品实收 ¥")
                        .append(String.format(Locale.ROOT, "%.2f", toDouble(r.get("netSalesTotal"))));
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("fromDate", fromDate);
        data.put("toDate", toDate);
        data.put("sortBy", sortBy);
        data.put("order", order);
        data.put("items", rows);
        return wrap(sb.toString(), data);
    }

    private Map<String, Object> readRecentOrders(TenantContext ctx, JsonNode args) {
        Integer shopId = ctx.getLegacyShopId();
        if (shopId == null || shopId <= 0) {
            return wrap("当前门店未绑定 POS 门店，无法查询订单明细。", Collections.emptyMap());
        }
        LocalTime settleTime = resolveShopSettleTime(shopId, ctx);
        LocalDate today = resolveBusinessDay(LocalDateTime.now(resolveZone(ctx)), settleTime);
        LocalDate[] range = resolveDateRange(args, today);
        String fromDate = range[0].toString();
        String toDate = range[1].toString();
        Timestamp startTs = Timestamp.valueOf(range[0].atTime(settleTime));
        Timestamp endTs = Timestamp.valueOf(range[1].plusDays(1).atTime(settleTime));

        boolean refundOnly = args != null && args.path("refundOnly").asBoolean(false);
        double minAmount = args != null && args.path("minAmountYuan").isNumber()
                ? Math.max(0.0, args.path("minAmountYuan").asDouble()) : 0.0;
        int limit = args != null && args.path("limit").isInt()
                ? Math.max(1, Math.min(20, args.path("limit").asInt())) : 10;

        List<Map<String, Object>> rows;
        try {
            StringBuilder sql = new StringBuilder(
                    "SELECT order_no AS orderNo, table_number AS tableNumber, "
                            + "COALESCE(sett_amount, 0) + COALESCE(service_fee, 0) AS grossAmount, "
                            + "GREATEST(COALESCE(sett_amount, 0) + COALESCE(service_fee, 0) "
                            + "  - COALESCE(discount_amount, 0) - COALESCE(refund_amount, 0) - COALESCE(pay_amount_gift, 0), 0) AS netAmount, "
                            + "COALESCE(discount_amount, 0) AS discountAmount, "
                            + "COALESCE(refund_amount, 0) AS refundAmount, "
                            + "COALESCE(pay_amount_gift, 0) AS giftPayAmount, "
                            + "COALESCE(pay_time, order_time) AS bizTime "
                            + "FROM t_order "
                            + "WHERE shop_id = ? AND transac_status = 'success' "
                            + "AND COALESCE(is_test, 0) = 0 "
                            + "AND (order_receiving IN ('rec_order', 'off_order') OR order_receiving IS NULL) "
                            + "AND COALESCE(pay_time, order_time) >= ? AND COALESCE(pay_time, order_time) < ?");
            List<Object> params = new ArrayList<>();
            params.add(shopId);
            params.add(startTs);
            params.add(endTs);
            if (refundOnly) {
                sql.append(" AND COALESCE(refund_amount, 0) > 0");
            }
            if (minAmount > 0.0) {
                sql.append(" AND GREATEST(COALESCE(sett_amount, 0) + COALESCE(service_fee, 0) "
                        + "- COALESCE(discount_amount, 0) - COALESCE(refund_amount, 0) - COALESCE(pay_amount_gift, 0), 0) >= ?");
                params.add(minAmount);
            }
            sql.append(" ORDER BY COALESCE(pay_time, order_time) DESC, id DESC LIMIT ?");
            params.add(limit);
            rows = jdbc.queryForList(sql.toString(), params.toArray());
        } catch (Exception minimalTestSchema) {
            StringBuilder sql = new StringBuilder(
                    "SELECT order_no AS orderNo, table_number AS tableNumber, "
                            + "COALESCE(sett_amount, 0) AS grossAmount, "
                            + "GREATEST(COALESCE(sett_amount, 0) - COALESCE(discount_amount, 0) - COALESCE(refund_amount, 0), 0) AS netAmount, "
                            + "COALESCE(discount_amount, 0) AS discountAmount, "
                            + "COALESCE(refund_amount, 0) AS refundAmount, "
                            + "0 AS giftPayAmount, "
                            + "COALESCE(pay_time, order_time) AS bizTime "
                            + "FROM t_order "
                            + "WHERE shop_id = ? AND transac_status = 'success' "
                            + "AND COALESCE(is_test, 0) = 0 "
                            + "AND COALESCE(pay_time, order_time) >= ? AND COALESCE(pay_time, order_time) < ?");
            List<Object> params = new ArrayList<>();
            params.add(shopId);
            params.add(startTs);
            params.add(endTs);
            if (refundOnly) {
                sql.append(" AND COALESCE(refund_amount, 0) > 0");
            }
            if (minAmount > 0.0) {
                sql.append(" AND GREATEST(COALESCE(sett_amount, 0) - COALESCE(discount_amount, 0) - COALESCE(refund_amount, 0), 0) >= ?");
                params.add(minAmount);
            }
            sql.append(" ORDER BY COALESCE(pay_time, order_time) DESC, id DESC LIMIT ?");
            params.add(limit);
            rows = jdbc.queryForList(sql.toString(), params.toArray());
        }

        String periodLabel = fromDate.equals(toDate) ? fromDate : (fromDate + " ~ " + toDate);
        String label = refundOnly ? "退款订单" : (minAmount > 0 ? String.format(Locale.ROOT, "大额订单(实收≥¥%.0f)", minAmount) : "近期订单");
        StringBuilder sb = new StringBuilder();
        if (rows.isEmpty()) {
            sb.append("【").append(label).append(" ").append(periodLabel).append("】未查询到符合条件的订单。");
        } else {
            sb.append("【").append(label).append(" ").append(periodLabel).append("】共 ").append(rows.size()).append(" 笔：");
            for (int i = 0; i < Math.min(8, rows.size()); i++) {
                Map<String, Object> r = rows.get(i);
                double net = Math.max(0.0, toDouble(r.get("netAmount")));
                double disc = toDouble(r.get("discountAmount"));
                double ref = toDouble(r.get("refundAmount"));
                String table = r.get("tableNumber") != null ? String.valueOf(r.get("tableNumber")) : "-";
                sb.append("\n· ").append(r.get("orderNo"))
                        .append("（桌号 ").append(table).append("）：实收净额 ¥").append(String.format(Locale.ROOT, "%.2f", net));
                if (disc > 0) sb.append("，优惠 ¥").append(String.format(Locale.ROOT, "%.2f", disc));
                if (ref > 0) sb.append("，已退 ¥").append(String.format(Locale.ROOT, "%.2f", ref));
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("fromDate", fromDate);
        data.put("toDate", toDate);
        data.put("refundOnly", refundOnly);
        data.put("count", rows.size());
        data.put("orders", rows);
        return wrap(sb.toString(), data);
    }

    private LocalTime resolveShopSettleTime(Integer shopId, TenantContext ctx) {
        if (shopId != null && shopId > 0) {
            try {
                List<String> rows = jdbc.queryForList("SELECT settle_time FROM t_shop WHERE id = ?", String.class, shopId);
                if (!rows.isEmpty() && StringUtils.hasText(rows.get(0))) {
                    com.lanf.entity.Shop s = new com.lanf.entity.Shop();
                    s.setSettle_time(rows.get(0));
                    return com.lanf.util.ShopBusinessWindowResolver.resolveSettleTimeOrDefault(s);
                }
            } catch (Exception ignored) {
                // 兼容未建 t_shop 表的隔离单测环境
            }
        }
        if (ctx != null && StringUtils.hasText(ctx.getSettleTime())) {
            com.lanf.entity.Shop s = new com.lanf.entity.Shop();
            s.setSettle_time(ctx.getSettleTime());
            return com.lanf.util.ShopBusinessWindowResolver.resolveSettleTimeOrDefault(s);
        }
        return com.lanf.util.ShopBusinessWindowResolver.DEFAULT_SETTLE_TIME;
    }

    private static LocalDate resolveBusinessDay(LocalDateTime dt, LocalTime settleTime) {
        return dt.toLocalTime().isBefore(settleTime)
                ? dt.toLocalDate().minusDays(1)
                : dt.toLocalDate();
    }

    private static ZoneId resolveZone(TenantContext ctx) {
        try {
            return ZoneId.of(StringUtils.hasText(ctx.getTimezone()) ? ctx.getTimezone() : "Asia/Shanghai");
        } catch (Exception ignored) {
            return ZoneId.of("Asia/Shanghai");
        }
    }

    private static LocalDate[] resolveDateRange(JsonNode args, LocalDate today) {
        String fromRaw = textArg(args, "fromDate");
        String toRaw = textArg(args, "toDate");
        LocalDate start = StringUtils.hasText(fromRaw) ? LocalDate.parse(fromRaw) : today;
        LocalDate end = StringUtils.hasText(toRaw) ? LocalDate.parse(toRaw) : start;
        if (end.isBefore(start)) {
            LocalDate tmp = start;
            start = end;
            end = tmp;
        }
        if (java.time.temporal.ChronoUnit.DAYS.between(start, end) > 366) {
            start = end.minusDays(365);
        }
        return new LocalDate[]{start, end};
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readPrepForecast(TenantContext ctx, JsonNode args) {
        Integer shopId = ctx.getLegacyShopId();
        if (shopId == null || shopId <= 0) {
            return wrap("当前门店未绑定 POS 门店，无法生成单门店备货与采购预算。", Collections.emptyMap());
        }
        int forecastDays = args != null && args.path("forecastDays").isInt()
                ? Math.max(1, Math.min(7, args.path("forecastDays").asInt())) : 1;
        int historyDays = args != null && args.path("historyDays").isInt()
                ? Math.max(7, Math.min(90, args.path("historyDays").asInt())) : 28;

        LocalTime settleTime = resolveShopSettleTime(shopId, ctx);
        LocalDate today = resolveBusinessDay(LocalDateTime.now(resolveZone(ctx)), settleTime);
        LocalDate histStart = today.minusDays(historyDays);
        Timestamp histStartTs = Timestamp.valueOf(histStart.atTime(settleTime));
        Timestamp todayStartTs = Timestamp.valueOf(today.atTime(settleTime));
        Timestamp last7StartTs = Timestamp.valueOf(today.minusDays(7).atTime(settleTime));

        // 1. 单门店近 7 天与近 N 天营业基准（严格 shop_id = ?，实收净额口径）
        Map<String, Object> last7Row = queryOrderRevenueSummaryCompat(shopId, last7StartTs, todayStartTs);
        double last7DailySales = toDouble(last7Row.get("netTotal")) / 7.0;
        double last7DailyOrders = toDouble(last7Row.get("orderCount")) / 7.0;

        // 上周同星期几单日实收（同店，实收净额口径）
        LocalDate sameDowLastWeek = today.minusDays(7);
        Map<String, Object> sameDowRow = queryOrderRevenueSummaryCompat(
                shopId,
                Timestamp.valueOf(sameDowLastWeek.atTime(settleTime)),
                Timestamp.valueOf(sameDowLastWeek.plusDays(1).atTime(settleTime)));
        double sameDowSales = toDouble(sameDowRow.get("netTotal"));
        long sameDowOrders = toLong(sameDowRow.get("orderCount"));

        double expectedDailySales = sameDowSales > 0 && last7DailySales > 0
                ? (sameDowSales * 0.6 + last7DailySales * 0.4)
                : Math.max(sameDowSales, last7DailySales);

        // 2. 单门店菜品备货量推算（优先调用 StockPrepForecastService，否则按历史销量精确折算）
        List<Map<String, Object>> dishPrepList = new ArrayList<>();
        Map<Long, Double> predictedDishPortionsById = new LinkedHashMap<>();
        try {
            if (stockPrepForecastService != null) {
                Map<String, Object> fc = stockPrepForecastService.buildForecast(shopId, historyDays, forecastDays, false);
                Object daysObj = fc != null ? fc.get("days") : null;
                if (daysObj instanceof List && !((List<?>) daysObj).isEmpty()) {
                    Map<String, Double> sumPortionsByName = new LinkedHashMap<>();
                    Map<String, Long> dishIdByName = new LinkedHashMap<>();
                    for (Object dObj : (List<?>) daysObj) {
                        if (!(dObj instanceof Map)) continue;
                        Map<String, Object> dayMap = (Map<String, Object>) dObj;
                        Object dishesObj = dayMap.get("dishes");
                        if (!(dishesObj instanceof List)) continue;
                        for (Object itemObj : (List<?>) dishesObj) {
                            if (!(itemObj instanceof Map)) continue;
                            Map<String, Object> di = (Map<String, Object>) itemObj;
                            String dName = String.valueOf(di.getOrDefault("dishName", "")).trim();
                            if (dName.isEmpty()) continue;
                            double qty = toDouble(di.getOrDefault("predictedQty", di.get("recommendedQty")));
                            if (qty <= 0) continue;
                            sumPortionsByName.put(dName, sumPortionsByName.getOrDefault(dName, 0.0) + qty);
                            long did = toLong(di.get("dishId"));
                            if (did > 0) dishIdByName.put(dName, did);
                        }
                    }
                    for (Map.Entry<String, Double> e : sumPortionsByName.entrySet()) {
                        long prepPortions = Math.max(1L, Math.round(Math.ceil(e.getValue() * 1.12)));
                        Map<String, Object> row = new LinkedHashMap<>();
                        Long did = dishIdByName.get(e.getKey());
                        if (did != null && did > 0) {
                            row.put("dishId", did);
                            predictedDishPortionsById.put(did, (double) prepPortions);
                        }
                        row.put("dishName", e.getKey());
                        row.put("predictedQty", round2(e.getValue()));
                        row.put("recommendedPrepQty", prepPortions);
                        dishPrepList.add(row);
                        if (dishPrepList.size() >= 15) break;
                    }
                }
            }
        } catch (Exception ignored) {
        }

        if (dishPrepList.isEmpty()) {
            List<Map<String, Object>> rawDishes = jdbc.queryForList(
                    "SELECT od.name AS dishName, MAX(d.id) AS dishId, "
                            + "COALESCE(SUM(GREATEST(COALESCE(od.quantity,0)-COALESCE(od.refunded_quantity,0),0)),0) AS totalQty "
                            + "FROM t_order_detail od "
                            + "INNER JOIN t_order o ON od.mId = o.id "
                            + "LEFT JOIN t_dish d ON d.name = od.name "
                            + "WHERE o.shop_id = ? AND o.transac_status = 'success' AND COALESCE(o.is_test,0) = 0 "
                            + "AND COALESCE(o.pay_time, o.order_time) >= ? AND COALESCE(o.pay_time, o.order_time) < ? "
                            + "GROUP BY od.name HAVING totalQty > 0 ORDER BY totalQty DESC LIMIT 15",
                    shopId, histStartTs, todayStartTs);
            double dowRatio = (last7DailySales > 0 && sameDowSales > 0)
                    ? Math.max(0.6, Math.min(1.6, sameDowSales / last7DailySales)) : 1.0;
            for (Map<String, Object> r : rawDishes) {
                double dailyAvg = toDouble(r.get("totalQty")) / Math.max(1.0, historyDays);
                double pred = dailyAvg * dowRatio * forecastDays;
                long prepQty = Math.max(1L, Math.round(Math.ceil(pred * 1.15)));
                long did = toLong(r.get("dishId"));
                Map<String, Object> item = new LinkedHashMap<>();
                if (did > 0) {
                    item.put("dishId", did);
                    predictedDishPortionsById.put(did, (double) prepQty);
                }
                item.put("dishName", r.get("dishName"));
                item.put("dailyAvgQty", round2(dailyAvg));
                item.put("predictedQty", round2(pred));
                item.put("recommendedPrepQty", prepQty);
                dishPrepList.add(item);
            }
        }

        // 3. 单门店 BOM 原料折算 + 当前库存对比 + 采购预算推算（严格 shop_id = ?）
        List<Map<String, Object>> materials = queryShopMaterialsCompat(shopId, "", false, 100);
        Map<Long, Map<String, Object>> matById = new LinkedHashMap<>();
        for (Map<String, Object> m : materials) {
            matById.put(toLong(m.get("materialId")), m);
        }
        Map<Long, Double> latestPrice = queryLatestStockInPrices(shopId);
        Map<Long, Double> neededByMatId = new LinkedHashMap<>();
        try {
            if (!predictedDishPortionsById.isEmpty()) {
                List<Map<String, Object>> boms = jdbc.queryForList(
                        "SELECT dish_id AS dishId, material_id AS materialId, COALESCE(dosage,0) AS dosage, "
                                + "COALESCE(loss_rate,0.05) AS lossRate "
                                + "FROM t_dish_material_bom WHERE shop_id = ? AND COALESCE(is_enabled,1) = 1",
                        shopId);
                for (Map<String, Object> b : boms) {
                    long did = toLong(b.get("dishId"));
                    long mid = toLong(b.get("materialId"));
                    Double portions = predictedDishPortionsById.get(did);
                    if (portions == null || portions <= 0 || mid <= 0) continue;
                    double dosage = toDouble(b.get("dosage"));
                    double loss = Math.max(0.0, toDouble(b.get("lossRate")));
                    double need = portions * dosage * (1.0 + loss);
                    neededByMatId.put(mid, neededByMatId.getOrDefault(mid, 0.0) + need);
                }
            }
        } catch (Exception ignored) {
        }

        List<Map<String, Object>> purchaseSuggestions = new ArrayList<>();
        double bomShortfallBudgetYuan = 0.0;
        for (Map<String, Object> m : materials) {
            long mid = toLong(m.get("materialId"));
            double stockQty = toDouble(m.get("stockQty"));
            double alertQty = toDouble(m.get("minStockQty"));
            double bomNeed = neededByMatId.getOrDefault(mid, 0.0);
            double targetQty = Math.max(bomNeed, alertQty);
            double shortfall = round2(Math.max(0.0, targetQty - stockQty));
            Double unitPrice = latestPrice.get(mid);
            if (bomNeed > 0 || shortfall > 0) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("materialId", mid);
                p.put("name", m.get("name"));
                p.put("unit", m.get("unit"));
                p.put("currentStock", round2(stockQty));
                p.put("estimatedNeed", round2(bomNeed));
                p.put("alertThreshold", round2(alertQty));
                p.put("suggestedBuyQty", shortfall);
                if (unitPrice != null && unitPrice > 0) {
                    double estCost = round2(shortfall * unitPrice);
                    p.put("unitPriceYuan", round2(unitPrice));
                    p.put("estimatedCostYuan", estCost);
                    bomShortfallBudgetYuan += estCost;
                }
                purchaseSuggestions.add(p);
            }
        }

        // 近 30 天本门店实际入库采购日均支出
        double recentAvgDailyStockInYuan = 0.0;
        try {
            Double sumStockIn = jdbc.queryForObject(
                    "SELECT COALESCE(SUM(COALESCE(total_amount, COALESCE(quantity,0)*COALESCE(price,0))), 0) "
                            + "FROM t_stock_in WHERE shop_id = ? AND created_at >= ?",
                    Double.class, shopId, Timestamp.valueOf(today.minusDays(30).atStartOfDay()));
            if (sumStockIn != null && sumStockIn > 0) {
                recentAvgDailyStockInYuan = sumStockIn / 30.0;
            }
        } catch (Exception ignored) {
        }

        double projectedTotalSales = round2(expectedDailySales * forecastDays);
        double foodCostLowYuan = round2(projectedTotalSales * 0.32);
        double foodCostHighYuan = round2(projectedTotalSales * 0.38);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("forecastDays", forecastDays);
        data.put("historyDays", historyDays);
        data.put("last7DailyAvgSalesYuan", round2(last7DailySales));
        data.put("last7DailyAvgOrders", round2(last7DailyOrders));
        data.put("sameWeekdayLastWeekSalesYuan", round2(sameDowSales));
        data.put("sameWeekdayLastWeekOrders", sameDowOrders);
        data.put("projectedSalesYuan", projectedTotalSales);
        data.put("estimatedBudgetRangeYuan", Arrays.asList(foodCostLowYuan, foodCostHighYuan));
        if (bomShortfallBudgetYuan > 0) {
            data.put("bomShortfallBudgetYuan", round2(bomShortfallBudgetYuan));
        }
        if (recentAvgDailyStockInYuan > 0) {
            data.put("recentDailyStockInAvgYuan", round2(recentAvgDailyStockInYuan));
        }
        data.put("dishPrepPlan", dishPrepList);
        data.put("materialReplenishList", purchaseSuggestions);

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT,
                "【单门店智能备货与采购预算（未来 %d 天）】近7天日均实收 ¥%.2f（%.1f 单），上周同星期实收 ¥%.2f（%d 单），预计本期营业额约 ¥%.2f，对应食材采购预算参考区间 ¥%.2f ~ ¥%.2f",
                forecastDays, last7DailySales, last7DailyOrders, sameDowSales, sameDowOrders,
                projectedTotalSales, foodCostLowYuan, foodCostHighYuan));
        if (bomShortfallBudgetYuan > 0) {
            sb.append(String.format(Locale.ROOT, "（按已配BOM原料缺口精确测算需补货约 ¥%.2f）", bomShortfallBudgetYuan));
        }
        sb.append("。");
        if (!dishPrepList.isEmpty()) {
            sb.append("\n主力菜品建议备货：");
            for (int i = 0; i < Math.min(6, dishPrepList.size()); i++) {
                Map<String, Object> d = dishPrepList.get(i);
                sb.append(d.get("dishName")).append(" ").append(d.get("recommendedPrepQty")).append("份；");
            }
        }
        if (!purchaseSuggestions.isEmpty()) {
            sb.append("\n重点原料补货建议：");
            for (int i = 0; i < Math.min(6, purchaseSuggestions.size()); i++) {
                Map<String, Object> p = purchaseSuggestions.get(i);
                sb.append(p.get("name")).append(" 现存").append(p.get("currentStock")).append(p.get("unit"))
                        .append("/建议补").append(p.get("suggestedBuyQty")).append(p.get("unit")).append("；");
            }
        }
        return wrap(sb.toString(), data);
    }

    private Map<String, Object> readMemberSummary(TenantContext ctx, JsonNode args) {
        Integer shopId = ctx.getLegacyShopId();
        if (shopId == null || shopId <= 0) {
            return wrap("当前门店未绑定 POS 门店，无法查询单门店会员与优惠券概况。", Collections.emptyMap());
        }
        int limit = args != null && args.path("limit").isInt()
                ? Math.max(1, Math.min(20, args.path("limit").asInt())) : 10;

        long walletMembers = 0;
        long fundedMembers = 0;
        double principalPool = 0.0;
        double giftPool = 0.0;
        double totalRecharge = 0.0;
        try {
            Map<String, Object> w = jdbc.queryForMap(
                    "SELECT COUNT(*) AS totalMembers, "
                            + "COALESCE(SUM(CASE WHEN COALESCE(principal_balance,0)+COALESCE(gift_balance,0) > 0 THEN 1 ELSE 0 END), 0) AS fundedMembers, "
                            + "COALESCE(SUM(COALESCE(principal_balance,0)), 0) AS principalPool, "
                            + "COALESCE(SUM(COALESCE(gift_balance,0)), 0) AS giftPool, "
                            + "COALESCE(SUM(COALESCE(total_recharge_principal,0)), 0) AS totalRecharge "
                            + "FROM t_shop_member_wallet WHERE shop_id = ?",
                    shopId);
            walletMembers = toLong(w.get("totalMembers"));
            fundedMembers = toLong(w.get("fundedMembers"));
            principalPool = toDouble(w.get("principalPool"));
            giftPool = toDouble(w.get("giftPool"));
            totalRecharge = toDouble(w.get("totalRecharge"));
        } catch (Exception ignored) {
        }

        List<Map<String, Object>> coupons = Collections.emptyList();
        try {
            coupons = jdbc.queryForList(
                    "SELECT id AS couponId, coupon_name AS couponName, coupon_type AS couponType, "
                            + "discount_value AS discountValue, min_amount AS minAmount, stock, granted_count AS grantedCount, "
                            + "end_time AS endTime "
                            + "FROM t_coupon WHERE status = 1 "
                            + "AND FIND_IN_SET(?, REPLACE(COALESCE(apply_shop_ids, ''), ' ', '')) > 0 "
                            + "ORDER BY id DESC LIMIT ?",
                    String.valueOf(shopId), limit);
        } catch (Exception ignored) {
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("walletMemberCount", walletMembers);
        data.put("fundedMemberCount", fundedMembers);
        data.put("principalBalancePoolYuan", round2(principalPool));
        data.put("giftBalancePoolYuan", round2(giftPool));
        data.put("totalCumulativeRechargeYuan", round2(totalRecharge));
        data.put("activeCoupons", coupons);

        String summary = String.format(Locale.ROOT,
                "【单门店会员与营销资产】本门店开户会员 %d 人（有余额储值会员 %d 人），储值本金池 ¥%.2f，赠金池 ¥%.2f，累计充值实收 ¥%.2f；本门店定向在用优惠券 %d 款。",
                walletMembers, fundedMembers, principalPool, giftPool, totalRecharge, coupons.size());
        return wrap(summary, data);
    }

    private Map<String, Object> readTableLive(TenantContext ctx, JsonNode args) {
        Integer shopId = ctx.getLegacyShopId();
        if (shopId == null || shopId <= 0) {
            return wrap("当前门店未绑定 POS 门店，无法查询实时桌台与分时段客流。", Collections.emptyMap());
        }
        String areaCode = textArg(args, "areaCode");
        List<Map<String, Object>> tables = Collections.emptyList();
        try {
            if (StringUtils.hasText(areaCode)) {
                tables = jdbc.queryForList(
                        "SELECT number AS tableNo, area_name AS areaName, status, COALESCE(amount, 0) AS amountYuan, open_time AS openTime "
                                + "FROM t_table WHERE shop_id = ? AND area_code = ? ORDER BY id ASC",
                        shopId, areaCode);
            } else {
                tables = jdbc.queryForList(
                        "SELECT number AS tableNo, area_name AS areaName, status, COALESCE(amount, 0) AS amountYuan, open_time AS openTime "
                                + "FROM t_table WHERE shop_id = ? ORDER BY id ASC",
                        shopId);
            }
        } catch (Exception ignored) {
        }

        int totalTables = tables.size();
        int occupied = 0;
        double unsettledYuan = 0.0;
        List<Map<String, Object>> occupiedList = new ArrayList<>();
        for (Map<String, Object> t : tables) {
            if (toLong(t.get("status")) == 1L) {
                occupied++;
                unsettledYuan += toDouble(t.get("amountYuan"));
                if (occupiedList.size() < 20) occupiedList.add(t);
            }
        }
        double occupancyPct = totalTables > 0 ? round2(occupied * 100.0 / totalTables) : 0.0;

        // 今日午市 / 晚市 / 夜宵分时段单量与实收（严格 shop_id = ?）
        LocalTime settleTime = resolveShopSettleTime(shopId, ctx);
        LocalDate today = resolveBusinessDay(LocalDateTime.now(resolveZone(ctx)), settleTime);
        Timestamp startTs = Timestamp.valueOf(today.atTime(settleTime));
        Timestamp endTs = Timestamp.valueOf(today.plusDays(1).atTime(settleTime));
        List<Map<String, Object>> periodBreakdown = new ArrayList<>();
        try {
            periodBreakdown = jdbc.queryForList(
                    "SELECT CASE "
                            + "WHEN HOUR(COALESCE(pay_time, order_time)) BETWEEN 10 AND 15 THEN '午市(10-16点)' "
                            + "WHEN HOUR(COALESCE(pay_time, order_time)) BETWEEN 16 AND 20 THEN '晚市(16-21点)' "
                            + "ELSE '夜宵及其他时段' END AS period, "
                            + "COUNT(*) AS orderCount, "
                            + "ROUND(COALESCE(SUM(GREATEST(COALESCE(sett_amount,0)+COALESCE(service_fee,0)"
                            + "  -COALESCE(discount_amount,0)-COALESCE(refund_amount,0)-COALESCE(pay_amount_gift,0),0)),0), 2) AS netSalesYuan "
                            + "FROM t_order WHERE shop_id = ? AND transac_status = 'success' AND COALESCE(is_test,0) = 0 "
                            + "AND (order_receiving IN ('rec_order', 'off_order') OR order_receiving IS NULL) "
                            + "AND COALESCE(pay_time, order_time) >= ? AND COALESCE(pay_time, order_time) < ? "
                            + "GROUP BY period",
                    shopId, startTs, endTs);
        } catch (Exception minimalSchemaFallback) {
            try {
                periodBreakdown = jdbc.queryForList(
                        "SELECT CASE "
                                + "WHEN HOUR(COALESCE(pay_time, order_time)) BETWEEN 10 AND 15 THEN '午市(10-16点)' "
                                + "WHEN HOUR(COALESCE(pay_time, order_time)) BETWEEN 16 AND 20 THEN '晚市(16-21点)' "
                                + "ELSE '夜宵及其他时段' END AS period, "
                                + "COUNT(*) AS orderCount, "
                                + "ROUND(COALESCE(SUM(GREATEST(COALESCE(sett_amount,0)-COALESCE(discount_amount,0)-COALESCE(refund_amount,0),0)),0), 2) AS netSalesYuan "
                                + "FROM t_order WHERE shop_id = ? AND transac_status = 'success' AND COALESCE(is_test,0) = 0 "
                                + "AND COALESCE(pay_time, order_time) >= ? AND COALESCE(pay_time, order_time) < ? "
                                + "GROUP BY period",
                        shopId, startTs, endTs);
            } catch (Exception ignored) {
            }
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("businessDate", today.toString());
        data.put("totalTables", totalTables);
        data.put("occupiedTables", occupied);
        data.put("idleTables", Math.max(0, totalTables - occupied));
        data.put("occupancyPercent", occupancyPct);
        data.put("inSeatUnsettledYuan", round2(unsettledYuan));
        data.put("occupiedDetails", occupiedList);
        data.put("todayMealPeriods", periodBreakdown);

        String summary = String.format(Locale.ROOT,
                "【单门店实时桌台与时段客流（%s）】总桌台 %d 桌，当前就餐中 %d 桌，空闲 %d 桌，实时开台率 %.1f%%，在台待结金额 ¥%.2f。",
                today, totalTables, occupied, Math.max(0, totalTables - occupied), occupancyPct, unsettledYuan);
        return wrap(summary, data);
    }

    private Map<String, Object> readDishAiProfiles(TenantContext ctx, JsonNode args) {
        int shopId = ctx.getLegacyShopId() != null ? ctx.getLegacyShopId() : 0;
        if (shopId <= 0) {
            return wrap("当前门店未绑定收银门店，无法读取菜品 AI 配餐画像。", Collections.emptyMap());
        }
        if (dishFoodProfileService == null) {
            return wrap("菜品 AI 配餐画像服务暂未就绪。", Collections.emptyMap());
        }
        boolean onlyUnconfigured = args != null && args.has("onlyUnconfigured") && args.get("onlyUnconfigured").asBoolean(false);
        Integer categoryId = (args != null && args.has("categoryId") && args.get("categoryId").isIntegralNumber())
                ? args.get("categoryId").asInt() : null;
        int offset = (args != null && args.has("offset") && args.get("offset").isIntegralNumber())
                ? Math.max(0, args.get("offset").asInt()) : 0;
        int limit = (args != null && args.has("limit") && args.get("limit").isIntegralNumber())
                ? Math.max(1, Math.min(25, args.get("limit").asInt())) : 15;

        List<com.lanf.ai.dto.DishWithProfileVO> all = dishFoodProfileService.getStoreDishProfiles(shopId, categoryId, null);
        if (all == null) {
            all = Collections.emptyList();
        }
        int totalDishes = all.size();
        int configuredCount = 0;
        int incompleteCount = 0;
        List<com.lanf.ai.dto.DishWithProfileVO> matched = new ArrayList<>();
        for (com.lanf.ai.dto.DishWithProfileVO vo : all) {
            boolean configured = Boolean.TRUE.equals(vo.getHas_profile());
            if (configured) {
                configuredCount++;
                com.lanf.ai.entity.DishFoodProfile p = vo.getProfile();
                if (p == null || p.getProtein_g() == null || p.getFat_g() == null || p.getEdible_weight_g() == null) {
                    incompleteCount++;
                }
            }
            if (onlyUnconfigured && configured) continue;
            matched.add(vo);
        }
        List<Map<String, Object>> dishRows = new ArrayList<>();
        int end = Math.min(matched.size(), offset + limit);
        for (int idx = offset; idx < end; idx++) {
            com.lanf.ai.dto.DishWithProfileVO vo = matched.get(idx);
            boolean configured = Boolean.TRUE.equals(vo.getHas_profile());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("dishId", vo.getDish_id());
            item.put("name", vo.getDish_name());
            item.put("categoryName", vo.getCategory_name() != null ? vo.getCategory_name() : "未分类");
            item.put("price", vo.getPrice() != null ? round2(vo.getPrice().doubleValue()) : 0.0);
            item.put("configured", configured);
            com.lanf.ai.entity.DishFoodProfile p = vo.getProfile();
            if (configured && p != null) {
                item.put("nonSpicyAvailable", p.getNon_spicy_available() != null && p.getNon_spicy_available() == 1);
                item.put("spiceOptions", p.getSpice_options());
                item.put("verifiedAllergens", p.getVerified_allergens());
                item.put("crossContactRisk", p.getCross_contact_risk() != null && p.getCross_contact_risk() == 1);
                item.put("isSuitableFitness", p.getIs_suitable_fitness() != null && p.getIs_suitable_fitness() == 1);
                item.put("caloriesKcal", p.getCalories_kcal());
                item.put("proteinG", p.getProtein_g());
                item.put("fatG", p.getFat_g());
                item.put("edibleWeightG", p.getEdible_weight_g());
            }
            dishRows.add(item);
        }
        int unconfiguredCount = totalDishes - configuredCount;
        boolean hasMore = end < matched.size();

        Map<String, Object> fieldSpec = new LinkedHashMap<>();
        fieldSpec.put("dishId", "必填整数，菜品ID（严格使用 dishes 列表中的 dishId）");
        fieldSpec.put("nonSpicyAvailable", "必填布尔值，是否支持纯免辣制作");
        fieldSpec.put("spiceOptions", "字符串数组，可选辣度如 [\"不辣\",\"微辣\",\"中辣\",\"特辣\"]，饮品/餐具为 [\"不辣\"]");
        fieldSpec.put("verifiedAllergens", "字符串数组，常见过敏原如 [\"花生\",\"芝麻\",\"海鲜\",\"鱼类\",\"大豆\",\"坚果\",\"麸质\",\"乳制品\",\"蛋类\"]，无则 []");
        fieldSpec.put("crossContactRisk", "布尔值，是否存在交叉接触风险");
        fieldSpec.put("isSuitableFitness", "布尔值，是否适合健身高蛋白人群");
        fieldSpec.put("caloriesKcal", "整数(0~5000)，单份估算热量(kcal)，餐具为 0");
        fieldSpec.put("proteinG", "数值(0~500)，单份估算蛋白质(g)");
        fieldSpec.put("fatG", "数值(0~500)，单份估算脂肪(g)");
        fieldSpec.put("edibleWeightG", "整数(0~5000)，单份估算可食净重(g)");

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("shopId", shopId);
        data.put("totalDishes", totalDishes);
        data.put("configuredCount", configuredCount);
        data.put("unconfiguredCount", unconfiguredCount);
        data.put("incompleteProfileCount", incompleteCount);
        data.put("matchedCount", matched.size());
        data.put("offset", offset);
        data.put("limit", limit);
        data.put("returnedCount", dishRows.size());
        data.put("hasMore", hasMore);
        if (hasMore) {
            data.put("nextOffset", end);
        }
        data.put("dishes", dishRows);
        data.put("profileFieldSpec", fieldSpec);
        data.put("batchWriteActionId", "dish.aiProfile.batchSet");

        String summary;
        if (onlyUnconfigured && dishRows.isEmpty()) {
            summary = String.format(Locale.ROOT,
                    "【单门店 AI 配餐画像概况】门店共有 %d 道菜品，数据库已有基础画像记录 %d 道、完全空白 0 道，其中 %d 道缺少蛋白质/脂肪/净重等完整参数。如需重新精调覆盖，请传 onlyUnconfigured=false 分批读取并调用 dish.aiProfile.batchSet 写入。",
                    totalDishes, configuredCount, incompleteCount);
        } else {
            summary = String.format(Locale.ROOT,
                    "【单门店 AI 配餐画像概况】门店共有 %d 道菜品，已有画像记录 %d 道（其中 %d 道缺少营养明细），待配置 %d 道；本次返回第 %d~%d 道（共 %d 道）及完整画像参数规范。dish.aiProfile.batchSet 已开放直接写入，请按本批菜品直接调用 dish.aiProfile.batchSet 落库（单次最多 20 道）%s。",
                    totalDishes, configuredCount, incompleteCount, unconfiguredCount,
                    dishRows.isEmpty() ? 0 : offset + 1, end, dishRows.size(),
                    hasMore ? ("，写完本批后可继续传 offset=" + end + " 处理下一批") : "");
        }
        return wrap(summary, data);
    }

    private static Map<String, Object> wrap(String summary, Map<String, Object> data) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("summary", summary);
        out.put("data", data);
        return out;
    }

    private static String textArg(JsonNode args, String key) {
        if (args == null || !args.has(key) || args.get(key).isNull()) return "";
        return args.get(key).asText("").trim();
    }

    private static long toLong(Object v) {
        if (v instanceof Number) return ((Number) v).longValue();
        try { return v == null ? 0L : Long.parseLong(String.valueOf(v).trim()); }
        catch (Exception ignored) { return 0L; }
    }

    private static double toDouble(Object v) {
        if (v instanceof BigDecimal) return ((BigDecimal) v).doubleValue();
        if (v instanceof Number) return ((Number) v).doubleValue();
        try { return v == null ? 0.0 : Double.parseDouble(String.valueOf(v).trim()); }
        catch (Exception ignored) { return 0.0; }
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
