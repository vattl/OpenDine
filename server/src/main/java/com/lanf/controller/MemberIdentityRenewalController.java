package com.lanf.controller;

import com.lanf.common.ApiException;
import com.lanf.entity.R;
import com.lanf.security.JwtTokenService;
import com.lanf.security.MemberAssetAccess;
import com.lanf.security.MemberGrantValidator;
import com.lanf.service.WechatMiniProgramAuthService;
import io.jsonwebtoken.Claims;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import javax.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;

@RestController
public class MemberIdentityRenewalController {
    private final WechatMiniProgramAuthService wechat;
    private final MemberGrantValidator grants;
    private final JwtTokenService signer;
    private final long maxTtl;

    public MemberIdentityRenewalController(WechatMiniProgramAuthService wechat, MemberGrantValidator grants,
            JwtTokenService signer, @Value("${auth.user-token-ttl-ms:604800000}") long maxTtl) {
        this.wechat=wechat;
        this.grants=grants;
        this.signer=signer;
        this.maxTtl=maxTtl;
    }

    @PostMapping("/user/identity/renew")
    public R renew(@RequestBody Map<String,String> body, HttpServletRequest request) {
        Object current=request.getAttribute(MemberAssetAccess.VERIFIED_CLAIMS);
        if (!(current instanceof Claims) || !((Claims)current).containsKey("gid"))
            throw new ApiException(401,"INVALID_IDENTITY_GRANT","请重新验证");
        Claims claims=(Claims)current;
        String physical=claims.getId();
        if (body.containsKey("openid") && !physical.equals(body.get("openid")))
            throw new ApiException(403,"IDENTITY_MISMATCH","登录身份不一致");
        String code=body.get("code");
        if (code==null || code.trim().isEmpty()) throw new ApiException(400,"IDENTITY_EXCHANGE_FAILED","缺少登录码");
        String exchanged;
        try {
            exchanged=wechat.verifyExchangeOnly(code);
        } catch (RuntimeException e) {
            throw new ApiException(400,"IDENTITY_EXCHANGE_FAILED","微信验证失败");
        }
        if (!physical.equals(exchanged)) throw new ApiException(403,"IDENTITY_MISMATCH","登录身份不一致");
        long ttl=grants.remainingMillis(claims,maxTtl);
        Map<String,Object> next=new HashMap<>();
        for(String key : new String[]{"gid","uid","ep","aep"}) next.put(key,claims.get(key));
        return R.ok().put("openid",physical).put("physicalOpenID",physical)
                .put("sessionMode","GRANT").put("accountStatus","ACTIVE").put("memberAccessRequired",false)
                .put("user_token",signer.createToken(physical,"user",ttl,next)).put("expires_in",ttl/1000);
    }
}
