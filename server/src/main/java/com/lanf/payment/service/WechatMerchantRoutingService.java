package com.lanf.payment.service;

import com.lanf.payment.PaymentChannels;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 服务端商户路由；客户端/订单历史 merchantId 不得决定新交易的资金去向。
 * 规则权威唯一收敛至 t_payment_routing_rule；
 * 未设置任何规则或未命中规则时，资金 100% 确定性归入默认主商户（"1" / "default"）。
 */
@Service
public class WechatMerchantRoutingService {
    private static final Logger log = LoggerFactory.getLogger(WechatMerchantRoutingService.class);
    @Autowired private PaymentMerchantConfigService configService;
    @Autowired(required = false) private PaymentRoutingRuleService routingRuleService;
    @Autowired(required = false) private com.lanf.payment.routing.PaymentRoutingRuleMatcher ruleMatcher;

    /**
     * 全渠道完整路由入口（包含菜品明细与下单时段）。
     */
    public String route(com.lanf.payment.routing.PaymentRoutingContext ctx) {
        if (ctx == null) {
            return routeToken("default");
        }
        int shopId = ctx.shopId != null ? ctx.shopId : 0;

        // 1. 评估门店多条件规则链 (t_payment_routing_rule)
        if (routingRuleService != null && ruleMatcher != null) {
            try {
                List<com.lanf.payment.entity.PaymentRoutingRuleEntity> rules =
                        routingRuleService.listRuntimeRules(shopId, PaymentChannels.WECHAT);
                for (com.lanf.payment.entity.PaymentRoutingRuleEntity rule : rules) {
                    if (ruleMatcher.isMatch(rule.getConditions_json(), rule.getMatch_mode(), ctx)) {
                        String target = rule.getTarget_merchant_key();
                        if (StringUtils.hasText(target)) {
                            if (configService.isMerchantPayReady(shopId, PaymentChannels.WECHAT, target)) {
                                log.info("命中商户分流规则: shopId={}, ruleName={}, targetKey={}",
                                        shopId, rule.getRule_name(), target);
                                return routeToken(target);
                            } else {
                                log.warn("商户分流规则 [{}] 目标商户 [{}] 未就绪，自动跳过尝试下一条规则",
                                        rule.getRule_name(), target);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                log.error("评估商户分流路由规则异常，回退默认主商户 shopId={}: {}", shopId, e.getMessage());
            }
        }

        // 2. 未设置规则或未命中任何规则时，严格归入默认主商户 ("1" / "default")，绝不暗中进入小额/其他商户
        return routeToken("default");
    }

    /**
     * 保持向下兼容的轻量重载。
     */
    public String route(int shopId, double paidYuan, String diningType, String currentMerchantId) {
        com.lanf.payment.routing.PaymentRoutingContext ctx =
                new com.lanf.payment.routing.PaymentRoutingContext(shopId, paidYuan, diningType, currentMerchantId);
        return route(ctx);
    }

    private static String routeToken(String key) {
        if ("default".equals(key) || "1".equals(key)) return "1";
        if ("small_amount".equals(key) || "2".equals(key)) return "2";
        return key;
    }
}
