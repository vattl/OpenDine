package com.lanf.ai.service;

import com.lanf.access.model.AccessContext;
import com.lanf.access.service.ApprovalService;
import com.lanf.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** MySQL is the authority. Approval CAS, version transition and durable receipt share one transaction. */
@Service
public class McpStrategyCommandService {
    private final JdbcTemplate jdbc;
    private final ApprovalService approvals;
    private final McpMerchantGuard guard;
    public McpStrategyCommandService(JdbcTemplate jdbc, ApprovalService approvals, McpMerchantGuard guard) {
        this.jdbc=jdbc; this.approvals=approvals; this.guard=guard;
    }
    public Map<String,Object> read(Map<String,Object> args) {
        int shop=guard.require(args,false);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM t_store_solver_strategy_config WHERE shop_id=?",shop);
        if (rows.isEmpty()) {
            Map<String,Object> result=new LinkedHashMap<>(); result.put("shop_id",shop);
            result.put("version",0L); result.put("solver_mode","BALANCED"); return result;
        }
        Map<String,Object> normalized=new LinkedHashMap<>();
        rows.get(0).forEach((key,value)->normalized.put(key.toLowerCase(Locale.ROOT),value));
        return normalized;
    }
    public Map<String,Object> preview(Map<String,Object> args) {
        int shop=guard.require(args,true), actor=guard.actor();
        Command c=command(args,shop,actor);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("current_strategy",read(args)); result.put("command_fingerprint",c.fingerprint);
        Map<String,Object> context=new LinkedHashMap<>();
        context.put("operatorId",actor); context.put("shopId",shop); context.put("permission",McpMerchantGuard.MANAGE);
        context.put("bizType","MCP_STRATEGY"); context.put("bizId",c.fingerprint); context.put("bindingVersion",2);
        context.put("requestId",c.request); context.put("terminalId",c.terminal);
        result.put("approval_context",context); result.put("proposed_solver_mode",c.mode);
        result.put("expected_version",c.expected); return result;
    }
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> apply(Map<String,Object> args) {
        int shop=guard.require(args,true), actor=guard.actor();
        Command c=command(args,shop,actor);
        // Atomic initialization also locks the absent-row case across server instances.
        jdbc.update("INSERT INTO t_store_solver_strategy_config (shop_id,solver_mode,cold_drink_weight,foil_pot_weight,"+
            "grill_fast_weight,grill_slow_weight,last_idempotency_key,version) VALUES (?,'BALANCED',1,1,1,1,'INITIAL',0) "+
            "ON DUPLICATE KEY UPDATE shop_id=VALUES(shop_id)",shop);
        Long version=jdbc.queryForObject("SELECT version FROM t_store_solver_strategy_config WHERE shop_id=? FOR UPDATE",Long.class,shop);
        List<Map<String,Object>> prior=jdbc.queryForList("SELECT * FROM t_mcp_strategy_command WHERE shop_id=? AND idempotency_key=? FOR UPDATE",shop,c.key);
        if(!prior.isEmpty()) {
            Map<String,Object> receipt=prior.get(0);
            if(!c.fingerprint.equals(receipt.get("command_hash"))) throw conflict("MCP_IDEMPOTENCY_CONFLICT");
            return result(shop,(String)receipt.get("solver_mode"),((Number)receipt.get("result_version")).longValue(),c.fingerprint);
        }
        if(version==null || version!=c.expected) throw conflict("MCP_VERSION_CONFLICT");
        AccessContext ctx=AccessContext.builder().adminId(actor).shopId(shop).permissionCode(McpMerchantGuard.MANAGE)
            .resourceType("MCP_STRATEGY").resourceId(c.fingerprint).requestId(c.request).terminalId(c.terminal).build();
        if(!approvals.validateAndConsumeStrict(McpMerchantGuard.text(args,"approval_token",256),ctx))
            throw new ApiException(403,"MCP_APPROVAL_INVALID","Strict command-bound approval required");
        double[] w=weights(c.mode);
        int updated=jdbc.update("UPDATE t_store_solver_strategy_config SET solver_mode=?,cold_drink_weight=?,foil_pot_weight=?,"+
            "grill_fast_weight=?,grill_slow_weight=?,last_idempotency_key=?,version=version+1,updated_at=CURRENT_TIMESTAMP "+
            "WHERE shop_id=? AND version=?",c.mode,w[0],w[1],w[2],w[3],c.key,shop,c.expected);
        if(updated!=1) throw conflict("MCP_VERSION_CONFLICT");
        int inserted=jdbc.update("INSERT INTO t_mcp_strategy_command (shop_id,idempotency_key,operator_id,terminal_id,request_id,"+
            "command_hash,expected_version,result_version,solver_mode) VALUES (?,?,?,?,?,?,?,?,?)",
            shop,c.key,actor,c.terminal,c.request,c.fingerprint,c.expected,c.expected+1,c.mode);
        if(inserted!=1) throw new IllegalStateException("Command receipt persistence failed");
        return result(shop,c.mode,c.expected+1,c.fingerprint);
    }
    private Command command(Map<String,Object> args,int shop,int actor) {
        Command c=new Command(); c.key=McpMerchantGuard.text(args,"idempotency_key",128);
        c.request=McpMerchantGuard.text(args,"request_id",64); c.terminal=McpMerchantGuard.text(args,"terminal_id",64);
        c.expected=McpMerchantGuard.number(args.get("expected_version"),"expected_version");
        if(c.expected==Long.MAX_VALUE) throw new ApiException(400,"MCP_INVALID_ARGUMENT","version exhausted");
        c.mode=McpMerchantGuard.text(args,"solver_mode",32).toUpperCase(Locale.ROOT); weights(c.mode);
        if(args.containsKey("strategy") && !c.mode.equals(String.valueOf(args.get("strategy")).toUpperCase(Locale.ROOT)))
            throw new ApiException(400,"MCP_INVALID_ARGUMENT","Conflicting strategy aliases");
        // Values are restricted ASCII without newlines, making this versioned canonical form unambiguous.
        c.fingerprint=ApprovalService.sha256("mcp-strategy-v1\n"+shop+"\n"+actor+"\n"+c.key+"\n"+
            c.mode+"\n"+c.expected+"\n"+c.request+"\n"+c.terminal);
        return c;
    }
    private static double[] weights(String mode) {
        switch(mode) {
            case "BALANCED": return new double[]{1,1,1,1};
            case "PROFIT_MAX": return new double[]{2,1.8,1.5,1};
            case "RELIEVE_GRILL": return new double[]{2.5,2,1.2,0.5};
            case "LATE_NIGHT_PUB": return new double[]{2.5,1.5,1,0.8};
            default: throw new ApiException(400,"MCP_INVALID_MODE","Unsupported solver mode");
        }
    }
    private static ApiException conflict(String code) { return new ApiException(409,code,"Command conflict"); }
    private static Map<String,Object> result(int shop,String mode,long version,String hash) {
        Map<String,Object> r=new LinkedHashMap<>();r.put("status","SUCCESS");r.put("shop_id",shop);
        r.put("current_solver_mode",mode);r.put("version",version);r.put("command_fingerprint",hash);
        r.put("persistence","SAVED");r.put("solver_execution","NOT_EXECUTED");
        r.put("message","Strategy configuration saved; solver execution and business outcomes are not asserted");return r;
    }
    private static class Command { String key,request,terminal,mode,fingerprint;long expected; }
}
