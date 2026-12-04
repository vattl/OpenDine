package com.lanf.service.payment;

import com.lanf.entity.Order;
import com.lanf.entity.PaymentLedger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("BillVoidCalculator 资金守恒与剩余可退核心算法单测")
class BillVoidCalculatorTest {

    @Test
    @DisplayName("未支付订单作废：无需资金退回，可直接作废")
    void testUnpaidOrderVoid() {
        Order order = new Order();
        order.setId(101);
        order.setOrder_no("ORD-UNPAID-01");
        order.setShop_id(1);
        order.setTransac_status("unpay");

        BillVoidCalculator.VoidPlan plan = BillVoidCalculator.calculate(
                order,
                Collections.<PaymentLedger>emptyList(),
                null,
                null,
                1.0
        );

        assertTrue(plan.isCanVoid());
        assertTrue(plan.isDirectVoidWithoutRefund());
        assertEquals(0L, plan.getTotalOriginalPaidFen());
        assertEquals(0L, plan.getTotalAlreadyRefundedFen());
        assertEquals(0L, plan.getTotalRemainingRefundableFen());
    }

    @Test
    @DisplayName("单一渠道全额已支付：作废应全额退回原渠道")
    void testFullSingleChannelVoid() {
        Order order = new Order();
        order.setId(102);
        order.setOrder_no("ORD-FULL-01");
        order.setShop_id(1);
        order.setTransac_status("success");

        List<PaymentLedger> ledgers = Collections.singletonList(
                PaymentLedger.builder()
                        .id(1L)
                        .channel("wechat")
                        .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT)
                        .status(PaymentLedger.STATUS_SUCCEEDED)
                        .amount_fen(10000) // 100元
                        .build()
        );

        BillVoidCalculator.VoidPlan plan = BillVoidCalculator.calculate(
                order,
                ledgers,
                null,
                null,
                1.0
        );

        assertTrue(plan.isCanVoid());
        assertFalse(plan.isDirectVoidWithoutRefund());
        assertEquals(10000L, plan.getTotalOriginalPaidFen());
        assertEquals(0L, plan.getTotalAlreadyRefundedFen());
        assertEquals(0L, plan.getTotalAlreadyReversedFen());
        assertEquals(10000L, plan.getTotalRemainingRefundableFen());

