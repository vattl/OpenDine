package com.lanf.integration.service;

import com.lanf.integration.config.ZsqProperties;
import com.lanf.integration.exception.ZsqApiException;
import com.lanf.integration.remote.ZsqRemoteClient;
import com.lanf.integration.remote.dto.ZsqLoginRequest;
import com.lanf.integration.remote.dto.ZsqLoginTokenData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 真省钱按门店独立登录与会话管理。
 * 各门店凭据从数据库表 {@code t_takeout_courier_platform}（AES-256-GCM 密文）加载，
 * 按 {@code shopId} 独立缓存 Token，失效时单飞刷新并重试一次。
 */
@Service
public class ZsqAuthService {

    private static final Logger log = LoggerFactory.getLogger(ZsqAuthService.class);
    public static final int DEFAULT_SHOP_ID = 1;

    private static final ThreadLocal<Integer> SHOP_CONTEXT = new ThreadLocal<>();

    @FunctionalInterface
    public interface ConfigAuthCallback<T> {
        T call(String authorization);
    }

    private final ZsqRemoteClient remoteClient;
    private final ZsqProperties properties;
    private final CourierPlatformCredentialRepository credentialRepository;

    private final ConcurrentHashMap<Integer, ConfigSession> shopSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, Object> shopLocks = new ConcurrentHashMap<>();

    @Autowired
    public ZsqAuthService(ZsqRemoteClient remoteClient,
                          ZsqProperties properties,
                          CourierPlatformCredentialRepository credentialRepository) {
        this.remoteClient = remoteClient;
        this.properties = properties;
        this.credentialRepository = credentialRepository;
    }

    public ZsqAuthService(ZsqRemoteClient remoteClient, ZsqProperties properties) {
        this(remoteClient, properties, null);
    }

    public static <T> T withShopContext(Integer shopId, Supplier<T> action) {
        Integer previous = SHOP_CONTEXT.get();
        SHOP_CONTEXT.set(shopId);
        try {
            return action.get();
        } finally {
            if (previous == null) {
                SHOP_CONTEXT.remove();
            } else {
                SHOP_CONTEXT.set(previous);
            }
        }
    }

    public static int currentShopIdOrDefault() {
        return normalizeShopId(SHOP_CONTEXT.get());
    }

    public LoginResult login(String username, String password, String role, String loginMode, String smsCode) {
        String effectiveRole = (role == null || role.trim().isEmpty())
                ? (properties != null ? properties.getRole() : "merchant") : role.trim();
        String effectiveMode = (loginMode == null || loginMode.trim().isEmpty())
                ? (properties != null ? properties.getLoginMode() : "password") : loginMode.trim();

        ZsqLoginRequest req = new ZsqLoginRequest();
        req.setUsername(username);
        req.setPassword("sms".equalsIgnoreCase(effectiveMode) ? "" : password);
        req.setCode(smsCode == null ? "" : smsCode);
        req.setType("partner".equalsIgnoreCase(effectiveRole) ? 1 : 2);
        req.setLoginType("sms".equalsIgnoreCase(effectiveMode) ? 2 : 1);

        ZsqLoginTokenData data = "partner".equalsIgnoreCase(effectiveRole)
                ? remoteClient.partnerLogin(req)
                : remoteClient.merchantLogin(req);

        if (data == null || data.getToken() == null) {
            throw new ZsqApiException("登录失败：未返回 token");
        }
        return new LoginResult(data.fullAuthorization(), effectiveRole);
    }

    /**
     * 使用门店在数据库配置的真省钱账号登录并更新该门店内存会话。
     */
    public LoginResult loginWithShop(Integer shopId) {
        int sid = normalizeShopId(shopId);
        synchronized (lockForShop(sid)) {
            if (credentialRepository == null) {
                throw new ZsqApiException("未初始化运力凭据仓储，无法读取门店真省钱账号(shopId=" + sid + ")");
            }
            CourierPlatformCredentialRepository.ShopZsqCredentials creds =
                    credentialRepository.resolveShopZsqCredentials(sid);
            if (creds == null) {
                throw new ZsqApiException("门店未初始化真省钱运力平台配置(shopId=" + sid + ")");
            }
            if (!creds.isEnabled()) {
                throw new ZsqApiException("当前门店真省钱运力平台已停用(shopId=" + sid + ")");
            }
            if (!creds.hasAccount()) {
                throw new ZsqApiException("当前门店尚未配置真省钱账号密码，请在配送运力管理中配置(shopId=" + sid + ")");
            }
            LoginResult result = login(
                    creds.getUsername(),
                    creds.getPassword(),
                    creds.getRole(),
                    creds.getLoginMode(),
                    "");
            shopSessions.put(sid, new ConfigSession(result.getAuthorization(), System.currentTimeMillis()));
            return result;
        }
    }

