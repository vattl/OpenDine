package com.lanf.service.payment.support;

import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.entity.Order;
import com.lanf.payment.service.PaymentRefundLedger;
import com.lanf.service.DrawerSessionService;
import com.lanf.service.WalletRefundAuthority;
import java.util.*;

/**
 * Read-only proof for callers claiming that mutable zero/terminal state represents returned money.
 */
public final class FinancialCompletionProof {
  private FinancialCompletionProof() {}

  private static boolean payment(PaymentLedger row, String channel) {
    return PaymentLedger.STATUS_SUCCEEDED.equals(row.getStatus())
        && PaymentLedger.ENTRY_TYPE_PAYMENT.equals(row.getEntry_type())
        && channel.equals(row.getChannel());
  }

  private static ApiException review(String reason) {
    return new ApiException(409, "UNCHECKOUT_FUNDS_REQUIRES_REVIEW", "原支付/退款资金凭证须人工核实: " + reason);
  }

  public static boolean manualChannel(String channel) {
    return PaymentLedger.CHANNEL_WECHAT_QR.equals(channel)
        || PaymentLedger.CHANNEL_ALIPAY_QR.equals(channel)
        || PaymentLedger.CHANNEL_ALIPAY.equals(channel);
  }

  public static String manualRefundKey(Long originalId) {
    return "OFFCONF_" + originalId;
  }

  public static void validateFacts(Order order, List<PaymentLedger> rows) {
    Map<Long, PaymentLedger> originals = new HashMap<>();
    Set<String> channels =
        new HashSet<>(
            Arrays.asList(
                PaymentLedger.CHANNEL_BALANCE_PRINCIPAL,
                PaymentLedger.CHANNEL_GIFT,
                PaymentLedger.CHANNEL_WECHAT,
                PaymentLedger.CHANNEL_CASH,
                PaymentLedger.CHANNEL_WECHAT_QR,
                PaymentLedger.CHANNEL_ALIPAY_QR,
                PaymentLedger.CHANNEL_ALIPAY));
    for (PaymentLedger row : rows) {
      if (row == null
          || row.getId() == null
          || !Objects.equals(order.getShop_id(), row.getShop_id())
          || !Objects.equals(order.getOrder_no(), row.getOrder_no())
          || !Objects.equals(order.getId().longValue(), row.getOrder_id())
          || !PaymentLedger.STATUS_SUCCEEDED.equals(row.getStatus())
          || !PaymentLedger.SOURCE_NATIVE.equals(row.getSource())
          || !PaymentLedger.TRUST_HIGH.equals(row.getTrust_level())
          || row.getAmount_fen() == null
          || !channels.contains(row.getChannel())) throw review("资金事实身份、渠道或可信来源不完整");
      if (PaymentLedger.ENTRY_TYPE_PAYMENT.equals(row.getEntry_type())) {
        if (row.getAmount_fen() <= 0 || originals.put(row.getId(), row) != null)
          throw review("原支付金额或身份冲突");
      } else if (!(PaymentLedger.ENTRY_TYPE_REFUND.equals(row.getEntry_type())
              || PaymentLedger.ENTRY_TYPE_REVERSAL.equals(row.getEntry_type()))
          || row.getAmount_fen() >= 0) throw review("资金事实类型或符号不完整");
    }
    Map<Long, Long> returned = new HashMap<>();
    for (PaymentLedger row : rows)
      if (!PaymentLedger.ENTRY_TYPE_PAYMENT.equals(row.getEntry_type())) {
        PaymentLedger original = originals.get(row.getOriginal_ledger_id());
        if (original == null || !Objects.equals(original.getChannel(), row.getChannel()))
          throw review("退款没有同渠道原支付凭证");
        long total =
            Math.addExact(
                returned.getOrDefault(original.getId(), 0L), -row.getAmount_fen().longValue());
        if (total > original.getAmount_fen()) throw review("退款累计超过原支付");
        returned.put(original.getId(), total);
        if (manualChannel(row.getChannel())
            && (!PaymentLedger.ENTRY_TYPE_REFUND.equals(row.getEntry_type())
                || !manualRefundKey(original.getId()).equals(row.getRequest_id())))
          throw review("线下扫码历史冲正没有明确确认退款凭证");
      }
  }

  public static long manualRemaining(Order order, List<PaymentLedger> rows) {
    validateFacts(order, rows);
    long remaining = 0;
    for (PaymentLedger row : rows)
      if (manualChannel(row.getChannel()))
        remaining = Math.addExact(remaining, row.getAmount_fen());
    return remaining;
  }

  public static void terminalFacts(Order order, List<PaymentLedger> rows) {
    if (manualRemaining(order, rows) != 0) throw review("线下扫码实收尚无确认退款凭证");
  }

  public static void walletRemaining(
      Order order,
      List<PaymentLedger> rows,
      long principal,
      long gift,
      WalletRefundAuthority authority) {
    boolean original = false;
    for (PaymentLedger row : rows)
      if (payment(row, PaymentLedger.CHANNEL_BALANCE_PRINCIPAL)
          || payment(row, PaymentLedger.CHANNEL_GIFT)) original = true;
    if (!original && principal + gift == 0) return;
    if (authority == null) throw new IllegalStateException("钱包原支付权威服务未注入");
    int[] actual = authority.remaining(order);
    if (actual[0] != principal || actual[1] != gift)
      throw new ApiException(
          409, "WALLET_REFUND_PROVENANCE_REQUIRES_REVIEW", "钱包原支付剩余金额与订单/作废资金结论矛盾，须人工核实");
  }

