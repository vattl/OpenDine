package com.lanf.saas.miniprogram.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.properties.WeixinProperties;
import com.lanf.saas.miniprogram.entity.SaasTenantMiniProgram;
import com.lanf.saas.miniprogram.mapper.SaasTenantMiniProgramMapper;
import com.lanf.saas.tenant.entity.SaasStore;
import com.lanf.saas.tenant.mapper.SaasStoreMapper;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.servlet.http.HttpServletRequest;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 运行时微信小程序凭据解析器。
 * 优先级：
 * 1. 请求头 X-Miniapp-AppId 匹配的已启用租户配置；
 * 2. 当前租户上下文（TenantContextHolder / X-Shop-Id -> v2_saas_store.tenant_id）的租户独立配置；
 * 3. 兼容回退：仅对默认租户（tenantId <= 1）在未配置租户记录时回退至全局 WeixinProperties；
 *    新开通的多租户（tenantId > 1）未配置小程序时不借用全局密钥，明确提示前往管理端配置。
 */
@Service
public class WechatMiniProgramCredentialResolver {

    private static final Logger log = LoggerFactory.getLogger(WechatMiniProgramCredentialResolver.class);
    private static final long CACHE_TTL_MS = 30_000L;
    public static final long DEFAULT_TENANT_ID = 0L;

    public static final class ResolvedCredentials {
        private final long tenantId;
        private final String appId;
        private final String appSecret;
        private final String envVersion;
        private final String miniProgramName;
        private final boolean configured;
        private final String source;
        private final String reason;

        public ResolvedCredentials(long tenantId,
                                   String appId,
                                   String appSecret,
                                   String envVersion,
                                   String miniProgramName,
                                   boolean configured,
                                   String source,
                                   String reason) {
            this.tenantId = tenantId;
            this.appId = appId != null ? appId : "";
            this.appSecret = appSecret != null ? appSecret : "";
            this.envVersion = StringUtils.hasText(envVersion) ? envVersion : "release";
            this.miniProgramName = miniProgramName != null ? miniProgramName : "";
            this.configured = configured;
            this.source = source;
            this.reason = reason != null ? reason : "";
        }

        public long getTenantId() { return tenantId; }
        public String getAppId() { return appId; }
        public String getAppSecret() { return appSecret; }
        public String getEnvVersion() { return envVersion; }
        public String getMiniProgramName() { return miniProgramName; }
        public boolean isConfigured() { return configured; }
        public String getSource() { return source; }
        public String getReason() { return reason; }

        public boolean isUsable() {
            return configured && StringUtils.hasText(appId) && StringUtils.hasText(appSecret);
        }
    }

    private static final class CacheEntry {
        final ResolvedCredentials credentials;
        final long expiresAt;

        CacheEntry(ResolvedCredentials credentials, long ttlMs) {
            this.credentials = credentials;
            this.expiresAt = System.currentTimeMillis() + ttlMs;
        }

        boolean isValid() {
            return System.currentTimeMillis() < expiresAt;
        }
    }

    private final SaasTenantMiniProgramMapper miniProgramMapper;
    private final SaasStoreMapper saasStoreMapper;
    private final MiniProgramCredentialCipher cipher;
    private final WeixinProperties weixinProperties;
    private final ConcurrentHashMap<Long, CacheEntry> tenantCache = new ConcurrentHashMap<>();

    @Autowired
    public WechatMiniProgramCredentialResolver(
            @Autowired(required = false) SaasTenantMiniProgramMapper miniProgramMapper,
            @Autowired(required = false) SaasStoreMapper saasStoreMapper,
            @Autowired(required = false) MiniProgramCredentialCipher cipher,
            @Autowired(required = false) WeixinProperties weixinProperties) {
        this.miniProgramMapper = miniProgramMapper;
        this.saasStoreMapper = saasStoreMapper;
        this.cipher = cipher;
        this.weixinProperties = weixinProperties;
    }

    public void evictTenant(Long tenantId) {
        if (tenantId == null) {
            tenantCache.clear();
            return;
        }
        tenantCache.remove(tenantId);
    }

    public void evictAll() {
        tenantCache.clear();
    }

    public ResolvedCredentials resolveForCurrentContext() {
        HttpServletRequest req = currentRequest();
        if (req != null) {
            String headerAppId = req.getHeader("X-Miniapp-AppId");
            if (StringUtils.hasText(headerAppId)) {
                ResolvedCredentials byAppId = resolveByAppId(headerAppId.trim());
                if (byAppId != null) {
                    return byAppId;
                }
            }
        }
        TenantContext ctx = TenantContextHolder.get();
        if (ctx != null && ctx.getTenantId() != null) {
            return resolveForTenant(ctx.getTenantId());
        }
        Integer shopId = extractShopIdFromRequest(req);
        if (shopId != null && shopId > 0) {
            return resolveForShop(shopId);
        }
        return resolveForTenant(DEFAULT_TENANT_ID);
    }

    public ResolvedCredentials resolveForShop(Integer shopId) {
        if (shopId != null && shopId > 0 && saasStoreMapper != null) {
            try {
                SaasStore store = saasStoreMapper.selectOne(
                        new QueryWrapper<SaasStore>()
                                .eq("legacy_shop_id", shopId)
                                .last("LIMIT 1"));
                if (store != null && store.getTenant_id() != null) {
                    return resolveForTenant(store.getTenant_id());
                }
            } catch (Exception e) {
                log.debug("根据 shopId={} 反查租户失败，回退默认解析: {}", shopId, e.getMessage());
            }
        }
        return resolveForTenant(DEFAULT_TENANT_ID);
    }

