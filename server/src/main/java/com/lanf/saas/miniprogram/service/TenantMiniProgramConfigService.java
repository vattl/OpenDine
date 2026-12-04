package com.lanf.saas.miniprogram.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.Shop;
import com.lanf.entity.ShopTakeoutConfig;
import com.lanf.payment.config.PaymentConfigSync;
import com.lanf.payment.entity.PaymentMerchantConfigEntity;
import com.lanf.payment.mapper.PaymentMerchantConfigMapper;
import com.lanf.payment.service.PaymentCapabilityService;
import com.lanf.properties.WeixinProperties;
import com.lanf.saas.entitlement.entity.SaasSubscription;
import com.lanf.saas.entitlement.mapper.SaasSubscriptionMapper;
import com.lanf.saas.miniprogram.entity.SaasTenantMiniProgram;
import com.lanf.saas.miniprogram.mapper.SaasTenantMiniProgramMapper;
import com.lanf.saas.tenant.entity.SaasStore;
import com.lanf.saas.tenant.entity.SaasTenant;
import com.lanf.saas.tenant.mapper.SaasStoreMapper;
import com.lanf.saas.tenant.mapper.SaasTenantMapper;
import com.lanf.service.IShopService;
import com.lanf.service.IShopTakeoutConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 租户级微信小程序管理服务：
 * 1. 自动识别当前 SaaS 租户已开通的小程序（租户独立配置 / 商户支付配置 / 系统运行配置）；
 * 2. 支持一键同步识别结果、加密保存 AppSecret、实时校验微信连通性、总开关启停；
 * 3. 提供门店级小程序自助点餐开关（堂食/打包/外卖/总营业）与线上/全渠道支付控制。
 */
@Service
public class TenantMiniProgramConfigService {

    private static final Logger log = LoggerFactory.getLogger(TenantMiniProgramConfigService.class);
    private static final Pattern APP_ID_PATTERN = Pattern.compile("^wx[a-zA-Z0-9]{16}$");
    private static final Pattern ORIGINAL_ID_PATTERN = Pattern.compile("^gh_[a-zA-Z0-9_]{6,32}$");

    private final SaasTenantMiniProgramMapper mapper;
    private final MiniProgramCredentialCipher cipher;
    private final WechatMiniProgramCredentialResolver resolver;
    private final WeixinProperties weixinProperties;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    @Autowired(required = false)
    private SaasTenantMapper saasTenantMapper;
    @Autowired(required = false)
    private SaasStoreMapper saasStoreMapper;
    @Autowired(required = false)
    private SaasSubscriptionMapper saasSubscriptionMapper;
    @Autowired(required = false)
    private PaymentMerchantConfigMapper paymentMerchantConfigMapper;
    @Autowired(required = false)
    private IShopService shopService;
    @Autowired(required = false)
    private IShopTakeoutConfigService shopTakeoutConfigService;
    @Autowired(required = false)
    private PaymentCapabilityService paymentCapabilityService;
    @Autowired(required = false)
    private PaymentConfigSync paymentConfigSync;
    @Autowired(required = false)
    private MiniProgramOrderControlService orderControlService;

    @Value("${app.public-base-url:}")
    private String publicBaseUrl;

