package com.lanf.notify.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import com.lanf.entity.Shop;
import com.lanf.entity.SubscribeSceneTemplate;
import com.lanf.entity.SubscribeSendLog;
import com.lanf.entity.User;
import com.lanf.mapper.SubscribeSendLogMapper;
import com.lanf.service.IOrderService;
import com.lanf.service.IShopService;
import com.lanf.service.IUserService;
import com.lanf.service.IWechatSubscribeQuotaService;
import com.lanf.util.OrderNetRevenue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 小程序未付款订单收银端手动催付提醒服务（SCENE: ORDER_UNPAID）。
 * <p>
 * 核心规则：
 * 1. 仅支持待结账（unsettled/unpay）、有顾客 openid、非测试单的订单；
 * 2. 强校验门店归属，防止连锁串店误发；
 * 3. 每单最多成功催付 3 次，两次成功催付间隔至少 5 分钟；
 * 4. 模板未启用或 template_id 为空时明确返回 412（不伪造模板）；
 * 5. 顾客未授权订阅（无可用额度）时不调用微信接口，记录 SKIPPED_NO_QUOTA 并返回联系方式以便电话找人；
 * 6. 发送结果通过 IWechatSubscribeQuotaService.handleSendResult 扣减额度并写入 t_subscribe_send_log。
 */
@Service
public class UnpaidOrderPaymentReminderService {

    private static final Logger log = LoggerFactory.getLogger(UnpaidOrderPaymentReminderService.class);

    public static final String SCENE_ORDER_UNPAID = "ORDER_UNPAID";
    public static final int MAX_REMINDERS_PER_ORDER = 3;
    public static final long COOLDOWN_SECONDS = 300L;
    public static final long COOLDOWN_MILLIS = COOLDOWN_SECONDS * 1000L;

    private static final ZoneId SHOP_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter MINUTE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter SECOND_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter BILL_DATE_FMT = DateTimeFormatter.ofPattern("yyyy年M月d日");

    @Autowired
    private IOrderService orderService;
    @Autowired(required = false)
    private IUserService userService;
    @Autowired(required = false)
    private IShopService shopService;
    @Autowired(required = false)
    private IWechatSubscribeQuotaService subscribeQuotaService;
    @Autowired(required = false)
    private SubscribeSendLogMapper sendLogMapper;
    @Autowired(required = false)
    private RestTemplate restTemplate;

    @Value("${weixin.appid:}")
    private String appid;
    @Value("${weixin.secret:}")
    private String appsecret;

    private final Map<String, TokenEntry> tokenCache = new ConcurrentHashMap<>();

    private static class TokenEntry {
        final String token;
        final long expireAt;

        TokenEntry(String token, long ttlMillis) {
            this.token = token;
            this.expireAt = System.currentTimeMillis() + ttlMillis;
        }

        boolean isValid() {
            return token != null && System.currentTimeMillis() < expireAt;
        }
    }

    /**
     * 查询指定订单的催付资格、顾客联系方式与已催付记录。
     */
    public R getReminderStatus(String orderNo, Integer shopId) {
        if (!StringUtils.hasText(orderNo)) {
            return R.error(400, "订单号不能为空");
        }
        Order order = findOrderByOrderNo(orderNo.trim());
        if (order == null) {
            return R.error(404, "订单不存在");
        }
        if (shopId != null && order.getShop_id() != null && !order.getShop_id().equals(shopId)) {
            return R.error(4003, "订单不属于当前门店");
        }
        Map<String, Object> status = buildStatusSnapshot(order, System.currentTimeMillis());
        return R.ok().put("data", status);
    }

