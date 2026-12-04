package com.lanf.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.saas.miniprogram.service.WechatMiniProgramCredentialResolver;
import com.lanf.service.IUserService;
import com.lanf.service.WechatMiniProgramAuthService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

@Service
public class WechatMiniProgramAuthServiceImpl implements WechatMiniProgramAuthService {

    private static final Logger log = LoggerFactory.getLogger(WechatMiniProgramAuthServiceImpl.class);

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final IUserService userService;

    @Autowired(required = false)
    private WechatMiniProgramCredentialResolver credentialResolver;

    @Value("${weixin.appid:}")
    private String appid;

    @Value("${weixin.secret:}")
    private String appsecret;

    public WechatMiniProgramAuthServiceImpl(RestTemplate restTemplate,
                                            ObjectMapper objectMapper,
                                            IUserService userService) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.userService = userService;
    }

    @Override
    public String exchangeCodeForOpenid(String code) {
        try {
            return exchangeCodeForLogin(code);
        } catch (RestrictedLogin restricted) {
            if (restricted.isProvenOriginal()) return restricted.getPhysicalOpenid();
            throw restricted;
        }
    }

    @Override
    public String exchangeCodeForLogin(String code) {
        return exchange(code, true);
    }

    @Override
    public String verifyExchangeOnly(String code) {
        return exchange(code, false);
    }

    private String exchange(String code, boolean persistLogin) {
        if (!StringUtils.hasText(code)) {
            throw new IllegalArgumentException("code不能为空");
        }
        String effectiveAppId = appid;
        String effectiveSecret = appsecret;
        if (credentialResolver != null) {
            WechatMiniProgramCredentialResolver.ResolvedCredentials resolved = credentialResolver.resolveForCurrentContext();
            if (!resolved.isUsable()) {
                throw new IllegalStateException(StringUtils.hasText(resolved.getReason())
                        ? resolved.getReason()
                        : "当前商户尚未配置微信小程序 AppID/AppSecret");
            }
            effectiveAppId = resolved.getAppId();
            effectiveSecret = resolved.getAppSecret();
        }
        if (!StringUtils.hasText(effectiveAppId) || !StringUtils.hasText(effectiveSecret)) {
            throw new IllegalStateException("小程序 AppID 或 AppSecret 未配置，请前往管理端【小程序管理】完成配置");
        }
        String url = "https://api.weixin.qq.com/sns/jscode2session"
                + "?appid=" + effectiveAppId
                + "&secret=" + effectiveSecret
                + "&js_code=" + code.trim()
                + "&grant_type=authorization_code";
        try {
            String responseStr = restTemplate.getForObject(url, String.class);
            if (responseStr == null || responseStr.trim().isEmpty()) {
                throw new IllegalStateException("微信接口返回空内容");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> response = objectMapper.readValue(responseStr, Map.class);
            if (response.containsKey("errcode")) {
                int errCode = 0;
                Object errCodeObj = response.get("errcode");
                if (errCodeObj instanceof Number) {
                    errCode = ((Number) errCodeObj).intValue();
                }
                String errMsg = (String) response.getOrDefault("errmsg", "未知错误");
                throw new IllegalStateException("获取openid失败[" + errCode + "]: " + errMsg);
            }
            String openid = (String) response.get("openid");
            String sessionKey = (String) response.get("session_key");
            if (!StringUtils.hasText(openid) || !openid.equals(openid.trim()) || openid.length() > 64) {
                throw new IllegalStateException("未返回有效的openid");
            }
            if (!StringUtils.hasText(sessionKey)) {
                throw new IllegalStateException("未返回有效的sessionKey");
            }
            if (persistLogin) userService.persistOfficialWechatLogin(openid, sessionKey);
            return openid;
        } catch (RestClientException e) {
            log.warn("WeChat login provider unavailable");
            throw new IllegalStateException("WeChat login provider unavailable");
        } catch (JsonProcessingException e) {
            log.warn("Invalid WeChat login provider response");
            throw new IllegalStateException("数据解析错误");
        }
    }

    @Override
    public String resolveOpenid(String openid, String wxCode) {
        if (StringUtils.hasText(wxCode)) {
            return exchangeCodeForOpenid(wxCode);
        }

        return null;
    }

}
