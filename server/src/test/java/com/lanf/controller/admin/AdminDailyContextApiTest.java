package com.lanf.controller.admin;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.*;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.mapper.*;
import com.lanf.payment.service.OrderLedgerConsistencyService;
import com.lanf.receivable.model.ReceivableWindowSummary;
import com.lanf.receivable.service.ReceivableService;
import com.lanf.security.JwtTokenService;
import com.lanf.service.*;
import com.lanf.service.impl.DailyCloseServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AdminDailyContextApiTest {

    private DailyCloseServiceImpl service;
    private DailyCloseSnapshotMapper snapshotMapper;
    private DailyAdjustmentMapper adjustmentMapper;
    private IDailyStatService dailyStatService;
    private IOrderService orderService;
    private IPaymentService paymentService;
    private IShopService shopService;
    private DrawerSessionMapper drawerSessionMapper;
    private CashMovementMapper cashMovementMapper;
    private PaymentLedgerMapper paymentLedgerMapper;
    private IAdminService adminService;
    private JwtTokenService jwtTokenService;
    private IMemberRechargeService memberRechargeService;
    private ReceivableService receivableService;
    private OrderLedgerConsistencyService consistencyService;

    private Shop shop;

    @BeforeEach
    void setUp() {
        service = new DailyCloseServiceImpl();
        snapshotMapper = mock(DailyCloseSnapshotMapper.class);
        adjustmentMapper = mock(DailyAdjustmentMapper.class);
        dailyStatService = mock(IDailyStatService.class);
        orderService = mock(IOrderService.class);
        paymentService = mock(IPaymentService.class);
        shopService = mock(IShopService.class);
        drawerSessionMapper = mock(DrawerSessionMapper.class);
        cashMovementMapper = mock(CashMovementMapper.class);
        paymentLedgerMapper = mock(PaymentLedgerMapper.class);
        adminService = mock(IAdminService.class);
        jwtTokenService = new JwtTokenService("0123456789abcdef0123456789abcdef", "");
        memberRechargeService = mock(IMemberRechargeService.class);
        receivableService = mock(ReceivableService.class);
        consistencyService = mock(OrderLedgerConsistencyService.class);

        ReflectionTestUtils.setField(service, "snapshotMapper", snapshotMapper);
        ReflectionTestUtils.setField(service, "adjustmentMapper", adjustmentMapper);
        ReflectionTestUtils.setField(service, "dailyStatService", dailyStatService);
        ReflectionTestUtils.setField(service, "orderService", orderService);
        ReflectionTestUtils.setField(service, "paymentService", paymentService);
        ReflectionTestUtils.setField(service, "shopService", shopService);
        ReflectionTestUtils.setField(service, "drawerSessionMapper", drawerSessionMapper);
        ReflectionTestUtils.setField(service, "cashMovementMapper", cashMovementMapper);
        ReflectionTestUtils.setField(service, "paymentLedgerMapper", paymentLedgerMapper);
        ReflectionTestUtils.setField(service, "adminService", adminService);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "jwtTokenService", jwtTokenService);
        ReflectionTestUtils.setField(service, "memberRechargeService", memberRechargeService);
        ReflectionTestUtils.setField(service, "receivableService", receivableService);
        ReflectionTestUtils.setField(service, "orderLedgerConsistencyService", consistencyService);

        when(memberRechargeService.summarizeSuccessfulByWindow(any(), any(), any()))
                .thenReturn(MemberRechargeSummary.empty());
        when(receivableService.summarizeWindow(any(), any(), any(), any()))
                .thenReturn(ReceivableWindowSummary.empty());
        when(consistencyService.audit(any())).thenReturn(Collections.emptyList());

        shop = new Shop();
        shop.setId(1);
        shop.setName("总店");
        shop.setSettle_time("04:00");
        when(shopService.getById(1)).thenReturn(shop);
        when(shopService.getOne(any(), anyBoolean())).thenReturn(shop);
    }

    @Test
    void getDailyContext_unclosed_returnsUnifiedPayloadWithSummaryAndChannels() {
        when(snapshotMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(drawerSessionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(orderService.count(any())).thenReturn(0);
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());
        when(paymentLedgerMapper.selectCount(any())).thenReturn(0);
        when(paymentLedgerMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(paymentService.list(any())).thenReturn(Collections.emptyList());

        Map<String, Object> ctx = service.getDailyContext(1, 10, "2026-10-24", 30);

        assertNotNull(ctx);
        assertEquals("2026-10-24", ctx.get("stat_date"));
        assertEquals(false, ctx.get("is_already_settled"));
        assertEquals(false, ctx.get("settled"));
        assertEquals(true, ctx.get("can_settle"));

        // summary
        assertTrue(ctx.containsKey("summary"));
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) ctx.get("summary");
        assertEquals(0.0, summary.get("total_amount"));
        assertEquals(false, summary.get("settled"));

        // channels
        assertTrue(ctx.containsKey("channels"));
        assertTrue(ctx.containsKey("channel_details"));
        assertTrue(ctx.containsKey("income"));
        assertTrue(ctx.containsKey("deduction"));
        assertTrue(ctx.containsKey("blockers"));
        assertTrue(ctx.containsKey("warnings"));
        assertNotNull(ctx.get("precheck_token"));
    }

    @Test
    void getDailyContext_closed_returnsArchivedSnapshotAndChannels() {
        DailyCloseSnapshot snapshot = new DailyCloseSnapshot();
        snapshot.setId(100L);
        snapshot.setSnapshot_no("DSN20261024001");
        snapshot.setShop_id(1);
        snapshot.setBusiness_day("2026-10-24");
        snapshot.setState(DailyCloseSnapshot.STATE_CLOSED);
        snapshot.setNet_sales_fen(128000L);
        snapshot.setTotal_sales_fen(130000L);
        snapshot.setDiscount_amount_fen(2000L);
        snapshot.setRefund_amount_fen(0L);
        snapshot.setOrder_count(25);
        snapshot.setDrawer_session_count(2);
        snapshot.setTotal_cash_variance_fen(0);
        snapshot.setTotal_collections_fen(128000L);
        snapshot.setClosed_at(new Date());
        snapshot.setChannel_breakdown_json("[{\"channel\":\"wechat\",\"name\":\"微信支付\",\"net_amount_fen\":100000,\"success_count\":20},{\"channel\":\"cash\",\"name\":\"现金\",\"net_amount_fen\":28000,\"success_count\":5}]");

        when(snapshotMapper.selectOne(any())).thenReturn(snapshot);
        when(snapshotMapper.selectList(any())).thenReturn(Collections.singletonList(snapshot));
        when(drawerSessionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(orderService.count(any())).thenReturn(0);
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());
        when(paymentLedgerMapper.selectCount(any())).thenReturn(0);
        when(paymentLedgerMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(paymentService.list(any())).thenReturn(Collections.emptyList());

        Map<String, Object> ctx = service.getDailyContext(1, 10, "2026-10-24", 30);

        assertNotNull(ctx);
        assertEquals(true, ctx.get("is_already_settled"));
        assertEquals(true, ctx.get("settled"));
        assertEquals("DSN20261024001", ctx.get("existing_snapshot_no"));

        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) ctx.get("summary");
        assertEquals(1280.0, summary.get("total_amount"));
        assertEquals(1300.0, summary.get("gross_sales"));
        assertEquals(20.0, summary.get("discount_amount"));
        assertEquals(true, summary.get("settled"));

        @SuppressWarnings("unchecked")
        Map<String, Double> channels = (Map<String, Double>) ctx.get("channels");
        assertEquals(1000.0, channels.get("微信支付"));
        assertEquals(280.0, channels.get("现金"));
        assertEquals(true, ctx.get("can_reopen"));
    }

    @Test
    void adminDailyController_acceptsBothStatDateAndDateAliases() {
        AdminDailyController controller = new AdminDailyController();
        ReflectionTestUtils.setField(controller, "dailyCloseService", service);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 1);
        request.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 1);
        ReflectionTestUtils.setField(controller, "request", request);

        when(snapshotMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(drawerSessionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(orderService.count(any())).thenReturn(0);
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());
        when(paymentLedgerMapper.selectCount(any())).thenReturn(0);
        when(paymentLedgerMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(paymentService.list(any())).thenReturn(Collections.emptyList());

        // 1. With stat_date
        R r1 = controller.getDailyContext("2026-10-24", null, 30);
        assertEquals(0, r1.get("code"));
        assertEquals("2026-10-24", r1.get("stat_date"));

        // 2. With date
        R r2 = controller.getDailyContext(null, "2026-10-24", 30);
        assertEquals(0, r2.get("code"));
        assertEquals("2026-10-24", r2.get("stat_date"));
    }

    @Test
    void getDailyContext_closed_withStructuredChannelJson_serializesSuccessfully() throws Exception {
        DailyCloseSnapshot snapshot = new DailyCloseSnapshot();
        snapshot.setId(100L);
        snapshot.setSnapshot_no("DSN20261010001");
        snapshot.setShop_id(1);
        snapshot.setBusiness_day("2026-10-10");
        snapshot.setState(DailyCloseSnapshot.STATE_CLOSED);
        snapshot.setNet_sales_fen(128000L);
        snapshot.setTotal_sales_fen(130000L);
        snapshot.setClosed_at(new Date());
        // Real production structure saved by settle(): code, label, success_count, net_amount_fen
        snapshot.setChannel_breakdown_json("[{\"code\":\"wechat\",\"label\":\"微信支付\",\"net_amount_fen\":100000,\"success_count\":20},{\"code\":\"cash\",\"label\":\"现金\",\"net_amount_fen\":28000,\"success_count\":5}]");

        when(snapshotMapper.selectOne(any())).thenReturn(snapshot);
        when(snapshotMapper.selectList(any())).thenReturn(Collections.singletonList(snapshot));
        when(drawerSessionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(orderService.count(any())).thenReturn(0);
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());
        when(paymentLedgerMapper.selectCount(any())).thenReturn(0);
        when(paymentLedgerMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(paymentService.list(any())).thenReturn(Collections.emptyList());

        Map<String, Object> ctx = service.getDailyContext(1, 10, "2026-10-10", 30);
        // Verify JSON serialization doesn't throw Null key exception
        String json = new ObjectMapper().writeValueAsString(ctx);
        assertNotNull(json);
    }

    @Test
    void getDailyContext_unclosed_withLedgerChannels_serializesSuccessfully() throws Exception {
        when(snapshotMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(drawerSessionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(orderService.count(any())).thenReturn(0);
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());
        when(paymentLedgerMapper.selectCount(any())).thenReturn(0);

        PaymentLedger ledger = new PaymentLedger();
        ledger.setId(1L);
        ledger.setShop_id(1);
        ledger.setChannel("wechat");
        ledger.setAmount_fen(8800);
        ledger.setStatus(PaymentLedger.STATUS_SUCCEEDED);
        ledger.setEntry_type(PaymentLedger.ENTRY_TYPE_PAYMENT);
        when(paymentLedgerMapper.selectList(any())).thenReturn(Collections.singletonList(ledger));
        when(paymentService.list(any())).thenReturn(Collections.emptyList());

        Map<String, Object> ctx = service.getDailyContext(1, 10, "2026-10-24", 30);
        String json = new ObjectMapper().writeValueAsString(ctx);
        assertNotNull(json);

        @SuppressWarnings("unchecked")
        Map<String, Double> channels = (Map<String, Double>) ctx.get("channels");
        assertTrue(channels.containsKey("微信支付"));
        assertEquals(88.0, channels.get("微信支付"));
        assertFalse(channels.containsKey(null));
    }

    @Test
    @SuppressWarnings("unchecked")
    void getDailyContext_unclosed_includesCreditSaleInChannelsAndChannelDetails() {
        when(snapshotMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(drawerSessionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(paymentLedgerMapper.selectCount(any())).thenReturn(0);
        when(paymentLedgerMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(paymentService.list(any())).thenReturn(Collections.emptyList());

        Order creditOrder = new Order();
        creditOrder.setOrder_no("ORD-CREDIT-001");
        creditOrder.setTransac_status("success");
        creditOrder.setPayment_method("挂账");
        creditOrder.setSett_amount(88.0d);
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(creditOrder));
        when(orderService.count(any())).thenReturn(1);

        Map<String, Object> ctx = service.getDailyContext(1, 10, "2026-10-24", 30);

        assertNotNull(ctx);
        Map<String, Double> channels = (Map<String, Double>) ctx.get("channels");
        assertNotNull(channels);
        assertEquals(88.0, channels.get("挂账"));

        List<Map<String, Object>> details = (List<Map<String, Object>>) ctx.get("channel_details");
        assertNotNull(details);
        boolean foundReceivable = details.stream().anyMatch(d -> "receivable".equals(d.get("channel")) && "挂账".equals(d.get("name")));
        assertTrue(foundReceivable);
    }

    @Test
    @SuppressWarnings("unchecked")
    void getDailyContext_closed_backfillsReceivableChannelIfHistoricalSnapshotMissingChannel() {
        DailyCloseSnapshot snapshot = new DailyCloseSnapshot();
        snapshot.setId(101L);
        snapshot.setSnapshot_no("DSN20261024002");
        snapshot.setShop_id(1);
        snapshot.setBusiness_day("2026-10-24");
        snapshot.setState(DailyCloseSnapshot.STATE_CLOSED);
        snapshot.setNet_sales_fen(150000L);
        snapshot.setTotal_sales_fen(150000L);
        snapshot.setReceivable_charged_fen(5000L);
        snapshot.setOrder_count(10);
        snapshot.setDrawer_session_count(1);
        snapshot.setTotal_cash_variance_fen(0);
        snapshot.setTotal_collections_fen(100000L);
        snapshot.setClosed_at(new Date());
        snapshot.setChannel_breakdown_json("[{\"channel\":\"wechat\",\"name\":\"微信支付\",\"net_amount_fen\":100000,\"success_count\":8}]");

        when(snapshotMapper.selectOne(any())).thenReturn(snapshot);
        when(snapshotMapper.selectList(any())).thenReturn(Collections.singletonList(snapshot));
        when(drawerSessionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(orderService.count(any())).thenReturn(0);
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());
        when(paymentLedgerMapper.selectCount(any())).thenReturn(0);
        when(paymentLedgerMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(paymentService.list(any())).thenReturn(Collections.emptyList());

        Map<String, Object> ctx = service.getDailyContext(1, 10, "2026-10-24", 30);

        assertNotNull(ctx);
        Map<String, Double> channels = (Map<String, Double>) ctx.get("channels");
        assertNotNull(channels);
        assertEquals(50.0, channels.get("挂账"));

        List<Map<String, Object>> details = (List<Map<String, Object>>) ctx.get("channel_details");
        assertNotNull(details);
        boolean foundReceivable = details.stream().anyMatch(d -> "receivable".equals(d.get("channel")) && "挂账".equals(d.get("name")));
        assertTrue(foundReceivable);
    }

    @Test
    @SuppressWarnings("unchecked")
    void getDailyContext_offlineWechatQr_doesNotLeakIntoOnlineWechatPay() {
        when(snapshotMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(snapshotMapper.selectOne(any())).thenReturn(null);
        when(drawerSessionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(orderService.count(any())).thenReturn(1);

        Order order = new Order();
        order.setId(1);
        order.setShop_id(1);
        order.setOrder_no("ORD-QR-15");
        order.setPayment_method("微信收款码");
        order.setSett_amount(15.0);
        order.setPay_amount_wechat(15.0);
        order.setTransac_status("success");
        order.setMerchantId("1");
        order.setOrder_time(new Date());
        order.setPay_time(new Date());
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(order));

        PaymentLedger qrLedger = PaymentLedger.builder()
                .id(1L)
                .shop_id(1)
                .order_no("ORD-QR-15")
                .channel(PaymentLedger.CHANNEL_WECHAT_QR)
                .merchant_key("default")
                .amount_fen(1500)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT)
                .status(PaymentLedger.STATUS_SUCCEEDED)
                .occurred_at(new Date())
                .build();

        when(paymentLedgerMapper.selectList(any())).thenReturn(Collections.singletonList(qrLedger));
        when(paymentLedgerMapper.selectCount(any())).thenReturn(1);
        when(paymentService.list(any())).thenReturn(Collections.emptyList());

        Map<String, Object> ctx = service.getDailyContext(1, 10, "2026-10-24", 30, "default");

        assertNotNull(ctx);
        Map<String, Double> channels = (Map<String, Double>) ctx.get("channels");
        assertNotNull(channels);
        assertEquals(15.0, channels.get("微信收款码"), "微信收款码应为 15 元");
        assertNull(channels.get("微信支付"), "微信支付不应出现 15 元（应为空或 0 元）");
    }

    @Test
    @SuppressWarnings("unchecked")
    void getDailyContext_default_isAllMerchants_restoresNormalUnsegmentedChannels() {
        when(snapshotMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(snapshotMapper.selectOne(any())).thenReturn(null);
        when(drawerSessionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(orderService.count(any())).thenReturn(0);
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());

        PaymentLedger cashLedger = PaymentLedger.builder()
                .id(1L).shop_id(1).order_no("ORD-CASH").channel(PaymentLedger.CHANNEL_CASH).amount_fen(3000)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).status(PaymentLedger.STATUS_SUCCEEDED).occurred_at(new Date()).build();
        PaymentLedger wxLedger = PaymentLedger.builder()
                .id(2L).shop_id(1).order_no("ORD-WX").channel(PaymentLedger.CHANNEL_WECHAT).merchant_key("default").amount_fen(5000)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).status(PaymentLedger.STATUS_SUCCEEDED).occurred_at(new Date()).build();

        when(paymentLedgerMapper.selectList(any())).thenReturn(Arrays.asList(cashLedger, wxLedger));
        when(paymentLedgerMapper.selectCount(any())).thenReturn(2);
        when(paymentService.list(any())).thenReturn(Collections.emptyList());

        // Default call without merchantKey
        Map<String, Object> ctx = service.getDailyContext(1, 10, "2026-10-24", 30);

        assertNotNull(ctx);
        assertEquals("ALL", ctx.get("current_merchant_key"), "默认应为 ALL（全部商户恢复正常）");
        Map<String, Double> channels = (Map<String, Double>) ctx.get("channels");
        assertNotNull(channels);
        assertEquals(30.0, channels.get("现金"));
        assertEquals(50.0, channels.get("微信支付"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void getDailyContext_smallAmountMerchant_isolatesChannelAndDoesNotPullDefaultData() {
        when(snapshotMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(snapshotMapper.selectOne(any())).thenReturn(null);
        when(drawerSessionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(orderService.count(any())).thenReturn(0);
        Order smallOrder = new Order();
        smallOrder.setId(1);
        smallOrder.setShop_id(1);
        smallOrder.setOrder_no("ORD-WX-SM");
        smallOrder.setMerchant_key("small_amount");
        smallOrder.setTransac_status("success");
        smallOrder.setSett_amount(20.0);
        smallOrder.setPayment_method("微信支付");
        when(orderService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(smallOrder));

        PaymentLedger cashLedger = PaymentLedger.builder()
                .id(1L).shop_id(1).order_no("ORD-CASH").channel(PaymentLedger.CHANNEL_CASH).amount_fen(3000)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).status(PaymentLedger.STATUS_SUCCEEDED).occurred_at(new Date()).build();
        PaymentLedger defaultWxLedger = PaymentLedger.builder()
                .id(2L).shop_id(1).order_no("ORD-WX-DEF").channel(PaymentLedger.CHANNEL_WECHAT).merchant_key("default").amount_fen(5000)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).status(PaymentLedger.STATUS_SUCCEEDED).occurred_at(new Date()).build();
        PaymentLedger smallWxLedger = PaymentLedger.builder()
                .id(3L).shop_id(1).order_no("ORD-WX-SM").channel(PaymentLedger.CHANNEL_WECHAT).merchant_key("small_amount").amount_fen(2000)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).status(PaymentLedger.STATUS_SUCCEEDED).occurred_at(new Date()).build();

        when(paymentLedgerMapper.selectList(any())).thenReturn(Arrays.asList(cashLedger, defaultWxLedger, smallWxLedger));
        when(paymentLedgerMapper.selectCount(any())).thenReturn(3);
        when(paymentService.list(any())).thenReturn(Collections.emptyList());

        Map<String, Object> ctx = service.getDailyContext(1, 10, "2026-10-24", 30, "small_amount");

        assertNotNull(ctx);
        assertEquals("small_amount", ctx.get("current_merchant_key"));
        Map<String, Double> channels = (Map<String, Double>) ctx.get("channels");
        assertNotNull(channels);
        assertEquals(20.0, channels.get("微信支付"), "小额商户仅统计属于自己的微信支付");
        assertFalse(channels.containsKey("现金"), "小额商户绝不拉取主商户的现金数据");

        Map<String, Object> summary = (Map<String, Object>) ctx.get("summary");
        assertEquals(20.0, summary.get("net_sales"));
        assertEquals(1, summary.get("order_count"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void getDailyContext_allMerchants_aggregatesMultiMerchantOrdersAndChannels() {
        when(snapshotMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(snapshotMapper.selectOne(any())).thenReturn(null);
        when(drawerSessionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(orderService.count(any())).thenReturn(0);

        Order o1 = new Order();
        o1.setId(1); o1.setShop_id(1); o1.setOrder_no("ORD-WX-DEF"); o1.setMerchantId("1"); o1.setMerchant_key("default");
        o1.setTransac_status("success"); o1.setSett_amount(50.0); o1.setPayment_method("微信支付");
        Order o2 = new Order();
        o2.setId(2); o2.setShop_id(1); o2.setOrder_no("ORD-WX-SM"); o2.setMerchantId("2"); o2.setMerchant_key("small_amount");
        o2.setTransac_status("success"); o2.setSett_amount(20.0); o2.setPayment_method("微信支付");
        Order o3 = new Order();
        o3.setId(3); o3.setShop_id(1); o3.setOrder_no("ORD-CASH"); o3.setMerchantId("1");
        o3.setTransac_status("success"); o3.setSett_amount(30.0); o3.setPayment_method("现金");

        when(orderService.list(any(Wrapper.class))).thenAnswer(invocation -> {
            com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<Order> query = invocation.getArgument(0);
            query.getSqlSegment();
            Collection<Object> parameters = query.getParamNameValuePairs().values();
            if (parameters.contains("small_amount")) return Collections.singletonList(o2);
            if (parameters.contains("default")) return Arrays.asList(o1, o3);
            return Arrays.asList(o1, o2, o3);
        });

        PaymentLedger cashLedger = PaymentLedger.builder()
                .id(1L).shop_id(1).order_no("ORD-CASH").channel(PaymentLedger.CHANNEL_CASH).amount_fen(3000)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).status(PaymentLedger.STATUS_SUCCEEDED).occurred_at(new Date()).build();
        PaymentLedger defaultWxLedger = PaymentLedger.builder()
                .id(2L).shop_id(1).order_no("ORD-WX-DEF").channel(PaymentLedger.CHANNEL_WECHAT).merchant_key("default").amount_fen(5000)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).status(PaymentLedger.STATUS_SUCCEEDED).occurred_at(new Date()).build();
        PaymentLedger smallWxLedger = PaymentLedger.builder()
                .id(3L).shop_id(1).order_no("ORD-WX-SM").channel(PaymentLedger.CHANNEL_WECHAT).merchant_key("small_amount").amount_fen(2000)
                .entry_type(PaymentLedger.ENTRY_TYPE_PAYMENT).status(PaymentLedger.STATUS_SUCCEEDED).occurred_at(new Date()).build();

        when(paymentLedgerMapper.selectList(any())).thenReturn(Arrays.asList(cashLedger, defaultWxLedger, smallWxLedger));
        when(paymentLedgerMapper.selectCount(any())).thenReturn(3);
        when(paymentService.list(any())).thenReturn(Collections.emptyList());

        // 1. ALL 测试：聚合所有商户（50 + 20 + 30 = 100元，3笔订单）
        Map<String, Object> allCtx = service.getDailyContext(1, 10, "2026-10-24", 30, "ALL");
        assertNotNull(allCtx);
        assertEquals("ALL", allCtx.get("current_merchant_key"));
        Map<String, Object> allSummary = (Map<String, Object>) allCtx.get("summary");
        assertEquals(100.0, ((Number) allSummary.get("total_amount")).doubleValue(), 0.001, "ALL模式下总销售额必须聚合所有商户");
        assertEquals(3, ((Number) allSummary.get("order_count")).intValue(), "ALL模式下订单总数必须聚合所有商户");
        Map<String, Double> allChannels = (Map<String, Double>) allCtx.get("channels");
        assertEquals(70.0, allChannels.get("微信支付"), "ALL模式下微信支付必须合并主商户与小额商户");
        assertEquals(30.0, allChannels.get("现金"));

        // 2. default 测试：仅主商户（50 微信 + 30 现金 = 80元，2笔订单）
        Map<String, Object> defCtx = service.getDailyContext(1, 10, "2026-10-24", 30, "default");
        assertNotNull(defCtx);
        assertEquals("default", defCtx.get("current_merchant_key"));
        Map<String, Object> defSummary = (Map<String, Object>) defCtx.get("summary");
        assertEquals(80.0, ((Number) defSummary.get("total_amount")).doubleValue(), 0.001, "default主商户排除子商户后应为80元");
        assertEquals(2, ((Number) defSummary.get("order_count")).intValue(), "default主商户排除子商户后应为2笔");
        Map<String, Double> defChannels = (Map<String, Double>) defCtx.get("channels");
        assertEquals(50.0, defChannels.get("微信支付"), "default主商户微信支付应为50元");
        assertEquals(30.0, defChannels.get("现金"));

        // 3. small_amount 测试：仅小额商户（20 微信，1笔订单）
        Map<String, Object> smCtx = service.getDailyContext(1, 10, "2026-10-24", 30, "small_amount");
        assertNotNull(smCtx);
        assertEquals("small_amount", smCtx.get("current_merchant_key"));
        Map<String, Object> smSummary = (Map<String, Object>) smCtx.get("summary");
        assertEquals(20.0, ((Number) smSummary.get("total_amount")).doubleValue(), 0.001, "small_amount子商户仅包含自身20元");
        assertEquals(1, ((Number) smSummary.get("order_count")).intValue(), "small_amount子商户仅包含自身1笔");
        Map<String, Double> smChannels = (Map<String, Double>) smCtx.get("channels");
        assertEquals(20.0, smChannels.get("微信支付"), "small_amount子商户微信支付应为20元");
        assertFalse(smChannels.containsKey("现金"), "small_amount子商户绝无现金");
    }
}
