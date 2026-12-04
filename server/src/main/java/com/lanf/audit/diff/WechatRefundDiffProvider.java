package com.lanf.audit.diff;

import com.lanf.payment.service.PaymentRefundLedger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.util.Map;

/** Retains original order before/after audit snapshots when settlement is addressed by a refund request. */
@Component
public class WechatRefundDiffProvider implements DiffProvider {
    @Autowired private PaymentRefundLedger refundLedger;
    @Autowired private OrderRefundDiffProvider orderDiff;

    @Override public Map<String,Object> captureBefore(String refundNo) { return capture(refundNo, true); }
    @Override public Map<String,Object> captureAfter(String refundNo) { return capture(refundNo, false); }

    private Map<String,Object> capture(String refundNo, boolean before) {
        try {
            PaymentRefundLedger.Entry request = refundLedger.findByOutRefundNo(refundNo);
            if (request == null) return null;
            return before ? orderDiff.captureBefore(request.orderNo) : orderDiff.captureAfter(request.orderNo);
        } catch (Exception unavailable) {
            return null; // Audit snapshots retain the existing non-blocking contract.
        }
    }
}
