package com.lanf.saas.operations;

import com.lanf.common.ApiException;
import com.lanf.saas.tenant.service.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import static com.lanf.saas.operations.OperationJson.*;

@Service
public class MerchantProposalService {
    private final JdbcTemplate jdbc;
    private final CapabilityRegistry registry;
    private final MerchantActionDomains domains;
    private final MerchantAttemptAudit attempts;
    private final MerchantConfirmationProof confirmations;

    public MerchantProposalService(JdbcTemplate jdbc, CapabilityRegistry registry, MerchantActionDomains domains, MerchantAttemptAudit attempts, MerchantConfirmationProof confirmations) {
        this.jdbc = jdbc;
        this.registry = registry;
        this.domains = domains;
        this.attempts = attempts;
        this.confirmations = confirmations;
    }

    @Transactional
    public Map<String,Object> create(TenantContext ctx, Map<String,Object> body) {
        try { return createPending(ctx,body); }
        catch (RuntimeException ex) {
            attempts.failed(ctx,null,body!=null && body.get("actionId") instanceof String?(String)body.get("actionId"):null,"CREATE",body,ex);
            throw ex;
        }
    }

    private Map<String,Object> createPending(TenantContext ctx, Map<String,Object> body) {
        only(body,"actionId","arguments","idempotencyKey","expectedCapabilityVersion");
        String action = text(body,"actionId",64);
        registry.requireHistoryAccess(ctx, action);
        domains.requireStore(ctx,action);
        String id = UUID.randomUUID().toString();
        Reservation receipt = reserve(ctx, body, "CREATE", null, id);
        if (receipt.replay) return detail(ctx,receipt.proposalId);
        int capabilityVersion = registry.requireCurrent(ctx,action,body.containsKey("expectedCapabilityVersion") ? integer(body,"expectedCapabilityVersion",1) : null);
        Map<String,Object> args = object(body.get("arguments"));
        domains.validate(ctx, action, args);
        jdbc.update("INSERT INTO saas_operation_proposal(id,tenant_id,store_id,legacy_shop_id,action_id,capability_version,arguments_json,resource_json,review_nonce,status,version,expires_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,'PENDING',1,?)",
                id,ctx.getTenantId(),ctx.getSaasStoreId(),ctx.getLegacyShopId(),action,capabilityVersion,encode(args),encode(domains.resourceVersion(ctx,action,args)),UUID.randomUUID().toString(),
                Timestamp.from(now().plusSeconds(1800)));
        appendPreview(ctx,id,1,"CREATED");
        return detail(ctx,id);
    }

    @Transactional(noRollbackFor=Expired.class)
    public Map<String,Object> change(TenantContext ctx, String id, String command, Map<String,Object> body, String terminal, String token, String sessionBinding) {
        try { return applyChange(ctx,id,command,body,terminal,token,sessionBinding); }
        catch (RuntimeException ex) {
            attempts.failed(ctx,id,null,command,body,ex);
            throw ex;
        }
    }

    private Map<String,Object> applyChange(TenantContext ctx, String id, String command, Map<String,Object> body, String terminal, String token, String sessionBinding) {
        switch (command) {
            case "revise": only(body,"arguments","expectedVersion","idempotencyKey"); break;
            case "approve": only(body,"confirmed","confirmationDigest","confirmationProof","expectedVersion","idempotencyKey"); break;
            case "reject": only(body,"expectedVersion","idempotencyKey"); break;
            default: throw missing();
        }
        int expected = integer(body,"expectedVersion",1);
        if (command.equals("approve") && !Boolean.TRUE.equals(body.get("confirmed"))) throw invalid("需要人工确认当前提案版本");
        Reservation receipt = reserve(ctx, body, command, id, id);
        Map<String,Object> row = locked(ctx,id);
        String action = (String)row.get("actionId");
        registry.requireHistoryAccess(ctx,action);
        domains.requireStore(ctx,action);
        if (receipt.replay) return attachAudit(row);
        expireIfDue(ctx,row);
        if ("EXPIRED".equals(row.get("status"))) {
            jdbc.update("DELETE FROM saas_operation_request WHERE nonce=?",receipt.nonce);
            throw new Expired();
        }
        if (!"PENDING".equals(row.get("status")) || ((Integer)row.get("version")) != expected) throw conflict("提案状态或版本已变化");
        if ("approve".equals(command) && !Objects.equals(row.get("confirmationDigest"),body.get("confirmationDigest")))
            throw conflict("请重新读取并确认当前提案内容");
        if ("approve".equals(command)) confirmations.verify(ctx,row,sessionBinding,body.get("confirmationProof"));
        int version = expected + 1;
        if ("reject".equals(command)) {
            setState(id,"REJECTED",version);
            append(ctx,id,version,"REJECTED",fields("previousVersion",expected));
        } else {
            registry.requireCurrent(ctx,action,(Integer)row.get("capabilityVersion"));
            if ("revise".equals(command)) {
                Map<String,Object> args = object(body.get("arguments"));
                domains.validate(ctx,action,args);
                jdbc.update("UPDATE saas_operation_proposal SET arguments_json=?,resource_json=?,review_nonce=?,version=? WHERE id=?",encode(args),encode(domains.resourceVersion(ctx,action,args)),UUID.randomUUID().toString(),version,id);
                appendPreview(ctx,id,version,"REVISED");
            } else {
                Map<String,Object> args=object(row.get("arguments"));
                domains.validate(ctx,action,args);
                if (!encode(row.get("resourceVersion")).equals(encode(domains.resourceVersion(ctx,action,args))))
                    throw conflict("业务记录已发生变动，请重新预览并修订提案");
                Map<String,Object> authorization=domains.authorize(ctx,action,id,expected,terminal,token);
                append(ctx,id,version,"APPROVED",fields("confirmedVersion",expected,"confirmationDigest",row.get("confirmationDigest"),"resourceVersion",row.get("resourceVersion"),"authorization",authorization));
                Map<String,Object> result = domains.execute(ctx,action,id,object(row.get("arguments")));
                jdbc.update("UPDATE saas_operation_proposal SET status='EXECUTED',readback_json=?,version=? WHERE id=?",encode(result),++version,id);
                append(ctx,id,version,"EXECUTED",result);
            }
        }
        return detail(ctx,id);
    }

