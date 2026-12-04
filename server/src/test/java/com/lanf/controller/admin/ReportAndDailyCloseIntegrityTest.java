package com.lanf.controller.admin;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.lanf.dto.CategorySalesDTO;
import com.lanf.dto.DishSalesDTO;
import com.lanf.entity.*;
import com.lanf.mapper.PaymentLedgerMapper;
import com.lanf.receivable.model.ReceivableWindowSummary;
import com.lanf.receivable.service.ReceivableService;
import com.lanf.report.service.ReportOrderAggregate;
import com.lanf.service.*;
import com.lanf.service.impl.ReconciliationServiceImpl;
import com.lanf.util.AdminShopRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReportAndDailyCloseIntegrityTest {

    private AdminReportController controller;
    private IShopService shopService;
    private IDailyCloseService dailyCloseService;
    private ReportOrderAggregate reportOrderAggregate;
    private IOrderService orderService;
    private IOrderDetailService orderDetailService;
    private IMemberRechargeService memberRechargeService;
    private ReceivableService receivableService;
    private PaymentLedgerMapper paymentLedgerMapper;
    private ITableService tableService;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        controller = new AdminReportController();
        shopService = mock(IShopService.class);
        dailyCloseService = mock(IDailyCloseService.class);
        reportOrderAggregate = mock(ReportOrderAggregate.class);
        orderService = mock(IOrderService.class);
        orderDetailService = mock(IOrderDetailService.class);
        memberRechargeService = mock(IMemberRechargeService.class);
        receivableService = mock(ReceivableService.class);
        paymentLedgerMapper = mock(PaymentLedgerMapper.class);
        tableService = mock(ITableService.class);

        ReflectionTestUtils.setField(controller, "shopService", shopService);
        ReflectionTestUtils.setField(controller, "dailyCloseService", dailyCloseService);
        ReflectionTestUtils.setField(controller, "reportOrderAggregate", reportOrderAggregate);
        ReflectionTestUtils.setField(controller, "orderService", orderService);
        ReflectionTestUtils.setField(controller, "orderDetailService", orderDetailService);
        ReflectionTestUtils.setField(controller, "memberRechargeService", memberRechargeService);
        ReflectionTestUtils.setField(controller, "receivableService", receivableService);
        ReflectionTestUtils.setField(controller, "paymentLedgerMapper", paymentLedgerMapper);
        ReflectionTestUtils.setField(controller, "tableService", tableService);

        request = new MockHttpServletRequest();
        request.addHeader("X-Shop-Id", "1");
        request.setAttribute(com.lanf.interceptor.SysInterceptor.ATTR_RESOLVED_SHOP_ID, 1);
        ReflectionTestUtils.setField(controller, "httpServletRequest", request);

        Shop shop = new Shop();
        shop.setId(1);
        shop.setName("总店");
        shop.setSettle_time("04:00");
        when(shopService.getById(1)).thenReturn(shop);

        List<Table> tables = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            Table t = new Table();
            t.setId(i);
            t.setShop_id(1);
            t.setStatus(0);
            tables.add(t);
        }
        when(tableService.list(any(Wrapper.class))).thenReturn(tables);
    }

    @Test
    @SuppressWarnings("unchecked")
    void multiDayOverviewMaintainsAccountingIdentitiesAndRealDishMetrics() {
        // Multi-day 2026-10-01 ~ 2026-10-10 (10 days)
        // Order 1: sett=100, service=5, discount=10, refund=15, gift=20 => total=95, net=60, gross=85
        // Order 2: sett=200, service=0, discount=0, refund=0, gift=0 => total=200, net=200, gross=200
        // Combined: orders=2, total=295, net=260, discount=10, fee=5, refund=15 => gross=285
        when(reportOrderAggregate.rowForShop(eq(1), eq("2026-10-01~2026-10-10"), anyString(), anyString()))
                .thenReturn(Arrays.asList("2026-10-01~2026-10-10", "2", "295.00", "260.00", "10.00", "5.00", "15.00"));

        Order o1 = new Order();
        o1.setId(101);
        o1.setOrder_no("ORD-101");
        o1.setSett_amount(100.0);
        o1.setService_fee(5.0);
        o1.setDiscount_amount(10.0);
        o1.setRefund_amount(15.0);
        o1.setPay_amount_gift(20.0);
        o1.setPay_amount_balance(60.0);
        o1.setDineInOrTakeOut("堂食");
        o1.setTable_number("A01");
        o1.setNumber_of_diners("4");

        Order o2 = new Order();
        o2.setId(102);
        o2.setOrder_no("ORD-102");
        o2.setSett_amount(200.0);
        o2.setService_fee(0.0);
        o2.setDiscount_amount(0.0);
        o2.setRefund_amount(0.0);
        o2.setPay_amount_wechat(200.0);
        o2.setDineInOrTakeOut("堂食");
        o2.setTable_number("A01"); // same table on different day -> 2 table sessions!
        o2.setNumber_of_diners("6");

        when(orderService.list(any(Wrapper.class)))
                .thenReturn(Arrays.asList(o1, o2))
                .thenReturn(Collections.emptyList());

        // Real dish & category stats (cat1: 10 bottles @ 20 yuan; cat2: 1 pot @ 280 yuan)
        DishSalesDTO d1 = new DishSalesDTO();
        d1.setDish_name("冰可乐");
        d1.setTotal_quantity(10L);
        d1.setTotal_sales("20.00");
        DishSalesDTO d2 = new DishSalesDTO();
        d2.setDish_name("招牌火锅");
        d2.setTotal_quantity(1L);
        d2.setTotal_sales("280.00");
        when(orderService.statisticsDishSales(anyMap())).thenReturn(Arrays.asList(d1, d2));

        CategorySalesDTO c1 = new CategorySalesDTO();
        c1.setCid("C1");
        c1.setCategory_name("饮品");
        c1.setTotal_sales("20.00");
        c1.setTotal_quantity(10L);
        CategorySalesDTO c2 = new CategorySalesDTO();
        c2.setCid("C2");
        c2.setCategory_name("锅底");
        c2.setTotal_sales("280.00");
        c2.setTotal_quantity(1L);
        when(orderService.statisticsCategorySales(anyMap())).thenReturn(Arrays.asList(c1, c2));

        // Real OrderDetails: 2 refunded portions, 1 complimentary dish (0 price), NOT pay_amount_gift!
        OrderDetail odRefund = new OrderDetail();
        odRefund.setQuantity("2");
        odRefund.setRefunded_quantity(2);
        odRefund.setLine_status("normal");
        odRefund.setTotal_price(30.0);
        OrderDetail odFree = new OrderDetail();
        odFree.setQuantity("1");
        odFree.setLine_status("normal");
        odFree.setLine_type("normal");
        odFree.setTotal_price(0.0);
        when(orderDetailService.list(any(Wrapper.class))).thenReturn(Arrays.asList(odRefund, odFree));

        // Ledgers: WeChat 200.00, Balance Principal 60.00, Gift 20.00
        PaymentLedger lWx = PaymentLedger.builder().order_no("ORD-102").channel(PaymentLedger.CHANNEL_WECHAT)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).amount_fen(20000).status(PaymentLedger.STATUS_SUCCEEDED).build();
        PaymentLedger lBal = PaymentLedger.builder().order_no("ORD-101").channel(PaymentLedger.CHANNEL_BALANCE_PRINCIPAL)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).amount_fen(6000).status(PaymentLedger.STATUS_SUCCEEDED).build();
        PaymentLedger lGift = PaymentLedger.builder().order_no("ORD-101").channel(PaymentLedger.CHANNEL_GIFT)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).amount_fen(2000).status(PaymentLedger.STATUS_SUCCEEDED).build();
        when(paymentLedgerMapper.selectList(any(Wrapper.class))).thenReturn(Arrays.asList(lWx, lBal, lGift));

        // Member recharge paid by CASH (must go to Cash row, NOT WeChat!)
        MemberRecharge cashRecharge = new MemberRecharge();
        cashRecharge.setPayment_method(MemberRecharge.PAYMENT_METHOD_CASH);
        cashRecharge.setRecharge_amount(new BigDecimal("500.00"));
        cashRecharge.setGift_amount(new BigDecimal("50.00"));
        cashRecharge.setTotal_amount(new BigDecimal("550.00"));
        when(memberRechargeService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(cashRecharge));

        ReceivableWindowSummary ar = new ReceivableWindowSummary(0L, 10000L, 0L, 0L, 0L, 0L); // 100.00 repay
        when(receivableService.summarizeWindow(eq("1"), eq(1), any(Date.class), any(Date.class))).thenReturn(ar);

        R res = controller.businessOverview("2026-10-01", "2026-10-10", 1, true);
        Map<String, Object> overview = (Map<String, Object>) res.get("overview");

        // F-01: Exact identity grossTotal - discountTotal - refundAmount == revenue
        Map<String, Object> rev = (Map<String, Object>) overview.get("revenue");
        BigDecimal gross = (BigDecimal) rev.get("grossTotal");
        BigDecimal disc = (BigDecimal) rev.get("discountTotal");
        BigDecimal refund = (BigDecimal) rev.get("refundAmount");
        BigDecimal net = (BigDecimal) rev.get("revenue");
        assertEquals(0, gross.subtract(disc).subtract(refund).compareTo(net));

        // F-05 & F-06: Real category quantities (10 and 1, NOT ratio-estimated!), real refundQty=2, giftQty=1, giftAmount=0.0, otherRevenueDiff=5.0
        Map<String, Object> dishSales = (Map<String, Object>) overview.get("dishSales");
        assertEquals(2L, dishSales.get("refundQuantity"));
        assertEquals(1L, dishSales.get("giftQuantity"));
        assertEquals(0.0, ((Number) dishSales.get("giftAmount")).doubleValue(), 0.001);
        assertEquals(5.0, ((Number) dishSales.get("otherRevenueDiff")).doubleValue(), 0.001);
        List<Map<String, Object>> majorCats = (List<Map<String, Object>>) dishSales.get("majorCategories");
        assertEquals(10L, majorCats.get(0).get("quantity"));
        assertEquals(1L, majorCats.get(1).get("quantity"));

        // F-02: Sum of channelGroups.totalAmount == totalCollections; cash recharge goes to 现金支付; repay has own row
        Map<String, Object> rec = (Map<String, Object>) overview.get("reconciliation");
        BigDecimal totalCollections = (BigDecimal) rec.get("totalCollections");
        // 200 (wx) + 60 (bal) + 20 (gift) + 500 (cash recharge) + 100 (ar repay) = 880.00
        assertEquals(0, new BigDecimal("880.00").compareTo(totalCollections));
        List<Map<String, Object>> groups = (List<Map<String, Object>>) rec.get("channelGroups");
        BigDecimal groupSum = BigDecimal.ZERO;
        BigDecimal cashRechargeRecorded = BigDecimal.ZERO;
        for (Map<String, Object> g : groups) {
            BigDecimal gTotal = (BigDecimal) g.get("totalAmount");
            groupSum = groupSum.add(gTotal);
            if ("现金支付".equals(g.get("name"))) {
                cashRechargeRecorded = (BigDecimal) g.get("rechargeAmount");
            }
            List<Map<String, Object>> subs = (List<Map<String, Object>>) g.get("subChannels");
            if (!subs.isEmpty()) {
                BigDecimal subSum = BigDecimal.ZERO;
                for (Map<String, Object> s : subs) {
                    subSum = subSum.add((BigDecimal) s.get("amount"));
                }
                assertEquals(0, gTotal.compareTo(subSum), "Parent totalAmount must equal sum of subChannels");
            }
        }
        assertEquals(0, totalCollections.compareTo(groupSum), "Sum of channelGroups must equal totalCollections");
        assertEquals(0, new BigDecimal("500.00").compareTo(cashRechargeRecorded));

        // F-10: Multi-day turnover divides by totalTables * spanDays (2 / (10 * 10) = 0.02), avgTable = 260 / 2 = 130.00
        Map<String, Object> kpis = (Map<String, Object>) overview.get("operationalKpis");
        assertEquals(0, new BigDecimal("130.00").compareTo((BigDecimal) kpis.get("avgTableAmount")));
        assertEquals(0, new BigDecimal("0.02").compareTo((BigDecimal) kpis.get("tableTurnoverRate")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void singleDayReconciliationExcludesReceivableAndIncludesRechargeAndRepay() {
        Map<String, Object> close = new LinkedHashMap<>();
        close.put("is_closed", true);
        close.put("snapshot_no", "DSN-20261001");
        Map<String, Object> salesSummary = new LinkedHashMap<>();
        salesSummary.put("gross_sales_fen", 30000L);
        salesSummary.put("discount_amount_fen", 0L);
        salesSummary.put("refund_amount_fen", 0L);
        salesSummary.put("net_sales_fen", 30000L);
        salesSummary.put("order_count", 3);
        close.put("sales_summary", salesSummary);
        Map<String, Object> bridge = new LinkedHashMap<>();
        bridge.put("wallet_principal_tender_fen", 5000L);
        bridge.put("wallet_gift_tender_fen", 1000L);
        bridge.put("eligible_receivable_sales_fen", 10000L);
        close.put("financial_bridge", bridge);
        Map<String, Object> rech = new LinkedHashMap<>();
        rech.put("principal_fen", 20000L);
        rech.put("gift_fen", 2000L);
        close.put("member_recharge_summary", rech);
        Map<String, Object> arSum = new LinkedHashMap<>();
        arSum.put("collected_fen", 4000L);
        close.put("receivable_summary", arSum);
        // Ledgers: wx 14000 + bal 5000 + gift 1000 = 20000; + recharge 20000 + repay 4000 = 44000
        close.put("total_collections_fen", 44000L);

        List<Map<String, Object>> channels = new ArrayList<>();
        channels.add(channelRow("wechat", "微信支付", 14000L, 1));
        channels.add(channelRow("balance", "余额支付", 5000L, 1));
        channels.add(channelRow("gift", "赠送金支付", 1000L, 1));
        channels.add(channelRow("receivable", "企业挂账", 10000L, 1)); // MUST be excluded from collections!
        close.put("channels", channels);

        when(dailyCloseService.generateZReport(1, "2026-10-01")).thenReturn(close);
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());
        when(memberRechargeService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());

        // includeStoredBalance = true -> totalCollections = 440.00
        R resInc = controller.businessOverview("2026-10-01", "2026-10-01", 1, true);
        Map<String, Object> recInc = (Map<String, Object>) ((Map<String, Object>) resInc.get("overview")).get("reconciliation");
        BigDecimal totalInc = (BigDecimal) recInc.get("totalCollections");
        assertEquals(0, new BigDecimal("440.00").compareTo(totalInc));
        BigDecimal sumInc = ((List<Map<String, Object>>) recInc.get("channelGroups")).stream()
                .map(m -> (BigDecimal) m.get("totalAmount"))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, totalInc.compareTo(sumInc), "Single-day channelGroups sum must equal totalCollections (includeStoredBalance=true)");

        // includeStoredBalance = false -> excludes balance (50) AND gift (10) => totalCollections = 380.00
        R resExc = controller.businessOverview("2026-10-01", "2026-10-01", 1, false);
        Map<String, Object> recExc = (Map<String, Object>) ((Map<String, Object>) resExc.get("overview")).get("reconciliation");
        BigDecimal totalExc = (BigDecimal) recExc.get("totalCollections");
        assertEquals(0, new BigDecimal("380.00").compareTo(totalExc));
        BigDecimal sumExc = ((List<Map<String, Object>>) recExc.get("channelGroups")).stream()
                .map(m -> (BigDecimal) m.get("totalAmount"))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, totalExc.compareTo(sumExc), "Single-day channelGroups sum must equal totalCollections (includeStoredBalance=false)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void reconciliationLayer1FiltersTestOrdersAndBalancesGiftWalletSymmetrically() {
        ReconciliationServiceImpl svc = new ReconciliationServiceImpl();
        com.lanf.mapper.ChannelStatementBatchMapper batchMapper = mock(com.lanf.mapper.ChannelStatementBatchMapper.class);
        com.lanf.mapper.ReconciliationCaseMapper caseMapper = mock(com.lanf.mapper.ReconciliationCaseMapper.class);
        PaymentLedgerMapper ledgerMapper = mock(PaymentLedgerMapper.class);
        IOrderService ordSvc = mock(IOrderService.class);
        IShopService shpSvc = mock(IShopService.class);

        ReflectionTestUtils.setField(svc, "batchMapper", batchMapper);
        ReflectionTestUtils.setField(svc, "caseMapper", caseMapper);
        ReflectionTestUtils.setField(svc, "ledgerMapper", ledgerMapper);
        ReflectionTestUtils.setField(svc, "orderService", ordSvc);
        ReflectionTestUtils.setField(svc, "shopService", shpSvc);

        Shop shop = new Shop();
        shop.setId(1);
        shop.setSettle_time("04:00");
        when(shpSvc.getById(1)).thenReturn(shop);
        when(batchMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(caseMapper.selectList(any())).thenReturn(Collections.emptyList());

        // Order paid with 60 balance principal + 20 gift bonus
        Order o = new Order();
        o.setId(1);
        o.setSett_amount(80.0);
        o.setPay_amount_balance(60.0);
        o.setPay_amount_gift(20.0);
        when(ordSvc.list(any(Wrapper.class))).thenReturn(Collections.singletonList(o));

        PaymentLedger lBal = PaymentLedger.builder().channel(PaymentLedger.CHANNEL_BALANCE_PRINCIPAL)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).amount_fen(6000).status(PaymentLedger.STATUS_SUCCEEDED).build();
        PaymentLedger lGift = PaymentLedger.builder().channel(PaymentLedger.CHANNEL_GIFT)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).amount_fen(2000).status(PaymentLedger.STATUS_SUCCEEDED).build();
        when(ledgerMapper.selectList(any())).thenReturn(Arrays.asList(lBal, lGift));

        Map<String, Object> ov = svc.getReconciliationOverview(1, "2026-10-03");
        Map<String, Object> layer1 = (Map<String, Object>) ov.get("layer1");
        assertEquals(0L, layer1.get("difference_fen"));
        assertEquals(true, layer1.get("balanced"));

        ArgumentCaptor<Wrapper<Order>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(ordSvc).list(captor.capture());
        String sql = captor.getValue().getCustomSqlSegment();
        assertTrue(sql.contains("is_test"));
        assertTrue(sql.contains("order_receiving"));
    }

    private static Map<String, Object> channelRow(String code, String label, long netFen, int count) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("label", label);
        m.put("net_amount_fen", netFen);
        m.put("success_count", count);
        return m;
    }
}