    /**
     * 收银端手动触发一次未付款订单催付提醒。
     */
    public R sendPaymentReminder(String orderNo, Integer shopId, Integer operatorId, String operatorName) {
        if (!StringUtils.hasText(orderNo)) {
            return R.error(400, "订单号不能为空");
        }
        String trimmedOrderNo = orderNo.trim();
        Order order = findOrderByOrderNo(trimmedOrderNo);
        if (order == null) {
            return R.error(404, "订单不存在");
        }
        if (shopId != null && order.getShop_id() != null && !order.getShop_id().equals(shopId)) {
            return R.error(4003, "订单不属于当前门店");
        }

        long nowMs = System.currentTimeMillis();
        Map<String, Object> snapshot = buildStatusSnapshot(order, nowMs);

        if (!isUnpaidOrder(order)) {
            return R.error(409, "订单已支付或已完结，无需催付")
                    .put("reason", "ORDER_NOT_UNPAID")
                    .put("data", snapshot);
        }
        if (Integer.valueOf(1).equals(order.getIs_test())) {
            return R.error(400, "测试订单不支持发送催付提醒")
                    .put("reason", "TEST_ORDER")
                    .put("data", snapshot);
        }
        if (!StringUtils.hasText(order.getOpenid())) {
            return R.error(400, "非小程序订单，无顾客微信标识，无法发送订阅提醒")
                    .put("reason", "NO_OPENID")
                    .put("data", snapshot);
        }

        SubscribeSceneTemplate activeTemplate = resolveActiveTemplate(order.getOpenid());
        if (activeTemplate == null) {
            return R.error(412, "待支付提醒模板未配置，请到「设置 → 通知模板」填写并启用 ORDER_UNPAID 场景模板")
                    .put("reason", "TEMPLATE_NOT_CONFIGURED")
                    .put("data", snapshot);
        }

        ReminderHistory history = loadReminderHistory(trimmedOrderNo, nowMs);
        if (history.sentCount >= MAX_REMINDERS_PER_ORDER) {
            return R.error(429, "该订单已达最大催付次数（" + MAX_REMINDERS_PER_ORDER + "次）")
                    .put("reason", "MAX_REMINDERS_REACHED")
                    .put("data", snapshot);
        }
        if (history.cooldownRemainingSeconds > 0) {
            return R.error(429, "两次催付需间隔 5 分钟，请稍后再试")
                    .put("reason", "COOLDOWN_ACTIVE")
                    .put("cooldown_remaining_seconds", history.cooldownRemainingSeconds)
                    .put("next_allowed_at", history.nextAllowedAt)
                    .put("data", snapshot);
        }

        String openid = order.getOpenid().trim();
        boolean hasQuota = subscribeQuotaService != null
                && subscribeQuotaService.hasAvailableQuota(openid, SCENE_ORDER_UNPAID);
        String effectiveOperator = StringUtils.hasText(operatorName)
                ? operatorName.trim()
                : (operatorId != null ? "admin#" + operatorId : "cashier");

        if (!hasQuota) {
            recordSkippedNoQuotaLog(trimmedOrderNo, openid, activeTemplate.getTemplate_id().trim(), effectiveOperator);
            return R.error(409, "顾客未开启待支付提醒，请直接电话联系")
                    .put("reason", "NO_SUBSCRIBE_QUOTA")
                    .put("data", snapshot);
        }

        String accessToken = fetchStableAccessToken();
        if (!StringUtils.hasText(accessToken)) {
            return R.error(502, "获取微信接口凭证失败，请检查小程序配置后重试")
                    .put("reason", "WECHAT_TOKEN_UNAVAILABLE")
                    .put("data", snapshot);
        }

        Map<String, Object> variables = buildTemplateVariables(order);
        Map<String, Object> data = renderWechatPayloadData(activeTemplate, variables);

        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("touser", openid);
        requestBody.put("template_id", activeTemplate.getTemplate_id().trim());
        requestBody.put("page", "packageOther/order-details/details?order_no=" + trimmedOrderNo);
        requestBody.put("data", data);
        requestBody.put("miniprogram_state", "formal");
        requestBody.put("lang", "zh_CN");

        long startMs = System.currentTimeMillis();
        int errcode = -1;
        String errmsg = "";
        try {
            Map<?, ?> response = postWechatSubscribeSend(accessToken, requestBody);
            if (response != null && response.get("errcode") instanceof Number) {
                errcode = ((Number) response.get("errcode")).intValue();
                errmsg = response.get("errmsg") != null ? response.get("errmsg").toString() : "";
            } else {
                errmsg = "empty wechat response";
            }
        } catch (Exception e) {
            log.warn("[unpaid-reminder] wechat subscribe send failed order_no={}: {}", trimmedOrderNo, e.getMessage());
            errmsg = e.getMessage() != null ? e.getMessage() : "wechat send exception";
        } finally {
            long durationMs = System.currentTimeMillis() - startMs;
            int attemptNo = history.sentCount + 1;
            String summary = "operator=" + effectiveOperator
                    + ", attempt=" + attemptNo + "/" + MAX_REMINDERS_PER_ORDER
                    + ", amount=" + variables.get("order_amount");
            if (subscribeQuotaService != null) {
                try {
                    subscribeQuotaService.handleSendResult(
                            openid,
                            SCENE_ORDER_UNPAID,
                            activeTemplate.getTemplate_id().trim(),
                            errcode,
                            errmsg,
                            trimmedOrderNo,
                            durationMs,
                            summary
                    );
                } catch (Exception ex) {
                    log.warn("[unpaid-reminder] handleSendResult error order_no={}: {}", trimmedOrderNo, ex.getMessage());
                }
            }
        }

        Map<String, Object> updatedSnapshot = buildStatusSnapshot(order, System.currentTimeMillis());
        if (errcode == 0) {
            log.info("[unpaid-reminder] sent payment reminder order_no={} operator={}", trimmedOrderNo, effectiveOperator);
            return R.ok("已发送待支付提醒").put("data", updatedSnapshot);
        }
        if (errcode == 43101) {
            return R.error(409, "顾客订阅额度已用尽或已拒收，请直接电话联系")
                    .put("reason", "WECHAT_QUOTA_EXHAUSTED")
                    .put("errcode", errcode)
                    .put("data", updatedSnapshot);
        }
        return R.error(502, "微信订阅消息发送失败：" + (StringUtils.hasText(errmsg) ? errmsg : ("errcode=" + errcode)))
                .put("reason", "WECHAT_SEND_FAILED")
                .put("errcode", errcode)
                .put("errmsg", errmsg)
                .put("data", updatedSnapshot);
    }

