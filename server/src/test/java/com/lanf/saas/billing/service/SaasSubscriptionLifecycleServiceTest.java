package com.lanf.saas.billing.service;

import com.lanf.saas.billing.entity.SaasDomainEventOutbox;
import com.lanf.saas.billing.entity.SaasTenantNotice;
import com.lanf.saas.billing.mapper.SaasDomainEventOutboxMapper;
import com.lanf.saas.billing.mapper.SaasTenantNoticeMapper;
import com.lanf.saas.entitlement.entity.SaasPlan;
import com.lanf.saas.entitlement.entity.SaasPlanVersion;
import com.lanf.saas.entitlement.entity.SaasSubscription;
import com.lanf.saas.entitlement.mapper.SaasEntitlementUsageMapper;
import com.lanf.saas.entitlement.mapper.SaasPlanMapper;
import com.lanf.saas.entitlement.mapper.SaasPlanVersionMapper;
import com.lanf.saas.entitlement.mapper.SaasSubscriptionMapper;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Date;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SaasSubscriptionLifecycleServiceTest {

    @Test
    void expiringSoonSendsIdempotentReminderAndOutbox() {
        SaasSubscriptionMapper subMapper = mock(SaasSubscriptionMapper.class);
        SaasPlanMapper planMapper = mock(SaasPlanMapper.class);
        SaasPlanVersionMapper pvMapper = mock(SaasPlanVersionMapper.class);
        SaasDomainEventOutboxMapper outboxMapper = mock(SaasDomainEventOutboxMapper.class);
        SaasTenantNoticeMapper noticeMapper = mock(SaasTenantNoticeMapper.class);

        SaasSubscription soon = new SaasSubscription();
        soon.setId(10L);
        soon.setTenantId(1L);
        soon.setPlanCode("PRO");
        soon.setStatus("ACTIVE");
        soon.setExpiresAt(new Date(System.currentTimeMillis() + 86400_000L));

        when(subMapper.selectList(any()))
                .thenReturn(Collections.singletonList(soon))
                .thenReturn(Collections.emptyList())
                .thenReturn(Collections.emptyList());
        when(outboxMapper.selectOne(any())).thenReturn(null);
        when(noticeMapper.selectOne(any())).thenReturn(null);

        SaasSubscriptionLifecycleService service = new SaasSubscriptionLifecycleService(
                subMapper, planMapper, pvMapper, outboxMapper, noticeMapper);

        Map<String, Integer> stats = service.processExpirationsAndReminders(new Date());
        assertEquals(1, stats.get("reminded"));
        verify(outboxMapper, times(1)).insert(any(SaasDomainEventOutbox.class));
        verify(noticeMapper, times(1)).insert(any(SaasTenantNotice.class));
    }

    @Test
    void expiredSubscriptionDowngradesToFreeWithoutBlockingPosCore() {
        SaasSubscriptionMapper subMapper = mock(SaasSubscriptionMapper.class);
        SaasPlanMapper planMapper = mock(SaasPlanMapper.class);
        SaasPlanVersionMapper pvMapper = mock(SaasPlanVersionMapper.class);
        SaasDomainEventOutboxMapper outboxMapper = mock(SaasDomainEventOutboxMapper.class);
        SaasTenantNoticeMapper noticeMapper = mock(SaasTenantNoticeMapper.class);

        SaasSubscription expired = new SaasSubscription();
        expired.setId(20L);
        expired.setTenantId(2L);
        expired.setPlanCode("AI_OPS");
        expired.setStatus("ACTIVE");
        expired.setExpiresAt(new Date(System.currentTimeMillis() - 3600_000L));

        SaasPlan freePlan = new SaasPlan();
        freePlan.setId(1L);
        freePlan.setPlanCode("FREE");

        SaasPlanVersion freeVersion = new SaasPlanVersion();
        freeVersion.setId(11L);
        freeVersion.setPlanId(1L);
        freeVersion.setFeatureFlagsJson("{\"pos.order.create\":true,\"ai.diagnosis.run\":false}");
        freeVersion.setQuotaLimitsJson("{\"ai.diagnosis.run\":0}");

        when(subMapper.selectList(any()))
                .thenReturn(Collections.emptyList())
                .thenReturn(Collections.singletonList(expired))
                .thenReturn(Collections.emptyList());
        when(subMapper.selectOne(any())).thenReturn(null);
        when(planMapper.selectOne(any())).thenReturn(freePlan);
        when(pvMapper.selectOne(any())).thenReturn(freeVersion);
        when(outboxMapper.selectOne(any())).thenReturn(null);
        when(noticeMapper.selectOne(any())).thenReturn(null);

        SaasSubscriptionLifecycleService lifecycleService = new SaasSubscriptionLifecycleService(
                subMapper, planMapper, pvMapper, outboxMapper, noticeMapper);

        Map<String, Integer> stats = lifecycleService.processExpirationsAndReminders(new Date());
        assertEquals(1, stats.get("expired"));
        assertEquals("EXPIRED", expired.getStatus());
        verify(subMapper).updateById(expired);
        verify(subMapper).insert(argThat(s -> "FREE".equals(s.getPlanCode()) && "ACTIVE".equals(s.getStatus())));
        verify(outboxMapper).insert(argThat(e -> "SubscriptionExpired".equals(e.getEventType())));

        // 过期降级后 POS 核心收银依然 fail-open，AI 功能 fail-closed
        EntitlementService entitlementService = new EntitlementService(
                planMapper, pvMapper, subMapper, mock(SaasEntitlementUsageMapper.class));
        EntitlementDecision posDecision = entitlementService.checkFeature(2L, 0L, "pos.order.create");
        EntitlementDecision aiDecision = entitlementService.checkFeature(2L, 0L, "ai.diagnosis.run");
        assertTrue(posDecision.isAllowed());
        assertFalse(aiDecision.isAllowed());
    }

    @Test
    void crossTenantNoticeReadIsBlocked() {
        SaasTenantNoticeMapper noticeMapper = mock(SaasTenantNoticeMapper.class);
        SaasTenantNotice notice = new SaasTenantNotice();
        notice.setId(5L);
        notice.setTenantId(99L);
        when(noticeMapper.selectById(5L)).thenReturn(notice);

        SaasSubscriptionLifecycleService service = new SaasSubscriptionLifecycleService(
                mock(SaasSubscriptionMapper.class),
                mock(SaasPlanMapper.class),
                mock(SaasPlanVersionMapper.class),
                mock(SaasDomainEventOutboxMapper.class),
                noticeMapper);

        assertThrows(TenantAccessDeniedException.class, () -> service.markNoticeRead(1L, 5L));
    }
}