    @Transactional
    public Map<String,Object> preview(TenantContext ctx,String id,String sessionBinding) {
        Map<String,Object> row=detail(ctx,id);
        if ("PENDING".equals(row.get("status"))) {
            if (sessionBinding==null) row.put("requiresReauthentication",true);
            else row.put("confirmationProof",confirmations.issue(ctx,row,sessionBinding));
        }
        return row;
    }

    @Transactional
    public Map<String,Object> detail(TenantContext ctx, String id) {
        Map<String,Object> row = locked(ctx,id);
        registry.requireHistoryAccess(ctx,(String)row.get("actionId"));
        domains.requireStore(ctx,(String)row.get("actionId"));
        expireIfDue(ctx,row);
        return attachAudit(row);
    }

    @Transactional(readOnly=true)
    public List<Map<String,Object>> list(TenantContext ctx) {
        List<String> actions = new ArrayList<>();
        for (String action : domains.actionIds()) {
            try { registry.requireHistoryAccess(ctx,action); domains.requireStore(ctx,action); actions.add(action); }
            catch (ApiException denial) { if (denial.getHttpStatus()!=403 && denial.getHttpStatus()!=404) throw denial; }
            catch (ResponseStatusException e) {
                if (e.getStatus().value()!=403 && e.getStatus().value()!=404) throw e;
            }
        }
        if (actions.isEmpty()) return new ArrayList<>();
        String placeholders = String.join(",",java.util.Collections.nCopies(actions.size(),"?"));
        List<Object> params = new ArrayList<>();
        params.add(ctx.getTenantId()); params.add(ctx.getSaasStoreId()); params.add(ctx.getLegacyShopId()); params.add(ctx.getLegacyShopId()); params.addAll(actions);
        List<Map<String,Object>> rows = jdbc.query("SELECT * FROM saas_operation_proposal WHERE tenant_id=? AND store_id=? AND (legacy_shop_id=? OR (legacy_shop_id IS NULL AND ? IS NULL)) AND action_id IN ("+placeholders+") ORDER BY created_at DESC,id DESC LIMIT 100", this::mapRow, params.toArray());
        Instant clock = now();
        for (Map<String,Object> row : rows) {
            if (isDue(row,clock)) { row.remove("confirmationDigest"); row.put("status","EXPIRED"); row.put("version",((Integer)row.get("version"))+1); }
        }
        return rows;
    }

    private Map<String,Object> locked(TenantContext ctx, String id) {
        List<Map<String,Object>> rows = jdbc.query("SELECT * FROM saas_operation_proposal WHERE id=? AND tenant_id=? AND store_id=? FOR UPDATE",
                this::mapRow,id,ctx.getTenantId(),ctx.getSaasStoreId());
        if (rows.size()!=1 || !Objects.equals(rows.get(0).get("legacyShopId"),ctx.getLegacyShopId())) throw missing();
        return rows.get(0);
    }

    private Map<String,Object> mapRow(ResultSet r,int index) throws SQLException {
        String readback = r.getString("readback_json");
        Map<String,Object> row=fields("id",r.getString("id"),"actionId",r.getString("action_id"),"arguments",decode(r.getString("arguments_json")),
                "status",r.getString("status"),"version",r.getInt("version"),"capabilityVersion",r.getInt("capability_version"),
                "expiresAt",r.getTimestamp("expires_at").toInstant().toString(),"legacyShopId",r.getObject("legacy_shop_id"),
                "resourceVersion",decode(r.getString("resource_json")),"readback",readback == null ? null : decode(readback));
        if ("PENDING".equals(row.get("status"))) {
            String digest=hash(encode(fields("preview",row,"tenantId",r.getLong("tenant_id"),"storeId",r.getLong("store_id"),"nonce",r.getString("review_nonce"))));
            row.put("confirmationDigest",digest);
        }
        return row;
    }

