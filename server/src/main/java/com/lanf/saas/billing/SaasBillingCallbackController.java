package com.lanf.saas.billing;

import com.lanf.common.ApiException;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;

@RestController
@ConditionalOnProperty(name = {"opendine.saas.foundation.enabled", "opendine.saas.billing.wechat.enabled"},
        havingValue = "true")
public class SaasBillingCallbackController {
    private final ObjectProvider<WechatSaasPayment> provider;
    private final SaasBillingService service;

    public SaasBillingCallbackController(ObjectProvider<WechatSaasPayment> provider, SaasBillingService service) {
        this.provider = provider;
        this.service = service;
    }

    @PostMapping(value = WechatSaasPayment.NOTIFY_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> notice(HttpServletRequest request, @RequestHeader HttpHeaders headers) {
        byte[] body;
        try {
            if (request.getContentLengthLong() > WechatSaasPayment.MAX_BODY_BYTES) throw new IOException("Size limit");
            body = WechatSaasPayment.boundedBody(request.getInputStream(), WechatSaasPayment.MAX_BODY_BYTES);
        } catch (IOException malformed) {
            throw new ApiException(400, "SAAS_WECHAT_NOTICE_INVALID", "支付通知验证失败");
        }
        WechatSaasPayment configured;
        try {
            configured = provider.getIfAvailable();
        } catch (BeansException invalidConfiguration) {
            configured = null;
        }
        if (configured == null) {
            throw new ApiException(503, "SAAS_PAYMENT_NOT_CONFIGURED", "订阅支付暂不可用");
        }
        configured.processNotice(body, headers, service);
        return ResponseEntity.noContent().build();
    }
}
