package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lanf.saas.tenant.service.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Short-lived planning context. A provider call never holds an open DB transaction. */
@Service
public class MerchantConversationService {
    private static final String SCOPE = " WHERE id=? AND tenant_id=? AND store_id=? AND member_id=? AND actor_id=? ";
    private static final int MAX_TURNS=80;
    private static final int MAX_MEMORY_TURNS=10;
    private static final int MAX_USER_TURN_CHARS=1000;
    private static final int MAX_ASSISTANT_TURN_CHARS=2400;
    private final JdbcTemplate db;
    private final CapabilityRegistry registry;
    private final MerchantCommandService commands;
    /** 严格按 (conversationId|tenantId|storeId|actorId) 物理隔离的内存对话历史，绝不跨门店共享且绝不落入 context_json。 */
    private final java.util.concurrent.ConcurrentHashMap<String, java.util.Deque<String[]>> storeScopedMemory =
            new java.util.concurrent.ConcurrentHashMap<>();

    public MerchantConversationService(JdbcTemplate db,CapabilityRegistry registry,MerchantCommandService commands) {
        this.db=db;
        this.registry=registry;
        this.commands=commands;
    }

    private static String memoryKey(TenantContext who, String id) {
        return id + "|" + who.getTenantId() + "|" + who.getSaasStoreId() + "|" + who.getAdminId();
    }

    @Transactional
    public ObjectNode open(TenantContext who) {
        requireEnabled(who);
        if (registry.discover(who,null).isEmpty()) throw error(HttpStatus.FORBIDDEN,"没有已授权的规划能力");
        List<Long> member=db.queryForList("SELECT id FROM v2_saas_member WHERE id=? AND tenant_id=? AND legacy_admin_id=? AND status='ACTIVE' FOR UPDATE",
                Long.class,who.getMemberId(),who.getTenantId(),who.getAdminId());
        if(member.size()!=1) throw error(HttpStatus.FORBIDDEN,"成员授权已失效");
        Instant now=clock();
        List<String> active=db.queryForList("SELECT id FROM saas_ai_planning_conversation WHERE tenant_id=? AND member_id=? AND expires_at>? FOR UPDATE",
                String.class,who.getTenantId(),who.getMemberId(),Timestamp.from(now));
        if(active.size()>=16) {
            db.update("DELETE FROM saas_ai_planning_conversation WHERE tenant_id=? AND member_id=? AND id=?",
                    who.getTenantId(), who.getMemberId(), active.get(0));
        }
        String id=UUID.randomUUID().toString();
        Instant expires=now.plusSeconds(1800);
        db.update("INSERT INTO saas_ai_planning_conversation(id,tenant_id,store_id,member_id,actor_id,expires_at,absolute_expires_at) "
                + "VALUES(?,?,?,?,?,?,?)",id,who.getTenantId(),who.getSaasStoreId(),who.getMemberId(),who.getAdminId(),
                Timestamp.from(expires),Timestamp.from(now.plusSeconds(14400)));
        return MerchantModelAdapter.JSON.createObjectNode().put("conversationId",id).put("expiresAt",expires.toString());
    }

    public ObjectNode message(TenantContext who,String id,String text) {
        return message(who, id, text, null);
    }

