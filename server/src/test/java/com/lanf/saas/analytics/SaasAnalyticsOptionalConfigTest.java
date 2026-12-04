package com.lanf.saas.analytics;

import com.lanf.common.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SaasAnalyticsOptionalConfigTest {
    @Test
    void malformedModelBudgetDisablesOnlyModelCalls() {
        new ApplicationContextRunner().withUserConfiguration(SaasAnalyticsProvider.class)
                .withPropertyValues("opendine.saas.analytics.ai.url=https://example.invalid/v1/chat/completions",
                        "opendine.saas.analytics.ai.key=synthetic-test-token",
                        "opendine.saas.analytics.ai.model=synthetic-model",
                        "opendine.saas.analytics.ai.input-micros-per-million=1000",
                        "opendine.saas.analytics.ai.output-micros-per-million=1000",
                        "opendine.saas.analytics.ai.budget-micros-per-order=invalid")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    ApiException failure = assertThrows(ApiException.class,
                            () -> context.getBean(SaasAnalyticsProvider.class).quote(128));
                    assertEquals(503, failure.getHttpStatus());
                });
    }
}
