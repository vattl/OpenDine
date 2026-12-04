package com.lanf.saas.advisor.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * T3-04 AI 日报与周报定时推送任务（默认关闭，灰度开启）。
 */
@Component
public class SaasAiDigestJob {

    private static final Logger log = LoggerFactory.getLogger(SaasAiDigestJob.class);

    private final SaasAiDigestService digestService;
    private final boolean enabled;

    public SaasAiDigestJob(
            SaasAiDigestService digestService,
            @Value("${opendine.v2.saas.advisor.digest-job.enabled:false}") boolean enabled) {
        this.digestService = digestService;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${opendine.v2.saas.advisor.daily-cron:0 15 6 * * ?}")
    public void runDailyDigest() {
        if (!enabled) {
            return;
        }
        Map<String, Integer> stats = digestService.runScheduledDigest("DAILY", null);
        log.info("SaaS AI daily digest finished: {}", stats);
    }

    @Scheduled(cron = "${opendine.v2.saas.advisor.weekly-cron:0 30 6 ? * MON}")
    public void runWeeklyDigest() {
        if (!enabled) {
            return;
        }
        Map<String, Integer> stats = digestService.runScheduledDigest("WEEKLY", null);
        log.info("SaaS AI weekly digest finished: {}", stats);
    }
}