    public ObjectNode message(TenantContext who,String id,String text,
                              java.util.function.Consumer<ObjectNode> progressListener) {
        requireEnabled(who);
        if(id==null || !id.matches("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")) throw missing();
        Instant now=clock();
        String lease=UUID.randomUUID().toString();
        int acquired=db.update("UPDATE saas_ai_planning_conversation SET lease_id=?,lease_expires_at=?"+SCOPE
                +"AND expires_at>? AND turns<? AND (lease_id IS NULL OR lease_expires_at<=?)",
                lease,Timestamp.from(now.plusSeconds(120)),id,who.getTenantId(),who.getSaasStoreId(),who.getMemberId(),who.getAdminId(),
                Timestamp.from(now),MAX_TURNS,Timestamp.from(now));
        if(acquired!=1) {
            State state=read(who,id);
            if(!now.isBefore(state.expires) || state.turns>=MAX_TURNS) throw error(HttpStatus.GONE,"会话已到期，请重新开始");
            throw error(HttpStatus.CONFLICT,"上一条消息正在处理中");
        }
        try {
            State state=read(who,id);
            JsonNode previous=state.context==null?null:MerchantModelAdapter.JSON.readTree(state.context);
            String memKey = memoryKey(who, id);
            java.util.Deque<String[]> memDeque = storeScopedMemory.get(memKey);
            java.util.List<String[]> recentTurns = memDeque == null
                    ? java.util.Collections.emptyList()
                    : new java.util.ArrayList<>(memDeque);
            AtomicReference<ObjectNode> next=new AtomicReference<>();
            ObjectNode response;
            if (progressListener != null) {
                response = commands.resolve(who, text, previous, next::set, recentTurns, progressListener);
            } else {
                response = recentTurns.isEmpty()
                        ? commands.resolve(who,text,previous,next::set)
                        : commands.resolve(who,text,previous,next::set,recentTurns);
            }
            String status=response.path("status").asText();
            String assistantReply = response.path("reply").asText("").trim();
            if (("SUPPORTED".equals(status) || "NEEDS_INPUT".equals(status)) && !assistantReply.isEmpty()) {
                java.util.Deque<String[]> dq = storeScopedMemory.computeIfAbsent(
                        memKey, k -> new java.util.concurrent.ConcurrentLinkedDeque<>());
                String trimmedUser = text.length() > MAX_USER_TURN_CHARS
                        ? text.substring(0, MAX_USER_TURN_CHARS) + "..."
                        : text;
                String trimmedAssistant = compressPreservingTail(assistantReply, MAX_ASSISTANT_TURN_CHARS);
                dq.addLast(new String[]{trimmedUser, trimmedAssistant});
                while (dq.size() > MAX_MEMORY_TURNS) {
                    dq.pollFirst();
                }
            }
            boolean keep=next.get()==null && ("NEEDS_INPUT".equals(status) || "UNAVAILABLE".equals(status));
            String saved=keep ? state.context : (next.get()==null ? null : next.get().toString());
            Instant finished=clock();
            Instant expires=finished.plusSeconds(1800);
            if(expires.isAfter(state.absoluteExpires)) expires=state.absoluteExpires;
            if(!finished.isBefore(state.expires)) throw error(HttpStatus.GONE,"会话已到期，请重新开始");
            int updated=db.update("UPDATE saas_ai_planning_conversation SET context_json=?,turns=turns+1,expires_at=?,lease_id=NULL,lease_expires_at=NULL "
                    +SCOPE+"AND lease_id=? AND expires_at>?",saved,Timestamp.from(expires),id,who.getTenantId(),who.getSaasStoreId(),who.getMemberId(),who.getAdminId(),
                    lease,Timestamp.from(finished));
            if(updated!=1) throw error(HttpStatus.CONFLICT,"会话已由新消息更新，请刷新");
            return response.put("conversationId",id).put("expiresAt",expires.toString());
        } catch (java.io.IOException damaged) {
            throw error(HttpStatus.SERVICE_UNAVAILABLE,"会话上下文暂不可用");
        } finally {
            db.update("UPDATE saas_ai_planning_conversation SET lease_id=NULL,lease_expires_at=NULL "+SCOPE+"AND lease_id=?",
                    id,who.getTenantId(),who.getSaasStoreId(),who.getMemberId(),who.getAdminId(),lease);
        }
    }

    private static String compressPreservingTail(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) return text;
        int tailLen = Math.min(900, maxChars / 2);
        int headLen = Math.max(200, maxChars - tailLen - 16);
        return text.substring(0, headLen) + "\n...(中间略)...\n" + text.substring(text.length() - tailLen);
    }

    private State read(TenantContext who,String id) {
        List<State> result=db.query("SELECT context_json,turns,expires_at,absolute_expires_at FROM saas_ai_planning_conversation"+SCOPE,
                (r,n)->new State(r.getString(1),r.getInt(2),r.getTimestamp(3).toInstant(),r.getTimestamp(4).toInstant()),
                id,who.getTenantId(),who.getSaasStoreId(),who.getMemberId(),who.getAdminId());
        if(result.size()!=1) throw missing();
        return result.get(0);
    }

    @Scheduled(fixedDelay=300000,initialDelay=300000)
    public void purgeExpired() {
        if(registry.enabled()) {
            List<String> expiredIds = db.queryForList(
                    "SELECT id FROM saas_ai_planning_conversation WHERE expires_at<=CURRENT_TIMESTAMP LIMIT 500",
                    String.class);
            if (!expiredIds.isEmpty()) {
                java.util.Set<String> prefixSet = new java.util.HashSet<>(expiredIds);
                storeScopedMemory.keySet().removeIf(k -> {
                    int bar = k.indexOf('|');
                    return bar > 0 && prefixSet.contains(k.substring(0, bar));
                });
            }
            db.update("DELETE FROM saas_ai_planning_conversation WHERE expires_at<=CURRENT_TIMESTAMP LIMIT 500");
        }
    }
    private void requireEnabled(TenantContext who) {
        CapabilityRegistry.requireScope(who);
        if(!registry.enabled()) throw error(HttpStatus.SERVICE_UNAVAILABLE,"规划会话尚未启用");
    }
    private Instant clock() { return db.queryForObject("SELECT CURRENT_TIMESTAMP(3)",Timestamp.class).toInstant(); }
    private static ResponseStatusException missing() { return error(HttpStatus.NOT_FOUND,"找不到当前成员和门店的会话"); }
    private static ResponseStatusException error(HttpStatus status,String message) { return new ResponseStatusException(status,message); }
    private static final class State {
        final String context;
        final int turns;
        final Instant expires,absoluteExpires;
        State(String context,int turns,Instant expires,Instant absoluteExpires) {
            this.context=context; this.turns=turns; this.expires=expires; this.absoluteExpires=absoluteExpires;
        }
    }
}