    private Order findOrderByOrderNo(String orderNo) {
        if (orderService == null || !StringUtils.hasText(orderNo)) {
            return null;
        }
        return orderService.getOne(new QueryWrapper<Order>()
                .eq("order_no", orderNo)
                .last("LIMIT 1"));
    }

    private Map<String, Object> buildStatusSnapshot(Order order, long nowMs) {
        Map<String, Object> out = new LinkedHashMap<>();
        String orderNo = order.getOrder_no() != null ? order.getOrder_no().trim() : "";
        boolean unpaid = isUnpaidOrder(order);
        boolean hasOpenid = StringUtils.hasText(order.getOpenid());
        boolean isTest = Integer.valueOf(1).equals(order.getIs_test());
        boolean eligible = unpaid && hasOpenid && !isTest;

        ContactInfo contact = resolveContactInfo(order);
        SubscribeSceneTemplate activeTemplate = hasOpenid
                ? resolveActiveTemplate(order.getOpenid())
                : resolveActiveTemplate(null);
        boolean templateConfigured = activeTemplate != null;
        boolean hasQuota = hasOpenid && subscribeQuotaService != null
                && subscribeQuotaService.hasAvailableQuota(order.getOpenid().trim(), SCENE_ORDER_UNPAID);

        ReminderHistory history = loadReminderHistory(orderNo, nowMs);
        boolean canSend = eligible
                && templateConfigured
                && hasQuota
                && history.sentCount < MAX_REMINDERS_PER_ORDER
                && history.cooldownRemainingSeconds <= 0;

        out.put("order_no", orderNo);
        out.put("eligible", eligible);
        out.put("is_unpaid", unpaid);
        out.put("has_openid", hasOpenid);
        out.put("is_test_order", isTest);
        out.put("order_channel", resolveOrderChannelLabel(order));
        out.put("table_number", order.getTable_number() != null ? order.getTable_number().trim() : "");
        out.put("order_time", order.getOrder_time() != null ? formatDateTime(order.getOrder_time(), SECOND_FMT) : "");
        out.put("payable_amount", resolvePayableAmount(order));
        out.put("masked_phone", maskPhone(contact.phone));
        out.put("full_phone", contact.phone);
        out.put("customer_name", maskCustomerName(contact.name));
        out.put("template_configured", templateConfigured);
        out.put("has_subscribe_quota", hasQuota);
        out.put("sent_count", history.sentCount);
        out.put("max_count", MAX_REMINDERS_PER_ORDER);
        out.put("cooldown_seconds", COOLDOWN_SECONDS);
        out.put("cooldown_remaining_seconds", history.cooldownRemainingSeconds);
        out.put("last_sent_at", history.lastSentAt);
        out.put("next_allowed_at", history.nextAllowedAt);
        out.put("last_operator", history.lastOperator);
        out.put("can_send", canSend);
        return out;
    }

