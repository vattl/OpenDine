package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MerchantCommandServiceTest {
    private final CapabilityRegistry registry = mock(CapabilityRegistry.class);
    private final MerchantModelAdapter model = mock(MerchantModelAdapter.class);
    private final MerchantCommandService commands = new MerchantCommandService(registry, model);
    private final TenantContext ctx = CapabilityRegistryTest.scope(7,18,"OWNER","POS");

    @BeforeEach void init() {
        when(registry.enabled()).thenReturn(true);
        when(registry.discover(ctx,null)).thenReturn(Collections.singletonList(CapabilitySpec.DEPLOYED.get("expense.create").view()));
        when(registry.requireCurrent(ctx,"expense.create",1)).thenReturn(1);
    }
    private ObjectNode candidate(String status, String action, String args) throws IOException {
        ObjectNode out = MerchantModelAdapter.JSON.createObjectNode().put("status",status).put("actionId",action);
        out.set("arguments",MerchantModelAdapter.JSON.readTree(args)); return out;
    }

    @Test void fixtureOnlyReturnsScopedCandidateAndEveryDeniedOrInvalidReplyHasNoExecutableArguments() throws Exception {
        String utterance = "记一笔今天的房租";
        JsonNode good = candidate("SUPPORTED","expense.create","{\"category\":\"RENT\",\"amountFen\":1234,\"businessDate\":\"2026-11-23\"}");
        when(model.plan(eq(ctx),eq(utterance),anyList(),anyString())).thenReturn(
                good, candidate("SUPPORTED","expense.create","{\"category\":\"RENT\"}"),
                candidate("SUPPORTED","approveProposal","{}"),
                candidate("SUPPORTED","expense.create","{\"amountFen\":100,\"approve\":true}"),
                MerchantModelAdapter.JSON.readTree("{\"status\":\"已经成功\"}"));
        ObjectNode parsed = commands.resolve(ctx,utterance);
        assertEquals("SUPPORTED",parsed.get("status").asText());
        assertEquals("expense.create",parsed.path("actionId").textValue());
        assertEquals(1234,parsed.path("arguments").path("amountFen").intValue());
        for (String s : new String[]{"NEEDS_INPUT","NOT_FOUND","UNAVAILABLE","UNAVAILABLE"}) {
            ObjectNode denied = commands.resolve(ctx,utterance);
            assertEquals(s,denied.path("status").textValue()); assertFalse(denied.has("arguments")); assertFalse(denied.has("actionId"));
        }
        verify(registry,times(1)).requireCurrent(ctx,"expense.create",1);
    }

    @Test void providerFailureOrNoVisibleToolsNeverFallBackToExecution() throws Exception {
        when(model.plan(eq(ctx),anyString(),anyList(),anyString())).thenThrow(new IOException("fixture failure"));
        assertEquals("UNAVAILABLE",commands.resolve(ctx,"关闭支付").path("status").textValue());
        when(registry.discover(ctx,null)).thenReturn(Collections.emptyList());
        assertEquals("DENIED",commands.resolve(ctx,"查看").path("status").textValue());
        verify(model,times(1)).plan(eq(ctx),anyString(),anyList(),anyString());
        verify(registry,never()).requireCurrent(any(),anyString(),anyInt());
    }

    @Test void untrustedProviderPayloadRejectsDuplicateKeysOversizeTrailingAndDeepDocuments() {
        for (String json : new String[]{"{\"x\":1,\"x\":2}","{} {}","[[[[[[[[[[[[[0]]]]]]]]]]]]]","{\"n\":1e80000}"})
            assertThrows(IOException.class,()-> MerchantModelAdapter.readBounded(json.getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class,()->MerchantModelAdapter.readBounded(new byte[32769]));
    }

    @Test void foreignStoreAndClientSuppliedApprovalAreRejectedBeforeCallingModel() throws Exception {
        TenantContextResolver tenants = mock(TenantContextResolver.class);
        MerchantCapabilityController api = new MerchantCapabilityController(tenants,registry,model,commands,mock(MerchantConversationService.class));
        MockHttpServletRequest req = new MockHttpServletRequest();
        assertThrows(ResponseStatusException.class,()->api.capabilities(18L,null,req));
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID,12);
        when(tenants.resolveForAdmin(12,19L,null)).thenThrow(new TenantAccessDeniedException(4003,"denied"));
        assertThrows(TenantAccessDeniedException.class,()->api.capabilities(19L,null,req));
        when(tenants.resolveForAdmin(12,18L,null)).thenReturn(ctx);
        assertThrows(ResponseStatusException.class,()->api.resolve(18L,MerchantModelAdapter.JSON.readTree("{\"text\":\"确认\",\"approve\":true}"),req));
        verifyNoInteractions(model);
    }
}
