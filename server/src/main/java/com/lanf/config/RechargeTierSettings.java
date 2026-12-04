package com.lanf.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.constant.RechargeTierConfigKeys;
import com.lanf.payment.support.WxRechargeGiftTierValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 小程序会员充值预设档位、赠送规则与单笔金额上下限配置（运行时动态生效，持久化于 {@code t_system_config}）。
 */
@Component
public class RechargeTierSettings {

    private static final Logger log = LoggerFactory.getLogger(RechargeTierSettings.class);
    private static final ObjectMapper OM = new ObjectMapper();
    public static final int MAX_TIER_COUNT = 20;

    public static final class Tier {
        private final BigDecimal amount;
        private final BigDecimal gift;

        public Tier(BigDecimal amount, BigDecimal gift) {
            this.amount = amount.setScale(2, RoundingMode.HALF_UP);
            this.gift = gift.setScale(2, RoundingMode.HALF_UP);
        }

        public BigDecimal getAmount() {
            return amount;
        }

        public BigDecimal getGift() {
            return gift;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("amount", stripZero(amount));
            m.put("gift", stripZero(gift));
            return m;
        }
    }

    private volatile double minYuan = WxRechargeGiftTierValidator.MIN_YUAN;
    private volatile double maxYuan = WxRechargeGiftTierValidator.MAX_YUAN;
    private volatile boolean customEnabled = true;
    private volatile List<Tier> tiers = defaultTiers();

    @PostConstruct
    public void bindValidator() {
        WxRechargeGiftTierValidator.bindDynamicSettings(this);
    }

    public static List<Tier> defaultTiers() {
        List<Tier> list = new ArrayList<>();
        list.add(new Tier(new BigDecimal("100"), BigDecimal.ZERO));
        list.add(new Tier(new BigDecimal("200"), new BigDecimal("10")));
        list.add(new Tier(new BigDecimal("500"), new BigDecimal("50")));
        list.add(new Tier(new BigDecimal("1000"), new BigDecimal("120")));
        list.add(new Tier(new BigDecimal("5000"), new BigDecimal("750")));
        list.add(new Tier(new BigDecimal("10000"), new BigDecimal("2000")));
        return Collections.unmodifiableList(list);
    }

    public double getMinYuan() {
        return minYuan;
    }

    public double getMaxYuan() {
        return maxYuan;
    }

    public boolean isCustomEnabled() {
        return customEnabled;
    }

    public List<Tier> getTiers() {
        return tiers;
    }

    public Map<BigDecimal, BigDecimal> getGiftTierMap() {
        Map<BigDecimal, BigDecimal> out = new LinkedHashMap<>();
        for (Tier t : tiers) {
            if (t.getGift().compareTo(BigDecimal.ZERO) > 0) {
                out.put(t.getAmount(), t.getGift());
            }
        }
        return out;
    }