    public String getShopAuthorization(Integer shopId) {
        int sid = normalizeShopId(shopId);
        ConfigSession session = shopSessions.get(sid);
        if (session != null && session.authorization != null && !session.authorization.isEmpty()) {
            return session.authorization;
        }
        return refreshShopAuthorizationAfterFailure(sid, null);
    }

    public String refreshShopAuthorization(Integer shopId) {
        return loginWithShop(shopId).getAuthorization();
    }

    /**
     * 单门店并发过期单飞刷新：已经拿到新 Token 的并发请求直接复用，避免远程登录风暴。
     */
    private String refreshShopAuthorizationAfterFailure(int sid, String failedAuthorization) {
        synchronized (lockForShop(sid)) {
            ConfigSession current = shopSessions.get(sid);
            if (current != null && current.authorization != null && !current.authorization.isEmpty()
                    && (failedAuthorization == null || !current.authorization.equals(failedAuthorization))) {
                return current.authorization;
            }
            return loginWithShop(sid).getAuthorization();
        }
    }

    public void invalidateShopAuthorization(Integer shopId) {
        if (shopId == null || shopId <= 0) {
            shopSessions.clear();
        } else {
            shopSessions.remove(shopId);
        }
    }

    public <T> T executeWithShopAuth(Integer shopId, ConfigAuthCallback<T> callback) {
        int sid = normalizeShopId(shopId);
        String auth = getShopAuthorization(sid);
        try {
            return callback.call(auth);
        } catch (RuntimeException first) {
            if (!isAuthenticationFailure(first)) {
                throw first;
            }
            log.warn("门店真省钱会话失效(shopId={})，重新登录后继续: {}", sid, first.getMessage());
            auth = refreshShopAuthorizationAfterFailure(sid, auth);
            return callback.call(auth);
        }
    }

    public LoginResult loginWithConfig() {
        return loginWithShop(currentShopIdOrDefault());
    }

    public String getConfigAuthorization() {
        return getShopAuthorization(currentShopIdOrDefault());
    }

    public String refreshConfigAuthorization() {
        return refreshShopAuthorization(currentShopIdOrDefault());
    }

    public void invalidateConfigAuthorization() {
        invalidateShopAuthorization(null);
    }

    public <T> T executeWithConfigAuth(ConfigAuthCallback<T> callback) {
        return executeWithShopAuth(currentShopIdOrDefault(), callback);
    }

    public Map<String, Object> verifySession(String authorization) {
        return remoteClient.merchantInfo(authorization);
    }

    private Object lockForShop(int shopId) {
        return shopLocks.computeIfAbsent(shopId, k -> new Object());
    }

    private static int normalizeShopId(Integer shopId) {
        return (shopId == null || shopId <= 0) ? DEFAULT_SHOP_ID : shopId;
    }

    public static boolean isAuthenticationFailure(Throwable error) {
        Throwable cur = error;
        while (cur != null) {
            if (cur instanceof ZsqApiException) {
                ZsqApiException z = (ZsqApiException) cur;
                if (z.getCode() == 401 || z.getCode() == 403) {
                    return true;
                }
                if (looksLikeAuthMessage(z.getMessage())) {
                    return true;
                }
            }
            if (cur instanceof HttpStatusCodeException) {
                HttpStatusCodeException h = (HttpStatusCodeException) cur;
                int status = h.getStatusCode().value();
                if (status == 401 || status == 403) {
                    return true;
                }
                if (looksLikeAuthMessage(h.getResponseBodyAsString())) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static boolean looksLikeAuthMessage(String message) {
        if (message == null || message.trim().isEmpty()) {
            return false;
        }
        String lower = message.toLowerCase();
        return message.contains("登录")
                || message.contains("登陆")
                || message.contains("未登录")
                || message.contains("未登陆")
                || message.contains("登录过期")
                || message.contains("登陆过期")
                || message.contains("请先登录")
                || message.contains("请先登陆")
                || lower.contains("token")
                || lower.contains("unauthorized")
                || message.contains("授权")
                || message.contains("身份");
    }

    private static final class ConfigSession {
        private final String authorization;

        private ConfigSession(String authorization, long cachedAtMs) {
            this.authorization = authorization;
        }
    }

    public static class LoginResult {
        private final String authorization;
        private final String role;

        public LoginResult(String authorization, String role) {
            this.authorization = authorization;
            this.role = role;
        }

        public String getAuthorization() {
            return authorization;
        }

        public String getRole() {
            return role;
        }
    }
}
