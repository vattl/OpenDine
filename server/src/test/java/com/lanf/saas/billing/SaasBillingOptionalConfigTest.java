package com.lanf.saas.billing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.saas.TenantAccess;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.PlatformTransactionManager;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class SaasBillingOptionalConfigTest {
    @Test
    void malformedOptionalCredentialsAndOperatorListDoNotPreventApplicationStartup() {
        new ApplicationContextRunner()
                .withUserConfiguration(SaasBillingService.class, WechatSaasPayment.class,
                        SaasBillingCallbackController.class)
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(TenantAccess.class, () -> mock(TenantAccess.class))
                .withBean(SaasBillingEntitlements.class, () -> mock(SaasBillingEntitlements.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues("opendine.saas.foundation.enabled=true",
                        "opendine.saas.billing.operator-admin-ids=7,invalid",
                        "opendine.saas.billing.wechat.enabled=true")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    SaasBillingService service = context.getBean(SaasBillingService.class);
                    assertFalse(service.paymentConfigured());
                    assertEquals(403, assertThrows(ApiException.class,
                            () -> service.publish(7, null)).getHttpStatus());
                    SaasBillingCallbackController callback = context.getBean(SaasBillingCallbackController.class);
                    assertEquals(503, assertThrows(ApiException.class,
                            () -> callback.notice(new MockHttpServletRequest(), new HttpHeaders())).getHttpStatus());
                });
    }
}