    private SubscribeSceneTemplate resolveActiveTemplate(String openid) {
        if (subscribeQuotaService == null) {
            return null;
        }
        SubscribeSceneTemplate candidate = StringUtils.hasText(openid)
                ? subscribeQuotaService.getAvailableTemplateForUser(openid.trim(), SCENE_ORDER_UNPAID)
                : subscribeQuotaService.getActiveTemplateByScene(SCENE_ORDER_UNPAID);
        if (candidate == null) {
            return null;
        }
        if (candidate.getIs_active() != null && candidate.getIs_active() != 1) {
            return null;
        }
        if (!StringUtils.hasText(candidate.getTemplate_id())) {
            return null;
        }
        return candidate;
    }

    private ReminderHistory loadReminderHistory(String orderNo, long nowMs) {
        ReminderHistory history = new ReminderHistory();
        if (!StringUtils.hasText(orderNo) || subscribeQuotaService == null) {
            return history;
        }
        List<SubscribeSendLog> logs = subscribeQuotaService.listSendLogs(orderNo, null, SCENE_ORDER_UNPAID, "SUCCESS", 20);
        if (logs == null || logs.isEmpty()) {
            return history;
        }
        Date latest = null;
        String latestOperator = null;
        int count = 0;
        for (SubscribeSendLog entry : logs) {
            if (entry == null || !"SUCCESS".equalsIgnoreCase(entry.getSend_status())) {
                continue;
            }
            count++;
            if (entry.getCreated_at() != null && (latest == null || entry.getCreated_at().after(latest))) {
                latest = entry.getCreated_at();
                latestOperator = extractOperator(entry.getPayload_summary());
            }
        }
        history.sentCount = count;
        history.lastOperator = latestOperator;
        if (latest != null) {
            history.lastSentAt = formatDateTime(latest, SECOND_FMT);
            long elapsedMs = nowMs - latest.getTime();
            long remainingMs = COOLDOWN_MILLIS - elapsedMs;
            if (remainingMs > 0) {
                history.cooldownRemainingSeconds = (remainingMs + 999L) / 1000L;
                history.nextAllowedAt = formatDateTime(new Date(latest.getTime() + COOLDOWN_MILLIS), MINUTE_FMT);
            }
        }
        return history;
    }

    private void recordSkippedNoQuotaLog(String orderNo, String openid, String templateId, String operator) {
        if (sendLogMapper == null) {
            return;
        }
        try {
            SubscribeSendLog entry = new SubscribeSendLog();
            entry.setBiz_no(orderNo);
            entry.setOpenid(openid);
            entry.setScene_code(SCENE_ORDER_UNPAID);
            entry.setTemplate_id(templateId);
            entry.setSend_status("SKIPPED_NO_QUOTA");
            entry.setErrcode(43101);
            entry.setErrmsg("用户无可用待支付提醒订阅额度");
            entry.setQuota_before(0);
            entry.setQuota_after(0);
            entry.setDuration_ms(0L);
            entry.setPayload_summary("operator=" + operator + ", skipped=NO_SUBSCRIBE_QUOTA");
            entry.setCreated_at(new Date());
            sendLogMapper.insert(entry);
        } catch (Exception e) {
            log.warn("[unpaid-reminder] failed to record SKIPPED_NO_QUOTA log order_no={}: {}", orderNo, e.getMessage());
        }
    }

