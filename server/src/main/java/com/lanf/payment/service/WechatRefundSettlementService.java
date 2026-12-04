package com.lanf.payment.service;
import com.lanf.audit.annotation.AuditLog;
import com.lanf.audit.diff.WechatRefundDiffProvider;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.Order;
import com.lanf.service.IOrderService;
import com.lanf.service.InviteService;
import com.lanf.service.PaymentLedgerService;
import com.lanf.entity.PaymentLedger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Applies full verified provider evidence atomically to the original payment, WeChat projection and financial void.
 * Independent provider reservation/observation survives failure; local money is never independently committed.
 */
@Service
public class WechatRefundSettlementService {

    private static final Logger log = LoggerFactory.getLogger(WechatRefundSettlementService.class);

    private final IOrderService orderService;
    private final PaymentRefundLedger paymentRefundLedger;
    private final InviteService inviteService;

    @org.springframework.beans.factory.annotation.Autowired
    private PaymentLedgerService paymentLedgerService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.lanf.service.IShopService shopService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.lanf.service.payment.BillVoidService billVoidService;

    public WechatRefundSettlementService(
            IOrderService orderService,
            PaymentRefundLedger paymentRefundLedger,
            InviteService inviteService) {
        this.orderService = orderService;
        this.paymentRefundLedger = paymentRefundLedger;
        this.inviteService = inviteService;
    }

    /**
     * 将一笔微信退款成功金额回写到订单 refund_amount。
     *
     * @param orderNo     订单号（t_order.order_no）
     * @param outRefundNo 微信商户退款单号（out_refund_no，台账幂等键）
     * @param refundFen   微信侧退款金额（分）
     * @param source      入账来源：notify（微信回调）/ compensate（补偿查询）
     * @return true 表示本次实际入账；false 表示已处理过（幂等跳过）或无可入账金额
     */
    /** Legacy incomplete evidence entry is forbidden; real callers supply the full verified provider object. */
    @Deprecated
    public boolean settle(String orderNo,String outRefundNo,int refundFen,String source) {
        throw new IllegalStateException("退款入账必须提供完整已核实渠道证据");
    }
    @Deprecated
    public boolean settleNotification(String outRefundNo,int refundFen,String transactionId,String mchId) {
        throw new IllegalStateException("退款通知必须包含币种、原金额及微信退款单号");
    }
    @Transactional(rollbackFor=Exception.class)
    @AuditLog(module="refund",action="refund_settle",target="#p0['out_refund_no']",diff=WechatRefundDiffProvider.class)
    public boolean settleNotification(java.util.Map<String,Object> evidence) {
        return settleProvider(evidence,String.valueOf(evidence.get("mchid")),"notify");
    }
    @Transactional(rollbackFor=Exception.class)
    @AuditLog(module="refund",action="refund_settle",target="#p0['out_refund_no']",diff=WechatRefundDiffProvider.class)
    public boolean settleProvider(java.util.Map<String,Object> evidence,String verifiedMchId,String source) {
        String out=evidence.get("out_refund_no") instanceof String?(String)evidence.get("out_refund_no"):"";
        PaymentRefundLedger.Entry e=paymentRefundLedger.observeProvider(out,evidence,verifiedMchId);
        Object status=evidence.containsKey("status")?evidence.get("status"):evidence.get("refund_status");
        if(!"SUCCESS".equals(status))return false;
        return settleInternal(e.shopId,e.orderNo,e.outRefundNo,e.requestedFen,source,e);
    }

