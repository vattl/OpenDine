package com.lanf.saas.miniprogram.service;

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

/**
 * 微信小程序 AppSecret AES-256-GCM 加解密组件。
 * 使用 {@code miniprogram:tenant:<tenantId>} 作为 GCM AAD，防止跨租户密文搬移。
 */
@Component
public class MiniProgramCredentialCipher {

    private static final Logger log = LoggerFactory.getLogger(MiniProgramCredentialCipher.class);
    private static final String PREFIX = "enc:mp:v1:";
    private static final int GCM_TAG_BITS = 128;
    private static final int GCM_IV_BYTES = 12;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final byte[] aesKey;

    @Autowired
    public MiniProgramCredentialCipher(
            @Value("${miniprogram.credential-master-key:}") String mpKeyProp,
            @Value("${payment.config-master-key:}") String paymentKeyProp,
            @Value("${courier.credential-master-key:}") String courierKeyProp,
            @Value("${approval.token-envelope-key:}") String approvalKeyProp,
            @Value("${auth.jwt.current-secret:}") String jwtSecretProp) {
        String resolved = resolveMasterKey(mpKeyProp, paymentKeyProp, courierKeyProp, approvalKeyProp, jwtSecretProp);
        if (StringUtils.hasText(resolved)) {
            this.aesKey = deriveAesKey(resolved.trim());
        } else {
            this.aesKey = null;
            log.warn("未检测到小程序凭据加密主密钥，小程序 AppSecret 保存将被拦截");
        }
    }

    public MiniProgramCredentialCipher(String explicitMasterKey) {
        this.aesKey = StringUtils.hasText(explicitMasterKey) ? deriveAesKey(explicitMasterKey.trim()) : null;
    }

    public boolean isConfigured() {
        return aesKey != null;
    }

    public String encrypt(long tenantId, String rawSecret) {
        if (aesKey == null) {
            throw new IllegalStateException("未配置凭据加密主密钥，无法安全保存 AppSecret");
        }
        if (tenantId < 0) {
            throw new IllegalArgumentException("租户ID无效");
        }
        if (!StringUtils.hasText(rawSecret)) {
            throw new IllegalArgumentException("AppSecret不能为空");
        }
        try {
            byte[] iv = new byte[GCM_IV_BYTES];
            SECURE_RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aesKey, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(buildAad(tenantId));
            byte[] ct = cipher.doFinal(rawSecret.trim().getBytes(StandardCharsets.UTF_8));
            byte[] packed = ByteBuffer.allocate(iv.length + ct.length).put(iv).put(ct).array();
            return PREFIX + Base64.getEncoder().encodeToString(packed);
        } catch (Exception e) {
            throw new IllegalStateException("加密小程序 AppSecret 失败", e);
        }
    }

    public String decrypt(long tenantId, String storedCipher) {
        if (!StringUtils.hasText(storedCipher)) {
            return "";
        }
        if (aesKey == null) {
            throw new IllegalStateException("未配置凭据加密主密钥，无法解密 AppSecret");
        }
        String trimmed = storedCipher.trim();
        if (!trimmed.startsWith(PREFIX)) {
            throw new IllegalStateException("小程序 AppSecret 密文格式无效");
        }
        try {
            byte[] raw = Base64.getDecoder().decode(trimmed.substring(PREFIX.length()));
            if (raw.length <= GCM_IV_BYTES + 16) {
                throw new IllegalStateException("小程序 AppSecret 密文长度无效");
            }
            ByteBuffer buf = ByteBuffer.wrap(raw);
            byte[] iv = new byte[GCM_IV_BYTES];
            buf.get(iv);
            byte[] ct = new byte[buf.remaining()];
            buf.get(ct);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aesKey, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(buildAad(tenantId));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("解密小程序 AppSecret 失败", e);
        }
    }

    public static String maskSecret(String rawSecret) {
        if (!StringUtils.hasText(rawSecret)) {
            return "";
        }
        String s = rawSecret.trim();
        if (s.length() <= 8) {
            return "****";
        }
        return s.substring(0, 4) + "****" + s.substring(s.length() - 4);
    }

    private static byte[] buildAad(long tenantId) {
        return ("miniprogram:tenant:" + tenantId).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] deriveAesKey(String masterKey) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(masterKey.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("派生小程序凭据加密密钥失败", e);
        }
    }

    private static String resolveMasterKey(String mpKeyProp,
                                           String paymentKeyProp,
                                           String courierKeyProp,
                                           String approvalKeyProp,
                                           String jwtSecretProp) {
        String[] candidates = {
                mpKeyProp,
                env("MINIPROGRAM_CREDENTIAL_MASTER_KEY"),
                paymentKeyProp,
                env("PAYMENT_CONFIG_MASTER_KEY"),
                courierKeyProp,
                env("COURIER_CREDENTIAL_MASTER_KEY"),
                approvalKeyProp,
                env("APPROVAL_TOKEN_ENVELOPE_KEY"),
                jwtSecretProp,
                env("AUTH_JWT_CURRENT_SECRET"),
                env("JWT_SECRET")
        };
        for (String c : candidates) {
            if (StringUtils.hasText(c)) {
                return c;
            }
        }
        return null;
    }

    private static String env(String name) {
        String v = EnvFileLoader.get(name);
        if (StringUtils.hasText(v)) {
            return v;
        }
        return System.getenv(name);
    }
}