    private ContactInfo resolveContactInfo(Order order) {
        String phone = order.getMember_phone() != null ? order.getMember_phone().trim() : "";
        String name = "";
        if (userService != null && StringUtils.hasText(order.getOpenid())) {
            try {
                User user = userService.getOne(new QueryWrapper<User>()
                        .eq("openid", order.getOpenid().trim())
                        .last("LIMIT 1"));
                if (user != null) {
                    if (!StringUtils.hasText(phone) && StringUtils.hasText(user.getPhone())) {
                        phone = user.getPhone().trim();
                    }
                    if (StringUtils.hasText(user.getName())) {
                        name = user.getName().trim();
                    } else if (StringUtils.hasText(user.getNickname())) {
                        name = user.getNickname().trim();
                    }
                }
            } catch (Exception e) {
                log.debug("[unpaid-reminder] lookup user contact failed: {}", e.getMessage());
            }
        }
        return new ContactInfo(phone, name);
    }

    private Map<String, Object> buildTemplateVariables(Order order) {
        Map<String, Object> vars = new LinkedHashMap<>();
        double payable = resolvePayableAmount(order);
        String shopName = "门店";
        if (shopService != null && order.getShop_id() != null) {
            try {
                Shop shop = shopService.getById(order.getShop_id());
                if (shop != null && StringUtils.hasText(shop.getName())) {
                    shopName = shop.getName().trim();
                }
            } catch (Exception ignored) {
            }
        }
        Date effectiveOrderTime = order.getOrder_time() != null ? order.getOrder_time() : new Date();
        String orderTimeStr = formatDateTime(effectiveOrderTime, MINUTE_FMT);
        String billDateStr = formatDateTime(effectiveOrderTime, BILL_DATE_FMT);
        String amountStr = String.format(Locale.ROOT, "%.2f元", payable);
        vars.put("order_no", order.getOrder_no() != null ? order.getOrder_no().trim() : "");
        vars.put("order_amount", amountStr);
        vars.put("pay_amount", amountStr);
        vars.put("shop_name", shopName);
        vars.put("order_time", orderTimeStr);
        vars.put("bill_date", billDateStr);
        vars.put("table_number", order.getTable_number() != null ? order.getTable_number().trim() : "");
        vars.put("pickup_code", order.getOrderNumber() != null ? String.valueOf(order.getOrderNumber()) : String.valueOf(order.getId()));
        vars.put("remark", "您的订单尚未支付，请尽快完成支付");
        return vars;
    }

    private Map<String, Object> renderWechatPayloadData(SubscribeSceneTemplate template, Map<String, Object> variables) {
        if (subscribeQuotaService != null && StringUtils.hasText(template.getParam_mapping_json())) {
            Map<String, Object> rendered = subscribeQuotaService.renderTemplateDataByMapping(
                    template.getParam_mapping_json(), variables);
            if (rendered != null && !rendered.isEmpty()) {
                return rendered;
            }
        }
        Map<String, Object> fallback = new LinkedHashMap<>();
        fallback.put("thing1", Collections.singletonMap("value", truncate(String.valueOf(variables.getOrDefault("shop_name", "门店")), 20)));
        fallback.put("character_string3", Collections.singletonMap("value", String.valueOf(variables.getOrDefault("order_no", ""))));
        fallback.put("amount2", Collections.singletonMap("value", String.valueOf(variables.getOrDefault("order_amount", "0.00元"))));
        fallback.put("time7", Collections.singletonMap("value", String.valueOf(variables.getOrDefault("order_time", ""))));
        fallback.put("time9", Collections.singletonMap("value", String.valueOf(variables.getOrDefault("bill_date", ""))));
        return fallback;
    }

