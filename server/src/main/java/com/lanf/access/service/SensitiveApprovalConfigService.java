package com.lanf.access.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.entity.SystemConfig;
import com.lanf.mapper.SystemConfigMapper;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 敏感功能二次授权配置服务 (WI-157)。
 *
 * <p>默认所有功能均为关闭（有 RBAC 权限即可直接执行，不弹窗）。
 * 管理员在后台将某功能设为「敏感需二次授权」后，收银端执行该功能将强制触发二次授权；
 * 授权成功后在配置的时效窗口（默认 60 秒）内，同操作员/同门店/同终端的同类重复操作自动免重复弹窗。</p>
 */
@Service
public class SensitiveApprovalConfigService {

    private static final Logger log = LoggerFactory.getLogger(SensitiveApprovalConfigService.class);

    public static final String CONFIG_KEY = "access.sensitive_approval_config";
    public static final int DEFAULT_WINDOW_SECONDS = 60;
    public static final int MAX_WINDOW_SECONDS = 3600;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SensitiveActionItem {
        private String permissionCode;
        private String label;
        private String description;
        private boolean enabled;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SensitiveApprovalConfig {
        private int windowSeconds;
        private boolean exemptSuperAdmin;
        private Map<String, Boolean> sensitivePermissions;
        private List<SensitiveActionItem> items;
    }

    private static final List<SensitiveActionItem> CATALOG;

    static {
        List<SensitiveActionItem> list = new ArrayList<>();
        list.add(new SensitiveActionItem(
                "order:operate:refund", "退菜 / 退款 / 全单退单",
                "收银端退菜、人工退款、全单退单及账单作废操作", false));
        list.add(new SensitiveActionItem(
                "order:operate:price", "菜品改价 / 赠菜",
                "收银台修改菜品单价或赠送菜品操作", false));
        list.add(new SensitiveActionItem(
                "order:operate:discount", "整单打折 / 优惠减免",
                "收银台整单打折、手动抹零或金额减免操作", false));
        list.add(new SensitiveActionItem(
                "order:operate:reopen", "反结账 / 重开单",
                "已结账订单撤销结账并恢复为未结账状态", false));
        list.add(new SensitiveActionItem(
                "order:operate:delete", "删除订单",
                "账单页永久删除订单记录的高危操作", false));
        list.add(new SensitiveActionItem(
                "order:operate:force_checkout", "强制结账",
                "跳过常规支付核验直接强制完结账单", false));
        CATALOG = Collections.unmodifiableList(list);
    }

    @Autowired(required = false)
    private SystemConfigMapper systemConfigMapper;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public SensitiveApprovalConfig getConfig(Integer shopId) {
        SensitiveApprovalConfig base = defaultConfig();
        if (systemConfigMapper == null) {
            return base;
        }
        SystemConfig row = loadConfigRow(shopId);
        if (row == null || !StringUtils.hasText(row.getConfig_value())) {
            return base;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed = objectMapper.readValue(row.getConfig_value(), Map.class);
            return normalize(parsed);
        } catch (Exception e) {
            log.warn("[sensitive-approval] failed to parse config_value for shopId={}: {}", shopId, e.getMessage());
            return base;
        }
    }

    public SensitiveApprovalConfig saveConfig(Integer shopId, Map<String, Object> payload) {
        if (systemConfigMapper == null) {
            throw new ApiException(500, "CONFIG_STORAGE_UNAVAILABLE", "系统配置存储不可用");
        }
        SensitiveApprovalConfig normalized = normalize(payload);
        if (normalized.getWindowSeconds() < 0 || normalized.getWindowSeconds() > MAX_WINDOW_SECONDS) {
            throw new ApiException(400, "INVALID_WINDOW_SECONDS",
                    "授权有效时效须在 0 到 " + MAX_WINDOW_SECONDS + " 秒之间");
        }
        int targetShopId = (shopId != null && shopId > 0) ? shopId : 0;

        Map<String, Object> stored = new LinkedHashMap<>();
        stored.put("windowSeconds", normalized.getWindowSeconds());
        stored.put("exemptSuperAdmin", normalized.isExemptSuperAdmin());
        stored.put("sensitivePermissions", normalized.getSensitivePermissions());

        String json;
        try {
            json = objectMapper.writeValueAsString(stored);
        } catch (Exception e) {
            throw new ApiException(500, "CONFIG_SERIALIZE_FAILED", "敏感授权配置序列化失败");
        }

        SystemConfig existing = systemConfigMapper.selectOne(new QueryWrapper<SystemConfig>()
                .eq("shop_id", targetShopId)
                .eq("config_key", CONFIG_KEY)
                .last("LIMIT 1"));
        if (existing == null) {
            SystemConfig created = new SystemConfig();
            created.setShop_id(targetShopId);
            created.setConfig_key(CONFIG_KEY);
            created.setConfig_value(json);
            created.setRemark("收银端敏感功能二次授权与时效窗口配置 (WI-157)");
            systemConfigMapper.insert(created);
        } else {
            existing.setConfig_value(json);
            existing.setRemark("收银端敏感功能二次授权与时效窗口配置 (WI-157)");
            systemConfigMapper.updateById(existing);
        }
        return normalized;
    }

    public boolean isSensitiveApprovalRequired(Integer shopId, String permissionCode, boolean isSuperAdmin) {
        if (!StringUtils.hasText(permissionCode)) {
            return false;
        }
        SensitiveApprovalConfig config = getConfig(shopId);
        if (isSuperAdmin && config.isExemptSuperAdmin()) {
            return false;
        }
        Map<String, Boolean> map = config.getSensitivePermissions();
        return map != null && Boolean.TRUE.equals(map.get(permissionCode.trim()));
    }

    public int getWindowSeconds(Integer shopId) {
        SensitiveApprovalConfig config = getConfig(shopId);
        return Math.max(0, config.getWindowSeconds());
    }

    private SystemConfig loadConfigRow(Integer shopId) {
        if (shopId != null && shopId > 0) {
            SystemConfig shopRow = systemConfigMapper.selectOne(new QueryWrapper<SystemConfig>()
                    .eq("shop_id", shopId)
                    .eq("config_key", CONFIG_KEY)
                    .last("LIMIT 1"));
            if (shopRow != null && StringUtils.hasText(shopRow.getConfig_value())) {
                return shopRow;
            }
        }
        return systemConfigMapper.selectOne(new QueryWrapper<SystemConfig>()
                .eq("shop_id", 0)
                .eq("config_key", CONFIG_KEY)
                .last("LIMIT 1"));
    }

    private SensitiveApprovalConfig defaultConfig() {
        Map<String, Boolean> map = new LinkedHashMap<>();
        List<SensitiveActionItem> items = new ArrayList<>();
        for (SensitiveActionItem c : CATALOG) {
            map.put(c.getPermissionCode(), false);
            items.add(new SensitiveActionItem(c.getPermissionCode(), c.getLabel(), c.getDescription(), false));
        }
        return SensitiveApprovalConfig.builder()
                .windowSeconds(DEFAULT_WINDOW_SECONDS)
                .exemptSuperAdmin(false)
                .sensitivePermissions(map)
                .items(items)
                .build();
    }

    private SensitiveApprovalConfig normalize(Map<String, Object> raw) {
        int windowSeconds = DEFAULT_WINDOW_SECONDS;
        boolean exemptSuperAdmin = false;
        Map<String, Boolean> map = new LinkedHashMap<>();
        for (SensitiveActionItem c : CATALOG) {
            map.put(c.getPermissionCode(), false);
        }

        if (raw != null) {
            Object rawWindow = raw.get("windowSeconds");
            if (rawWindow == null) rawWindow = raw.get("window_seconds");
            if (rawWindow instanceof Number) {
                windowSeconds = ((Number) rawWindow).intValue();
            } else if (rawWindow != null && StringUtils.hasText(rawWindow.toString())) {
                try {
                    windowSeconds = Integer.parseInt(rawWindow.toString().trim());
                } catch (NumberFormatException e) {
                    throw new ApiException(400, "INVALID_WINDOW_SECONDS", "授权有效时效必须为整数秒");
                }
            }

            Object rawExempt = raw.get("exemptSuperAdmin");
            if (rawExempt == null) rawExempt = raw.get("exempt_super_admin");
            if (rawExempt instanceof Boolean) {
                exemptSuperAdmin = (Boolean) rawExempt;
            } else if (rawExempt != null) {
                exemptSuperAdmin = Boolean.parseBoolean(rawExempt.toString().trim());
            }

            Object rawPerms = raw.get("sensitivePermissions");
            if (rawPerms == null) rawPerms = raw.get("sensitive_permissions");
            if (rawPerms instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<Object, Object> permMap = (Map<Object, Object>) rawPerms;
                for (Map.Entry<Object, Object> entry : permMap.entrySet()) {
                    if (entry.getKey() == null) continue;
                    String code = entry.getKey().toString().trim();
                    if (!StringUtils.hasText(code)) continue;
                    boolean enabled = entry.getValue() instanceof Boolean
                            ? (Boolean) entry.getValue()
                            : Boolean.parseBoolean(String.valueOf(entry.getValue()));
                    map.put(code, enabled);
                }
            }
        }

        List<SensitiveActionItem> items = new ArrayList<>();
        for (SensitiveActionItem c : CATALOG) {
            boolean enabled = Boolean.TRUE.equals(map.get(c.getPermissionCode()));
            items.add(new SensitiveActionItem(c.getPermissionCode(), c.getLabel(), c.getDescription(), enabled));
        }

        return SensitiveApprovalConfig.builder()
                .windowSeconds(windowSeconds)
                .exemptSuperAdmin(exemptSuperAdmin)
                .sensitivePermissions(map)
                .items(items)
                .build();
    }
}
