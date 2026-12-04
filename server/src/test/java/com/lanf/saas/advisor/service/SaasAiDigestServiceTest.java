package com.lanf.saas.advisor.service;

import com.lanf.saas.billing.entity.SaasTenantNotice;
import com.lanf.saas.billing.mapper.SaasTenantNoticeMapper;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.entity.SaasStore;
import com.lanf.saas.tenant.mapper.SaasStoreMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import com.lanf.saas.tenant.service.SaasBusinessCalendar;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SaasAiDigestServiceTest {

    @Mock
    private SaasBusinessCalendar calendar;

    @Mock
    private SaasStoreMapper storeMapper;
    @Mock
    private EntitlementService entitlementService;
    @Mock
    private SaasAiAdvisorService advisorService;
    @Mock
    private SaasTenantNoticeMapper noticeMapper;

    private SaasAiDigestService service;

    @BeforeEach
    void setUp() {
        service = new SaasAiDigestService(storeMapper, entitlementService, advisorService, noticeMapper, calendar);
    }

    @Test
    void runScheduledDigest_filtersByEntitlementAndDeduplicatesNotices() {
        SaasStore s1 = new SaasStore();
        s1.setId(100L);
        s1.setTenant_id(1L);
        s1.setName("旗舰店");

        SaasStore s2 = new SaasStore();
        s2.setId(101L);
        s2.setTenant_id(2L);
        s2.setName("免费体验店");

        when(storeMapper.selectList(any())).thenReturn(Arrays.asList(s1, s2));
        when(entitlementService.checkFeature(1L, 100L, "ai.report.daily"))
                .thenReturn(EntitlementDecision.allow("ai.report.daily", "AI_OPS", "ACTIVE", "OK"));
        when(entitlementService.checkFeature(2L, 101L, "ai.report.daily"))
                .thenReturn(EntitlementDecision.deny("ai.report.daily", "FREE", "ACTIVE", "PLAN_FEATURE_LOCKED", "请升级", "AI_OPS"));

        Map<String, Object> diagRes = new LinkedHashMap<>();
        diagRes.put("payload", Collections.singletonMap("headline", "昨日营业整体平稳"));
        when(advisorService.runDiagnosis(1L, 100L, null, "DAILY", "2026-11-14", "2026-11-14"))
                .thenReturn(diagRes);
        when(noticeMapper.selectOne(any())).thenReturn(null).thenReturn(new SaasTenantNotice());

        Map<String, Integer> firstRun = service.runScheduledDigest("DAILY", LocalDate.of(2026, 11, 14));
        assertEquals(1, firstRun.get("processedStores"));
        assertEquals(1, firstRun.get("skippedStores"));
        assertEquals(1, firstRun.get("noticesSent"));
        assertEquals(0, firstRun.get("errors"));
        verify(noticeMapper, times(1)).insert(any(SaasTenantNotice.class));

        Map<String, Integer> secondRun = service.runScheduledDigest("DAILY", LocalDate.of(2026, 11, 14));
        assertEquals(0, secondRun.get("noticesSent"));
    }
}