    private boolean settleInternal(Integer expectedShopId, String orderNo, String outRefundNo,
                                   int refundFen, String source, PaymentRefundLedger.Entry expected) {
        if (!StringUtils.hasText(orderNo)
                || !StringUtils.hasText(outRefundNo)
                || refundFen <= 0) {
            log.warn("退款入账参数无效: orderNo={} outRefundNo={} refundFen={} source={}",
                    orderNo, outRefundNo, refundFen, source);
            return false;
        }
        String orderNoTrim = orderNo.trim();
        String outRefundNoTrim = outRefundNo.trim();
        QueryWrapper<Order> orderQuery = new QueryWrapper<Order>().eq("order_no", orderNoTrim);
        if (expectedShopId != null) {
            orderQuery.eq("shop_id", expectedShopId);
        }
        Order order = orderService.getOne(orderQuery.last("LIMIT 1 FOR UPDATE"));
        if (order == null) {
            log.error("退款入账订单不存在: orderNo={} outRefundNo={}", orderNoTrim, outRefundNoTrim);
            if (expected != null) {
                throw new IllegalStateException("退款申请绑定的订单不存在");
            }
            return false;
        }
        int shopId = order.getShop_id() != null ? order.getShop_id() : 0;
        PaymentRefundLedger.OriginalPayment original=paymentRefundLedger.originalPayment(expected.shopId,expected.orderNo,expected.expectedTransactionId);
        if(!original.id.equals(expected.originalLedgerId)||!original.orderId.equals(order.getId().longValue())
                || original.totalFen!=expected.totalFen)throw new IllegalStateException("退款原支付归属凭证冲突");
        PaymentRefundLedger.Entry locked=paymentRefundLedger.beginVerifiedCallback(outRefundNoTrim,refundFen,expected.expectedTransactionId,expected.expectedMchId);
        if(locked.isRejected())throw new IllegalStateException("退款终态与成功证据冲突，须核实");
        if(locked.isSuccessful()) {
            // Repair a historical financial void-finalization failure without another money write.
            if(billVoidService!=null)billVoidService.onPaymentRefundSettled(orderNoTrim,PaymentLedger.CHANNEL_WECHAT,refundFen);
            return false;
        }
        int wechatFen=fen(order.getPay_amount_wechat());
        if(refundFen>wechatFen)throw new IllegalStateException("已确认微信退款超过订单微信剩余额度，保留差异待核实");
        int previousRefundedFen=fen(order.getRefund_amount());
        int applyFen=refundFen; // A confirmed remote amount is never truncated into fabricated SUCCESS.
        int newRefundedFen=Math.addExact(previousRefundedFen,refundFen);
        int totalPaidFen=0;
        for(PaymentLedger fact:paymentLedgerService.listByOrder(shopId,orderNoTrim)) {
            if(PaymentLedger.ENTRY_TYPE_PAYMENT.equals(fact.getEntry_type())&&PaymentLedger.STATUS_SUCCEEDED.equals(fact.getStatus()))
                totalPaidFen=Math.addExact(totalPaidFen,fact.getAmount_fen());
            if(PaymentLedger.ENTRY_TYPE_PAYMENT.equals(fact.getEntry_type())&&PaymentLedger.STATUS_SUCCEEDED.equals(fact.getStatus())
                    &&PaymentLedger.CHANNEL_WECHAT.equals(fact.getChannel())&&fact.getId()>original.id)
                throw new IllegalStateException("订单已有后续微信支付代次，旧退款保留独立核实");
        }
        if(newRefundedFen>totalPaidFen)throw new IllegalStateException("退款累计金额与原支付流水冲突，保留差异待核实");

        double deltaYuan = yuan(applyFen);
        double newRefundTotalYuan = yuan(previousRefundedFen + applyFen);
        boolean fullRefund = previousRefundedFen + applyFen >= totalPaidFen;
        String oldRemark = order.getRemark() != null ? order.getRemark() : "";
        String refundTag = (fullRefund ? "【退款到账·全额】" : "【退款到账·部分】") + deltaYuan + "元";
        if (!oldRemark.contains(refundTag)) {
            order.setRemark(oldRemark + (StringUtils.hasText(oldRemark) ? "；" : "") + refundTag);
        }

        String bDay = null;
        try {
            com.lanf.entity.Shop shop = shopService != null && order.getShop_id() != null ? shopService.getById(order.getShop_id()) : null;
            if (shop != null) {
                bDay = com.lanf.util.ShopBusinessWindowResolver.operationalBusinessDay(shop).toString();
            }
        } catch (Exception ignored) {
        }
        Long originalLedgerId = expected.originalLedgerId;
        paymentLedgerService.recordRefund(
                order, PaymentLedger.CHANNEL_WECHAT, applyFen, null,
                "REF_" + outRefundNoTrim, bDay, originalLedgerId, outRefundNoTrim);

        order.setRefund_amount(newRefundTotalYuan);
        order.setPay_amount_wechat(yuan(wechatFen-applyFen));
        if (!orderService.updateById(order)) {
            throw new IllegalStateException("退款入账订单更新失败: " + orderNoTrim);
        }
        paymentRefundLedger.markSuccess(outRefundNoTrim, applyFen);
        log.info("退款成功已入账: orderNo={} refund_fen={} refunded_total_yuan={} full={} source={}",
                orderNoTrim, applyFen, newRefundTotalYuan, fullRefund, source);
        try {
            inviteService.reconcileFirstOrderInviteRewardOnRefund(order);
        } catch (Exception ex) {
            log.warn("邀请首单返现退款冲正异常（退款已入账）: orderNo={}, err={}", orderNoTrim, ex.getMessage(), ex);
        }
        if (billVoidService != null) {
            // Financial finalization participates in this SAME transaction. A failure retries via durable request.
            billVoidService.onPaymentRefundSettled(orderNoTrim,PaymentLedger.CHANNEL_WECHAT,applyFen);
        }
        return true;
    }

    private static double nz(Double value) {
        return value != null ? value : 0d;
    }

    private static int fen(Double value) {
        return com.lanf.util.UserWalletSplitUtil.yuanToFen(com.lanf.util.UserWalletSplitUtil.decimal(value));
    }

    private static double yuan(int fen) {
        return fen / 100.0;
    }
}
