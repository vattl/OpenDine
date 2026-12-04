package com.lanf.saas.billing.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.saas.billing.entity.SaasDomainEventOutbox;
import com.lanf.saas.billing.entity.SaasTenantNotice;
import com.lanf.saas.billing.mapper.SaasDomainEventOutboxMapper;
import com.lanf.saas.billing.mapper.SaasTenantNoticeMapper;
import com.lanf.saas.entitlement.entity.SaasPlan;
import com.lanf.saas.entitlement.entity.SaasPlanVersion;
import com.lanf.saas.entitlement.entity.SaasSubscription;
import com.lanf.saas.entitlement.mapper.SaasPlanMapper;
import com.lanf.saas.entitlement.mapper.SaasPlanVersionMapper;
import com.lanf.saas.entitlement.mapper.SaasSubscriptionMapper;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * T1-06 订阅生命周期治理：
 * 1) 到期前 3 天幂等发送站内提醒 + SubscriptionExpiringSoon outbox；
 * 2) 到期进入 GRACE（若有宽限期）或 EXPIRED，自动降级为 FREE，发送 SubscriptionExpired outbox；
 * 3) 任何降级/过期均不影响 pos.* 核心收银操作（由 EntitlementService 保证）。
 */
@Service
public class SaasSubscriptionLifecycleService {

    private final SaasSubscriptionMapper subscriptionMapper;
    private final SaasPlanMapper planMapper;
    private final SaasPlanVersionMapper planVersionMapper;
    private final SaasDomainEventOutboxMapper outboxMapper;
    private final SaasTenantNoticeMapper noticeMapper;