    protected Map<?, ?> postWechatSubscribeSend(String accessToken, Map<String, Object> requestBody) {
        if (restTemplate == null) {
            throw new IllegalStateException("RestTemplate 未配置");
        }
        String url = "https://api.weixin.qq.com/cgi-bin/message/subscribe/send?access_token=" + accessToken;
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);
        return restTemplate.postForObject(url, entity, Map.class);
    }

    protected String fetchStableAccessToken() {
        TokenEntry cached = tokenCache.get("access_token");
        if (cached != null && cached.isValid()) {
            return cached.token;
        }
        if (!StringUtils.hasText(appid) || !StringUtils.hasText(appsecret) || restTemplate == null) {
            return null;
        }
        try {
            String url = "https://api.weixin.qq.com/cgi-bin/stable_token";
            Map<String, Object> body = new HashMap<>();
            body.put("grant_type", "client_credential");
            body.put("appid", appid.trim());
            body.put("secret", appsecret.trim());
            body.put("force_refresh", false);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);

            Map<?, ?> resp = restTemplate.postForObject(url, entity, Map.class);
            if (resp != null && resp.get("access_token") instanceof String) {
                String token = ((String) resp.get("access_token")).trim();
                if (!token.isEmpty()) {
                    Number expiresIn = resp.get("expires_in") instanceof Number ? (Number) resp.get("expires_in") : 7200;
                    long ttl = Math.max(300L, expiresIn.longValue() - 300L) * 1000L;
                    tokenCache.put("access_token", new TokenEntry(token, ttl));
                    return token;
                }
            }
        } catch (Exception e) {
            log.warn("[unpaid-reminder] fetchStableAccessToken error: {}", e.getMessage());
        }
        return null;
    }

    static boolean isUnpaidOrder(Order order) {
        if (order == null || !StringUtils.hasText(order.getTransac_status())) {
            return false;
        }
        String status = order.getTransac_status().trim().toLowerCase(Locale.ROOT);
        return "unsettled".equals(status) || "unpay".equals(status);
    }

    static double resolvePayableAmount(Order order) {
        double net = OrderNetRevenue.netRevenueYuan(order);
        if (net > 0d) {
            return Math.round(net * 100.0) / 100.0;
        }
        double sett = order.getSett_amount() != null ? order.getSett_amount() : 0d;
        return Math.round(Math.max(0d, sett) * 100.0) / 100.0;
    }

    static String resolveOrderChannelLabel(Order order) {
        String ch = order.getOrder_channel() != null ? order.getOrder_channel().trim().toLowerCase(Locale.ROOT) : "";
        if ("miniprogram".equals(ch) || "wechat".equals(ch) || "mp".equals(ch)) {
            return "微信小程序";
        }
        if ("cashier".equals(ch) || "pos".equals(ch)) {
            return "收银台";
        }
        return StringUtils.hasText(order.getOpenid()) ? "微信小程序" : "收银台";
    }

    static String maskPhone(String phone) {
        if (!StringUtils.hasText(phone)) {
            return "";
        }
        String clean = phone.trim();
        if (clean.length() >= 7) {
            return clean.substring(0, 3) + "****" + clean.substring(clean.length() - 4);
        }
        if (clean.length() > 2) {
            return clean.charAt(0) + "***" + clean.charAt(clean.length() - 1);
        }
        return "***";
    }

    static String maskCustomerName(String name) {
        if (!StringUtils.hasText(name)) {
            return "";
        }
        String clean = name.trim();
        if (clean.length() == 1) {
            return clean;
        }
        if (clean.length() == 2) {
            return clean.charAt(0) + "*";
        }
        return clean.charAt(0) + "**";
    }

    private static String extractOperator(String summary) {
        if (!StringUtils.hasText(summary)) {
            return "";
        }
        int idx = summary.indexOf("operator=");
        if (idx < 0) {
            return "";
        }
        int start = idx + "operator=".length();
        int end = summary.indexOf(',', start);
        return (end > start ? summary.substring(start, end) : summary.substring(start)).trim();
    }

    private static String formatDateTime(Date date, DateTimeFormatter fmt) {
        return ZonedDateTime.ofInstant(Instant.ofEpochMilli(date.getTime()), SHOP_ZONE).format(fmt);
    }

    private static String truncate(String val, int maxLen) {
        if (val == null) return "";
        String t = val.trim();
        return t.length() <= maxLen ? t : t.substring(0, maxLen);
    }

    private static class ContactInfo {
        final String phone;
        final String name;

        ContactInfo(String phone, String name) {
            this.phone = phone != null ? phone : "";
            this.name = name != null ? name : "";
        }
    }

    private static class ReminderHistory {
        int sentCount = 0;
        long cooldownRemainingSeconds = 0L;
        String lastSentAt = null;
        String nextAllowedAt = null;
        String lastOperator = null;
    }
}
