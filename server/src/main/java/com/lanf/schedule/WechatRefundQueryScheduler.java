package com.lanf.schedule;

import com.lanf.entity.R;
import com.lanf.payment.channel.wechat.WechatJsapiChannel;
import com.lanf.payment.service.PaymentRefundLedger;
import com.lanf.payment.service.WechatRefundSettlementService;
import com.lanf.service.IOrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/** Fair durable compensation using original request bindings and complete signed provider evidence. */
@Component
public class WechatRefundQueryScheduler {

    private static final Logger log = LoggerFactory.getLogger(WechatRefundQueryScheduler.class);

    private final PaymentRefundLedger paymentRefundLedger;
    private final WechatJsapiChannel wechatJsapiChannel;
    private final WechatRefundSettlementService refundSettlementService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.lanf.service.payment.BillVoidService billVoidService;

    public WechatRefundQueryScheduler(
            PaymentRefundLedger paymentRefundLedger,
            IOrderService orderService,
            WechatJsapiChannel wechatJsapiChannel,
            WechatRefundSettlementService refundSettlementService) {
        this.paymentRefundLedger = paymentRefundLedger;
        this.wechatJsapiChannel = wechatJsapiChannel;
        this.refundSettlementService = refundSettlementService;
    }

    @Scheduled(fixedDelayString = "${wx.refund-query-ms:300000}")
    public void reconcilePendingWechatRefunds() {
        try {
            List<PaymentRefundLedger.Entry> pending = paymentRefundLedger.findPending(50);
            if (pending.isEmpty()) {
                return;
            }
            log.info("微信退款补偿对账：本轮待跟进退款单 {} 笔", pending.size());
            for (PaymentRefundLedger.Entry entry : pending) {
                try {
                    reconcileOne(entry);
                } catch (Exception ex) {
                    log.error("退款补偿单处理异常（下轮重试）: outRefundNo={} err={}",
                            entry.outRefundNo, ex.getMessage(), ex);
                }
            }
        } catch (Exception ex) {
            log.error("微信退款补偿对账任务执行失败", ex);
        }
    }

    private void reconcileOne(PaymentRefundLedger.Entry entry) {
        R query=wechatJsapiChannel.queryDomesticRefund(entry);
        if(query==null||!Integer.valueOf(0).equals(query.get("code")))return;
        if(Boolean.TRUE.equals(query.get("not_found"))) {
            wechatJsapiChannel.retryDomesticRefund(entry); // SAME persisted key/payment/amount, including restart before first POST.
            return;
        }
        if("SUCCESS".equals(query.get("status"))) {
            Object evidence=query.get("provider_evidence");
            if(!(evidence instanceof java.util.Map))throw new IllegalStateException("退款查询缺少完整已核实证据");
            @SuppressWarnings("unchecked") java.util.Map<String,Object> verified=(java.util.Map<String,Object>)evidence;
            refundSettlementService.settleProvider(verified,String.valueOf(query.get("verified_mchid")),"compensate");
        }
        if("CLOSED".equals(query.get("status"))&&billVoidService!=null)
            billVoidService.onProviderRefundFailed(entry.outRefundNo,"已核实微信退款关闭");
        // CLOSED release occurs only inside observeProvider after full signed identity/amount validation.
        // ABNORMAL has funds held in the provider intermediate account and MUST retain the reservation.
    }
}
