package com.lanf.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.config.InviteFirstOrderRewardSettings;
import com.lanf.config.RechargeTierSettings;
import com.lanf.payment.service.PaymentNinefoldService;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import com.lanf.payment.service.PaymentCapabilityService;
import com.lanf.service.IOrderService;
import com.lanf.service.IShopService;
import com.lanf.service.IWechatSubscribeQuotaService;
import com.lanf.util.ShopChainSupport;
import com.lanf.entity.SystemConfig;
import com.lanf.mapper.SystemConfigMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * C 端系统配置接口（openapi 可选项）。
 */
@RestController
@RequestMapping("/config")
public class AppConfigController {

    @Autowired
    private SystemConfigMapper systemConfigMapper;
    @Autowired
    private PaymentNinefoldService paymentNinefoldService;
    @Autowired
    private InviteFirstOrderRewardSettings inviteFirstOrderRewardSettings;
    @Autowired
    private RechargeTierSettings rechargeTierSettings;
    @Autowired(required = false)
    private com.lanf.saas.miniprogram.service.WechatMiniProgramCredentialResolver miniProgramCredentialResolver;
    @Autowired(required = false)
    private com.lanf.saas.miniprogram.service.MiniProgramOrderControlService miniProgramOrderControlService;
    @Autowired
    private PaymentCapabilityService paymentCapabilityService;
    @Autowired
    private IShopService shopService;
    @Autowired
    private IOrderService orderService;
    @Autowired(required = false)
    private IWechatSubscribeQuotaService subscribeQuotaService;
    @Autowired
    private HttpServletRequest httpServletRequest;
    @Value("${weixin.notify-url:}")
    private String parkingUrl;
    @Value("${weixin.subscribe-templates.order-status:}")
    private String orderStatusTemplateId;
    @Value("${weixin.subscribe-templates.pickup-notice:}")
    private String pickupNoticeTemplateId;
    @Value("${weixin.subscribe-templates.coupon-granted:}")
    private String couponGrantedTemplateId;
    @Value("${weixin.subscribe-templates.coupon-expiring:}")
    private String couponExpiringTemplateId;

    @GetMapping("/contact")
    public R contact() {
        String phone = getConfigOrDefault("contact.phone", "");
        String workTime = getConfigOrDefault("contact.workTime", "");
        String parking = getConfigOrDefault("contact.parkingUrl", parkingUrl);
        return R.ok()
                .put("contactPhone", phone)
                .put("workTime", workTime)
                .put("parkingUrl", parking);
    }

