package com.lanf.saas.advisor.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.saas.billing.entity.SaasTenantNotice;
import com.lanf.saas.billing.mapper.SaasTenantNoticeMapper;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.entity.SaasStore;
import com.lanf.saas.tenant.mapper.SaasStoreMapper;
import com.lanf.saas.tenant.service.SaasBusinessCalendar;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * T3-04 AI 日报/周报批量生成与站内提醒投递服务（同营业日/周期幂等）。
 */
@Service
@RequiredArgsConstructor
public class SaasAiDigestService {

    private static final Logger log = LoggerFactory.getLogger(SaasAiDigestService.class);

    private final SaasStoreMapper storeMapper;
    private final EntitlementService entitlementService;
    private final SaasAiAdvisorService advisorService;
    private final SaasTenantNoticeMapper noticeMapper;
    private final SaasBusinessCalendar calendar;

    public Map<String, Integer> runScheduledDigest(String reportType, LocalDate targetDate) {
        String normType = "WEEKLY".equalsIgnoreCase(reportType) ? "WEEKLY" : "DAILY";
        String featureKey = "WEEKLY".equals(normType) ? "ai.report.weekly" : "ai.report.daily";

        List<SaasStore> stores = storeMapper.selectList(new QueryWrapper<SaasStore>().eq("status", "ACTIVE"));
        int processed = 0;
        int skipped = 0;
        int noticesSent = 0;
        int errors = 0;
        Date now = new Date();

        for (SaasStore store : stores) {
            try {
                EntitlementDecision decision = entitlementService.checkFeature(
                        store.getTenant_id(), store.getId(), featureKey);
                if (!decision.isAllowed()) {
                    skipped++;
                    continue;
                }
                LocalDate anchor = targetDate != null ? targetDate : calendar.forStore(store).businessDay(now.toInstant()).minusDays(1);
                String toDate = anchor.toString();
                String fromDate = "WEEKLY".equals(normType) ? anchor.minusDays(6).toString() : toDate;
                Map<String, Object> result = advisorService.runDiagnosis(
                        store.getTenant_id(), store.getId(), null, normType, fromDate, toDate);
                processed++;

                @SuppressWarnings("unchecked")
                Map<String, Object> payload = (Map<String, Object>) result.get("payload");
                String headline = payload != null && payload.get("headline") != null
                        ? String.valueOf(payload.get("headline"))
                        : "AI 经营简报已生成";

                String dedupeKey = "AI_DIGEST:" + normType + ":" + store.getId() + ":" + toDate;
                if (insertNoticeIfAbsent(store.getTenant_id(), normType, store.getName(), headline, fromDate, toDate, dedupeKey, now)) {
                    noticesSent++;
                }
            } catch (Exception ex) {
                errors++;
                log.warn("AI {} digest failed for store {}: {}", normType, store.getId(), ex.getMessage());
            }
        }

        Map<String, Integer> stats = new LinkedHashMap<>();
        stats.put("processedStores", processed);
        stats.put("skippedStores", skipped);
        stats.put("noticesSent", noticesSent);
        stats.put("errors", errors);
        return stats;
    }

    private boolean insertNoticeIfAbsent(Long tenantId,
                                         String normType,
                                         String storeName,
                                         String headline,
                                         String fromDate,
                                         String toDate,
                                         String dedupeKey,
                                         Date now) {
        SaasTenantNotice existing = noticeMapper.selectOne(new QueryWrapper<SaasTenantNotice>()
                .eq("dedupe_key", dedupeKey)
                .last("LIMIT 1"));
        if (existing != null) {
            return false;
        }
        String label = "WEEKLY".equals(normType) ? "AI 经营周报" : "AI 经营日报";
        String window = fromDate.equals(toDate) ? toDate : (fromDate + " ~ " + toDate);

        SaasTenantNotice notice = new SaasTenantNotice();
        notice.setTenantId(tenantId);
        notice.setNoticeType("AI_" + normType.toUpperCase(Locale.ROOT) + "_DIGEST");
        notice.setTitle(label + " · " + (storeName != null ? storeName : "门店") + " (" + window + ")");
        notice.setContent(headline);
        notice.setIsRead(0);
        notice.setDedupeKey(dedupeKey);
        notice.setCreatedAt(now);
        noticeMapper.insert(notice);
        return true;
    }
}
