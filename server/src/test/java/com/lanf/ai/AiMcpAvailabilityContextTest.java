package com.lanf.ai;
import com.lanf.ai.controller.AiMcpController;
import com.lanf.ai.service.IAiLlmBridgeService;
import com.lanf.ai.service.impl.AiMcpToolServiceImpl;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import org.mockito.ArgumentCaptor;
public class AiMcpAvailabilityContextTest {
 private com.lanf.ai.service.McpMerchantGuard guard;
 @org.junit.Before public void openAuthority(){guard=McpTestAuthority.open();}
 @org.junit.After public void closeAuthority(){McpTestAuthority.close();}
 private AiMcpToolServiceImpl service(){AiMcpToolServiceImpl s=new AiMcpToolServiceImpl();ReflectionTestUtils.setField(s,"merchantGuard",guard);return s;}
 @Test public void merchantSinglePromptIncludesUnknown(){
  AiMcpController c=new AiMcpController();IAiLlmBridgeService bridge=mock(IAiLlmBridgeService.class);
  ReflectionTestUtils.setField(c,"merchantGuard",guard);ReflectionTestUtils.setField(c,"mcpToolService",service());ReflectionTestUtils.setField(c,"llmBridgeService",bridge);
  Map<String,Object>a=new HashMap<>();a.put("mode","merchant");a.put("shop_id",3);a.put("prompt","business summary");c.chatWithLlm(a);
  ArgumentCaptor<String> ctx=ArgumentCaptor.forClass(String.class);verify(bridge).chat(eq("business summary"),ctx.capture(),eq(3));assertTrue(ctx.getValue().contains("UNKNOWN"));assertFalse(ctx.getValue().contains("无幻觉真源"));assertFalse(ctx.getValue().contains("500,000"));
 }
 @Test public void merchantHistoryIncludesAvailabilityWithoutMutatingCaller(){
  AiMcpController c=new AiMcpController();IAiLlmBridgeService bridge=mock(IAiLlmBridgeService.class);
  ReflectionTestUtils.setField(c,"merchantGuard",guard);ReflectionTestUtils.setField(c,"mcpToolService",service());ReflectionTestUtils.setField(c,"llmBridgeService",bridge);
  List<Map<String,Object>> messages=Collections.singletonList(Collections.singletonMap("content","summary"));Map<String,Object>a=new HashMap<>();a.put("mode","merchant");a.put("shop_id",3);a.put("messages",messages);c.chatWithLlm(a);
  ArgumentCaptor<List> ctx=ArgumentCaptor.forClass(List.class);verify(bridge).chatWithHistory(ctx.capture(),eq(3),same(a));assertEquals(2,ctx.getValue().size());assertTrue(ctx.getValue().get(0).toString().contains("UNKNOWN"));assertEquals(1,messages.size());
 }
}
