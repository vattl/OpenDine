package com.lanf.payment.notify;

import com.lanf.payment.support.PaymentNotifyState;
import com.lanf.service.IMemberRechargeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.Map;

@Component
public class WechatMemberRechargeNotifyHandler {

    private static final Logger log = LoggerFactory.getLogger(WechatMemberRechargeNotifyHandler.class);

    @Autowired
    private PaymentNotifyState paymentNotifyState;
    @Autowired
    private IMemberRechargeService memberRechargeService;

    public void handle(PrintWriter out, String notifyId, String rechargeNo, String outTradeNo,
                       Map<String, Object> paymentResult) throws IOException {
        String tradeStatus = paymentResult != null ? (String) paymentResult.get("trade_state") : null;
        if (!"SUCCESS".equals(tradeStatus)) {
            // Non-success callback: acknowledge receipt without setting processed cache that could bypass later SUCCESS
            out.write("{\"code\":\"SUCCESS\",\"message\":\"OK\"}");
            return;
        }

        // The authoritative command returns only after its database transaction commits.
        // Let failure reach the HTTP boundary without writing a body or caching success.
        memberRechargeService.settleWechatRecharge(rechargeNo, outTradeNo, paymentResult);
        markProcessedBestEffort(notifyId);
        out.write("{\"code\":\"SUCCESS\",\"message\":\"OK\"}");
    }

    private void markProcessedBestEffort(String notifyId) {
        try {
            paymentNotifyState.markProcessed(notifyId);
        } catch (RuntimeException cacheFailure) {
            log.warn("Wechat recharge committed; advisory notification cache unavailable");
        }
    }
}
