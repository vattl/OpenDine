package com.lanf.saas.operations.tasks;

import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class MerchantMarketService {
    private final JdbcTemplate db;
    private final MerchantFollowupService tasks;
    private static final String SOURCES="SELECT id,source_key AS sourceKey,provider,applicability,license_terms AS licenseTerms," +
            "authorization_ref AS authorizationRef,valid_from_ms AS validFromMs,valid_until_ms AS validUntilMs," +
            "created_by AS createdBy,authorized FROM saas_ops_market_source WHERE tenant_id=? AND saas_store_id=?";
    public MerchantMarketService(JdbcTemplate db,MerchantFollowupService tasks) { this.db=db; this.tasks=tasks; }

    public List<Map<String,Object>> sources(TenantContext ctx,long beforeId) {
        auth(ctx);
        return db.queryForList(SOURCES+" AND id<? ORDER BY id DESC LIMIT 100",ctx.getTenantId(),ctx.getSaasStoreId(),beforeId);
    }

    @Transactional
    public Map<String,Object> register(TenantContext ctx,Source s) {
        auth(ctx);
        if(s==null || !Boolean.TRUE.equals(s.authorizationConfirmed)) throw new IllegalArgumentException("需明确确认来源授权");
        String key=key(s.sourceKey);
        String provider=text(s.provider,160,"提供方"), scope=text(s.applicability,255,"适用范围");
        String terms=text(s.licenseTerms,512,"许可条件"), ref=text(s.authorizationRef,512,"授权依据");
        if(s.validFromMs==null || s.validUntilMs==null || s.validFromMs<0 || s.validUntilMs<=s.validFromMs ||
                s.validUntilMs<=System.currentTimeMillis()) throw new IllegalArgumentException("授权起止时间无效");
        db.update("INSERT INTO saas_ops_market_source(tenant_id,saas_store_id,source_key,provider,applicability,license_terms,"+
                "authorization_ref,valid_from_ms,valid_until_ms,created_by,authorized) VALUES(?,?,?,?,?,?,?,?,?,?,1) " +
                "ON DUPLICATE KEY UPDATE id=id",ctx.getTenantId(),ctx.getSaasStoreId(),key,provider,scope,terms,ref,
                s.validFromMs,s.validUntilMs,ctx.getMemberId());
        Map<String,Object> row=db.queryForMap(SOURCES+" AND source_key=? FOR UPDATE",ctx.getTenantId(),ctx.getSaasStoreId(),key);
        if(!provider.equals(row.get("provider")) || !scope.equals(row.get("applicability")) || !terms.equals(row.get("licenseTerms"))
                || !ref.equals(row.get("authorizationRef")) || !s.validFromMs.equals(row.get("validFromMs"))
                || !s.validUntilMs.equals(row.get("validUntilMs"))) throw conflict();
        return row;
    }

    @Transactional
    public Map<String,Object> revoke(TenantContext ctx,long sourceId) {
        auth(ctx);
        getSource(ctx,sourceId);
        db.update("UPDATE saas_ops_market_source SET authorized=0,revoked_by=?,revoked_at_ms=? WHERE id=? AND authorized=1",
                ctx.getMemberId(),System.currentTimeMillis(),sourceId);
        return getSource(ctx,sourceId);
    }

    @Transactional
    public Map<String,Object> ingest(TenantContext ctx,Signal s) {
        auth(ctx);
        if(s==null || s.sourceId==null || s.collectedAtMs==null || s.expiresAtMs==null ||
                !Arrays.asList("WEATHER","HOLIDAY","POI","PUBLIC_PRICE","PUBLIC_ACTIVITY").contains(s.kind))
            throw new IllegalArgumentException("来源、时间或市场信息类别无效");
        String key=key(s.externalKey),ref=text(s.sourceRef,512,"采集记录依据"),summary=text(s.summary,512,"公开信息摘要");
        Map<String,Object> source=getSource(ctx,s.sourceId);
        long now=System.currentTimeMillis(), from=((Number)source.get("validFromMs")).longValue(),
                until=((Number)source.get("validUntilMs")).longValue();
        if(((Number)source.get("authorized")).intValue()!=1 || now<from || now>=until)
            throw new TenantAccessDeniedException(403,"来源授权已撤销或失效");
        if(s.collectedAtMs<from || s.collectedAtMs>now || s.expiresAtMs<=s.collectedAtMs || s.expiresAtMs>until)
            throw new IllegalArgumentException("采集或过期时间超出来源授权范围");
        db.update("INSERT INTO saas_ops_market_signal(tenant_id,saas_store_id,source_id,external_key,kind,summary,provider,source_ref,"+
                "applicability,license_terms,collected_at_ms,expires_at_ms,authorized,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,1,?) " +
                "ON DUPLICATE KEY UPDATE id=id",ctx.getTenantId(),ctx.getSaasStoreId(),s.sourceId,key,s.kind,summary,source.get("provider"),
                ref,source.get("applicability"),source.get("licenseTerms"),s.collectedAtMs,s.expiresAtMs,ctx.getMemberId());
        Map<String,Object> row=db.queryForMap("SELECT id,source_id AS sourceId,kind,summary,source_ref AS sourceRef," +
                "collected_at_ms AS collectedAtMs,expires_at_ms AS expiresAtMs FROM saas_ops_market_signal " +
                "WHERE tenant_id=? AND saas_store_id=? AND source_id=? AND external_key=? FOR UPDATE",ctx.getTenantId(),ctx.getSaasStoreId(),s.sourceId,key);
        if(!s.kind.equals(row.get("kind")) || !summary.equals(row.get("summary")) || !ref.equals(row.get("sourceRef")) ||
                !Objects.equals(s.collectedAtMs,row.get("collectedAtMs")) || !Objects.equals(s.expiresAtMs,row.get("expiresAtMs"))) throw conflict();
        return row;
    }

    private Map<String,Object> getSource(TenantContext ctx,long id) {
        List<Map<String,Object>> rows=db.queryForList(SOURCES+" AND id=? FOR UPDATE",ctx.getTenantId(),ctx.getSaasStoreId(),id);
        if(rows.isEmpty()) throw new TenantAccessDeniedException(404,"来源不存在");
        return rows.get(0);
    }
    private void auth(TenantContext ctx) {
        if(!"OWNER".equals(ctx.getRoleCode())) throw new TenantAccessDeniedException(403,"仅店主可登记或维护授权来源");
        tasks.checkDomain(ctx,"MARKET");
    }
    private static String text(String value,int length,String label) {return MerchantFollowupService.field(value,length,label);}
    private static String key(String s) {
        if(s==null || !s.matches("[A-Za-z0-9._:-]{1,64}")) throw new IllegalArgumentException("来源或记录标识无效");
        return s;
    }
    private static TenantAccessDeniedException conflict() {return new TenantAccessDeniedException(409,"标识已被不同内容占用");}
    public static class Source {
        public String sourceKey,provider,applicability,licenseTerms,authorizationRef;
        public Long validFromMs,validUntilMs;
        public Boolean authorizationConfirmed;
    }
    public static class Signal {
        public Long sourceId,collectedAtMs,expiresAtMs;
        public String externalKey,kind,summary,sourceRef;
    }
}
