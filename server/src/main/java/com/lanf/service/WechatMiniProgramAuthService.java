package com.lanf.service;

/**
 * 微信小程序 code 换 openid，并维护 t_user。
 */
public interface WechatMiniProgramAuthService {

    /**
     * 用 wx.login 的 code 换取 openid（并更新 session_key / user_type）。
     */
    String exchangeCodeForOpenid(String code);

    String verifyExchangeOnly(String code);

    default String exchangeCodeForLogin(String code) { return exchangeCodeForOpenid(code); }

    /** Only a fresh server-side exchange supplies a trusted identity. */
    String resolveOpenid(String openid, String wxCode);

    /** Successful provider proof whose database association cannot authorize private access. */
    final class RestrictedLogin extends IllegalStateException {
        private final String physicalOpenid;
        private final boolean provenOriginal;
        public RestrictedLogin(String physicalOpenid, boolean provenOriginal) {
            super("Customer identity requires verification");
            this.physicalOpenid = physicalOpenid;
            this.provenOriginal = provenOriginal;
        }
        public boolean isProvenOriginal() { return provenOriginal; }
        public String getPhysicalOpenid() { return physicalOpenid; }
    }
}
