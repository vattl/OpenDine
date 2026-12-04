package com.lanf.saas.operations;

import java.io.IOException;
import java.text.Normalizer;
import java.util.regex.Pattern;

/** Blocks contact details and credentials before any provider transport is opened. */
final class MerchantInputPolicy {
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)(?:[\\w.+-]+@[a-z0-9.-]+\\.[a-z]{2,}|"
            + "(?:\\d[\\s()-]*){9,}\\d[xX]?|"
            + "(?:客户|顾客|会员|收件人|联系人|病人)(?:的)?(?:姓名|资料|住址|电话|手机号|档案|信息|名单)|"
            + "(?:姓名|家庭住址|收货地址|详细地址|身份证|护照|银行卡|银行账号|收款账[号户]|开户行|"
            + "手机号|电话号码|验证码|私钥|密码|密钥|口令|微信号|支付宝账号|住址|社保号|病历)|"
            + "(?:路|街|巷|弄)\\s*\\d{1,6}\\s*号|"
            + "\\b(?:bearer|authorization|cookie|token|password|secret|api[-_ ]?key|private[-_ ]?key)\\b|"
            + "(?:sk[-_]|gh[pousr]_|ghs_|github_pat_|AKIA|ASIA|-----BEGIN )[A-Za-z0-9_ /+=-]{5,}|"
            + "[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{6,}|"
            + "[A-Za-z0-9_+/=-]{32,}|https?://\\S+)");

    static void requireShareable(String text) throws Rejected {
        if (text == null || text.length() > 2000) throw new Rejected();
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
                .replaceAll("[\\p{Cf}\\u00ad]","");
        if (SENSITIVE.matcher(normalized).find()) throw new Rejected();
    }

    static final class Rejected extends IOException {
        static final String CODE = "REDACT_INPUT";
        static final String HINT = "请去掉联系方式、个人资料、支付账号和密钥，只保留本次业务所需的商品、金额、日期或数量。";
    }
    private MerchantInputPolicy() { }
}