    public ResolvedCredentials resolveByAppId(String appId) {
        if (!StringUtils.hasText(appId) || miniProgramMapper == null) {
            return null;
        }
        try {
            SaasTenantMiniProgram row = miniProgramMapper.selectOne(
                    new QueryWrapper<SaasTenantMiniProgram>()
                            .eq("app_id", appId.trim())
                            .last("LIMIT 1"));
            if (row == null) {
                return null;
            }
            return fromRow(row);
        } catch (Exception e) {
            log.warn("按 AppID={} 查询租户小程序配置失败: {}", appId, e.getMessage());
            return null;
        }
    }

    public ResolvedCredentials resolveForTenant(long tenantId) {
        long normalizedTenantId = Math.max(0L, tenantId);
        CacheEntry cached = tenantCache.get(normalizedTenantId);
        if (cached != null && cached.isValid()) {
            return cached.credentials;
        }
        ResolvedCredentials resolved = loadForTenant(normalizedTenantId);
        tenantCache.put(normalizedTenantId, new CacheEntry(resolved, CACHE_TTL_MS));
        return resolved;
    }

    private ResolvedCredentials loadForTenant(long tenantId) {
        SaasTenantMiniProgram row = null;
        if (miniProgramMapper != null) {
            try {
                row = miniProgramMapper.selectOne(
                        new QueryWrapper<SaasTenantMiniProgram>()
                                .eq("tenant_id", tenantId)
                                .last("LIMIT 1"));
            } catch (Exception e) {
                log.warn("读取租户 {} 小程序配置表失败，将按策略回退: {}", tenantId, e.getMessage());
            }
        }
        if (row != null) {
            return fromRow(row);
        }
        // 未在表中配置时：仅默认单租户（tenantId <= 1）兼容回退至 application.yml 的 weixin.appid/secret
        if (tenantId <= 1L && hasGlobalFallback()) {
            return new ResolvedCredentials(
                    tenantId,
                    weixinProperties.getAppid().trim(),
                    weixinProperties.getSecret().trim(),
                    "release",
                    "",
                    true,
                    "GLOBAL_FALLBACK",
                    "使用系统默认微信配置");
        }
        return new ResolvedCredentials(
                tenantId,
                "",
                "",
                "release",
                "",
                false,
                "UNCONFIGURED",
                "当前商户尚未开通或配置微信小程序，请前往管理端【小程序管理】填写 AppID 与 AppSecret");
    }

    private ResolvedCredentials fromRow(SaasTenantMiniProgram row) {
        long tenantId = row.getTenant_id() != null ? row.getTenant_id() : DEFAULT_TENANT_ID;
        boolean enabled = row.getEnabled() != null && row.getEnabled() == 1;
        String appId = row.getApp_id() != null ? row.getApp_id().trim() : "";
        String secretCipher = row.getApp_secret_cipher();
        String envVersion = StringUtils.hasText(row.getEnv_version()) ? row.getEnv_version().trim() : "release";
        String name = row.getMini_program_name() != null ? row.getMini_program_name().trim() : "";

        if (!StringUtils.hasText(appId) || !StringUtils.hasText(secretCipher)) {
            return new ResolvedCredentials(
                    tenantId, appId, "", envVersion, name, false, "DRAFT",
                    "小程序 AppID 或 AppSecret 尚未填写完整，请在管理端【小程序管理】补全");
        }
        if (!enabled) {
            return new ResolvedCredentials(
                    tenantId, appId, "", envVersion, name, false, "DISABLED",
                    "当前商户的小程序服务已停用，请在管理端【小程序管理】开启启用开关");
        }
        if (cipher == null || !cipher.isConfigured()) {
            return new ResolvedCredentials(
                    tenantId, appId, "", envVersion, name, false, "CIPHER_UNAVAILABLE",
                    "服务端凭据加密主密钥未配置，无法解密小程序 AppSecret");
        }
        try {
            String plainSecret = cipher.decrypt(tenantId, secretCipher);
            if (!StringUtils.hasText(plainSecret)) {
                return new ResolvedCredentials(
                        tenantId, appId, "", envVersion, name, false, "SECRET_EMPTY",
                        "小程序 AppSecret 解密结果为空，请重新保存");
            }
            return new ResolvedCredentials(
                    tenantId, appId, plainSecret, envVersion, name, true, "TENANT_CONFIG", "已启用租户独立小程序配置");
        } catch (Exception e) {
            log.error("解密租户 {} 小程序 AppSecret 失败: {}", tenantId, e.getMessage());
            return new ResolvedCredentials(
                    tenantId, appId, "", envVersion, name, false, "DECRYPT_FAILED",
                    "小程序 AppSecret 解密失败，请在管理端重新填写并保存");
        }
    }

    public boolean hasGlobalFallback() {
        return weixinProperties != null
                && StringUtils.hasText(weixinProperties.getAppid())
                && StringUtils.hasText(weixinProperties.getSecret());
    }

    private static HttpServletRequest currentRequest() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes) {
            return ((ServletRequestAttributes) attrs).getRequest();
        }
        return null;
    }

    private static Integer extractShopIdFromRequest(HttpServletRequest req) {
        if (req == null) {
            return null;
        }
        String raw = req.getHeader("X-Shop-Id");
        if (!StringUtils.hasText(raw)) {
            raw = req.getParameter("shopId");
        }
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            int val = Integer.parseInt(raw.trim());
            return val > 0 ? val : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
