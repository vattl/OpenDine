package com.lanf.saas.miniprogram.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.SystemConfig;
import com.lanf.mapper.SystemConfigMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 门店级小程序自助点餐控制服务（持久化于 t_system_config，按 shop_id 隔离，支持 0 号全局默认回退）。
 * 与门店总营业状态（t_shop.ordering_open）解耦：关闭「小程序自助点餐」后，仅拦截 C 端小程序点餐与加菜，
 * 不影响收银台正常点单与结账。
 */
@Service
public class MiniProgramOrderControlService {

    private static final Logger log = LoggerFactory.getLogger(MiniProgramOrderControlService.class);
    private static final long CACHE_TTL_MS = 10_000L;

    public static final String KEY_ORDER_ENABLED = "miniprogram.order.enabled";
    public static final String KEY_DINE_IN_ENABLED = "miniprogram.order.dine_in.enabled";
    public static final String KEY_PICKUP_ENABLED = "miniprogram.order.pickup.enabled";
    public static final String KEY_CLOSED_MESSAGE = "miniprogram.order.closed_message";

    public static final String DEFAULT_CLOSED_MESSAGE = "当前门店暂未开放小程序点餐，请联系服务员点单";

    public static final class OrderControlState {
        private final boolean orderEnabled;
        private final boolean dineInEnabled;
        private final boolean pickupEnabled;
        private final String closedMessage;

        public OrderControlState(boolean orderEnabled,
                                 boolean dineInEnabled,
                                 boolean pickupEnabled,
                                 String closedMessage) {
            this.orderEnabled = orderEnabled;
            this.dineInEnabled = dineInEnabled;
            this.pickupEnabled = pickupEnabled;
            this.closedMessage = StringUtils.hasText(closedMessage)
                    ? closedMessage.trim()
                    : DEFAULT_CLOSED_MESSAGE;
        }

        public static OrderControlState defaultOpen() {
            return new OrderControlState(true, true, true, DEFAULT_CLOSED_MESSAGE);
        }

        public boolean isOrderEnabled() { return orderEnabled; }
        public boolean isDineInEnabled() { return dineInEnabled; }
        public boolean isPickupEnabled() { return pickupEnabled; }
        public String getClosedMessage() { return closedMessage; }
    }

    private static final class CacheEntry {
        final OrderControlState state;
        final long expiresAt;

        CacheEntry(OrderControlState state, long ttlMs) {
            this.state = state;
            this.expiresAt = System.currentTimeMillis() + ttlMs;
        }

        boolean isValid() {
            return System.currentTimeMillis() < expiresAt;
        }
    }

    private final SystemConfigMapper systemConfigMapper;
    private final ConcurrentHashMap<Integer, CacheEntry> cache = new ConcurrentHashMap<>();

    @Autowired
    public MiniProgramOrderControlService(@Autowired(required = false) SystemConfigMapper systemConfigMapper) {
        this.systemConfigMapper = systemConfigMapper;
    }

    public void evictShop(Integer shopId) {
        if (shopId == null || shopId <= 0) {
            cache.clear();
            return;
        }
        cache.remove(shopId);
    }

    public OrderControlState resolve(Integer shopId) {
        int sid = shopId != null && shopId > 0 ? shopId : 0;
        CacheEntry cached = cache.get(sid);
        if (cached != null && cached.isValid()) {
            return cached.state;
        }
        OrderControlState loaded = loadFromDb(sid);
        cache.put(sid, new CacheEntry(loaded, CACHE_TTL_MS));
        return loaded;
    }

    public boolean isOrderEnabled(Integer shopId) {
        return resolve(shopId).isOrderEnabled();
    }

    /**
     * 校验 C 端小程序下单/加菜是否放行；允许返回 null，拦截返回面向顾客的提示语。
     */
    public String checkOrderAllowed(Integer shopId, String diningType) {
        OrderControlState state = resolve(shopId);
        if (!state.isOrderEnabled()) {
            return state.getClosedMessage();
        }
        String dt = diningType != null ? diningType.trim() : "";
        if ("堂食".equals(dt) && !state.isDineInEnabled()) {
            return "当前门店暂未开放小程序堂食扫码点餐，请联系服务员点单";
        }
        if ("打包".equals(dt) && !state.isPickupEnabled()) {
            return "当前门店暂未开放小程序打包自提点餐";
        }
        return null;
    }

