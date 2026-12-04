package com.lanf.saas.entitlement.service;

import com.lanf.saas.entitlement.entity.SaasEntitlementUsage;
import com.lanf.saas.entitlement.entity.SaasPlan;
import com.lanf.saas.entitlement.entity.SaasPlanVersion;
import com.lanf.saas.entitlement.entity.SaasSubscription;
import com.lanf.saas.entitlement.mapper.SaasEntitlementUsageMapper;
import com.lanf.saas.entitlement.mapper.SaasPlanMapper;
import com.lanf.saas.entitlement.mapper.SaasPlanVersionMapper;
import com.lanf.saas.entitlement.mapper.SaasSubscriptionMapper;
import org.junit.jupiter.api.Test;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class EntitlementServiceTest {

    @Test
    void posCoreFeaturesAlwaysFailOpenEvenWhenSubscriptionLookupThrows() {
        SaasPlanMapper planMapper = mock(SaasPlanMapper.class);
        SaasPlanVersionMapper pvMapper = mock(SaasPlanVersionMapper.class);
        SaasSubscriptionMapper subMapper = mock(SaasSubscriptionMapper.class);
        SaasEntitlementUsageMapper usageMapper = mock(SaasEntitlementUsageMapper.class);

        when(subMapper.selectOne(any())).thenThrow(new RuntimeException("DB temporarily unavailable"));

        EntitlementService service = new EntitlementService(planMapper, pvMapper, subMapper, usageMapper);
        EntitlementDecision decision = service.checkFeature(1L, 10L, "pos.order.create");
        assertTrue(decision.isAllowed());
        assertEquals("POS_CORE_ALWAYS_OPEN", decision.getReasonCode());

        EntitlementDecision kds = service.consumeQuota(1L, 10L, "pos.kds.operate", 1);
        assertTrue(kds.isAllowed());
    }

    @Test
    void freePlanBlocksAiAndProFeaturesFailClosed() {
        SaasPlanMapper planMapper = mock(SaasPlanMapper.class);
        SaasPlanVersionMapper pvMapper = mock(SaasPlanVersionMapper.class);
        SaasSubscriptionMapper subMapper = mock(SaasSubscriptionMapper.class);
        SaasEntitlementUsageMapper usageMapper = mock(SaasEntitlementUsageMapper.class);

        SaasPlan freePlan = new SaasPlan();
        freePlan.setId(1L);
        freePlan.setPlanCode("FREE");

        SaasPlanVersion freeVersion = new SaasPlanVersion();
        freeVersion.setId(11L);
        freeVersion.setPlanId(1L);
        freeVersion.setFeatureFlagsJson("{\"pos.checkout\":true,\"analytics.history.view\":false,\"ai.diagnosis.run\":false}");
        freeVersion.setQuotaLimitsJson("{\"ai.diagnosis.run\":0}");

        when(subMapper.selectOne(any())).thenReturn(null);
        when(planMapper.selectOne(any())).thenReturn(freePlan);
        when(pvMapper.selectOne(any())).thenReturn(freeVersion);

        EntitlementService service = new EntitlementService(planMapper, pvMapper, subMapper, usageMapper);

        EntitlementDecision aiDecision = service.checkFeature(1L, 0L, "ai.diagnosis.run");
        assertFalse(aiDecision.isAllowed());
        assertEquals("PLAN_UPGRADE_REQUIRED", aiDecision.getReasonCode());
        assertEquals("AI_OPS", aiDecision.getUpgradePlanCode());

        assertThrows(EntitlementDeniedException.class, () -> service.requireFeature(1L, 0L, "analytics.history.view"));
    }

    @Test
    void aiOpsPlanEnforcesMonthlyQuotaAndTracksUsage() {
        SaasPlanMapper planMapper = mock(SaasPlanMapper.class);
        SaasPlanVersionMapper pvMapper = mock(SaasPlanVersionMapper.class);
        SaasSubscriptionMapper subMapper = mock(SaasSubscriptionMapper.class);
        SaasEntitlementUsageMapper usageMapper = mock(SaasEntitlementUsageMapper.class);

        SaasSubscription sub = new SaasSubscription();
        sub.setId(5L);
        sub.setTenantId(2L);
        sub.setPlanCode("AI_OPS");
        sub.setPlanVersionId(31L);
        sub.setStatus("ACTIVE");
        sub.setExpiresAt(new Date(System.currentTimeMillis() + 86400_000L));

        SaasPlanVersion aiVersion = new SaasPlanVersion();
        aiVersion.setId(31L);
        aiVersion.setFeatureFlagsJson("{\"ai.diagnosis.run\":true}");
        aiVersion.setQuotaLimitsJson("{\"ai.diagnosis.run\":2}");

        SaasEntitlementUsage existingUsage = new SaasEntitlementUsage();
        existingUsage.setId(100L);
        existingUsage.setTenantId(2L);
        existingUsage.setSaasStoreId(0L);
        existingUsage.setFeatureKey("ai.diagnosis.run");
        existingUsage.setUsedCount(1);
        existingUsage.setQuotaLimit(2);

        when(subMapper.selectOne(any())).thenReturn(sub);
        when(pvMapper.selectById(31L)).thenReturn(aiVersion);
        when(usageMapper.selectOne(any())).thenReturn(existingUsage);

        EntitlementService service = new EntitlementService(planMapper, pvMapper, subMapper, usageMapper);

        // 1 -> 2 is allowed
        EntitlementDecision consumed = service.consumeQuota(2L, 0L, "ai.diagnosis.run", 1);
        assertTrue(consumed.isAllowed());
        assertEquals(2, consumed.getUsedCount());
        assertEquals(0, consumed.getRemainingCount());
        verify(usageMapper).updateById(any(SaasEntitlementUsage.class));

        // 2 -> 3 exceeds quota limit 2
        assertThrows(EntitlementDeniedException.class, () -> service.consumeQuota(2L, 0L, "ai.diagnosis.run", 1));
    }
}