    @Autowired
    public TenantMiniProgramConfigService(SaasTenantMiniProgramMapper mapper,
                                          MiniProgramCredentialCipher cipher,
                                          WechatMiniProgramCredentialResolver resolver,
                                          @Autowired(required = false) WeixinProperties weixinProperties,
                                          @Autowired(required = false) RestTemplate restTemplate,
                                          @Autowired(required = false) ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.cipher = cipher;
        this.resolver = resolver;
        this.weixinProperties = weixinProperties;
        this.restTemplate = restTemplate != null ? restTemplate : new RestTemplate();
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    /** 供测试或手工组装注入扩展依赖。 */
    void attachAuxiliaryServices(SaasTenantMapper saasTenantMapper,
                                 SaasStoreMapper saasStoreMapper,
                                 SaasSubscriptionMapper saasSubscriptionMapper,
                                 PaymentMerchantConfigMapper paymentMerchantConfigMapper,
                                 IShopService shopService,
                                 IShopTakeoutConfigService shopTakeoutConfigService,
                                 PaymentCapabilityService paymentCapabilityService,
                                 PaymentConfigSync paymentConfigSync,
                                 MiniProgramOrderControlService orderControlService) {
        this.saasTenantMapper = saasTenantMapper;
        this.saasStoreMapper = saasStoreMapper;
        this.saasSubscriptionMapper = saasSubscriptionMapper;
        this.paymentMerchantConfigMapper = paymentMerchantConfigMapper;
        this.shopService = shopService;
        this.shopTakeoutConfigService = shopTakeoutConfigService;
        this.paymentCapabilityService = paymentCapabilityService;
        this.paymentConfigSync = paymentConfigSync;
        this.orderControlService = orderControlService;
    }

    public Map<String, Object> getConfigView(long tenantId, String requestServerHost) {
        return getConfigView(tenantId, null, requestServerHost);
    }

    public Map<String, Object> getConfigView(long tenantId, Integer activeShopId, String requestServerHost) {
        long normalizedTenantId = Math.max(0L, tenantId);
        SaasTenantMiniProgram row = findByTenantId(normalizedTenantId);

        boolean hasAppId = row != null && StringUtils.hasText(row.getApp_id());
        boolean hasSecret = row != null && StringUtils.hasText(row.getApp_secret_cipher());
        boolean enabled = row != null && row.getEnabled() != null && row.getEnabled() == 1;
        boolean verifiedOk = row != null && "OK".equalsIgnoreCase(row.getLast_verify_status());
        boolean usingGlobalFallback = row == null && normalizedTenantId <= 1L && resolver.hasGlobalFallback();

        TenantDiscovery discovery = discoverTenantMiniPrograms(normalizedTenantId, activeShopId, row);

        String status;
        if (row == null) {
            if (usingGlobalFallback) {
                status = "GLOBAL_FALLBACK";
            } else if (!discovery.detectedMiniPrograms.isEmpty()) {
                status = "AUTO_DETECTED";
            } else {
                status = SaasTenantMiniProgram.STATUS_UNCONFIGURED;
            }
        } else if (StringUtils.hasText(row.getStatus())) {
            status = row.getStatus();
        } else if (!hasAppId || !hasSecret) {
            status = SaasTenantMiniProgram.STATUS_DRAFT;
        } else {
            status = enabled ? SaasTenantMiniProgram.STATUS_ACTIVE : SaasTenantMiniProgram.STATUS_DISABLED;
        }

        String recommendedDomain = resolveRecommendedDomain(row, requestServerHost);
        Integer effectiveShopId = resolveEffectiveShopId(activeShopId, discovery.storeShopIds);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tenantId", normalizedTenantId);
        out.put("currentShopId", effectiveShopId);
        out.put("status", status);
        out.put("enabled", enabled);
        out.put("configured", hasAppId && hasSecret);
        out.put("usingGlobalFallback", usingGlobalFallback);
        out.put("globalFallbackAppId", usingGlobalFallback && weixinProperties != null
                ? maskAppId(weixinProperties.getAppid()) : "");
        out.put("appId", row != null && row.getApp_id() != null ? row.getApp_id() : "");
        out.put("hasAppSecret", hasSecret);
        out.put("appSecretMasked", row != null && row.getApp_secret_masked() != null ? row.getApp_secret_masked() : "");
        out.put("miniProgramName", row != null && row.getMini_program_name() != null ? row.getMini_program_name() : "");
        out.put("originalId", row != null && row.getOriginal_id() != null ? row.getOriginal_id() : "");
        out.put("mchId", row != null && row.getMch_id() != null ? row.getMch_id() : "");
        out.put("envVersion", row != null && StringUtils.hasText(row.getEnv_version()) ? row.getEnv_version() : "release");
        out.put("serverDomain", row != null && row.getServer_domain() != null ? row.getServer_domain() : "");
        out.put("recommendedServerDomain", recommendedDomain);
        out.put("remark", row != null && row.getRemark() != null ? row.getRemark() : "");
        out.put("lastVerifiedAt", formatDate(row != null ? row.getLast_verified_at() : null));
        out.put("lastVerifyStatus", row != null && row.getLast_verify_status() != null ? row.getLast_verify_status() : "");
        out.put("lastVerifyMessage", row != null && row.getLast_verify_message() != null ? row.getLast_verify_message() : "");
        out.put("updatedAt", formatDate(row != null ? row.getUpdated_at() : null));
        out.put("cipherReady", cipher != null && cipher.isConfigured());
        out.put("setupSteps", buildSetupSteps(
                hasAppId || StringUtils.hasText(discovery.effectiveAppId),
                hasSecret || discovery.runtimeSecretAvailable,
                verifiedOk,
                enabled || usingGlobalFallback,
                recommendedDomain));

        // SaaS 租户与自动识别信息
        out.put("tenant", discovery.tenantInfo);
        out.put("autoDetected", !discovery.detectedMiniPrograms.isEmpty());
        out.put("detectedMiniPrograms", discovery.detectedMiniPrograms);
        out.put("effectiveAppId", discovery.effectiveAppId);
        out.put("effectiveMchId", discovery.effectiveMchId);
        out.put("effectiveMchIds", discovery.effectiveMchIds);
        out.put("effectiveSource", discovery.effectiveSource);
        out.put("canAdoptDetected", discovery.canAdoptDetected);

        // 当前门店点餐与支付控制 + 租户全门店矩阵
        out.put("operations", buildShopOperationsView(effectiveShopId, discovery.shopNameMap));
        out.put("storeMatrix", buildStoreMatrix(discovery.storeShopIds, discovery.shopNameMap, discovery.shopMchIdsMap));
        return out;
    }

    /**
     * 一键同步自动识别到的微信小程序到 v2_saas_tenant_miniprogram。
     * - 对于默认租户（tenantId <= 1）且识别到的 AppID 与系统运行配置（WeixinProperties）一致时，
     *   自动加密写入 AppSecret 并直接激活启用（STATUS_ACTIVE）；
     * - 否则仅同步 AppID / 商户号 / 小程序名称为草稿（STATUS_DRAFT），提示租户补充专属 AppSecret 后启用，绝不跨租户借用密钥。
     */
    public Map<String, Object> adoptDetected(long tenantId,
                                             Integer adminId,
                                             Integer activeShopId,
                                             Map<String, Object> body,
                                             String requestServerHost) {
        long normalizedTenantId = Math.max(0L, tenantId);
        SaasTenantMiniProgram existing = findByTenantId(normalizedTenantId);
        TenantDiscovery discovery = discoverTenantMiniPrograms(normalizedTenantId, activeShopId, existing);

        String requestedAppId = body != null ? trimToNull(body.get("appId")) : null;
        Map<String, Object> chosen = null;
        for (Map<String, Object> item : discovery.detectedMiniPrograms) {
            if (!"WECHAT".equals(item.get("platform"))) {
                continue;
            }
            String itemAppId = String.valueOf(item.getOrDefault("appId", ""));
            if (requestedAppId != null) {
                if (requestedAppId.equals(itemAppId)) {
                    chosen = item;
                    break;
                }
            } else {
                chosen = item;
                break;
            }
        }
        String targetAppId = chosen != null ? trimToNull(chosen.get("appId")) : requestedAppId;
        if (!StringUtils.hasText(targetAppId) || !APP_ID_PATTERN.matcher(targetAppId).matches()) {
            throw new IllegalArgumentException("未识别到有效的微信小程序 AppID，请手动填写后保存");
        }

        String targetMchId = body != null ? trimToNull(body.get("mchId")) : null;
        if (!StringUtils.hasText(targetMchId)) {
            if (chosen != null && chosen.get("mchIds") instanceof List && !((List<?>) chosen.get("mchIds")).isEmpty()) {
                targetMchId = trimToNull(((List<?>) chosen.get("mchIds")).get(0));
            } else if (StringUtils.hasText(discovery.effectiveMchId)) {
                targetMchId = discovery.effectiveMchId;
            }
        }

        String targetName = body != null ? trimToNull(body.get("miniProgramName")) : null;
        if (!StringUtils.hasText(targetName) && existing != null && StringUtils.hasText(existing.getMini_program_name())) {
            targetName = existing.getMini_program_name().trim();
        }
        if (!StringUtils.hasText(targetName) && discovery.tenantInfo != null) {
            targetName = trimToNull(discovery.tenantInfo.get("name"));
        }

        String finalSecretCipher = existing != null ? existing.getApp_secret_cipher() : null;
        String finalSecretMasked = existing != null ? existing.getApp_secret_masked() : null;
        boolean secretAdoptedFromRuntime = false;

        if (!StringUtils.hasText(finalSecretCipher)
                && normalizedTenantId <= 1L
                && weixinProperties != null
                && StringUtils.hasText(weixinProperties.getAppid())
                && targetAppId.equals(weixinProperties.getAppid().trim())
                && StringUtils.hasText(weixinProperties.getSecret())
                && cipher != null && cipher.isConfigured()) {
            String runtimeSecret = weixinProperties.getSecret().trim();
            finalSecretCipher = cipher.encrypt(normalizedTenantId, runtimeSecret);
            finalSecretMasked = MiniProgramCredentialCipher.maskSecret(runtimeSecret);
            secretAdoptedFromRuntime = true;
        }

        boolean hasCompleteCreds = StringUtils.hasText(targetAppId) && StringUtils.hasText(finalSecretCipher);
        SaasTenantMiniProgram entity = existing != null ? existing : new SaasTenantMiniProgram();
        entity.setTenant_id(normalizedTenantId);
        entity.setApp_id(targetAppId);
        entity.setApp_secret_cipher(finalSecretCipher);
        entity.setApp_secret_masked(finalSecretMasked);
        entity.setMini_program_name(targetName);
        entity.setMch_id(targetMchId);
        entity.setEnv_version(existing != null && StringUtils.hasText(existing.getEnv_version()) ? existing.getEnv_version() : "release");
        entity.setEnabled(hasCompleteCreds ? 1 : 0);
        entity.setStatus(hasCompleteCreds ? SaasTenantMiniProgram.STATUS_ACTIVE : SaasTenantMiniProgram.STATUS_DRAFT);
        entity.setUpdated_by(adminId);
        if (!StringUtils.hasText(entity.getRemark())) {
            entity.setRemark(secretAdoptedFromRuntime ? "从当前 SaaS 商户配置与系统运行凭据自动同步" : "从当前 SaaS 商户支付配置自动同步 AppID");
        }

        if (existing == null) {
            mapper.insert(entity);
        } else {
            mapper.updateById(entity);
        }
        resolver.evictTenant(normalizedTenantId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("adopted", true);
        result.put("activated", hasCompleteCreds);
        result.put("needsSecret", !hasCompleteCreds);
        result.put("message", hasCompleteCreds
                ? "已自动同步微信小程序 " + targetAppId + " 并启用独立租户配置"
                : "已自动同步 AppID（" + targetAppId + "）与商户号，请补充填写 AppSecret 并保存启用");
        result.put("config", getConfigView(normalizedTenantId, activeShopId, requestServerHost));
        return result;
    }

    /**
     * 统一保存门店级小程序点餐控制与线上/全渠道支付开关。
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> saveOperations(long tenantId,
                                              Integer activeShopId,
                                              Integer adminId,
                                              Map<String, Object> body,
                                              String requestServerHost) {
        if (body == null) {
            throw new IllegalArgumentException("配置请求体不能为空");
        }
        long normalizedTenantId = Math.max(0L, tenantId);
        SaasTenantMiniProgram existing = findByTenantId(normalizedTenantId);
        TenantDiscovery discovery = discoverTenantMiniPrograms(normalizedTenantId, activeShopId, existing);

        Integer requestedShopId = parseInteger(body.get("shopId"));
        Integer targetShopId = requestedShopId != null && requestedShopId > 0
                ? requestedShopId
                : resolveEffectiveShopId(activeShopId, discovery.storeShopIds);
        if (targetShopId == null || targetShopId <= 0) {
            throw new IllegalArgumentException("未识别到目标门店，请先在顶栏选择门店");
        }
        if (!discovery.storeShopIds.isEmpty() && !discovery.storeShopIds.contains(targetShopId)) {
            throw new IllegalArgumentException("目标门店 #" + targetShopId + " 不属于当前 SaaS 租户");
        }

        // 1. 小程序自助点餐独立控制（t_system_config，按门店隔离，不影响收银台）
        if (orderControlService != null) {
            Boolean mpOrderEnabled = body.containsKey("miniProgramOrderEnabled")
                    ? parseBoolean(body.get("miniProgramOrderEnabled"), true) : null;
            Boolean dineInEnabled = body.containsKey("dineInEnabled")
                    ? parseBoolean(body.get("dineInEnabled"), true) : null;
            Boolean pickupEnabled = body.containsKey("pickupEnabled")
                    ? parseBoolean(body.get("pickupEnabled"), true) : null;
            String closedMsg = body.containsKey("miniProgramOrderClosedMessage")
                    ? (body.get("miniProgramOrderClosedMessage") != null ? String.valueOf(body.get("miniProgramOrderClosedMessage")) : "")
                    : null;
            if (mpOrderEnabled != null || dineInEnabled != null || pickupEnabled != null || closedMsg != null) {
                orderControlService.saveForShop(targetShopId, mpOrderEnabled, dineInEnabled, pickupEnabled, closedMsg);
            }
        }

        // 2. 门店总营业接单开关 / 审核模式（t_shop.ordering_open, ordering_review）
        if (shopService != null && (body.containsKey("orderingOpen") || body.containsKey("orderingReview"))) {
            Shop shop = shopService.getById(targetShopId);
            if (shop == null) {
                throw new IllegalArgumentException("门店不存在: #" + targetShopId);
            }
            boolean dirty = false;
            if (body.containsKey("orderingOpen")) {
                int nextOpen = parseBoolean(body.get("orderingOpen"), true) ? 1 : 0;
                if (!Integer.valueOf(nextOpen).equals(shop.getOrdering_open())) {
                    shop.setOrdering_open(nextOpen);
                    dirty = true;
                }
            }
            if (body.containsKey("orderingReview")) {
                int nextReview = parseBoolean(body.get("orderingReview"), false) ? 1 : 0;
                if (!Integer.valueOf(nextReview).equals(shop.getOrdering_review())) {
                    shop.setOrdering_review(nextReview);
                    dirty = true;
                }
            }
            if (dirty) {
                shopService.updateById(shop);
            }
        }

        // 3. 小程序外卖开关（t_shop_takeout_config.enabled）
        if (shopTakeoutConfigService != null && body.containsKey("takeoutEnabled")) {
            ShopTakeoutConfig patch = new ShopTakeoutConfig();
            patch.setShop_id(targetShopId);
            patch.setEnabled(parseBoolean(body.get("takeoutEnabled"), false) ? 1 : 0);
            shopTakeoutConfigService.upsertForShop(patch);
        }

        // 4. 线上支付与全渠道支付开关（t_payment_capability，严格走 PaymentCapabilityService 校验与缓存刷新）
        Object payCapObj = body.get("paymentCapabilities");
        if (payCapObj instanceof Map && paymentCapabilityService != null) {
            Map<String, Object> payBody = (Map<String, Object>) payCapObj;
            paymentCapabilityService.upsert(targetShopId, payBody);
            if (paymentConfigSync != null) {
                paymentConfigSync.reloadShop(targetShopId);
            }
        }

        return getConfigView(normalizedTenantId, targetShopId, requestServerHost);
    }

    public Map<String, Object> saveConfig(long tenantId,
                                          Integer adminId,
                                          Map<String, Object> body,
                                          String requestServerHost) {
        return saveConfig(tenantId, adminId, null, body, requestServerHost);
    }

    public Map<String, Object> saveConfig(long tenantId,
                                          Integer adminId,
                                          Integer activeShopId,
                                          Map<String, Object> body,
                                          String requestServerHost) {
        if (body == null) {
            throw new IllegalArgumentException("配置请求体不能为空");
        }
        long normalizedTenantId = Math.max(0L, tenantId);
        SaasTenantMiniProgram existing = findByTenantId(normalizedTenantId);

        String appId = trimToNull(body.get("appId"));
        String rawSecret = trimToNull(body.get("appSecret"));
        String miniProgramName = trimToNull(body.get("miniProgramName"));
        String originalId = trimToNull(body.get("originalId"));
        String mchId = trimToNull(body.get("mchId"));
        String envVersion = normalizeEnvVersion(trimToNull(body.get("envVersion")));
        String serverDomain = trimToNull(body.get("serverDomain"));
        String remark = trimToNull(body.get("remark"));
        boolean requestedEnabled = parseBoolean(body.get("enabled"), existing != null && existing.getEnabled() != null && existing.getEnabled() == 1);

        if (appId != null && !APP_ID_PATTERN.matcher(appId).matches()) {
            throw new IllegalArgumentException("AppID 格式不正确，应为 wx 开头的 18 位字母数字组合（例如 wx1234567890abcdef）");
        }
        if (originalId != null && !ORIGINAL_ID_PATTERN.matcher(originalId).matches()) {
            throw new IllegalArgumentException("原始 ID 格式不正确，应以 gh_ 开头（例如 gh_1234567890ab）");
        }
        if (rawSecret != null && (rawSecret.length() < 16 || rawSecret.length() > 64)) {
            throw new IllegalArgumentException("AppSecret 长度应为 16~64 位（微信小程序标准为 32 位字符）");
        }

        String finalSecretCipher = existing != null ? existing.getApp_secret_cipher() : null;
        String finalSecretMasked = existing != null ? existing.getApp_secret_masked() : null;
        boolean credentialsChanged = false;

        if (existing == null || !safeEquals(existing.getApp_id(), appId)) {
            credentialsChanged = true;
        }
        if (rawSecret != null) {
            finalSecretCipher = cipher.encrypt(normalizedTenantId, rawSecret);
            finalSecretMasked = MiniProgramCredentialCipher.maskSecret(rawSecret);
            credentialsChanged = true;
        }

        boolean hasCompleteCreds = StringUtils.hasText(appId) && StringUtils.hasText(finalSecretCipher);
        if (requestedEnabled && !hasCompleteCreds) {
            throw new IllegalArgumentException("启用小程序前，必须先填写完整的 AppID 与 AppSecret");
        }

        String status;
        if (!hasCompleteCreds) {
            status = SaasTenantMiniProgram.STATUS_DRAFT;
        } else {
            status = requestedEnabled ? SaasTenantMiniProgram.STATUS_ACTIVE : SaasTenantMiniProgram.STATUS_DISABLED;
        }

        SaasTenantMiniProgram entity = existing != null ? existing : new SaasTenantMiniProgram();
        entity.setTenant_id(normalizedTenantId);
        entity.setApp_id(appId);
        entity.setApp_secret_cipher(finalSecretCipher);
        entity.setApp_secret_masked(finalSecretMasked);
        entity.setMini_program_name(miniProgramName);
        entity.setOriginal_id(originalId);
        entity.setMch_id(mchId);
        entity.setEnv_version(envVersion);
        entity.setServer_domain(serverDomain);
        entity.setRemark(remark);
        entity.setEnabled(requestedEnabled ? 1 : 0);
        entity.setStatus(status);
        entity.setUpdated_by(adminId);
        if (credentialsChanged) {
            entity.setLast_verify_status(null);
            entity.setLast_verify_message(null);
            entity.setLast_verified_at(null);
        }

        if (existing == null) {
            mapper.insert(entity);
        } else {
            mapper.updateById(entity);
        }
        resolver.evictTenant(normalizedTenantId);
        return getConfigView(normalizedTenantId, activeShopId, requestServerHost);
    }

    public Map<String, Object> toggleEnabled(long tenantId,
                                             Integer adminId,
                                             boolean enabled,
                                             String requestServerHost) {
        return toggleEnabled(tenantId, adminId, null, enabled, requestServerHost);
    }

    public Map<String, Object> toggleEnabled(long tenantId,
                                             Integer adminId,
                                             Integer activeShopId,
                                             boolean enabled,
                                             String requestServerHost) {
        long normalizedTenantId = Math.max(0L, tenantId);
        SaasTenantMiniProgram existing = findByTenantId(normalizedTenantId);
        if (existing == null || !StringUtils.hasText(existing.getApp_id()) || !StringUtils.hasText(existing.getApp_secret_cipher())) {
            throw new IllegalArgumentException("尚未完成 AppID 与 AppSecret 配置，无法切换启用状态");
        }
        existing.setEnabled(enabled ? 1 : 0);
        existing.setStatus(enabled ? SaasTenantMiniProgram.STATUS_ACTIVE : SaasTenantMiniProgram.STATUS_DISABLED);
        existing.setUpdated_by(adminId);
        mapper.updateById(existing);
        resolver.evictTenant(normalizedTenantId);
        return getConfigView(normalizedTenantId, activeShopId, requestServerHost);
    }

    /**
     * 实时调用微信接口换取 access_token，验证 AppID、AppSecret 与服务器 IP 白名单是否可用。
     */
    public Map<String, Object> verifyConnectivity(long tenantId, Map<String, Object> body) {
        long normalizedTenantId = Math.max(0L, tenantId);
        SaasTenantMiniProgram existing = findByTenantId(normalizedTenantId);

        String appId = body != null ? trimToNull(body.get("appId")) : null;
        String rawSecret = body != null ? trimToNull(body.get("appSecret")) : null;

        if (!StringUtils.hasText(appId) && existing != null) {
            appId = trimToNull(existing.getApp_id());
        }
        if (!StringUtils.hasText(rawSecret) && existing != null && StringUtils.hasText(existing.getApp_secret_cipher())) {
            rawSecret = cipher.decrypt(normalizedTenantId, existing.getApp_secret_cipher());
        }
        // 默认租户在自动识别但尚未落库时，允许直接用运行时配置做连通性验证
        if (!StringUtils.hasText(appId) && normalizedTenantId <= 1L && weixinProperties != null && StringUtils.hasText(weixinProperties.getAppid())) {
            appId = weixinProperties.getAppid().trim();
        }
        if (!StringUtils.hasText(rawSecret)
                && normalizedTenantId <= 1L
                && weixinProperties != null
                && StringUtils.hasText(weixinProperties.getAppid())
                && weixinProperties.getAppid().trim().equals(appId)
                && StringUtils.hasText(weixinProperties.getSecret())) {
            rawSecret = weixinProperties.getSecret().trim();
        }

        if (!StringUtils.hasText(appId) || !StringUtils.hasText(rawSecret)) {
            throw new IllegalArgumentException("请先填写或保存 AppID 与 AppSecret 后再进行连通性测试");
        }
        if (!APP_ID_PATTERN.matcher(appId).matches()) {
            throw new IllegalArgumentException("AppID 格式不正确，应为 wx 开头的 18 位字符");
        }

        boolean ok = false;
        int errCode = 0;
        String message;
        Integer expiresIn = null;

        String url = "https://api.weixin.qq.com/cgi-bin/token"
                + "?grant_type=client_credential&appid=" + appId + "&secret=" + rawSecret;
        try {
            String respStr = restTemplate.getForObject(url, String.class);
            if (!StringUtils.hasText(respStr)) {
                message = "微信接口返回空响应，请稍后重试";
            } else {
                @SuppressWarnings("unchecked")
                Map<String, Object> resp = objectMapper.readValue(respStr, Map.class);
                Object tokenObj = resp.get("access_token");
                if (tokenObj != null && StringUtils.hasText(String.valueOf(tokenObj))) {
                    ok = true;
                    Object expObj = resp.get("expires_in");
                    if (expObj instanceof Number) {
                        expiresIn = ((Number) expObj).intValue();
                    }
                    message = "校验通过：微信凭据有效，已成功获取 access_token"
                            + (expiresIn != null ? "（有效期 " + expiresIn + " 秒）" : "");
                } else {
                    Object ec = resp.get("errcode");
                    if (ec instanceof Number) {
                        errCode = ((Number) ec).intValue();
                    }
                    String rawErrMsg = String.valueOf(resp.getOrDefault("errmsg", "未知错误"));
                    message = translateWechatErrCode(errCode, rawErrMsg);
                }
            }
        } catch (RestClientException e) {
            log.warn("微信连通性测试网络异常 tenantId={}: {}", normalizedTenantId, e.getMessage());
            message = "无法连接微信接口（api.weixin.qq.com），请检查服务器外网连通性";
        } catch (Exception e) {
            log.warn("微信连通性测试解析异常 tenantId={}: {}", normalizedTenantId, e.getMessage());
            message = "解析微信响应失败：" + e.getMessage();
        }

        Date now = new Date();
        if (existing != null) {
            existing.setLast_verified_at(now);
            existing.setLast_verify_status(ok ? "OK" : "FAILED");
            existing.setLast_verify_message(truncate(message, 250));
            mapper.updateById(existing);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", ok);
        result.put("errCode", errCode);
        result.put("message", message);
        result.put("expiresIn", expiresIn);
        result.put("verifiedAt", formatDate(now));
        return result;
    }

    public Map<String, Object> getPublicStatus(long tenantId) {
        WechatMiniProgramCredentialResolver.ResolvedCredentials creds = resolver.resolveForTenant(tenantId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("configured", creds.isUsable());
        out.put("enabled", creds.isUsable());
        out.put("source", creds.getSource());
        out.put("miniProgramName", creds.getMiniProgramName());
        out.put("envVersion", creds.getEnvVersion());
        if (!creds.isUsable()) {
            out.put("message", creds.getReason());
        }
        return out;
    }

    // ==================== SaaS 自动识别与门店控制视图 ====================

    private static final class TenantDiscovery {
        Map<String, Object> tenantInfo = new LinkedHashMap<>();
        List<Integer> storeShopIds = new ArrayList<>();
        Map<Integer, String> shopNameMap = new LinkedHashMap<>();
        Map<Integer, Set<String>> shopMchIdsMap = new LinkedHashMap<>();
        List<Map<String, Object>> detectedMiniPrograms = new ArrayList<>();
        String effectiveAppId = "";
        String effectiveMchId = "";
        List<String> effectiveMchIds = new ArrayList<>();
        String effectiveSource = "UNCONFIGURED";
        boolean canAdoptDetected = false;
        boolean runtimeSecretAvailable = false;
    }

    private static final class DetectedBucket {
        final String platform;
        final String appId;
        String miniProgramName = "";
        boolean fromTenantConfig = false;
        boolean fromMerchantConfig = false;
        boolean fromRuntime = false;
        boolean active = false;
        boolean hasSecret = false;
        boolean adopted = false;
        final Set<String> mchIds = new LinkedHashSet<>();
        final Map<Integer, String> boundShops = new LinkedHashMap<>();

        DetectedBucket(String platform, String appId) {
            this.platform = platform;
            this.appId = appId;
        }
    }

    private TenantDiscovery discoverTenantMiniPrograms(long tenantId,
                                                       Integer activeShopId,
                                                       SaasTenantMiniProgram tenantRow) {
        TenantDiscovery d = new TenantDiscovery();

        String tenantName = "";
        String tenantCode = "";
        String tenantStatus = "";
        if (tenantId > 0 && saasTenantMapper != null) {
            try {
                SaasTenant tenant = saasTenantMapper.selectById(tenantId);
                if (tenant != null) {
                    tenantName = tenant.getName() != null ? tenant.getName().trim() : "";
                    tenantCode = tenant.getTenant_code() != null ? tenant.getTenant_code().trim() : "";
                    tenantStatus = tenant.getStatus() != null ? tenant.getStatus().trim() : "";
                }
            } catch (Exception e) {
                log.debug("读取 SaaS 租户信息失败 tenantId={}: {}", tenantId, e.getMessage());
            }
        }

        String planCode = "";
        String subStatus = "";
        String subExpiresAt = "";
        if (tenantId > 0 && saasSubscriptionMapper != null) {
            try {
                SaasSubscription sub = saasSubscriptionMapper.selectOne(
                        new QueryWrapper<SaasSubscription>()
                                .eq("tenant_id", tenantId)
                                .eq("status", "ACTIVE")
                                .orderByDesc("id")
                                .last("LIMIT 1"));
                if (sub != null) {
                    planCode = sub.getPlanCode() != null ? sub.getPlanCode() : "";
                    subStatus = sub.getStatus() != null ? sub.getStatus() : "";
                    subExpiresAt = formatDate(sub.getExpiresAt());
                }
            } catch (Exception e) {
                log.debug("读取 SaaS 订阅信息失败 tenantId={}: {}", tenantId, e.getMessage());
            }
        }

        Set<Integer> shopIdSet = new LinkedHashSet<>();
        if (tenantId > 0 && saasStoreMapper != null) {
            try {
                List<SaasStore> stores = saasStoreMapper.selectList(
                        new QueryWrapper<SaasStore>()
                                .eq("tenant_id", tenantId)
                                .eq("status", "ACTIVE")
                                .orderByAsc("legacy_shop_id", "id"));
                if (stores != null) {
                    for (SaasStore s : stores) {
                        if (s != null && s.getLegacy_shop_id() != null && s.getLegacy_shop_id() > 0) {
                            shopIdSet.add(s.getLegacy_shop_id());
                            if (StringUtils.hasText(s.getName())) {
                                d.shopNameMap.put(s.getLegacy_shop_id(), s.getName().trim());
                            }
                        }
                    }
                }
            } catch (Exception e) {
                log.debug("读取 SaaS 门店列表失败 tenantId={}: {}", tenantId, e.getMessage());
            }
        }
        if (shopIdSet.isEmpty() && activeShopId != null && activeShopId > 0) {
            shopIdSet.add(activeShopId);
        }
        // 补齐 t_shop 真实门店名
        if (shopService != null && !shopIdSet.isEmpty()) {
            try {
                for (Integer sid : shopIdSet) {
                    if (!d.shopNameMap.containsKey(sid)) {
                        Shop shop = shopService.getById(sid);
                        if (shop != null && StringUtils.hasText(shop.getName())) {
                            d.shopNameMap.put(sid, shop.getName().trim());
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        d.storeShopIds.addAll(shopIdSet);

        d.tenantInfo.put("id", tenantId);
        d.tenantInfo.put("tenantCode", tenantCode);
        d.tenantInfo.put("name", tenantName);
        d.tenantInfo.put("status", tenantStatus);
        d.tenantInfo.put("planCode", planCode);
        d.tenantInfo.put("subscriptionStatus", subStatus);
        d.tenantInfo.put("subscriptionExpiresAt", subExpiresAt);
        d.tenantInfo.put("storeCount", d.storeShopIds.size());

        Map<String, DetectedBucket> buckets = new LinkedHashMap<>();

        // 1. 租户独立小程序配置表（v2_saas_tenant_miniprogram）
        if (tenantRow != null && StringUtils.hasText(tenantRow.getApp_id())) {
            String appId = tenantRow.getApp_id().trim();
            DetectedBucket b = buckets.computeIfAbsent("WECHAT:" + appId, k -> new DetectedBucket("WECHAT", appId));
            b.fromTenantConfig = true;
            b.adopted = true;
            b.active = tenantRow.getEnabled() != null && tenantRow.getEnabled() == 1
                    && StringUtils.hasText(tenantRow.getApp_secret_cipher());
            b.hasSecret = StringUtils.hasText(tenantRow.getApp_secret_cipher());
            if (StringUtils.hasText(tenantRow.getMini_program_name())) {
                b.miniProgramName = tenantRow.getMini_program_name().trim();
            }
            if (StringUtils.hasText(tenantRow.getMch_id())) {
                b.mchIds.add(tenantRow.getMch_id().trim());
            }
        }

        // 2. 自动扫描该租户所有门店在 t_payment_merchant_config 中已生效的小程序 AppID 与商户号
        if (paymentMerchantConfigMapper != null && !d.storeShopIds.isEmpty()) {
            try {
                List<PaymentMerchantConfigEntity> merchants = paymentMerchantConfigMapper.selectList(
                        new QueryWrapper<PaymentMerchantConfigEntity>()
                                .in("shop_id", d.storeShopIds)
                                .eq("enabled", 1)
                                .eq("status", "ACTIVE")
                                .orderByAsc("shop_id", "sort_order", "id"));
                if (merchants != null) {
                    for (PaymentMerchantConfigEntity mc : merchants) {
                        if (mc == null || !StringUtils.hasText(mc.getApp_id())) {
                            continue;
                        }
                        String ch = mc.getChannel() != null ? mc.getChannel().trim().toLowerCase() : "wechat";
                        String platform = "alipay".equals(ch) ? "ALIPAY" : "WECHAT";
                        String appId = mc.getApp_id().trim();
                        if ("WECHAT".equals(platform) && !APP_ID_PATTERN.matcher(appId).matches()) {
                            continue;
                        }
                        DetectedBucket b = buckets.computeIfAbsent(platform + ":" + appId, k -> new DetectedBucket(platform, appId));
                        b.fromMerchantConfig = true;
                        b.active = true;
                        if (StringUtils.hasText(mc.getMch_id())) {
                            String mid = mc.getMch_id().trim();
                            b.mchIds.add(mid);
                            if (mc.getShop_id() != null) {
                                d.shopMchIdsMap.computeIfAbsent(mc.getShop_id(), k -> new LinkedHashSet<>()).add(mid);
                            }
                        }
                        if (mc.getShop_id() != null && mc.getShop_id() > 0) {
                            b.boundShops.put(mc.getShop_id(), d.shopNameMap.getOrDefault(mc.getShop_id(), "门店 #" + mc.getShop_id()));
                        }
                    }
                }
            } catch (Exception e) {
                log.debug("扫描商户支付配置自动识别小程序失败 tenantId={}: {}", tenantId, e.getMessage());
            }
        }

        // 3. 系统运行时默认微信配置（仅默认租户 tenantId <= 1，绝不跨租户泄露）
        if (tenantId <= 1L && weixinProperties != null && StringUtils.hasText(weixinProperties.getAppid())) {
            String rtAppId = weixinProperties.getAppid().trim();
            boolean hasRtSecret = StringUtils.hasText(weixinProperties.getSecret());
            if (APP_ID_PATTERN.matcher(rtAppId).matches()) {
                DetectedBucket b = buckets.computeIfAbsent("WECHAT:" + rtAppId, k -> new DetectedBucket("WECHAT", rtAppId));
                b.fromRuntime = true;
                if (hasRtSecret) {
                    b.hasSecret = true;
                    b.active = true;
                    d.runtimeSecretAvailable = true;
                }
            }
        }

        Set<String> allMchIds = new LinkedHashSet<>();
        for (DetectedBucket b : buckets.values()) {
            if (!StringUtils.hasText(b.miniProgramName) && StringUtils.hasText(tenantName)) {
                b.miniProgramName = tenantName;
            }
            allMchIds.addAll(b.mchIds);

            String source;
            String sourceLabel;
            if (b.fromTenantConfig) {
                source = "TENANT_CONFIG";
                sourceLabel = b.fromMerchantConfig ? "租户独立配置（已关联门店商户号）" : "租户独立配置";
            } else if (b.fromMerchantConfig && b.fromRuntime) {
                source = "MERCHANT_PAYMENT_AND_RUNTIME";
                sourceLabel = "自动识别（门店微信商户配置 + 系统运行凭据）";
            } else if (b.fromMerchantConfig) {
                source = "MERCHANT_PAYMENT";
                sourceLabel = "自动识别（来自门店支付商户配置）";
            } else {
                source = "SYSTEM_RUNTIME";
                sourceLabel = "自动识别（来自系统运行默认微信配置）";
            }

            List<Map<String, Object>> shopsOut = new ArrayList<>();
            for (Map.Entry<Integer, String> se : b.boundShops.entrySet()) {
                Map<String, Object> sm = new LinkedHashMap<>();
                sm.put("shopId", se.getKey());
                sm.put("shopName", se.getValue());
                shopsOut.add(sm);
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("platform", b.platform);
            item.put("platformLabel", "ALIPAY".equals(b.platform) ? "支付宝小程序/支付应用" : "微信小程序");
            item.put("appId", b.appId);
            item.put("miniProgramName", b.miniProgramName);
            item.put("source", source);
            item.put("sourceLabel", sourceLabel);
            item.put("active", b.active);
            item.put("hasSecret", b.hasSecret);
            item.put("adopted", b.adopted);
            item.put("canOneClickAdopt", !b.adopted && "WECHAT".equals(b.platform));
            item.put("mchIds", new ArrayList<>(b.mchIds));
            item.put("boundShops", shopsOut);
            d.detectedMiniPrograms.add(item);

            if (!StringUtils.hasText(d.effectiveAppId) && "WECHAT".equals(b.platform)) {
                d.effectiveAppId = b.appId;
                d.effectiveSource = source;
                if (!b.mchIds.isEmpty()) {
                    d.effectiveMchId = b.mchIds.iterator().next();
                }
                if (!b.adopted) {
                    d.canAdoptDetected = true;
                }
            }
        }
        d.effectiveMchIds.addAll(allMchIds);
        return d;
    }

    private Map<String, Object> buildShopOperationsView(Integer shopId, Map<Integer, String> shopNameMap) {
        Map<String, Object> ops = new LinkedHashMap<>();
        if (shopId == null || shopId <= 0) {
            return ops;
        }
        ops.put("shopId", shopId);
        String shopName = shopNameMap.getOrDefault(shopId, "");
        boolean orderingOpen = true;
        boolean orderingReview = false;
        if (shopService != null) {
            try {
                Shop shop = shopService.getById(shopId);
                if (shop != null) {
                    if (StringUtils.hasText(shop.getName())) {
                        shopName = shop.getName().trim();
                    }
                    orderingOpen = !Integer.valueOf(0).equals(shop.getOrdering_open());
                    orderingReview = Integer.valueOf(1).equals(shop.getOrdering_review());
                }
            } catch (Exception ignored) {
            }
        }
        ops.put("shopName", shopName);
        ops.put("orderingOpen", orderingOpen);
        ops.put("orderingReview", orderingReview);

        MiniProgramOrderControlService.OrderControlState ctrl = orderControlService != null
                ? orderControlService.resolve(shopId)
                : MiniProgramOrderControlService.OrderControlState.defaultOpen();
        ops.put("miniProgramOrderEnabled", ctrl.isOrderEnabled());
        ops.put("dineInEnabled", ctrl.isDineInEnabled());
        ops.put("pickupEnabled", ctrl.isPickupEnabled());
        ops.put("miniProgramOrderClosedMessage", ctrl.getClosedMessage());

        boolean takeoutEnabled = false;
        if (shopTakeoutConfigService != null) {
            try {
                ShopTakeoutConfig tc = shopTakeoutConfigService.resolveForShop(shopId);
                takeoutEnabled = tc != null && Integer.valueOf(1).equals(tc.getEnabled());
            } catch (Exception ignored) {
            }
        }
        ops.put("takeoutEnabled", takeoutEnabled);

        if (paymentCapabilityService != null) {
            try {
                ops.put("paymentCapabilities", paymentCapabilityService.toAdminMap(shopId));
            } catch (Exception e) {
                log.warn("加载门店 {} 支付能力配置失败: {}", shopId, e.getMessage());
                ops.put("paymentCapabilities", Collections.emptyMap());
            }
        } else {
            ops.put("paymentCapabilities", Collections.emptyMap());
        }
        return ops;
    }

    private List<Map<String, Object>> buildStoreMatrix(List<Integer> shopIds,
                                                       Map<Integer, String> shopNameMap,
                                                       Map<Integer, Set<String>> shopMchIdsMap) {
        if (shopIds == null || shopIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<Integer> sorted = new ArrayList<>(shopIds);
        sorted.sort(Comparator.naturalOrder());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Integer sid : sorted) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("shopId", sid);
            String name = shopNameMap.getOrDefault(sid, "门店 #" + sid);
            boolean orderingOpen = true;
            if (shopService != null) {
                try {
                    Shop s = shopService.getById(sid);
                    if (s != null) {
                        if (StringUtils.hasText(s.getName())) {
                            name = s.getName().trim();
                        }
                        orderingOpen = !Integer.valueOf(0).equals(s.getOrdering_open());
                    }
                } catch (Exception ignored) {
                }
            }
            r.put("shopName", name);
            r.put("orderingOpen", orderingOpen);

            MiniProgramOrderControlService.OrderControlState ctrl = orderControlService != null
                    ? orderControlService.resolve(sid)
                    : MiniProgramOrderControlService.OrderControlState.defaultOpen();
            r.put("miniProgramOrderEnabled", ctrl.isOrderEnabled());
            r.put("dineInEnabled", ctrl.isDineInEnabled());
            r.put("pickupEnabled", ctrl.isPickupEnabled());

            boolean takeoutEnabled = false;
            if (shopTakeoutConfigService != null) {
                try {
                    ShopTakeoutConfig tc = shopTakeoutConfigService.resolveForShop(sid);
                    takeoutEnabled = tc != null && Integer.valueOf(1).equals(tc.getEnabled());
                } catch (Exception ignored) {
                }
            }
            r.put("takeoutEnabled", takeoutEnabled);

            if (paymentCapabilityService != null) {
                try {
                    PaymentCapabilityService.ResolvedCapability cap = paymentCapabilityService.resolve(sid);
                    r.put("miniProgramPayEnabled", cap.miniProgramPayEnabled);
                    r.put("miniProgramWechatEnabled", cap.miniProgramPayEnabled && cap.miniProgramWechatEnabled);
                    r.put("miniProgramBalanceEnabled", cap.miniProgramPayEnabled && cap.miniProgramBalanceEnabled);
                    r.put("miniProgramAlipayEnabled", cap.miniProgramPayEnabled && cap.miniProgramAlipayEnabled);
                    r.put("wechatMerchantReady", cap.miniProgramWechatMerchantReady);
                    r.put("cashierPayEnabled", cap.cashierPayEnabled);
                } catch (Exception ignored) {
                }
            }
            Set<String> mchs = shopMchIdsMap.getOrDefault(sid, Collections.emptySet());
            r.put("mchIds", new ArrayList<>(mchs));
            rows.add(r);
        }
        return rows;
    }

    private Integer resolveEffectiveShopId(Integer activeShopId, List<Integer> tenantShopIds) {
        if (activeShopId != null && activeShopId > 0) {
            return activeShopId;
        }
        if (tenantShopIds != null && !tenantShopIds.isEmpty()) {
            return tenantShopIds.get(0);
        }
        return null;
    }

    private SaasTenantMiniProgram findByTenantId(long tenantId) {
        return mapper.selectOne(
                new QueryWrapper<SaasTenantMiniProgram>()
                        .eq("tenant_id", tenantId)
                        .last("LIMIT 1"));
    }

    private List<Map<String, Object>> buildSetupSteps(boolean hasAppId,
                                                      boolean hasSecret,
                                                      boolean verifiedOk,
                                                      boolean enabled,
                                                      String recommendedDomain) {
        List<Map<String, Object>> steps = new ArrayList<>();
        steps.add(step(1, "register", "注册并认证微信小程序",
                "前往微信公众平台（mp.weixin.qq.com）注册企业或个体户小程序，完成微信认证后即可获得正式点餐与支付能力。",
                hasAppId));
        steps.add(step(2, "credentials", "获取 AppID 与 AppSecret",
                "登录微信公众平台 → 开发管理 → 开发设置 → 开发者ID，复制 AppID 与 AppSecret，并将本系统服务器 IP 加入 IP 白名单。",
                hasAppId && hasSecret));
        steps.add(step(3, "domain", "配置服务器合法域名",
                "在「开发管理 → 开发设置 → 服务器域名」中，将 " + recommendedDomain + " 添加至 request / uploadFile / downloadFile 合法域名。",
                hasAppId && hasSecret && verifiedOk));
        steps.add(step(4, "activate", "连通性校验并启用小程序",
                "在右侧表单保存 AppID 与 AppSecret，点击「测试微信连通性」通过后打开「启用小程序服务」开关即可正常使用。",
                enabled && hasAppId && hasSecret));
        return steps;
    }

    private static Map<String, Object> step(int index, String key, String title, String desc, boolean done) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("index", index);
        m.put("key", key);
        m.put("title", title);
        m.put("description", desc);
        m.put("done", done);
        return m;
    }

    private String resolveRecommendedDomain(SaasTenantMiniProgram row, String requestServerHost) {
        if (row != null && StringUtils.hasText(row.getServer_domain())) {
            return row.getServer_domain().trim();
        }
        if (StringUtils.hasText(publicBaseUrl)) {
            return publicBaseUrl.trim();
        }
        if (StringUtils.hasText(requestServerHost)) {
            return requestServerHost.trim();
        }
        return "https://your-api-domain.com";
    }

    static String translateWechatErrCode(int errCode, String rawErrMsg) {
        switch (errCode) {
            case 40013:
                return "AppID 无效（40013）：请检查是否填写了正确的小程序 AppID（wx 开头 18 位）";
            case 40125:
                return "AppSecret 无效（40125）：请在微信公众平台核对或重置 AppSecret 后重新填写";
            case 40164:
                return "服务器 IP 不在白名单（40164）：请在微信公众平台「开发设置 → IP白名单」中添加本服务器出口 IP（" + rawErrMsg + "）";
            case 40001:
                return "AppSecret 错误或凭据失效（40001）：请重新复制正确的 AppSecret";
            default:
                return "微信校验失败[" + errCode + "]：" + rawErrMsg;
        }
    }

    private static String normalizeEnvVersion(String raw) {
        if ("trial".equalsIgnoreCase(raw)) {
            return "trial";
        }
        if ("develop".equalsIgnoreCase(raw)) {
            return "develop";
        }
        return "release";
    }

    private static String maskAppId(String appId) {
        if (!StringUtils.hasText(appId)) {
            return "";
        }
        String s = appId.trim();
        if (s.length() <= 8) {
            return s;
        }
        return s.substring(0, 6) + "****" + s.substring(s.length() - 4);
    }

    private static boolean parseBoolean(Object val, boolean fallback) {
        if (val == null) {
            return fallback;
        }
        if (val instanceof Boolean) {
            return (Boolean) val;
        }
        if (val instanceof Number) {
            return ((Number) val).intValue() != 0;
        }
        String s = String.valueOf(val).trim();
        if ("true".equalsIgnoreCase(s) || "1".equals(s)) {
            return true;
        }
        if ("false".equalsIgnoreCase(s) || "0".equals(s)) {
            return false;
        }
        return fallback;
    }

    private static Integer parseInteger(Object val) {
        if (val == null) {
            return null;
        }
        if (val instanceof Number) {
            return ((Number) val).intValue();
        }
        try {
            String s = String.valueOf(val).trim();
            return s.isEmpty() ? null : Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String trimToNull(Object val) {
        if (val == null) {
            return null;
        }
        String s = String.valueOf(val).trim();
        return s.isEmpty() ? null : s;
    }

    private static boolean safeEquals(String a, String b) {
        String na = a == null ? "" : a.trim();
        String nb = b == null ? "" : b.trim();
        return na.equals(nb);
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String formatDate(Date d) {
        if (d == null) {
            return "";
        }
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(d);
    }
}