        BillVoidCalculator.ChannelVoidPlan ch = plan.getChannelPlans().get("wechat");
        assertNotNull(ch);
        assertEquals(10000L, ch.getRemainingRefundableFen());
    }

    @Test
    @DisplayName("核心法则：已部分退款20元，作废再退80元，严禁全额冲销100元")
    void testPartialRefundThenVoid() {
        Order order = new Order();
        order.setId(103);
        order.setOrder_no("ORD-PARTIAL-01");
        order.setShop_id(1);
        order.setTransac_status("success");

        List<PaymentLedger> ledgers = Arrays.asList(
                PaymentLedger.builder()
                        .id(1L)
                        .channel("wechat")
                        .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT)
                        .status(PaymentLedger.STATUS_SUCCEEDED)
                        .amount_fen(10000) // 收款 100元
                        .build(),
                PaymentLedger.builder()
                        .id(2L)
                        .channel("wechat")
                        .entry_type(PaymentLedger.ENTRY_TYPE_REFUND)
                        .status(PaymentLedger.STATUS_SUCCEEDED)
                        .amount_fen(-2000) // 已部分退款 20元
                        .original_ledger_id(1L)
                        .build()
        );

        BillVoidCalculator.VoidPlan plan = BillVoidCalculator.calculate(
                order,
                ledgers,
                null,
                null,
                1.0
        );

        assertTrue(plan.isCanVoid());
        assertEquals(10000L, plan.getTotalOriginalPaidFen());
        assertEquals(2000L, plan.getTotalAlreadyRefundedFen());
        assertEquals(0L, plan.getTotalAlreadyReversedFen());
        // 关键断言：剩余可退为 80元，绝不是 100元！
        assertEquals(8000L, plan.getTotalRemainingRefundableFen());

        BillVoidCalculator.ChannelVoidPlan ch = plan.getChannelPlans().get("wechat");
        assertEquals(8000L, ch.getRemainingRefundableFen());
    }

    @Test
    @DisplayName("多渠道混合支付（微信50+现金50）部分退款后作废")
    void testMultipleChannelsWithPartialRefund() {
        Order order = new Order();
        order.setId(104);
        order.setOrder_no("ORD-MULTI-01");
        order.setShop_id(1);
        order.setTransac_status("success");

        List<PaymentLedger> ledgers = Arrays.asList(
                PaymentLedger.builder()
                        .id(1L)
                        .channel("wechat")
                        .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT)
                        .status(PaymentLedger.STATUS_SUCCEEDED)
                        .amount_fen(5000) // 微信收款 50元
                        .build(),
                PaymentLedger.builder()
                        .id(2L)
                        .channel("cash")
                        .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT)
                        .status(PaymentLedger.STATUS_SUCCEEDED)
                        .amount_fen(5000) // 现金收款 50元
                        .build(),
                PaymentLedger.builder()
                        .id(3L)
                        .channel("wechat")
                        .entry_type(PaymentLedger.ENTRY_TYPE_REFUND)
                        .status(PaymentLedger.STATUS_SUCCEEDED)
                        .amount_fen(-1000) // 微信退款 10元
                        .original_ledger_id(1L)
                        .build()
        );

        BillVoidCalculator.VoidPlan plan = BillVoidCalculator.calculate(
                order,
                ledgers,
                null,
                null,
                1.0
        );

        assertTrue(plan.isCanVoid());
        assertEquals(10000L, plan.getTotalOriginalPaidFen());
        assertEquals(1000L, plan.getTotalAlreadyRefundedFen());
        assertEquals(9000L, plan.getTotalRemainingRefundableFen());

        BillVoidCalculator.ChannelVoidPlan wx = plan.getChannelPlans().get("wechat");
        BillVoidCalculator.ChannelVoidPlan cash = plan.getChannelPlans().get("cash");
        assertNotNull(wx);
        assertNotNull(cash);
        assertEquals(4000L, wx.getRemainingRefundableFen());
        assertEquals(5000L, cash.getRemainingRefundableFen());
    }

    @Test
    @DisplayName("已全额退款订单作废：核对资金闭合后直接作废，不重复退款")
    void testFullyRefundedOrderVoid() {
        Order order = new Order();
        order.setId(105);
        order.setOrder_no("ORD-FULL-REFUND-01");
        order.setShop_id(1);
        order.setTransac_status("refund");

        List<PaymentLedger> ledgers = Arrays.asList(
                PaymentLedger.builder()
                        .id(1L)
                        .channel("wechat")
                        .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT)
                        .status(PaymentLedger.STATUS_SUCCEEDED)
                        .amount_fen(10000) // 100元
                        .build(),
                PaymentLedger.builder()
                        .id(2L)
                        .channel("wechat")
                        .entry_type(PaymentLedger.ENTRY_TYPE_REFUND)
                        .status(PaymentLedger.STATUS_SUCCEEDED)
                        .amount_fen(-10000) // 已全额退款 100元
                        .original_ledger_id(1L)
                        .build()
        );

        BillVoidCalculator.VoidPlan plan = BillVoidCalculator.calculate(
                order,
                ledgers,
                null,
                null,
                1.0
        );

        assertTrue(plan.isCanVoid());
        assertTrue(plan.isDirectVoidWithoutRefund());
        assertEquals(10000L, plan.getTotalOriginalPaidFen());
        assertEquals(10000L, plan.getTotalAlreadyRefundedFen());
        assertEquals(0L, plan.getTotalRemainingRefundableFen());
    }

    @Test
    @DisplayName("挂账应收已部分回款作废：已回款退款，未回款撤销应收与授信")
    void testReceivableWithPartialCollection() {
        Order order = new Order();
        order.setId(106);
        order.setOrder_no("ORD-REC-01");
        order.setShop_id(1);
        order.setTransac_status("success");

        BillVoidCalculator.VoidPlan plan = BillVoidCalculator.calculate(
                order,
                Collections.<PaymentLedger>emptyList(),
                10000L, // 原挂账 100元
                3000L,  // 已回款 30元
                1.0
        );

        assertTrue(plan.isCanVoid());
        assertNotNull(plan.getReceivablePlan());
        assertEquals(10000L, plan.getReceivablePlan().getChargedFen());
        assertEquals(3000L, plan.getReceivablePlan().getCollectedFen());
        assertEquals(7000L, plan.getReceivablePlan().getOutstandingFen());
        // 回款资金须退款
        assertEquals(3000L, plan.getReceivablePlan().getRefundFromCollectedFen());
        // 剩余未回款应收须撤销授信
        assertEquals(7000L, plan.getReceivablePlan().getRevokeOutstandingFen());
    }

    @Test
    @DisplayName("会员储值余额拆分退还：本金与赠送金按比例分流")
    void testBalanceChannelWithPrincipalAndGift() {
        Order order = new Order();
        order.setId(107);
        order.setOrder_no("ORD-BAL-01");
        order.setShop_id(1);
        order.setTransac_status("success");

        List<PaymentLedger> ledgers = Arrays.asList(
                PaymentLedger.builder()
                        .id(1L)
                        .channel("balance")
                        .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT)
                        .status(PaymentLedger.STATUS_SUCCEEDED)
                        .amount_fen(10000) // 余额付 100元
                        .build(),
                PaymentLedger.builder()
                        .id(2L)
                        .channel("balance")
                        .entry_type(PaymentLedger.ENTRY_TYPE_REFUND)
                        .status(PaymentLedger.STATUS_SUCCEEDED)
                        .amount_fen(-2000) // 曾退款 20元 (剩余80元)
                        .original_ledger_id(1L)
                        .build()
        );

        // 假设本金占 80%，赠送金占 20%
        BillVoidCalculator.VoidPlan plan = BillVoidCalculator.calculate(
                order,
                ledgers,
                null,
                null,
                0.8
        );

        assertTrue(plan.isCanVoid());
        assertEquals(8000L, plan.getTotalRemainingRefundableFen());

        BillVoidCalculator.ChannelVoidPlan bal = plan.getChannelPlans().get("balance");
        assertNotNull(bal);
        assertEquals(8000L, bal.getRemainingRefundableFen());
        assertEquals(6400L, bal.getPrincipalFen()); // 8000 * 0.8 = 6400分
        assertEquals(1600L, bal.getGiftFen());      // 8000 - 6400 = 1600分
    }

    @Test
    @DisplayName("支付处理中阻断作废：存在未知支付流水时禁止作废，须先查单")
    void testProcessingPaymentBlocksVoid() {
        Order order = new Order();
        order.setId(108);
        order.setOrder_no("ORD-PROC-01");
        order.setShop_id(1);
        order.setTransac_status("unpay");

        List<PaymentLedger> ledgers = Collections.singletonList(
                PaymentLedger.builder()
                        .id(1L)
                        .channel("wechat")
                        .ledger_no("PL-PENDING-001")
                        .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT)
                        .status(PaymentLedger.STATUS_PENDING) // 待确认/处理中
                        .amount_fen(5000)
                        .build()
        );

        BillVoidCalculator.VoidPlan plan = BillVoidCalculator.calculate(
                order,
                ledgers,
                null,
                null,
                1.0
        );

        assertFalse(plan.isCanVoid());
        assertTrue(plan.isHasProcessingPayment());
        assertFalse(plan.getBlockers().isEmpty());
        assertTrue(plan.getBlockers().get(0).contains("待确认或处理中的支付流水"));
    }
}
