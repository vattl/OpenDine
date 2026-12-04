package com.lanf.integration.security;

import com.lanf.config.EnvFileLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

/**
 * 外卖运力平台账号密码 AES-256-GCM 加解密组件。
 * 使用 {@code shopId + ":" + platformCode} 作为 GCM AAD，防止跨门店或跨平台密文搬移篡改。
 */
@Component
public class CourierCredentialCipher {

    private static final Logger log = LoggerFactory.getLogger(CourierCredentialCipher.class);
    private static final String PREFIX = "enc:v1:";
    private static final int GCM_TAG_BITS = 128;
    private static final int GCM_IV_BYTES = 12;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final byte[] aesKey;

    @Autowired
    public CourierCredentialCipher(
            @Value("${courier.credential-master-key:}") String courierKeyProp,
            @Value("${payment.config-master-key:}") String paymentKeyProp,
            @Value("${approval.token-envelope-key:}") String approvalKeyProp,
            @Value("${auth.jwt.current-secret:}") String jwtSecretProp) {
        String resolved = resolveMasterKey(courierKeyProp, paymentKeyProp, approvalKeyProp, jwtSecretProp);
        if (StringUtils.hasText(resolved)) {
            this.aesKey = deriveAesKey(resolved.trim());
        } else {
            this.aesKey = null;
            log.warn("未检测到运力平台凭据加密主密钥(COURIER_CREDENTIAL_MASTER_KEY / PAYMENT_CONFIG_MASTER_KEY / APPROVAL_TOKEN_ENVELOPE_KEY / AUTH_JWT_CURRENT_SECRET)");
        }
    }

    public CourierCredentialCipher(String explicitMasterKey) {
        this.aesKey = StringUtils.hasText(explicitMasterKey) ? deriveAesKey(explicitMasterKey.trim()) : null;
    }

    public boolean isConfigured() {
        return aesKey != null;
    }

    public String encrypt(int shopId, String platformCode, String rawPassword) {
        requireConfigured();
        if (shopId <= 0) {
            throw new IllegalArgumentException("门店ID无效");
        }
        if (!StringUtils.hasText(platformCode)) {
            throw new IllegalArgumentException("运力平台编码不能为空");
        }
        if (!StringUtils.hasText(rawPassword)) {
            throw new IllegalArgumentException("运力平台密码不能为空");
        }
        try {
            byte[] iv = new byte[GCM_IV_BYTES];
            SECURE_RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aesKey, "AES"),
                    new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(buildAad(shopId, platformCode));
            byte[] ct = cipher.doFinal(rawPassword.getBytes(StandardCharsets.UTF_8));
            byte[] packed = ByteBuffer.allocate(iv.length + ct.length)
                    .put(iv)
                    .put(ct)
                    .array();
            return PREFIX + Base64.getEncoder().encodeToString(packed);
        } catch (Exception e) {
            throw new IllegalStateException("加密运力平台凭据失败", e);
        }
    }

    public String decrypt(int shopId, String platformCode, String storedCipher) {
        if (!StringUtils.hasText(storedCipher)) {
            return "";
        }
        requireConfigured();
        if (shopId <= 0 || !StringUtils.hasText(platformCode)) {
            throw new IllegalArgumentException("门店与平台上下文无效");
        }
        String trimmed = storedCipher.trim();
        if (!trimmed.startsWith(PREFIX)) {
            throw new IllegalStateException("运力平台凭据密文格式无效");
        }
        try {
            byte[] packed = Base64.getDecoder().decode(trimmed.substring(PREFIX.length()));
            if (packed.length <= GCM_IV_BYTES + (GCM_TAG_BITS / 8)) {
                throw new IllegalStateException("运力平台凭据密文长度无效");
            }
            ByteBuffer buffer = ByteBuffer.wrap(packed);
            byte[] iv = new byte[GCM_IV_BYTES];
            buffer.get(iv);
            byte[] ct = new byte[buffer.remaining()];
            buffer.get(ct);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aesKey, "AES"),
                    new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(buildAad(shopId, platformCode));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("运力平台凭据解密或完整性校验失败", e);
        }
    }

    public static String maskAccount(String rawAccount) {
        if (!StringUtils.hasText(rawAccount)) {
            return "";
        }
        String s = rawAccount.trim();
        if (s.length() == 11 && isAllDigits(s)) {
            return s.substring(0, 3) + "****" + s.substring(7);
        }
        if (s.length() <= 2) {
            return s.charAt(0) + "****";
        }
        if (s.length() <= 4) {
            return s.substring(0, 1) + "****" + s.substring(s.length() - 1);
        }
        return s.substring(0, 2) + "****" + s.substring(s.length() - 2);
    }

    public static boolean isMaskPlaceholder(String rawInput) {
        if (!StringUtils.hasText(rawInput)) {
            return false;
        }
        String t = rawInput.trim();
        return t.contains("****") || "******".equals(t) || "********".equals(t);
    }

    private void requireConfigured() {
        if (!isConfigured()) {
            throw new IllegalStateException("未配置运力平台凭据加密主密钥");
        }
    }

    private static byte[] buildAad(int shopId, String platformCode) {
        String canonical = shopId + ":" + platformCode.trim().toUpperCase(Locale.ROOT);
        return canonical.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] deriveAesKey(String secret) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("初始化运力平台凭据加密密钥失败", e);
        }
    }

    private static String resolveMasterKey(String courierProp, String paymentProp,
                                           String approvalProp, String jwtProp) {
        String candidate = firstNonBlank(
                courierProp,
                safeEnvFile("COURIER_CREDENTIAL_MASTER_KEY"),
                System.getenv("COURIER_CREDENTIAL_MASTER_KEY"),
                paymentProp,
                safeEnvFile("PAYMENT_CONFIG_MASTER_KEY"),
                System.getenv("PAYMENT_CONFIG_MASTER_KEY"),
                approvalProp,
                safeEnvFile("APPROVAL_TOKEN_ENVELOPE_KEY"),
                System.getenv("APPROVAL_TOKEN_ENVELOPE_KEY"),
                jwtProp,
                safeEnvFile("AUTH_JWT_CURRENT_SECRET"),
                System.getenv("AUTH_JWT_CURRENT_SECRET"));
        return candidate;
    }

    private static String safeEnvFile(String key) {
        try {
            return EnvFileLoader.get(key);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String firstNonBlank(String... candidates) {
        if (candidates == null) {
            return null;
        }
        for (String c : candidates) {
            if (StringUtils.hasText(c)) {
                return c.trim();
            }
        }
        return null;
    }

    private static boolean isAllDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
