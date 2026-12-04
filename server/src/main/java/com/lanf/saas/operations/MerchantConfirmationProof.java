package com.lanf.saas.operations;

import com.lanf.common.ApiException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.security.JwtTokenService;
import io.jsonwebtoken.Claims;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Map;

@Component
public class MerchantConfirmationProof {
    private static final String PURPOSE="merchant-proposal-review";
    private final JwtTokenService tokens;
    public MerchantConfirmationProof(JwtTokenService tokens) { this.tokens=tokens; }

    String issue(TenantContext ctx,Map<String,Object> preview,String sessionBinding) {
        requireSession(sessionBinding);
        long ttl=Math.min(120_000L,Instant.parse((String)preview.get("expiresAt")).toEpochMilli()-System.currentTimeMillis());
        if (ttl<1000) throw new ApiException(410,"OPERATION_EXPIRED","提案即将过期，请重新创建");
        return tokens.createToken((String)preview.get("id"),PURPOSE,ttl,
                OperationJson.fields("review",binding(ctx,preview,sessionBinding)));
    }

    void verify(TenantContext ctx,Map<String,Object> preview,String sessionBinding,Object proof) {
        requireSession(sessionBinding);
        if (!(proof instanceof String) || ((String)proof).isEmpty() || ((String)proof).length()>2048) throw expired();
        try {
            Claims claims=tokens.parseToken((String)proof);
            String actual=claims.get("review",String.class);
            if (!PURPOSE.equals(claims.getSubject()) || !preview.get("id").equals(claims.getId()) || claims.getExpiration()==null || actual==null
                    || !MessageDigest.isEqual(actual.getBytes(StandardCharsets.US_ASCII),binding(ctx,preview,sessionBinding).getBytes(StandardCharsets.US_ASCII)))
                throw expired();
        } catch (io.jsonwebtoken.JwtException | IllegalArgumentException ex) {throw expired();}
    }

    private String binding(TenantContext ctx,Map<String,Object> preview,String sessionBinding) {
        return MerchantProposalService.hash(OperationJson.encode(OperationJson.fields("tenant",ctx.getTenantId(),"store",ctx.getSaasStoreId(),
                "admin",ctx.getAdminId(),"member",ctx.getMemberId(),"digest",preview.get("confirmationDigest"),
                "version",preview.get("version"),"session",sessionBinding)));
    }
    private void requireSession(String binding) {
        if (binding==null || !binding.matches("[a-f0-9]{64}")) throw new ApiException(401,"OPERATION_RELOGIN_REQUIRED","请重新登录并查看当前提案");
    }
    private ApiException expired() { return new ApiException(409,"OPERATION_REVIEW_REQUIRED","请在当前会话重新打开提案并确认"); }
}
