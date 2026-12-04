package com.lanf.controller.admin;

import com.lanf.config.GlobalApiExceptionHandler;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.service.payment.BillVoidService;
import com.lanf.service.payment.model.BillVoidSubmitResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AdminOrderVoidConfirmationContractTest {
    private final BillVoidService bills = mock(BillVoidService.class);
    private MockMvc http;

    @BeforeEach
    void setup() {
        AdminOrderVoidController controller = new AdminOrderVoidController();
        MockHttpServletRequest scoped = new MockHttpServletRequest();
        scoped.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 1);
        scoped.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 7);
        ReflectionTestUtils.setField(controller, "request", scoped);
        ReflectionTestUtils.setField(controller, "billVoidService", bills);
        http = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalApiExceptionHandler()).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"offlineConfirmed\":true",
            "\"offlineRefundConfirmed\":true",
            "\"offlineConfirmed\":true,\"offlineRefundConfirmed\":true",
    })
    void eitherConfirmedRequestReachesCashGateWithExplicitTrue(String confirmation) throws Exception {
        when(bills.submitVoid(anyInt(), anyInt(), any())).thenReturn(
                BillVoidSubmitResponse.builder().orderNo("SYNTHETIC").status("PROCESSING").build());

        http.perform(post("/cashier/orders/SYNTHETIC/void").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"synthetic cash proof\"," + confirmation + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PROCESSING"));

        verify(bills).submitVoid(eq(1), eq(7), argThat(request ->
                Boolean.TRUE.equals(request.getOfflineConfirmed()) && "SYNTHETIC".equals(request.getOrderNo())));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"offlineConfirmed\":false,\"offlineRefundConfirmed\":true",
            "\"offlineRefundConfirmed\":true,\"offlineConfirmed\":false",
            "\"offlineRefundConfirmed\":\"true\"",
            "\"offlineRefundConfirmed\":1",
    })
    void invalidConfirmationIsBadRequestBeforeAnyBillOperation(String confirmation) throws Exception {
        lenient().when(bills.submitVoid(anyInt(), anyInt(), any())).thenReturn(
                BillVoidSubmitResponse.builder().orderNo("SYNTHETIC").status("PROCESSING").build());

        http.perform(post("/cashier/orders/SYNTHETIC/void").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"synthetic cash proof\"," + confirmation + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(400));
        verifyNoInteractions(bills);
    }
}
