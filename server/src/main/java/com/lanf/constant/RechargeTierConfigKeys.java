package com.lanf.constant;

/**
 * 小程序会员充值档位与上下限配置键（持久化于 {@code t_system_config}）。
 * 运营后台 {@code /admin/config/recharge-tiers}；C 端只读 {@code /config/recharge-tiers}。
 */
public final class RechargeTierConfigKeys {

    public static final String TIERS = "recharge.tiers";
    public static final String MIN_YUAN = "recharge.minYuan";
    public static final String MAX_YUAN = "recharge.maxYuan";
    public static final String CUSTOM_ENABLED = "recharge.customEnabled";

    private RechargeTierConfigKeys() {
    }
}