    /** 租户微信小程序接入状态、自助点餐与线上支付能力只读查询（不暴露任何密钥）。 */
    @GetMapping("/miniprogram-status")
    public R miniprogramStatus(@RequestParam(name = "shop_id", required = false) Integer shopId,
                               @RequestParam(name = "shop_code", required = false) String shopCode) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (miniProgramCredentialResolver == null) {
            out.put("configured", false);
            out.put("enabled", false);
            out.put("source", "UNAVAILABLE");
        } else {
            com.lanf.saas.miniprogram.service.WechatMiniProgramCredentialResolver.ResolvedCredentials creds =
                    miniProgramCredentialResolver.resolveForCurrentContext();
            out.put("configured", creds.isUsable());
            out.put("enabled", creds.isUsable());
            out.put("source", creds.getSource());
            out.put("miniProgramName", creds.getMiniProgramName());
            out.put("envVersion", creds.getEnvVersion());
            if (!creds.isUsable()) {
                out.put("message", creds.getReason());
            }
        }
        try {
            Integer resolvedShopId = ShopChainSupport.resolveShopChainPreferParam(
                    httpServletRequest, shopId, shopCode != null ? shopCode.trim() : null,
                    shopService::requireActiveShopIdByCode);
            if (resolvedShopId != null && resolvedShopId > 0) {
                out.put("shopId", resolvedShopId);
                if (miniProgramOrderControlService != null) {
                    out.putAll(miniProgramOrderControlService.toMap(resolvedShopId));
                }
                if (paymentCapabilityService != null) {
                    PaymentCapabilityService.ResolvedCapability cap = paymentCapabilityService.resolve(resolvedShopId);
                    out.put("onlinePayEnabled", cap.miniProgramPayEnabled);
                    out.put("wechatPayEnabled", cap.miniProgramPayEnabled && cap.miniProgramWechatEnabled);
                    out.put("balancePayEnabled", cap.miniProgramPayEnabled && cap.miniProgramBalanceEnabled);
                    out.put("alipayPayEnabled", cap.miniProgramPayEnabled && cap.miniProgramAlipayEnabled);
                    out.put("payDisabledMessage", cap.disabledMessage);
                }
            }
        } catch (Exception ignored) {
            // 门店上下文未指定时仍返回租户级小程序接入状态
        }
        return R.ok(out);
    }

    /** Template IDs used by wx.requestSubscribeMessage. */
    @GetMapping("/subscribe-templates")
    public R subscribeTemplates() {
        String orderStatus = getConfigOrDefault("weixin.subscribeTemplates.orderStatus", orderStatusTemplateId);
        String pickupNotice = getConfigOrDefault("weixin.subscribeTemplates.pickupNotice", pickupNoticeTemplateId);
        Map<String, String> templates = new LinkedHashMap<>();
        String couponGranted = getConfigOrDefault("weixin.subscribeTemplates.couponGranted",
                couponGrantedTemplateId != null ? couponGrantedTemplateId : "");
        String couponExpiring = getConfigOrDefault("weixin.subscribeTemplates.couponExpiring",
                couponExpiringTemplateId != null ? couponExpiringTemplateId : "");
        String couponReceived = getConfigOrDefault("weixin.subscribeTemplates.couponReceived", "");
        String orderDelivery = getConfigOrDefault("weixin.subscribeTemplates.orderDelivery", "");
        String takeoutOrder = getConfigOrDefault("weixin.subscribeTemplates.takeoutOrder", "");
        String pointsChange = getConfigOrDefault("weixin.subscribeTemplates.pointsChange", "");
        String lotteryResult = getConfigOrDefault("weixin.subscribeTemplates.lotteryResult", "");
        String refundResult = getConfigOrDefault("weixin.subscribeTemplates.refundResult", "");

        if (subscribeQuotaService != null) {
            if (!StringUtils.hasText(orderStatus) || "your_order_status_template_id".equals(orderStatus)) {
                com.lanf.entity.SubscribeSceneTemplate st = subscribeQuotaService.getActiveTemplateByScene("ORDER_STATUS");
                if (st != null && StringUtils.hasText(st.getTemplate_id())) orderStatus = st.getTemplate_id().trim();
            }
            if (!StringUtils.hasText(pickupNotice) || "your_pickup_notice_template_id".equals(pickupNotice)) {
                com.lanf.entity.SubscribeSceneTemplate st = subscribeQuotaService.getActiveTemplateByScene("ORDER_PICKUP");
                if (st != null && StringUtils.hasText(st.getTemplate_id())) pickupNotice = st.getTemplate_id().trim();
            }
            if (!StringUtils.hasText(couponExpiring) || "c0up0n_expiring_template_id_placeholder_001".equals(couponExpiring)) {
                com.lanf.entity.SubscribeSceneTemplate st = subscribeQuotaService.getActiveTemplateByScene("COUPON_EXPIRING");
                if (st != null && StringUtils.hasText(st.getTemplate_id())) couponExpiring = st.getTemplate_id().trim();
            }
            if (!StringUtils.hasText(couponReceived)) {
                com.lanf.entity.SubscribeSceneTemplate st = subscribeQuotaService.getActiveTemplateByScene("COUPON_RECEIVED");
                if (st != null && StringUtils.hasText(st.getTemplate_id())) couponReceived = st.getTemplate_id().trim();
            }
            if (!StringUtils.hasText(couponGranted) && StringUtils.hasText(couponReceived)) {
                couponGranted = couponReceived;
            }
            if (!StringUtils.hasText(orderDelivery)) {
                com.lanf.entity.SubscribeSceneTemplate st = subscribeQuotaService.getActiveTemplateByScene("ORDER_DELIVERY");
                if (st != null && StringUtils.hasText(st.getTemplate_id())) orderDelivery = st.getTemplate_id().trim();
            }
            if (!StringUtils.hasText(takeoutOrder)) {
                com.lanf.entity.SubscribeSceneTemplate st = subscribeQuotaService.getActiveTemplateByScene("TAKEOUT_ORDER");
                if (st != null && StringUtils.hasText(st.getTemplate_id())) takeoutOrder = st.getTemplate_id().trim();
            }
            if (!StringUtils.hasText(pointsChange)) {
                com.lanf.entity.SubscribeSceneTemplate st = subscribeQuotaService.getActiveTemplateByScene("POINTS_CHANGE");
                if (st != null && StringUtils.hasText(st.getTemplate_id())) pointsChange = st.getTemplate_id().trim();
            }
            if (!StringUtils.hasText(lotteryResult)) {
                com.lanf.entity.SubscribeSceneTemplate st = subscribeQuotaService.getActiveTemplateByScene("LOTTERY_RESULT");
                if (st != null && StringUtils.hasText(st.getTemplate_id())) lotteryResult = st.getTemplate_id().trim();
            }
            if (!StringUtils.hasText(refundResult)) {
                com.lanf.entity.SubscribeSceneTemplate st = subscribeQuotaService.getActiveTemplateByScene("REFUND_RESULT");
                if (st != null && StringUtils.hasText(st.getTemplate_id())) refundResult = st.getTemplate_id().trim();
            }
        }

        templates.put("orderStatus", orderStatus);
        templates.put("pickupNotice", pickupNotice);
        templates.put("couponGranted", couponGranted);
        templates.put("couponReceived", couponReceived != null ? couponReceived : couponGranted);
        templates.put("couponExpiring", couponExpiring);
        templates.put("orderDelivery", orderDelivery != null ? orderDelivery : "");
        templates.put("takeoutOrder", takeoutOrder != null ? takeoutOrder : "");
        templates.put("pointsChange", pointsChange != null ? pointsChange : "");
        templates.put("lotteryResult", lotteryResult != null ? lotteryResult : "");
        templates.put("refundResult", refundResult != null ? refundResult : "");

        List<String> templateIds = Arrays.asList(orderStatus, pickupNotice);
        return R.ok().put("templates", templates).put("tmplIds", templateIds)
                .put("subscribeTemplateId1", orderStatus).put("subscribeTemplateId2", pickupNotice);
    }

    @GetMapping("/app")
    public R app() {
        return R.ok()
                .put("privacyVersion", getConfigOrDefault("app.privacyVersion", "1.0.0"))
                .put("serviceVersion", getConfigOrDefault("app.serviceVersion", "1.0.0"))
                .put("parkingUrl", getConfigOrDefault("contact.parkingUrl", parkingUrl));
    }

    /**
     * 微信统一下单夜间九折规则（只读，按门店；修改走 {@code PUT /admin/payment/ninefold} 或兼容 {@code PUT /admin/config/wechat-prepay-ninefold}）。
     */
    @GetMapping("/wechat-prepay-ninefold")
    public R wechatPrepayNinefold(@RequestParam(name = "shop_id", required = false) Integer shopId,
                                  @RequestParam(name = "shop_code", required = false) String shopCode,
                                  @RequestParam(name = "order_no", required = false) String orderNo,
                                  @RequestParam(name = "orderNo", required = false) String orderNoCamel) {
        try {
            Integer resolved = resolvePaymentCapabilitiesShopId(shopId, shopCode, orderNo, orderNoCamel);
            return R.ok(paymentNinefoldService.toPublicMap(resolved));
        } catch (RuntimeException e) {
            return R.error(e.getMessage());
        }
    }

    /**
     * 邀请好友首单余额返利规则（只读；修改走 {@code PUT /admin/config/invite-first-order-balance-reward}）。
     */
    @GetMapping("/invite-first-order-balance-reward")
    public R inviteFirstOrderBalanceReward() {
        return R.ok(inviteFirstOrderRewardSettings.toPublicMap());
    }

    /**
     * 小程序会员充值预设档位、赠送规则与上下限（只读；修改走 {@code PUT /admin/config/recharge-tiers}）。
     */
    @GetMapping("/recharge-tiers")
    public R rechargeTiers() {
        return R.ok(rechargeTierSettings.toPublicMap());
    }

    /**
     * 门店支付能力（线上开关、渠道、线下收款码；含夜间九折只读配置）。
     * 订单详情等场景须按<strong>下单门店</strong>查询：传 {@code order_no}，或传与订单一致的 {@code shop_id}（优先于 {@code X-Shop-Id}）。
     */
    @GetMapping("/payment-capabilities")
    public R paymentCapabilities(@RequestParam(name = "shop_id", required = false) Integer shopId,
                                 @RequestParam(name = "shop_code", required = false) String shopCode,
                                 @RequestParam(name = "order_no", required = false) String orderNo,
                                 @RequestParam(name = "orderNo", required = false) String orderNoCamel) {
        try {
            Integer resolved = resolvePaymentCapabilitiesShopId(shopId, shopCode, orderNo, orderNoCamel);
            return R.ok(paymentCapabilityService.toPublicMap(resolved));
        } catch (RuntimeException e) {
            return R.error(e.getMessage());
        }
    }

    private Integer resolvePaymentCapabilitiesShopId(Integer shopId, String shopCode,
                                                     String orderNo, String orderNoCamel) {
        String on = firstNonBlank(orderNo, orderNoCamel);
        if (StringUtils.hasText(on)) {
            Order order = orderService.getOne(new QueryWrapper<Order>()
                    .eq("order_no", on.trim())
                    .orderByDesc("id")
                    .last("LIMIT 1"));
            if (order == null) {
                throw new RuntimeException("订单不存在");
            }
            Integer oid = order.getShop_id();
            return oid != null && oid > 0 ? oid : 1;
        }
        String code = shopCode != null ? shopCode.trim() : null;
        Integer resolved = ShopChainSupport.resolveShopChainPreferParam(httpServletRequest, shopId, code,
                shopService::requireActiveShopIdByCode);
        if (resolved == null) {
            resolved = 0;
        }
        return resolved;
    }

    private static String firstNonBlank(String a, String b) {
        if (StringUtils.hasText(a)) {
            return a.trim();
        }
        if (StringUtils.hasText(b)) {
            return b.trim();
        }
        return null;
    }

    private String getConfigOrDefault(String key, String def) {
        SystemConfig one = systemConfigMapper.selectOne(new QueryWrapper<SystemConfig>().eq("config_key", key));
        if (one == null || one.getConfig_value() == null) {
            return def;
        }
        return one.getConfig_value();
    }
}
