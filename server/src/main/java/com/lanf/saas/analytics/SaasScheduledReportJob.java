package com.lanf.saas.analytics;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "opendine.saas.foundation", name = "enabled", havingValue = "true")
class SaasScheduledReportJob {
    private final SaasScheduledReportService reports;

    SaasScheduledReportJob(SaasScheduledReportService reports) {
        this.reports = reports;
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    public void generate() {
        reports.runDue();
    }
}