    public SaasSubscriptionLifecycleService(
            SaasSubscriptionMapper subscriptionMapper,
            SaasPlanMapper planMapper,
            SaasPlanVersionMapper planVersionMapper,
            SaasDomainEventOutboxMapper outboxMapper,
            SaasTenantNoticeMapper noticeMapper) {
        this.subscriptionMapper = subscriptionMapper;
        this.planMapper = planMapper;
        this.planVersionMapper = planVersionMapper;
        this.outboxMapper = outboxMapper;
        this.noticeMapper = noticeMapper;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Integer> processExpirationsAndReminders(Date now) {
        Date effectiveNow = now != null ? now : new Date();
        Instant nowInstant = effectiveNow.toInstant();
        Date remindCutoff = Date.from(nowInstant.plus(3, ChronoUnit.DAYS));

        int remindedCount = 0;
        int graceCount = 0;
        int expiredCount = 0;

        // 1. 即将到期提醒（未来 3 天内到期且非 FREE）
        List<SaasSubscription> expiringSoon = subscriptionMapper.selectList(new QueryWrapper<SaasSubscription>()
                .in("status", Arrays.asList("ACTIVE", "TRIAL"))
                .ne("plan_code", "FREE")
                .gt("expires_at", effectiveNow)
                .le("expires_at", remindCutoff));
        if (expiringSoon != null) {
            String dayKey = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString();
            for (SaasSubscription sub : expiringSoon) {
                String dedupe = "EXPIRING:" + sub.getId() + ":" + dayKey;
                boolean created = writeOutboxIfAbsent(
                        "SubscriptionExpiringSoon",
                        sub,
                        dedupe,
                        "{\"subscriptionId\":" + sub.getId() + ",\"tenantId\":" + sub.getTenantId()
                                + ",\"planCode\":\"" + sub.getPlanCode() + "\"}",
                        effectiveNow);
                writeNoticeIfAbsent(
                        sub.getTenantId(),
                        "SUBSCRIPTION_EXPIRING",
                        "订阅即将到期提醒",
                        "您的 " + sub.getPlanCode() + " 订阅将于 3 天内到期，请及时续费以免影响高级报表与 AI 参谋功能。",
                        dedupe,
                        effectiveNow);
                if (created) {
                    remindedCount++;
                }
            }
        }

        // 2. 已过 expires_at 的 ACTIVE / TRIAL 订阅：进入 GRACE 或 EXPIRED
        List<SaasSubscription> pastDue = subscriptionMapper.selectList(new QueryWrapper<SaasSubscription>()
                .in("status", Arrays.asList("ACTIVE", "TRIAL"))
                .ne("plan_code", "FREE")
                .isNotNull("expires_at")
                .le("expires_at", effectiveNow));
        if (pastDue != null) {
            for (SaasSubscription sub : pastDue) {
                if (sub.getGraceUntil() != null && sub.getGraceUntil().after(effectiveNow)) {
                    sub.setStatus("GRACE");
                    sub.setUpdatedAt(effectiveNow);
                    subscriptionMapper.updateById(sub);
                    graceCount++;
                } else {
                    expireAndDowngrade(sub, effectiveNow);
                    expiredCount++;
                }
            }
        }

        // 3. 宽限期已过的 GRACE 订阅：降级为 EXPIRED
        List<SaasSubscription> graceExpired = subscriptionMapper.selectList(new QueryWrapper<SaasSubscription>()
                .eq("status", "GRACE")
                .ne("plan_code", "FREE")
                .isNotNull("grace_until")
                .le("grace_until", effectiveNow));
        if (graceExpired != null) {
            for (SaasSubscription sub : graceExpired) {
                expireAndDowngrade(sub, effectiveNow);
                expiredCount++;
            }
        }

        Map<String, Integer> stats = new LinkedHashMap<>();
        stats.put("reminded", remindedCount);
        stats.put("enteredGrace", graceCount);
        stats.put("expired", expiredCount);
        return stats;
    }

    public List<SaasTenantNotice> listNotices(Long tenantId, boolean unreadOnly) {
        if (tenantId == null) {
            return Collections.emptyList();
        }
        QueryWrapper<SaasTenantNotice> qw = new QueryWrapper<SaasTenantNotice>()
                .eq("tenant_id", tenantId);
        if (unreadOnly) {
            qw.eq("is_read", 0);
        }
        qw.orderByDesc("id").last("LIMIT 50");
        return noticeMapper.selectList(qw);
    }

    @Transactional(rollbackFor = Exception.class)
    public SaasTenantNotice markNoticeRead(Long tenantId, Long noticeId) {
        if (tenantId == null || noticeId == null) {
            return null;
        }
        SaasTenantNotice notice = noticeMapper.selectById(noticeId);
        if (notice == null) {
            return null;
        }
        if (!tenantId.equals(notice.getTenantId())) {
            throw new TenantAccessDeniedException(403, "无权操作其他租户站内消息");
        }
        if (!Integer.valueOf(1).equals(notice.getIsRead())) {
            notice.setIsRead(1);
            notice.setReadAt(new Date());
            noticeMapper.updateById(notice);
        }
        return notice;
    }

    private void expireAndDowngrade(SaasSubscription sub, Date now) {
        sub.setStatus("EXPIRED");
        sub.setUpdatedAt(now);
        subscriptionMapper.updateById(sub);

        ensureFreeSubscription(sub.getTenantId(), now);

        String dedupe = "EXPIRED:" + sub.getId();
        writeOutboxIfAbsent(
                "SubscriptionExpired",
                sub,
                dedupe,
                "{\"subscriptionId\":" + sub.getId() + ",\"tenantId\":" + sub.getTenantId()
                        + ",\"expiredPlanCode\":\"" + sub.getPlanCode() + "\"}",
                now);
        writeNoticeIfAbsent(
                sub.getTenantId(),
                "SUBSCRIPTION_EXPIRED",
                "订阅已到期并降级为基础免费版",
                "您的 " + sub.getPlanCode() + " 订阅已到期，系统已自动切换至基础免费版（FREE）。收银点餐、KDS 与交接班核心功能不受任何影响。",
                dedupe,
                now);
    }

    private void ensureFreeSubscription(Long tenantId, Date now) {
        if (tenantId == null) {
            return;
        }
        SaasSubscription existingActive = subscriptionMapper.selectOne(new QueryWrapper<SaasSubscription>()
                .eq("tenant_id", tenantId)
                .eq("status", "ACTIVE")
                .last("LIMIT 1"));
        if (existingActive != null) {
            return;
        }
        SaasPlan freePlan = planMapper.selectOne(new QueryWrapper<SaasPlan>()
                .eq("plan_code", "FREE")
                .last("LIMIT 1"));
        if (freePlan == null) {
            return;
        }
        SaasPlanVersion freeVersion = planVersionMapper.selectOne(new QueryWrapper<SaasPlanVersion>()
                .eq("plan_id", freePlan.getId())
                .eq("is_active", 1)
                .orderByDesc("version_no")
                .last("LIMIT 1"));
        if (freeVersion == null) {
            return;
        }
        SaasSubscription freeSub = new SaasSubscription();
        freeSub.setTenantId(tenantId);
        freeSub.setPlanVersionId(freeVersion.getId());
        freeSub.setPlanCode("FREE");
        freeSub.setStatus("ACTIVE");
        freeSub.setBillingCycle("FREE");
        freeSub.setStartedAt(now);
        freeSub.setExpiresAt(null);
        freeSub.setAutoRenew(0);
        freeSub.setCreatedAt(now);
        freeSub.setUpdatedAt(now);
        subscriptionMapper.insert(freeSub);
    }

    private boolean writeOutboxIfAbsent(
            String eventType,
            SaasSubscription sub,
            String idempotencyKey,
            String payloadJson,
            Date now) {
        SaasDomainEventOutbox existing = outboxMapper.selectOne(new QueryWrapper<SaasDomainEventOutbox>()
                .eq("idempotency_key", idempotencyKey)
                .last("LIMIT 1"));
        if (existing != null) {
            return false;
        }
        SaasDomainEventOutbox event = new SaasDomainEventOutbox();
        event.setEventType(eventType);
        event.setAggregateType("SAAS_SUBSCRIPTION");
        event.setAggregateId(sub.getId());
        event.setTenantId(sub.getTenantId());
        event.setIdempotencyKey(idempotencyKey);
        event.setPayloadJson(payloadJson);
        event.setStatus("PENDING");
        event.setRetryCount(0);
        event.setCreatedAt(now);
        outboxMapper.insert(event);
        return true;
    }

    private void writeNoticeIfAbsent(
            Long tenantId,
            String noticeType,
            String title,
            String content,
            String dedupeKey,
            Date now) {
        SaasTenantNotice existing = noticeMapper.selectOne(new QueryWrapper<SaasTenantNotice>()
                .eq("dedupe_key", dedupeKey)
                .last("LIMIT 1"));
        if (existing != null) {
            return;
        }
        SaasTenantNotice notice = new SaasTenantNotice();
        notice.setTenantId(tenantId);
        notice.setNoticeType(noticeType);
        notice.setTitle(title);
        notice.setContent(content);
        notice.setIsRead(0);
        notice.setDedupeKey(dedupeKey);
        notice.setCreatedAt(now);
        noticeMapper.insert(notice);
    }
}
