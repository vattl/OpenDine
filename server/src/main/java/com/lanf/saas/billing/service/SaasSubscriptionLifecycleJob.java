package com.lanf.saas.billing.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.Map;

/**
 * T1-06 订阅到期提醒与降级定时任务（默认关闭，灰度开启）。
 */
@Component
public class SaasSubscriptionLifecycleJob {

    private static final Logger log = LoggerFactory.getLogger(SaasSubscriptionLifecycleJob.class);

    private final SaasSubscriptionLifecycleService lifecycleService;
    private final boolean enabled;

    public SaasSubscriptionLifecycleJob(
            SaasSubscriptionLifecycleService lifecycleService,
            @Value("${opendine.v2.saas.billing.lifecycle-job.enabled:false}") boolean enabled) {
        this.lifecycleService = lifecycleService;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${opendine.v2.saas.billing.lifecycle-cron:0 */15 * * * ?}")
    public void runLifecycleSweep() {
        if (!enabled) {
            return;
        }
        Map<String, Integer> stats = lifecycleService.processExpirationsAndReminders(new Date());
        log.info("SaaS subscription lifecycle sweep finished: {}", stats);
    }
}
