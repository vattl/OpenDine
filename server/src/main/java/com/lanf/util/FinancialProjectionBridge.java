package com.lanf.util;

import com.lanf.service.MemberRechargeSummary;
import com.lanf.entity.Order;
import com.lanf.entity.PaymentLedger;
import com.lanf.receivable.model.ReceivableWindowSummary;
import com.lanf.receivable.service.ReceivableService;
import java.util.*;

/** Observed projections and traceable differences, never an accounting balancing entry. */
public final class FinancialProjectionBridge {
    private FinancialProjectionBridge() { }
    public static Map<String, Object> observe(Integer shopId, String businessDay, String merchantKey,
            Date[] window, List<Order> sales, List<PaymentLedger> ledgers,
            ReceivableWindowSummary ar, MemberRechargeSummary recharge) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "OBSERVED"); out.put("shop_id", shopId); out.put("business_day", businessDay);
        out.put("merchant_key", merchantKey); out.put("window_start", window[0]); out.put("window_end", window[1]);
        out.put("window_end_exclusive", true);
        out.put("source", "ELIGIBLE_ORDERS_SUCCEEDED_PAYMENT_LEDGER_SIGNED_RECEIVABLE_LEDGER");
        Set<String> orderNos = new HashSet<>();
        long netSales = 0L, creditSales = 0L;
        for (Order o : sales) {
            netSales += OrderNetRevenue.netRevenueFen(o);
            if (o.getOrder_no() != null) orderNos.add(o.getOrder_no());
            if (ReceivableService.PAYMENT_METHOD_RECEIVABLE.equals(o.getPayment_method())
                    || "RECEIVABLE".equalsIgnoreCase(o.getPayment_method())) creditSales += OrderNetRevenue.netRevenueFen(o);
        }
        long total = 0L, principal = 0L, gift = 0L, external = 0L, unknown = 0L, linkedNonGift = 0L, unlinked = 0L;
        List<Object> unlinkedIds = new ArrayList<>();
        for (PaymentLedger l : ledgers) {
            long amount = l.getAmount_fen() == null ? 0L : l.getAmount_fen().longValue();
            total += amount;
            boolean isGift = PaymentLedger.CHANNEL_GIFT.equalsIgnoreCase(l.getChannel());
            boolean isPrincipal = PaymentLedger.CHANNEL_BALANCE_PRINCIPAL.equalsIgnoreCase(l.getChannel());
            if (isGift) gift += amount;
            if (isPrincipal) principal += amount;
            boolean knownExternal = Arrays.asList(PaymentLedger.CHANNEL_CASH, PaymentLedger.CHANNEL_WECHAT,
                    PaymentLedger.CHANNEL_ALIPAY, PaymentLedger.CHANNEL_WECHAT_QR, PaymentLedger.CHANNEL_ALIPAY_QR)
                    .contains(l.getChannel() == null ? "" : l.getChannel().trim().toUpperCase(Locale.ROOT));
            if (knownExternal) external += amount;
            else if (!isGift && !isPrincipal) unknown += amount;
            if (l.getOrder_no() != null && orderNos.contains(l.getOrder_no())) {
                if (!isGift) linkedNonGift += amount;
            } else {
                unlinked += amount;
                Map<String, Object> ref = new LinkedHashMap<>(); ref.put("ledger_id", l.getId());
                ref.put("ledger_no", l.getLedger_no()); ref.put("order_no", l.getOrder_no());
                ref.put("amount_fen", amount); ref.put("is_test", Integer.valueOf(1).equals(l.getIs_test()));
                ref.put("reason", "NOT_IN_ELIGIBLE_SALES_WINDOW"); unlinkedIds.add(ref);
            }
        }
        out.put("eligible_net_sales_fen", netSales); out.put("eligible_receivable_sales_fen", creditSales);
        out.put("payment_ledger_net_fen", total); out.put("wallet_principal_tender_fen", principal);
        out.put("wallet_gift_tender_fen", gift); out.put("external_tender_net_fen", external); out.put("unclassified_tender_net_fen", unknown);
        out.put("linked_payment_excluding_gift_fen", linkedNonGift);
        out.put("unlinked_payment_net_fen", unlinked); out.put("unlinked_payment_facts", unlinkedIds);
        out.put("sales_vs_linked_settlement_difference_fen", netSales-creditSales-linkedNonGift);
        out.put("difference_meaning", "ELIGIBLE_NET_SALES_MINUS_ELIGIBLE_AR_SALES_MINUS_SAME_WINDOW_LINKED_NON_GIFT_TENDER; NOT_CASH_SHORTAGE_OR_ACCOUNTING_BALANCE");
        boolean ancillary = "ALL".equalsIgnoreCase(merchantKey) || "default".equalsIgnoreCase(merchantKey);
        out.put("ancillary_scope", ancillary ? "SHOP_MERCHANT_1_NOT_PAYMENT_MERCHANT_ATTRIBUTION" : "NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT");
        out.put("receivable_charged_fen", ar.getChargedFen()); out.put("receivable_collected_fen", ar.getCollectedFen());
        out.put("receivable_writeoff_fen", ar.getWriteoffFen()); out.put("receivable_reversed_fen", ar.getReversedFen());
        out.put("receivable_closing_fen", ar.getOutstandingFen());
        out.put("receivable_opening_reconstructed_fen", ar.getOutstandingFen()-ar.getChargedFen()+ar.getCollectedFen()+ar.getWriteoffFen()+ar.getReversedFen());
        out.put("recharge_principal_fen", recharge.getPrincipalFen()); out.put("recharge_gift_fen", recharge.getGiftFen());
        out.put("external_tender_plus_ar_collection_plus_recharge_principal_fen", external+ar.getCollectedFen()+recharge.getPrincipalFen());
        if (!ancillary) {
            for (String key : new ArrayList<>(out.keySet())) {
                if (key.startsWith("receivable_") || key.startsWith("recharge_")
                        || key.equals("external_tender_plus_ar_collection_plus_recharge_principal_fen")) out.put(key, null);
            }
        }
        return out;
    }
}
