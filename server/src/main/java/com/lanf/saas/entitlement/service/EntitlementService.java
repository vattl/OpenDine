package com.lanf.saas.entitlement.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.saas.entitlement.entity.SaasEntitlementUsage;
import com.lanf.saas.entitlement.entity.SaasPlan;
import com.lanf.saas.entitlement.entity.SaasPlanVersion;
import com.lanf.saas.entitlement.entity.SaasSubscription;
import com.lanf.saas.entitlement.mapper.SaasEntitlementUsageMapper;
import com.lanf.saas.entitlement.mapper.SaasPlanMapper;
import com.lanf.saas.entitlement.mapper.SaasPlanVersionMapper;
import com.lanf.saas.entitlement.mapper.SaasSubscriptionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;

/**
 * T1-04 订阅套餐与权益门禁引擎：
 * - pos.* 核心收银/KDS/交接班链路永远 fail-open，不受订阅过期或权益服务异常影响（FR-022）
 * - analytics.* / ai.* / data.import.* 等增值能力严格 fail-closed（FR-020 / FR-021）
 */
@Service
public class EntitlementService {

    private static final Logger log = LoggerFactory.getLogger(EntitlementService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SaasPlanMapper planMapper;
    private final SaasPlanVersionMapper planVersionMapper;
    private final SaasSubscriptionMapper subscriptionMapper;
    private final SaasEntitlementUsageMapper usageMapper;

    public EntitlementService(
            SaasPlanMapper planMapper,
            SaasPlanVersionMapper planVersionMapper,
            SaasSubscriptionMapper subscriptionMapper,
            SaasEntitlementUsageMapper usageMapper) {
        this.planMapper = planMapper;
        this.planVersionMapper = planVersionMapper;
        this.subscriptionMapper = subscriptionMapper;
        this.usageMapper = usageMapper;
    }

    public List<Map<String, Object>> listActivePlans() {
        List<SaasPlan> plans = planMapper.selectList(new QueryWrapper<SaasPlan>()
                .eq("status", "ACTIVE")
                .orderByAsc("sort_order")
                .orderByAsc("id"));
        List<Map<String, Object>> result = new ArrayList<>();
        if (plans == null) {
            return result;
        }
        for (SaasPlan plan : plans) {
            SaasPlanVersion pv = findActiveVersion(plan.getId());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", plan.getId());
            item.put("planCode", plan.getPlanCode());
            item.put("name", plan.getName());
            item.put("description", plan.getDescription());
            if (pv != null) {
                item.put("planVersionId", pv.getId());
                item.put("versionNo", pv.getVersionNo());
                item.put("monthlyPriceFen", pv.getMonthlyPriceFen());
                item.put("yearlyPriceFen", pv.getYearlyPriceFen());
                item.put("features", parseBooleanMap(pv.getFeatureFlagsJson()));
                item.put("quotas", parseIntMap(pv.getQuotaLimitsJson()));
            } else {
                item.put("features", Collections.emptyMap());
                item.put("quotas", Collections.emptyMap());
            }
            result.add(item);
        }
        return result;
    }

    public Map<String, Object> getEntitlementSummary(Long tenantId) {
        ResolvedSubscription resolved = resolveActiveSubscription(tenantId);
        Map<String, Boolean> features = parseBooleanMap(resolved.planVersion != null ? resolved.planVersion.getFeatureFlagsJson() : null);
        Map<String, Integer> quotas = parseIntMap(resolved.planVersion != null ? resolved.planVersion.getQuotaLimitsJson() : null);

        String periodKey = currentPeriodKey();
        Map<String, Integer> usageMap = new LinkedHashMap<>();
        if (tenantId != null) {
            List<SaasEntitlementUsage> usages = usageMapper.selectList(new QueryWrapper<SaasEntitlementUsage>()
                    .eq("tenant_id", tenantId)
                    .eq("period_key", periodKey));
            if (usages != null) {
                for (SaasEntitlementUsage u : usages) {
                    if (u.getFeatureKey() != null) {
                        usageMap.merge(u.getFeatureKey(), u.getUsedCount() != null ? u.getUsedCount() : 0, Integer::sum);
                    }
                }
            }
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("tenantId", tenantId);
        summary.put("planCode", resolved.planCode);
        summary.put("subscriptionStatus", resolved.status);
        summary.put("billingCycle", resolved.subscription != null ? resolved.subscription.getBillingCycle() : "FREE");
        summary.put("expiresAt", resolved.subscription != null ? resolved.subscription.getExpiresAt() : null);
        summary.put("periodKey", periodKey);
        summary.put("features", features);
        summary.put("quotas", quotas);
        summary.put("usage", usageMap);
        return summary;
    }

    public EntitlementDecision checkFeature(Long tenantId, Long saasStoreId, String featureKey) {
        return checkFeatureInternal(tenantId, saasStoreId, featureKey, 0);
    }

    public EntitlementDecision requireFeature(Long tenantId, Long saasStoreId, String featureKey) {
        EntitlementDecision decision = checkFeature(tenantId, saasStoreId, featureKey);
        if (!decision.isAllowed()) {
            throw new EntitlementDeniedException(decision);
        }
        return decision;
    }

    @Transactional(rollbackFor = Exception.class)
    public EntitlementDecision consumeQuota(Long tenantId, Long saasStoreId, String featureKey, int delta) {
        int step = Math.max(1, delta);
        if (isPosCoreFeature(featureKey)) {
            return EntitlementDecision.allow(featureKey, "FREE", "ACTIVE", "POS_CORE_ALWAYS_OPEN");
        }
        EntitlementDecision decision = checkFeatureInternal(tenantId, saasStoreId, featureKey, step);
        if (!decision.isAllowed()) {
            throw new EntitlementDeniedException(decision);
        }
        Integer limit = decision.getQuotaLimit();
        if (limit != null && limit >= 0 && tenantId != null) {
            long storeKey = saasStoreId != null && saasStoreId > 0 ? saasStoreId : 0L;
            String periodKey = currentPeriodKey();
            SaasEntitlementUsage existing = usageMapper.selectOne(new QueryWrapper<SaasEntitlementUsage>()
                    .eq("tenant_id", tenantId)
                    .eq("saas_store_id", storeKey)
                    .eq("feature_key", featureKey)
                    .eq("period_key", periodKey)
                    .last("LIMIT 1"));
            if (existing == null) {
                SaasEntitlementUsage row = new SaasEntitlementUsage();
                row.setTenantId(tenantId);
                row.setSaasStoreId(storeKey);
                row.setFeatureKey(featureKey);
                row.setPeriodKey(periodKey);
                row.setUsedCount(step);
                row.setQuotaLimit(limit);
                row.setUpdatedAt(new Date());
                usageMapper.insert(row);
                decision.setUsedCount(step);
                decision.setRemainingCount(Math.max(0, limit - step));
            } else {
                int newCount = (existing.getUsedCount() != null ? existing.getUsedCount() : 0) + step;
                existing.setUsedCount(newCount);
                existing.setQuotaLimit(limit);
                existing.setUpdatedAt(new Date());
                usageMapper.updateById(existing);
                decision.setUsedCount(newCount);
                decision.setRemainingCount(Math.max(0, limit - newCount));
            }
        }
        return decision;
    }

    @Transactional(rollbackFor = Exception.class)
    public void refundQuota(Long tenantId, Long saasStoreId, String featureKey, int delta) {
        if (isPosCoreFeature(featureKey) || tenantId == null) {
            return;
        }
        int step = Math.max(1, delta);
        long storeKey = saasStoreId != null && saasStoreId > 0 ? saasStoreId : 0L;
        String periodKey = currentPeriodKey();
        SaasEntitlementUsage existing = usageMapper.selectOne(new QueryWrapper<SaasEntitlementUsage>()
                .eq("tenant_id", tenantId)
                .eq("saas_store_id", storeKey)
                .eq("feature_key", featureKey)
                .eq("period_key", periodKey)
                .last("LIMIT 1"));
        if (existing != null && existing.getUsedCount() != null && existing.getUsedCount() > 0) {
            existing.setUsedCount(Math.max(0, existing.getUsedCount() - step));
            existing.setUpdatedAt(new Date());
            usageMapper.updateById(existing);
        }
    }

    public static boolean isPosCoreFeature(String featureKey) {
        return featureKey != null && featureKey.trim().startsWith("pos.");
    }

    private EntitlementDecision checkFeatureInternal(Long tenantId, Long saasStoreId, String featureKey, int requestedDelta) {
        if (featureKey == null || featureKey.trim().isEmpty()) {
            return EntitlementDecision.deny(featureKey, "FREE", "UNKNOWN", "INVALID_FEATURE_KEY", "缺少能力标识 featureKey", "PRO");
        }
        String normalizedKey = featureKey.trim();
        // POS 核心收银链路永远 fail-open，不受订阅过期/故障影响
        if (isPosCoreFeature(normalizedKey)) {
            return EntitlementDecision.allow(normalizedKey, "FREE", "ACTIVE", "POS_CORE_ALWAYS_OPEN");
        }

        if (tenantId == null) {
            return EntitlementDecision.deny(normalizedKey, "FREE", "NONE", "TENANT_REQUIRED", "缺少租户上下文，无法校验付费权益", suggestUpgradePlan(normalizedKey));
        }

        try {
            ResolvedSubscription resolved = resolveActiveSubscription(tenantId);
            if (resolved.planVersion == null) {
                return EntitlementDecision.deny(
                        normalizedKey,
                        resolved.planCode,
                        resolved.status,
                        "NO_ACTIVE_PLAN_VERSION",
                        "未找到有效套餐版本，请升级或联系管理员",
                        suggestUpgradePlan(normalizedKey));
            }

            Map<String, Boolean> features = parseBooleanMap(resolved.planVersion.getFeatureFlagsJson());
            boolean enabled = Boolean.TRUE.equals(features.get(normalizedKey));
            if (!enabled) {
                String upgradePlan = suggestUpgradePlan(normalizedKey);
                return EntitlementDecision.deny(
                        normalizedKey,
                        resolved.planCode,
                        resolved.status,
                        "PLAN_UPGRADE_REQUIRED",
                        "当前套餐（" + resolved.planCode + "）未包含能力 " + normalizedKey + "，请升级至 " + upgradePlan,
                        upgradePlan);
            }

            Map<String, Integer> quotas = parseIntMap(resolved.planVersion.getQuotaLimitsJson());
            Integer limit = quotas.get(normalizedKey);
            EntitlementDecision allowDecision = EntitlementDecision.allow(normalizedKey, resolved.planCode, resolved.status, "ALLOWED");
            if (limit != null && limit >= 0) {
                long storeKey = saasStoreId != null && saasStoreId > 0 ? saasStoreId : 0L;
                SaasEntitlementUsage usage = usageMapper.selectOne(new QueryWrapper<SaasEntitlementUsage>()
                        .eq("tenant_id", tenantId)
                        .eq("saas_store_id", storeKey)
                        .eq("feature_key", normalizedKey)
                        .eq("period_key", currentPeriodKey())
                        .last("LIMIT 1"));
                int used = usage != null && usage.getUsedCount() != null ? usage.getUsedCount() : 0;
                allowDecision.setQuotaLimit(limit);
                allowDecision.setUsedCount(used);
                allowDecision.setRemainingCount(Math.max(0, limit - used));
                if (used + requestedDelta > limit) {
                    EntitlementDecision denied = EntitlementDecision.deny(
                            normalizedKey,
                            resolved.planCode,
                            resolved.status,
                            "QUOTA_EXCEEDED",
                            "本月配额已用尽（" + used + "/" + limit + "）",
                            suggestUpgradePlan(normalizedKey));
                    denied.setQuotaLimit(limit);
                    denied.setUsedCount(used);
                    denied.setRemainingCount(0);
                    return denied;
                }
            }
            return allowDecision;
        } catch (Exception ex) {
            log.warn("Entitlement check fail-closed for tenant={}, feature={}: {}", tenantId, normalizedKey, ex.getMessage());
            return EntitlementDecision.deny(
                    normalizedKey,
                    "UNKNOWN",
                    "ERROR",
                    "ENTITLEMENT_CHECK_FAILED",
                    "权益校验暂不可用，请稍后重试",
                    suggestUpgradePlan(normalizedKey));
        }
    }

    private ResolvedSubscription resolveActiveSubscription(Long tenantId) {
        Date now = new Date();
        SaasSubscription latest = tenantId == null ? null : subscriptionMapper.selectOne(
                new QueryWrapper<SaasSubscription>()
                        .eq("tenant_id", tenantId)
                        .in("status", Arrays.asList("ACTIVE", "TRIAL", "GRACE"))
                        .orderByDesc("id")
                        .last("LIMIT 1"));
        if (latest != null && isWithinTerm(latest, now)) {
            SaasPlanVersion pv = latest.getPlanVersionId() != null ? planVersionMapper.selectById(latest.getPlanVersionId()) : null;
            if (pv != null) {
                return new ResolvedSubscription(latest, latest.getPlanCode(), latest.getStatus(), pv);
            }
        }

        // 无有效付费订阅或已过期 -> 降级为 FREE 套餐版本
        SaasPlan freePlan = planMapper.selectOne(new QueryWrapper<SaasPlan>()
                .eq("plan_code", "FREE")
                .last("LIMIT 1"));
        SaasPlanVersion freeVersion = freePlan != null ? findActiveVersion(freePlan.getId()) : null;
        String status = (latest != null && !isWithinTerm(latest, now)) ? "EXPIRED" : "ACTIVE";
        return new ResolvedSubscription(latest, "FREE", status, freeVersion);
    }

    private static boolean isWithinTerm(SaasSubscription sub, Date now) {
        if ("FREE".equalsIgnoreCase(sub.getPlanCode()) && sub.getExpiresAt() == null) {
            return true;
        }
        if (sub.getExpiresAt() == null || !sub.getExpiresAt().before(now)) {
            return true;
        }
        return sub.getGraceUntil() != null && !sub.getGraceUntil().before(now);
    }

    private SaasPlanVersion findActiveVersion(Long planId) {
        if (planId == null) {
            return null;
        }
        return planVersionMapper.selectOne(new QueryWrapper<SaasPlanVersion>()
                .eq("plan_id", planId)
                .eq("is_active", 1)
                .orderByDesc("version_no")
                .last("LIMIT 1"));
    }

    private static String suggestUpgradePlan(String featureKey) {
        if (featureKey != null && featureKey.startsWith("ai.")) {
            return "AI_OPS";
        }
        return "PRO";
    }

    private static String currentPeriodKey() {
        return YearMonth.now(ZoneId.of("Asia/Shanghai")).toString();
    }

    private static Map<String, Boolean> parseBooleanMap(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            return MAPPER.readValue(json, new TypeReference<Map<String, Boolean>>() {});
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    private static Map<String, Integer> parseIntMap(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            return MAPPER.readValue(json, new TypeReference<Map<String, Integer>>() {});
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    private static final class ResolvedSubscription {
        final SaasSubscription subscription;
        final String planCode;
        final String status;
        final SaasPlanVersion planVersion;

        ResolvedSubscription(SaasSubscription subscription, String planCode, String status, SaasPlanVersion planVersion) {
            this.subscription = subscription;
            this.planCode = planCode;
            this.status = status;
            this.planVersion = planVersion;
        }
    }
}
