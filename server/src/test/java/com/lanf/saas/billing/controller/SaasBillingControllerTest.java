package com.lanf.saas.billing.controller;

import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.billing.entity.SaasBillingOrder;
import com.lanf.saas.billing.service.SaasBillingService;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SaasBillingControllerTest {

    private SaasBillingService billingService;
    private TenantContextResolver tenantContextResolver;
    private MockHttpServletRequest servletRequest;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        billingService = mock(SaasBillingService.class);
        tenantContextResolver = mock(TenantContextResolver.class);
        servletRequest = new MockHttpServletRequest();
        servletRequest.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 1);

        SaasBillingController controller = new SaasBillingController();
        ReflectionTestUtils.setField(controller, "saasBillingService", billingService);
        ReflectionTestUtils.setField(controller, "tenantContextResolver", tenantContextResolver);
        ReflectionTestUtils.setField(controller, "request", servletRequest);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void createsAndListsOrdersForCurrentTenant() throws Exception {
        TenantContext ctx = new TenantContext(
                10L, "DEFAULT_SELF", 1L, 1, "OWNER", 100L, 1, "POS", "Asia/Shanghai", "06:00", Collections.emptyList());
        when(tenantContextResolver.resolveForAdmin(1, null, null)).thenReturn(ctx);

        SaasBillingOrder order = new SaasBillingOrder();
        order.setOrderNo("SB20261115001");
        order.setPlanCode("PRO");
        order.setAmountFen(5900L);
        order.setStatus("CREATED");

        when(billingService.createOrder(10L, 100L, "PRO", "MONTHLY", "idem-001")).thenReturn(order);
        when(billingService.listOrders(10L)).thenReturn(Collections.singletonList(order));

        mockMvc.perform(post("/api/saas/v1/billing/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planCode\":\"PRO\",\"billingCycle\":\"MONTHLY\",\"clientIdempotencyKey\":\"idem-001\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.order.orderNo").value("SB20261115001"))
                .andExpect(jsonPath("$.order.amountFen").value(5900));

        mockMvc.perform(get("/api/saas/v1/billing/orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.orders[0].orderNo").value("SB20261115001"));

        SaasBillingOrder cancelled = new SaasBillingOrder();
        cancelled.setOrderNo("SB20261115001");
        cancelled.setStatus("CANCELLED");
        when(billingService.cancelOrder(10L, "SB20261115001")).thenReturn(cancelled);

        mockMvc.perform(post("/api/saas/v1/billing/orders/SB20261115001/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.order.status").value("CANCELLED"));
    }

    @Test
    void webhookRejectsInvalidSignatureAndProcessesValidCallback() throws Exception {
        String body = "{\"orderNo\":\"SB1\",\"providerTxnId\":\"TX1\",\"providerEventId\":\"EV1\",\"amountFen\":5900}";

        when(billingService.verifyConfiguredWebhookSignature("1700", "n1", body, "bad")).thenReturn(false);
        mockMvc.perform(post("/api/saas/v1/billing/callback/WECHAT_PAY")
                        .header("X-Saas-Timestamp", "1700")
                        .header("X-Saas-Nonce", "n1")
                        .header("X-Saas-Signature", "bad")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        Map<String, Object> okResult = new LinkedHashMap<>();
        okResult.put("duplicate", false);
        okResult.put("orderNo", "SB1");
        okResult.put("orderStatus", "PAID");
        when(billingService.verifyConfiguredWebhookSignature("1700", "n1", body, "good")).thenReturn(true);
        when(billingService.handlePaymentCallback("WECHAT_PAY", "SB1", "TX1", "EV1", 5900L, body)).thenReturn(okResult);

        mockMvc.perform(post("/api/saas/v1/billing/callback/WECHAT_PAY")
                        .header("X-Saas-Timestamp", "1700")
                        .header("X-Saas-Nonce", "n1")
                        .header("X-Saas-Signature", "good")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.orderStatus").value("PAID"));
    }
}
