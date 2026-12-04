package com.lanf.ai.controller;
import com.lanf.ai.service.McpMerchantGuard;
import com.lanf.ai.service.McpStrategyCommandService;
import com.lanf.entity.R;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** Uses the existing admin interceptor; all private dispatch also checks the service boundary. */
@RestController
@RequestMapping("/admin/mcp/v1")
public class AdminAiMcpController {
 private final AiMcpController delegate;
 private final McpMerchantGuard guard;
 private final McpStrategyCommandService commands;
 public AdminAiMcpController(AiMcpController delegate,McpMerchantGuard guard,McpStrategyCommandService commands){
  this.delegate=delegate;this.guard=guard;this.commands=commands;
 }
 @GetMapping("/tools") public R tools(){guard.require(Collections.emptyMap(),false);return delegate.listTools();}
 @PostMapping("/tools/execute") public R execute(@RequestBody Map<String,Object> body){guard.require(Collections.emptyMap(),false);return delegate.executeTool(body);}
 @PostMapping("/tools/{toolName}") public R call(@PathVariable String toolName,@RequestBody(required=false) Map<String,Object> body){guard.require(Collections.emptyMap(),false);return delegate.callTool(toolName,body);}
 @PostMapping("/chat") public R chat(@RequestBody Map<String,Object> body){guard.require(body,false);Map<String,Object> merchant=new LinkedHashMap<>(body);merchant.put("mode","merchant");return delegate.chatWithLlm(merchant);}
 @GetMapping("/config") public R config(){guard.require(Collections.emptyMap(),false);return delegate.getEffectiveConfig();}
 @GetMapping("/strategy") public R strategy(@RequestParam Map<String,Object> args){return R.ok().put("data",commands.read(args));}
 @PostMapping("/strategy/preview") public R preview(@RequestBody Map<String,Object> args){return R.ok().put("data",commands.preview(args));}
}
