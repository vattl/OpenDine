package com.lanf.payment.support;

import com.lanf.config.RechargeTierSettings;
import com.lanf.entity.R;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * C 端微信充值「充送」档位校验（支持后台动态配置 {@link RechargeTierSettings}，未注入时回退默认固定档位）。
 */
public final class WxRechargeGiftTierValidator {

    public static final double MIN_YUAN = 50.00d;
    public static final double MAX_YUAN = 10000.00d;

    private static final Map<BigDecimal, BigDecimal> DEFAULT_GIFT_TIERS = giftTierMap();
    private static volatile RechargeTierSettings dynamicSettings;

    private WxRechargeGiftTierValidator() {
    }

    public static void bindDynamicSettings(RechargeTierSettings settings) {
        dynamicSettings = settings;
    }

    public static double minYuan() {
        RechargeTierSettings s = dynamicSettings;
        return s != null ? s.getMinYuan() : MIN_YUAN;
    }

    public static double maxYuan() {
        RechargeTierSettings s = dynamicSettings;
        return s != null ? s.getMaxYuan() : MAX_YUAN;
    }

    private static Map<BigDecimal, BigDecimal> giftTierMap() {
        Map<BigDecimal, BigDecimal> m = new LinkedHashMap<>();
        m.put(new BigDecimal("200.00"), new BigDecimal("10.00"));
        m.put(new BigDecimal("500.00"), new BigDecimal("50.00"));
        m.put(new BigDecimal("1000.00"), new BigDecimal("120.00"));
        m.put(new BigDecimal("5000.00"), new BigDecimal("750.00"));
        m.put(new BigDecimal("10000.00"), new BigDecimal("2000.00"));
        return Collections.unmodifiableMap(m);
    }

    /** @return 校验通过返回 null，否则返回 R.error */
    public static R validate(BigDecimal rechargeBd, BigDecimal giftBd) {
        if (giftBd == null || giftBd.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        RechargeTierSettings s = dynamicSettings;
        Map<BigDecimal, BigDecimal> activeMap = s != null ? s.getGiftTierMap() : DEFAULT_GIFT_TIERS;
        BigDecimal expected = activeMap.get(rechargeBd);
        if (expected == null) {
            if (activeMap.isEmpty()) {
                return R.error("当前未配置充值赠送活动档位，暂不支持赠送金额");
            }
            String tierDesc = activeMap.keySet().stream()
                    .map(bd -> bd.stripTrailingZeros().toPlainString())
                    .collect(Collectors.joining(" / "));
            return R.error("非活动档位不能使用赠送金额，活动本金为：" + tierDesc + " 元");
        }
        if (giftBd.compareTo(expected) != 0) {
            return R.error(String.format(
                    "赠送金额与活动规则不符：充值 %s 元应送 %s 元（当前赠送 %s 元）",
                    rechargeBd.toPlainString(), expected.toPlainString(), giftBd.toPlainString()));
        }
        return null;
    }
}