    public Map<String, Object> toMap(Integer shopId) {
        OrderControlState st = resolve(shopId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("miniProgramOrderEnabled", st.isOrderEnabled());
        m.put("dineInEnabled", st.isDineInEnabled());
        m.put("pickupEnabled", st.isPickupEnabled());
        m.put("miniProgramOrderClosedMessage", st.getClosedMessage());
        return m;
    }

    public OrderControlState saveForShop(int shopId,
                                         Boolean miniProgramOrderEnabled,
                                         Boolean dineInEnabled,
                                         Boolean pickupEnabled,
                                         String closedMessage) {
        int sid = Math.max(0, shopId);
        if (systemConfigMapper != null) {
            if (miniProgramOrderEnabled != null) {
                upsertConfig(sid, KEY_ORDER_ENABLED, miniProgramOrderEnabled ? "true" : "false", "小程序自助点餐总开关");
            }
            if (dineInEnabled != null) {
                upsertConfig(sid, KEY_DINE_IN_ENABLED, dineInEnabled ? "true" : "false", "小程序堂食扫码点餐开关");
            }
            if (pickupEnabled != null) {
                upsertConfig(sid, KEY_PICKUP_ENABLED, pickupEnabled ? "true" : "false", "小程序打包自提点餐开关");
            }
            if (closedMessage != null) {
                String clean = closedMessage.trim();
                if (clean.length() > 120) {
                    clean = clean.substring(0, 120);
                }
                if (clean.isEmpty()) {
                    clean = DEFAULT_CLOSED_MESSAGE;
                }
                upsertConfig(sid, KEY_CLOSED_MESSAGE, clean, "关闭小程序点餐时的顾客提示语");
            }
        }
        evictShop(sid);
        return resolve(sid);
    }

    private OrderControlState loadFromDb(int shopId) {
        if (systemConfigMapper == null) {
            return OrderControlState.defaultOpen();
        }
        try {
            Map<String, String> globalMap = new LinkedHashMap<>();
            Map<String, String> shopMap = new LinkedHashMap<>();
            List<SystemConfig> rows = systemConfigMapper.selectList(
                    new QueryWrapper<SystemConfig>()
                            .in("shop_id", shopId == 0 ? java.util.Collections.singletonList(0) : java.util.Arrays.asList(0, shopId))
                            .in("config_key", java.util.Arrays.asList(
                                    KEY_ORDER_ENABLED,
                                    KEY_DINE_IN_ENABLED,
                                    KEY_PICKUP_ENABLED,
                                    KEY_CLOSED_MESSAGE)));
            if (rows != null) {
                for (SystemConfig row : rows) {
                    if (row == null || !StringUtils.hasText(row.getConfig_key())) {
                        continue;
                    }
                    if (Integer.valueOf(0).equals(row.getShop_id())) {
                        globalMap.put(row.getConfig_key(), row.getConfig_value());
                    } else if (Integer.valueOf(shopId).equals(row.getShop_id())) {
                        shopMap.put(row.getConfig_key(), row.getConfig_value());
                    }
                }
            }
            boolean orderEnabled = parseBool(pick(shopMap, globalMap, KEY_ORDER_ENABLED), true);
            boolean dineInEnabled = parseBool(pick(shopMap, globalMap, KEY_DINE_IN_ENABLED), true);
            boolean pickupEnabled = parseBool(pick(shopMap, globalMap, KEY_PICKUP_ENABLED), true);
            String msg = pick(shopMap, globalMap, KEY_CLOSED_MESSAGE);
            return new OrderControlState(orderEnabled, dineInEnabled, pickupEnabled, msg);
        } catch (Exception e) {
            log.warn("读取门店 {} 小程序点餐控制开关失败，按默认开放放行: {}", shopId, e.getMessage());
            return OrderControlState.defaultOpen();
        }
    }

    private void upsertConfig(int shopId, String key, String value, String remark) {
        SystemConfig existing = systemConfigMapper.selectOne(
                new QueryWrapper<SystemConfig>()
                        .eq("shop_id", shopId)
                        .eq("config_key", key)
                        .last("LIMIT 1"));
        if (existing != null) {
            existing.setConfig_value(value);
            if (!StringUtils.hasText(existing.getRemark())) {
                existing.setRemark(remark);
            }
            systemConfigMapper.updateById(existing);
        } else {
            SystemConfig row = new SystemConfig();
            row.setShop_id(shopId);
            row.setConfig_key(key);
            row.setConfig_value(value);
            row.setRemark(remark);
            systemConfigMapper.insert(row);
        }
    }

    private static String pick(Map<String, String> shopMap, Map<String, String> globalMap, String key) {
        if (shopMap.containsKey(key) && shopMap.get(key) != null) {
            return shopMap.get(key);
        }
        return globalMap.get(key);
    }

    private static boolean parseBool(String raw, boolean fallback) {
        if (!StringUtils.hasText(raw)) {
            return fallback;
        }
        String s = raw.trim();
        if ("1".equals(s) || "true".equalsIgnoreCase(s) || "yes".equalsIgnoreCase(s)) {
            return true;
        }
        if ("0".equals(s) || "false".equalsIgnoreCase(s) || "no".equalsIgnoreCase(s)) {
            return false;
        }
        return fallback;
    }
}