    public Map<String, Object> toPublicMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("minYuan", stripZero(BigDecimal.valueOf(minYuan).setScale(2, RoundingMode.HALF_UP)));
        m.put("maxYuan", stripZero(BigDecimal.valueOf(maxYuan).setScale(2, RoundingMode.HALF_UP)));
        m.put("customEnabled", customEnabled);
        List<Map<String, Object>> tierMaps = new ArrayList<>();
        for (Tier t : tiers) {
            tierMaps.add(t.toMap());
        }
        m.put("tiers", tierMaps);
        return m;
    }

    public String serializeTiersJson() {
        try {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Tier t : tiers) {
                out.add(t.toMap());
            }
            return OM.writeValueAsString(out);
        } catch (Exception e) {
            throw new IllegalStateException("序列化充值档位失败: " + e.getMessage(), e);
        }
    }

    public void setMinYuan(double minYuan) {
        if (!Double.isFinite(minYuan) || minYuan <= 0d) {
            throw new IllegalArgumentException("最低充值金额必须大于 0");
        }
        this.minYuan = BigDecimal.valueOf(minYuan).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    public void setMaxYuan(double maxYuan) {
        if (!Double.isFinite(maxYuan) || maxYuan <= 0d) {
            throw new IllegalArgumentException("最高充值金额必须大于 0");
        }
        this.maxYuan = BigDecimal.valueOf(maxYuan).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    public void setCustomEnabled(boolean customEnabled) {
        this.customEnabled = customEnabled;
    }

    public void setTiers(List<Tier> newTiers) {
        this.tiers = normalizeAndValidateTiers(newTiers);
    }

    public static List<Tier> parseTiersFromObject(Object raw) {
        if (raw == null) {
            throw new IllegalArgumentException("充值档位列表不能为空");
        }
        List<Map<String, Object>> list;
        if (raw instanceof List<?>) {
            list = new ArrayList<>();
            for (Object elem : (List<?>) raw) {
                if (elem instanceof Map<?, ?>) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> entry : ((Map<?, ?>) elem).entrySet()) {
                        if (entry.getKey() != null) {
                            row.put(entry.getKey().toString(), entry.getValue());
                        }
                    }
                    list.add(row);
                }
            }
        } else if (raw instanceof String) {
            String s = ((String) raw).trim();
            if (s.isEmpty()) {
                throw new IllegalArgumentException("充值档位 JSON 不能为空");
            }
            try {
                list = OM.readValue(s, new TypeReference<List<Map<String, Object>>>() {});
            } catch (Exception e) {
                throw new IllegalArgumentException("充值档位 JSON 格式错误");
            }
        } else {
            throw new IllegalArgumentException("充值档位格式错误");
        }

        List<Tier> parsed = new ArrayList<>();
        for (Map<String, Object> row : list) {
            BigDecimal amount = toBigDecimal(row.get("amount"));
            BigDecimal gift = row.get("gift") == null ? BigDecimal.ZERO : toBigDecimal(row.get("gift"));
            if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("每条充值档位的充值本金必须大于 0");
            }
            if (gift == null || gift.compareTo(BigDecimal.ZERO) < 0) {
                throw new IllegalArgumentException("赠送金额不能为负数");
            }
            if (gift.compareTo(amount) > 0) {
                throw new IllegalArgumentException("赠送金额不能超过充值本金（" + amount.toPlainString() + " 元）");
            }
            parsed.add(new Tier(amount, gift));
        }
        return normalizeAndValidateTiers(parsed);
    }

    public void applyFromKeyValue(String key, String rawValue) {
        if (key == null) return;
        String k = key.trim();
        String v = rawValue == null ? "" : rawValue.trim();
        try {
            if (RechargeTierConfigKeys.TIERS.equals(k) && !v.isEmpty()) {
                this.tiers = parseTiersFromObject(v);
            } else if (RechargeTierConfigKeys.MIN_YUAN.equals(k) && !v.isEmpty()) {
                double d = Double.parseDouble(v);
                if (Double.isFinite(d) && d > 0d) this.minYuan = d;
            } else if (RechargeTierConfigKeys.MAX_YUAN.equals(k) && !v.isEmpty()) {
                double d = Double.parseDouble(v);
                if (Double.isFinite(d) && d > 0d) this.maxYuan = d;
            } else if (RechargeTierConfigKeys.CUSTOM_ENABLED.equals(k) && !v.isEmpty()) {
                this.customEnabled = "1".equals(v) || "true".equalsIgnoreCase(v) || "yes".equalsIgnoreCase(v);
            }
        } catch (Exception e) {
            log.warn("RechargeTierSettings: 忽略非法配置 key={}, err={}", k, e.getMessage());
        }
    }

    private static List<Tier> normalizeAndValidateTiers(List<Tier> raw) {
        if (raw == null || raw.isEmpty()) {
            throw new IllegalArgumentException("请至少配置 1 个充值档位");
        }
        TreeMap<BigDecimal, Tier> dedup = new TreeMap<>(Comparator.naturalOrder());
        for (Tier t : raw) {
            if (t == null || t.getAmount() == null || t.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("充值档位金额必须大于 0");
            }
            dedup.put(t.getAmount(), t);
        }
        if (dedup.size() > MAX_TIER_COUNT) {
            throw new IllegalArgumentException("充值档位最多支持 " + MAX_TIER_COUNT + " 项");
        }
        return Collections.unmodifiableList(new ArrayList<>(dedup.values()));
    }

    private static BigDecimal toBigDecimal(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal) return (BigDecimal) v;
        if (v instanceof Number) return BigDecimal.valueOf(((Number) v).doubleValue());
        String s = v.toString().trim();
        if (s.isEmpty()) return null;
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Object stripZero(BigDecimal bd) {
        BigDecimal normalized = bd.stripTrailingZeros();
        if (normalized.scale() <= 0) {
            return normalized.longValue();
        }
        return normalized.doubleValue();
    }
}