    private Instant now() { return jdbc.queryForObject("SELECT CURRENT_TIMESTAMP(3)",Timestamp.class).toInstant(); }
    private boolean isDue(Map<String,Object> row, Instant clock) {
        return "PENDING".equals(row.get("status")) && !clock.isBefore(Instant.parse((String)row.get("expiresAt")));
    }
    private void expireIfDue(TenantContext ctx, Map<String,Object> row) {
        if (!isDue(row,now())) return;
        String id = (String)row.get("id");
        int version = (Integer)row.get("version")+1;
        setState(id,"EXPIRED",version);
        append(null,id,version,"EXPIRED",fields("expiresAt",row.get("expiresAt")));
        row.remove("confirmationDigest"); row.put("status","EXPIRED"); row.put("version",version);
    }

    private void setState(String id, String state, int version) {
        jdbc.update("UPDATE saas_operation_proposal SET status=?,version=? WHERE id=?",state,version,id);
    }
    private void appendPreview(TenantContext ctx,String id,int version,String event) {
        Map<String,Object> preview=locked(ctx,id);
        append(ctx,id,version,event,fields("actionId",preview.get("actionId"),"arguments",preview.get("arguments"),
                "capabilityVersion",preview.get("capabilityVersion"),"resourceVersion",preview.get("resourceVersion"),
                "confirmationDigest",preview.get("confirmationDigest"),"expiresAt",preview.get("expiresAt")));
    }
    private void append(TenantContext ctx,String id,int version,String event,Map<String,Object> snapshot) {
        jdbc.update("INSERT INTO saas_operation_audit(proposal_id,version,event_type,actor_id,member_id,snapshot_json) VALUES (?,?,?,?,?,?)",
                id,version,event,ctx==null?null:ctx.getAdminId(),ctx==null?null:ctx.getMemberId(),encode(snapshot));
    }
    private Map<String,Object> attachAudit(Map<String,Object> row) {
        row.put("audit",jdbc.query("SELECT * FROM saas_operation_audit WHERE proposal_id=? ORDER BY version",
                (r,n)->fields("version",r.getInt("version"),"event",r.getString("event_type"),"adminId",r.getObject("actor_id"),
                        "memberId",r.getObject("member_id"),"at",r.getTimestamp("created_at").toInstant().toString(),
                        "snapshot",decode(r.getString("snapshot_json"))),row.get("id")));
        row.put("attempts",jdbc.query("SELECT a.* FROM saas_operation_attempt a JOIN saas_operation_proposal p ON p.id=a.proposal_id "
                        +"AND p.tenant_id=a.tenant_id AND p.store_id=a.store_id WHERE p.id=? ORDER BY a.id DESC LIMIT 100",
                (r,n)->fields("event",r.getString("event_type"),"command",r.getString("command_name"),"expectedVersion",r.getObject("expected_version"),
                        "error",r.getString("error_code"),"adminId",r.getInt("actor_id"),"at",r.getTimestamp("created_at").toInstant().toString()),row.get("id")));
        return row;
    }

    private Reservation reserve(TenantContext ctx, Map<String,Object> body, String event, String target, String proposalId) {
        String key = text(body,"idempotencyKey",80);
        if (!key.matches("[A-Za-z0-9._:-]{8,80}")) throw invalid("幂等键需为 8 至 80 个安全字符");
        Map<String,Object> semanticRequest=new java.util.LinkedHashMap<>(body);
        semanticRequest.remove("confirmationProof");
        String fingerprint = hash(encode(fields("event",event,"target",target,"body",semanticRequest)));
        String nonce = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO saas_operation_request(tenant_id,store_id,actor_id,request_key,fingerprint,proposal_id,nonce) VALUES (?,?,?,?,?,?,?) "
                        + "ON DUPLICATE KEY UPDATE request_key=request_key",
                ctx.getTenantId(),ctx.getSaasStoreId(),ctx.getAdminId(),key,fingerprint,proposalId,nonce);
        return jdbc.queryForObject("SELECT fingerprint,proposal_id,nonce FROM saas_operation_request WHERE tenant_id=? AND store_id=? AND actor_id=? AND request_key=? FOR UPDATE",
                (r,n)->{
                    if (!fingerprint.equals(r.getString("fingerprint"))) throw conflict("此幂等键已用于不同请求");
                    return new Reservation(r.getString("proposal_id"),nonce,!nonce.equals(r.getString("nonce")));
                },ctx.getTenantId(),ctx.getSaasStoreId(),ctx.getAdminId(),key);
    }
    static String hash(String value) {
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex=new StringBuilder();
            for (byte b:digest) hex.append(String.format("%02x",b));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static final class Reservation {
        final String proposalId,nonce;
        final boolean replay;
        Reservation(String id,String nonce,boolean replay) { this.proposalId=id;this.nonce=nonce;this.replay=replay; }
    }
    static final class Expired extends ApiException {
        Expired() { super(410,"OPERATION_EXPIRED","提案已过期，请创建新提案"); }
    }
}
