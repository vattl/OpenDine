package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lanf.saas.tenant.service.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import javax.net.ssl.HttpsURLConnection;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MerchantModelAdapterTest {
    final HttpsURLConnection wire = mock(HttpsURLConnection.class);
    final ByteArrayOutputStream request = new ByteArrayOutputStream();
    final TenantContext ctx = CapabilityRegistryTest.scope(1,2,"OWNER","POS");
    final ObjectNode tool = CapabilitySpec.DEPLOYED.get("store.profile.read").view();
    final MerchantModelAdapter adapter = new MerchantModelAdapter(null,true,"test-secret") {
        @Override boolean configured(TenantContext scope) { return true; }
        @Override HttpsURLConnection openRegisteredConnection() { return wire; }
    };
    @BeforeEach void setup() throws IOException {
        when(wire.getOutputStream()).thenReturn(request);
    }
    @Test void sendsOnlyScopedToolDescriptionsAndParsesCompletedStructuredResponse() throws Exception {
        when(wire.getResponseCode()).thenReturn(200);
        String reply = "{\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":3},\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"{\\\"status\\\":\\\"NEEDS_INPUT\\\"}\"}}]}";
        when(wire.getInputStream()).thenReturn(new ByteArrayInputStream(reply.getBytes(StandardCharsets.UTF_8)));
        assertEquals("NEEDS_INPUT",adapter.plan(ctx,"查看门店",Collections.singletonList(tool),"fixture").path("status").asText());
        String sent = request.toString("UTF-8");
        assertTrue(sent.contains("store.profile.read")); assertFalse(sent.contains("test-secret"));
        assertFalse(sent.contains("executorKey"));
        verify(wire).setInstanceFollowRedirects(false);
        verify(wire).disconnect();
    }
    @Test void redirectsAndProviderErrorsReturnNoCandidateAndDisconnect() throws Exception {
        when(wire.getResponseCode()).thenReturn(302,503);
        assertThrows(IOException.class,()->adapter.plan(ctx,"查看",Collections.singletonList(tool),"fixture"));
        assertThrows(IOException.class,()->adapter.plan(ctx,"查看",Collections.singletonList(tool),"fixture"));
        verify(wire,times(2)).setInstanceFollowRedirects(false);
        verify(wire,times(2)).disconnect();
        verify(wire,never()).getInputStream();
    }

    @Test void sensitiveInputsNeverOpenProviderTransport() {
        String[] inputs={"联系电话 13800001234","身份证 110105199001010011","收款账号 6222000000000001",
                "Authorization: Bearer sample-test-value","客户资料 张三住在示例路18号","sample@example.test",
                "验证码 123456","联系电话１３８００００１２３４"};
        for(String text:inputs)
            assertThrows(MerchantInputPolicy.Rejected.class,()->adapter.plan(ctx,text,Collections.singletonList(tool),"fixture"));
        verifyNoInteractions(wire);
    }

    @Test void sanitizeUserFacingReplyUnwrapsJsonEnvelopeStripsCodeFencesAndTranslatesTechnicalIds() {
        String leakedJson = "{\"status\":\"ANSWER\",\"reply\":\"## 今日备货方案\\n\\n| 菜品 | 建议份数 |\\n|---|---|\\n| 油边王 | 36 份 |\\n\\n```json\\n{\\\"raw\\\":1}\\n```\\n已参考 `inventory-demand-planning` 并核查 materialId 与 warehouseId。\"}";
        String cleaned = MerchantModelAdapter.sanitizeUserFacingReply(leakedJson);
        assertFalse(cleaned.contains("\"status\""), "不应残留 JSON 壳: " + cleaned);
        assertFalse(cleaned.contains("```"), "不应残留代码块围栏: " + cleaned);
        assertFalse(cleaned.contains("`"), "不应残留反引号: " + cleaned);
        assertFalse(cleaned.contains("inventory-demand-planning"), "不应残留英文技能 ID: " + cleaned);
        assertFalse(cleaned.contains("materialId"), "不应残留英文参数名: " + cleaned);
        assertFalse(cleaned.contains("warehouseId"), "不应残留英文参数名: " + cleaned);
        assertTrue(cleaned.contains("## 今日备货方案"));
        assertTrue(cleaned.contains("| 油边王 | 36 份 |"));
        assertTrue(cleaned.contains("库存与需求预测指南"));
        assertTrue(cleaned.contains("原料编号"));
        assertTrue(cleaned.contains("仓库编号"));

        // 截断的 JSON 壳也能安全解包并还原真实换行
        String truncatedJson = "{\"status\":\"ANSWER\",\"reply\":\"### 一、结论\\n- 建议采购预算 700 元";
        String cleanedTruncated = MerchantModelAdapter.sanitizeUserFacingReply(truncatedJson);
        assertTrue(cleanedTruncated.startsWith("### 一、结论\n- 建议采购预算 700 元"), "截断 JSON 解包失败: " + cleanedTruncated);
    }
}
