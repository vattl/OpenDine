package com.lanf.saas.billing.controller;

import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.billing.entity.SaasTenantNotice;
import com.lanf.saas.billing.service.SaasSubscriptionLifecycleService;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SaasNoticeControllerTest {

    private SaasSubscriptionLifecycleService lifecycleService;
    private TenantContextResolver tenantContextResolver;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        lifecycleService = mock(SaasSubscriptionLifecycleService.class);
        tenantContextResolver = mock(TenantContextResolver.class);
        MockHttpServletRequest servletRequest = new MockHttpServletRequest();
        servletRequest.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 1);

        SaasNoticeController controller = new SaasNoticeController();
        ReflectionTestUtils.setField(controller, "lifecycleService", lifecycleService);
        ReflectionTestUtils.setField(controller, "tenantContextResolver", tenantContextResolver);
        ReflectionTestUtils.setField(controller, "request", servletRequest);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void listsNoticesAndMarksReadWithTenantIsolation() throws Exception {
        TenantContext ctx = new TenantContext(
                10L, "DEFAULT_SELF", 1L, 1, "OWNER", 100L, 1, "POS", "Asia/Shanghai", "06:00", Collections.emptyList());
        when(tenantContextResolver.resolveForAdmin(1, null, null)).thenReturn(ctx);

        SaasTenantNotice notice = new SaasTenantNotice();
        notice.setId(7L);
        notice.setTenantId(10L);
        notice.setTitle("订阅即将到期提醒");
        notice.setIsRead(0);

        when(lifecycleService.listNotices(10L, false)).thenReturn(Collections.singletonList(notice));

        mockMvc.perform(get("/api/saas/v1/notices"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.notices[0].id").value(7));

        SaasTenantNotice readNotice = new SaasTenantNotice();
        readNotice.setId(7L);
        readNotice.setIsRead(1);
        when(lifecycleService.markNoticeRead(10L, 7L)).thenReturn(readNotice);

        mockMvc.perform(post("/api/saas/v1/notices/7/read"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.notice.isRead").value(1));

        when(lifecycleService.markNoticeRead(10L, 999L)).thenThrow(new TenantAccessDeniedException(403, "无权操作其他租户站内消息"));
        mockMvc.perform(post("/api/saas/v1/notices/999/read"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
    }
}