  public static void onlineRemaining(
      Order order, List<PaymentLedger> rows, long expected, PaymentRefundLedger authority) {
    boolean original = false;
    long remaining = 0;
    for (PaymentLedger row : rows)
      if (payment(row, PaymentLedger.CHANNEL_WECHAT)) {
        original = true;
        if (authority == null) throw new IllegalStateException("微信原支付权威服务未注入");
        try {
          remaining =
              Math.addExact(
                  remaining,
                  authority.verifiedRemainingForUncheckout(
                      order.getShop_id(), order.getOrder_no(), row.getProvider_transaction_id()));
        } catch (IllegalStateException conflict) {
          throw review(conflict.getMessage());
        }
      }
    if (original && remaining != expected) throw review("微信原支付剩余金额与资金结论不一致");
  }

  public static Long cashOriginal(Order order, List<PaymentLedger> rows, long amount) {
    validateFacts(order, rows);
    Long found = null;
    for (PaymentLedger original : rows)
      if (payment(original, PaymentLedger.CHANNEL_CASH)) {
        long remaining = original.getAmount_fen();
        for (PaymentLedger row : rows)
          if (!PaymentLedger.ENTRY_TYPE_PAYMENT.equals(row.getEntry_type())
              && Objects.equals(original.getId(), row.getOriginal_ledger_id()))
            remaining += row.getAmount_fen();
        if (remaining <= 0) continue;
        if (found != null || remaining != amount) throw review("现金剩余款不能绑定唯一原支付，须人工核实");
        found = original.getId();
      }
    if (found == null) throw review("现金退款缺少原支付");
    return found;
  }

  public static void cashReturned(
      Order order, List<PaymentLedger> rows, DrawerSessionService drawer) {
    if (cashRemaining(order, rows, drawer) != 0) throw review("现金原实收尚未完整退回");
  }

  public static long cashRemaining(
      Order order, List<PaymentLedger> rows, DrawerSessionService drawer) {
    Map<Long, PaymentLedger> originals = new HashMap<>();
    for (PaymentLedger row : rows)
      if (payment(row, PaymentLedger.CHANNEL_CASH)) {
        if (row.getId() == null
            || row.getAmount_fen() == null
            || row.getAmount_fen() <= 0
            || !PaymentLedger.SOURCE_NATIVE.equals(row.getSource())
            || !PaymentLedger.TRUST_HIGH.equals(row.getTrust_level())) throw review("现金原支付凭证不完整");
        originals.put(row.getId(), row);
      }
    if (originals.isEmpty()) return 0;
    if (drawer == null) throw new IllegalStateException("现金原退款钱箱权威未注入");
    List<Long> refundIds = new ArrayList<>();
    for (PaymentLedger row : rows)
      if (PaymentLedger.CHANNEL_CASH.equals(row.getChannel())
          && PaymentLedger.STATUS_SUCCEEDED.equals(row.getStatus())
          && (PaymentLedger.ENTRY_TYPE_REFUND.equals(row.getEntry_type())
              || PaymentLedger.ENTRY_TYPE_REVERSAL.equals(row.getEntry_type()))) {
        if (row.getId() == null) throw review("现金退款流水身份缺失");
        refundIds.add(row.getId());
      }
    List<CashMovement> movements = drawer.listOrderRefundProof(order, refundIds);
    if (movements == null) throw new IllegalStateException("钱箱退款流水查询未返回结果");
    Map<Long, Long> returned = new HashMap<>();
    for (PaymentLedger row : rows)
      if (PaymentLedger.CHANNEL_CASH.equals(row.getChannel())
          && PaymentLedger.STATUS_SUCCEEDED.equals(row.getStatus())
          && (PaymentLedger.ENTRY_TYPE_REFUND.equals(row.getEntry_type())
              || PaymentLedger.ENTRY_TYPE_REVERSAL.equals(row.getEntry_type()))) {
        if (row.getId() == null
            || row.getAmount_fen() == null
            || row.getAmount_fen() >= 0
            || !originals.containsKey(row.getOriginal_ledger_id())) throw review("现金退款原支付关联不完整");
        int matches = 0;
        for (CashMovement movement : movements)
          if (movement.getId() != null
              && Objects.equals(row.getId(), movement.getPayment_ledger_id())
              && Objects.equals(order.getShop_id(), movement.getShop_id())
              && Objects.equals(order.getId().longValue(), movement.getOrder_id())
              && Objects.equals(order.getOrder_no(), movement.getOrder_no())
              && Objects.equals(row.getAmount_fen(), movement.getAmount_fen())
              && CashMovement.TYPE_CASH_REFUND.equals(movement.getMovement_type())) matches++;
        if (matches != 1) throw review("现金账本冲正没有唯一真实钱箱退款凭证");
        returned.put(
            row.getOriginal_ledger_id(),
            Math.addExact(
                returned.getOrDefault(row.getOriginal_ledger_id(), 0L),
                -row.getAmount_fen().longValue()));
      }
    long remaining = 0;
    for (PaymentLedger original : originals.values()) {
      long amount =
          original.getAmount_fen().longValue() - returned.getOrDefault(original.getId(), 0L);
      if (amount < 0) throw review("现金退款超过原支付");
      remaining = Math.addExact(remaining, amount);
    }
    return remaining;
  }
}
