package com.lanf.notify;

import com.lanf.controller.cashier.CashierPaymentReminderController;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import com.lanf.entity.Shop;
import com.lanf.entity.SubscribeSceneTemplate;
import com.lanf.entity.SubscribeSendLog;
import com.lanf.entity.User;
import com.lanf.mapper.SubscribeSendLogMapper;
import com.lanf.notify.service.UnpaidOrderPaymentReminderService;
import com.lanf.service.IOrderService;
import com.lanf.service.IShopService;
import com.lanf.service.IUserService;
import com.lanf.service.IWechatSubscribeQuotaService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class UnpaidOrderPaymentReminderServiceTest {

    private TestableReminderService service;
    private IOrderService orderService;
    private IUserService userService;
    private IShopService shopService;
    private IWechatSubscribeQuotaService quotaService;
    private SubscribeSendLogMapper sendLogMapper;
    private CashierPaymentReminderController controller;

    private static class TestableReminderService extends UnpaidOrderPaymentReminderService {
        String fakeAccessToken = "TEST_ACCESS_TOKEN";
        Map<String, Object> fakeWechatResponse = new LinkedHashMap<>();
        int wechatPostCalls = 0;
        Map<String, Object> lastRequestBody;

        @Override
        protected String fetchStableAccessToken() {
            return fakeAccessToken;
        }

        @Override
        protected Map<?, ?> postWechatSubscribeSend(String accessToken, Map<String, Object> requestBody) {
            wechatPostCalls++;
            lastRequestBody = requestBody;
            return fakeWechatResponse;
        }
    }

    @BeforeEach
    public void setUp() {
        service = new TestableReminderService();
        orderService = mock(IOrderService.class);
        userService = mock(IUserService.class);
        shopService = mock(IShopService.class);
        quotaService = mock(IWechatSubscribeQuotaService.class);
        sendLogMapper = mock(SubscribeSendLogMapper.class);

        ReflectionTestUtils.setField(service, "orderService", orderService);
        ReflectionTestUtils.setField(service, "userService", userService);
        ReflectionTestUtils.setField(service, "shopService", shopService);
        ReflectionTestUtils.setField(service, "subscribeQuotaService", quotaService);
        ReflectionTestUtils.setField(service, "sendLogMapper", sendLogMapper);

        controller = new CashierPaymentReminderController();
        ReflectionTestUtils.setField(controller, "reminderService", service);

        service.fakeWechatResponse.put("errcode", 0);
        service.fakeWechatResponse.put("errmsg", "ok");
    }

    private Order makeUnpaidOrder(String orderNo, int shopId, String openid) {
        Order order = new Order();
        order.setId(101);
        order.setOrder_no(orderNo);
        order.setShop_id(shopId);
        order.setTransac_status("unsettled");
        order.setOpenid(openid);
        order.setIs_test(0);
        order.setSett_amount(86.0);
        order.setDiscount_amount(0.0);
        order.setTable_number("12");
        order.setOrder_channel("miniprogram");
        order.setMember_phone("13800135521");
        order.setOrder_time(new Date(System.currentTimeMillis() - 10 * 60_000L));
        return order;
    }

    private SubscribeSceneTemplate makeActiveTemplate() {
        SubscribeSceneTemplate t = new SubscribeSceneTemplate();
        t.setScene_code("ORDER_UNPAID");
        t.setTemplate_id("TMPL_UNPAID_REAL_001");
        t.setTitle("待支付提醒");
        t.setIs_active(1);
        t.setParam_mapping_json("{\"character_string1\":\"{order_no}\",\"amount2\":\"{order_amount}\",\"thing3\":\"{shop_name}\",\"time4\":\"{order_time}\",\"thing5\":\"您的订单尚未支付，请尽快完成支付\"}");
        return t;
    }

    @Test
    public void testGetStatus_returnsMaskedAndFullPhoneAndEligibility() {
        Order order = makeUnpaidOrder("OD202612030001", 1, "openid_u1");
        when(orderService.getOne(any())).thenReturn(order);
        User user = new User();
        user.setName("王小明");
        user.setPhone("13800135521");
        when(userService.getOne(any())).thenReturn(user);
        when(quotaService.getAvailableTemplateForUser("openid_u1", "ORDER_UNPAID")).thenReturn(makeActiveTemplate());
        when(quotaService.hasAvailableQuota("openid_u1", "ORDER_UNPAID")).thenReturn(true);
        when(quotaService.listSendLogs(eq("OD202612030001"), isNull(), eq("ORDER_UNPAID"), eq("SUCCESS"), anyInt()))
                .thenReturn(Collections.emptyList());

        R res = controller.getPaymentReminderStatus("OD202612030001");
        assertEquals(0, res.get("code"));
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) res.get("data");
        assertNotNull(data);
        assertEquals(true, data.get("eligible"));
        assertEquals(true, data.get("can_send"));
        assertEquals(true, data.get("template_configured"));
        assertEquals(true, data.get("has_subscribe_quota"));
        assertEquals("138****5521", data.get("masked_phone"));
        assertEquals("13800135521", data.get("full_phone"));
        assertEquals("王**", data.get("customer_name"));
        assertEquals(0, data.get("sent_count"));
        assertEquals(3, data.get("max_count"));
    }

    @Test
    public void testSendReminder_crossShopRejected() {
        Order order = makeUnpaidOrder("OD202612030002", 2, "openid_u1");
        when(orderService.getOne(any())).thenReturn(order);

        R res = service.sendPaymentReminder("OD202612030002", 1, 10, "小李");
        assertEquals(4003, res.get("code"));
        assertEquals(0, service.wechatPostCalls);
    }

    @Test
    public void testSendReminder_alreadyPaidRejected() {
        Order order = makeUnpaidOrder("OD202612030003", 1, "openid_u1");
        order.setTransac_status("success");
        when(orderService.getOne(any())).thenReturn(order);

        R res = service.sendPaymentReminder("OD202612030003", 1, 10, "小李");
        assertEquals(409, res.get("code"));
        assertEquals("ORDER_NOT_UNPAID", res.get("reason"));
        assertEquals(0, service.wechatPostCalls);
    }

    @Test
    public void testSendReminder_testOrderRejected() {
        Order order = makeUnpaidOrder("OD202612030004", 1, "openid_u1");
        order.setIs_test(1);
        when(orderService.getOne(any())).thenReturn(order);

        R res = service.sendPaymentReminder("OD202612030004", 1, 10, "小李");
        assertEquals(400, res.get("code"));
        assertEquals("TEST_ORDER", res.get("reason"));
        assertEquals(0, service.wechatPostCalls);
    }

    @Test
    public void testSendReminder_noOpenidRejected() {
        Order order = makeUnpaidOrder("OD202612030005", 1, "");
        when(orderService.getOne(any())).thenReturn(order);

        R res = service.sendPaymentReminder("OD202612030005", 1, 10, "小李");
        assertEquals(400, res.get("code"));
        assertEquals("NO_OPENID", res.get("reason"));
        assertEquals(0, service.wechatPostCalls);
    }

    @Test
    public void testSendReminder_templateNotConfiguredRejected() {
        Order order = makeUnpaidOrder("OD202612030006", 1, "openid_u1");
        when(orderService.getOne(any())).thenReturn(order);
        SubscribeSceneTemplate disabled = new SubscribeSceneTemplate();
        disabled.setScene_code("ORDER_UNPAID");
        disabled.setTemplate_id("");
        disabled.setIs_active(0);
        when(quotaService.getAvailableTemplateForUser("openid_u1", "ORDER_UNPAID")).thenReturn(disabled);

        R res = service.sendPaymentReminder("OD202612030006", 1, 10, "小李");
        assertEquals(412, res.get("code"));
        assertEquals("TEMPLATE_NOT_CONFIGURED", res.get("reason"));
        assertEquals(0, service.wechatPostCalls);
    }

    @Test
    public void testSendReminder_noQuotaDoesNotCallWechatAndLogsSkipped() {
        Order order = makeUnpaidOrder("OD202612030007", 1, "openid_u1");
        when(orderService.getOne(any())).thenReturn(order);
        when(quotaService.getAvailableTemplateForUser("openid_u1", "ORDER_UNPAID")).thenReturn(makeActiveTemplate());
        when(quotaService.listSendLogs(eq("OD202612030007"), isNull(), eq("ORDER_UNPAID"), eq("SUCCESS"), anyInt()))
                .thenReturn(Collections.emptyList());
        when(quotaService.hasAvailableQuota("openid_u1", "ORDER_UNPAID")).thenReturn(false);

        R res = service.sendPaymentReminder("OD202612030007", 1, 10, "小李");
        assertEquals(409, res.get("code"));
        assertEquals("NO_SUBSCRIBE_QUOTA", res.get("reason"));
        assertEquals(0, service.wechatPostCalls);

        ArgumentCaptor<SubscribeSendLog> captor = ArgumentCaptor.forClass(SubscribeSendLog.class);
        verify(sendLogMapper, times(1)).insert(captor.capture());
        assertEquals("SKIPPED_NO_QUOTA", captor.getValue().getSend_status());
        assertEquals("ORDER_UNPAID", captor.getValue().getScene_code());
    }

    @Test
    public void testSendReminder_cooldownEnforced() {
        Order order = makeUnpaidOrder("OD202612030008", 1, "openid_u1");
        when(orderService.getOne(any())).thenReturn(order);
        when(quotaService.getAvailableTemplateForUser("openid_u1", "ORDER_UNPAID")).thenReturn(makeActiveTemplate());
        SubscribeSendLog recent = new SubscribeSendLog();
        recent.setSend_status("SUCCESS");
        recent.setCreated_at(new Date(System.currentTimeMillis() - 60_000L)); // 1 minute ago
        recent.setPayload_summary("operator=小李, attempt=1/3");
        when(quotaService.listSendLogs(eq("OD202612030008"), isNull(), eq("ORDER_UNPAID"), eq("SUCCESS"), anyInt()))
                .thenReturn(Collections.singletonList(recent));

        R res = service.sendPaymentReminder("OD202612030008", 1, 10, "小李");
        assertEquals(429, res.get("code"));
        assertEquals("COOLDOWN_ACTIVE", res.get("reason"));
        assertTrue(((Number) res.get("cooldown_remaining_seconds")).longValue() > 0);
        assertEquals(0, service.wechatPostCalls);
    }

    @Test
    public void testSendReminder_max3ReachedRejected() {
        Order order = makeUnpaidOrder("OD202612030009", 1, "openid_u1");
        when(orderService.getOne(any())).thenReturn(order);
        when(quotaService.getAvailableTemplateForUser("openid_u1", "ORDER_UNPAID")).thenReturn(makeActiveTemplate());
        long oldBase = System.currentTimeMillis() - 60 * 60_000L;
        SubscribeSendLog l1 = new SubscribeSendLog(); l1.setSend_status("SUCCESS"); l1.setCreated_at(new Date(oldBase));
        SubscribeSendLog l2 = new SubscribeSendLog(); l2.setSend_status("SUCCESS"); l2.setCreated_at(new Date(oldBase + 600_000L));
        SubscribeSendLog l3 = new SubscribeSendLog(); l3.setSend_status("SUCCESS"); l3.setCreated_at(new Date(oldBase + 1_200_000L));
        when(quotaService.listSendLogs(eq("OD202612030009"), isNull(), eq("ORDER_UNPAID"), eq("SUCCESS"), anyInt()))
                .thenReturn(Arrays.asList(l1, l2, l3));

        R res = service.sendPaymentReminder("OD202612030009", 1, 10, "小李");
        assertEquals(429, res.get("code"));
        assertEquals("MAX_REMINDERS_REACHED", res.get("reason"));
        assertEquals(0, service.wechatPostCalls);
    }

    @Test
    public void testSendReminder_successCallsWechatAndRecordsSendResult() {
        Order order = makeUnpaidOrder("OD202612030010", 1, "openid_u1");
        when(orderService.getOne(any())).thenReturn(order);
        Shop shop = new Shop();
        shop.setId(1);
        shop.setName("佬飞面馆万达店");
        when(shopService.getById(1)).thenReturn(shop);
        when(quotaService.getAvailableTemplateForUser("openid_u1", "ORDER_UNPAID")).thenReturn(makeActiveTemplate());
        when(quotaService.hasAvailableQuota("openid_u1", "ORDER_UNPAID")).thenReturn(true);
        when(quotaService.listSendLogs(eq("OD202612030010"), isNull(), eq("ORDER_UNPAID"), eq("SUCCESS"), anyInt()))
                .thenReturn(Collections.emptyList());

        Map<String, Object> rendered = new LinkedHashMap<>();
        rendered.put("character_string1", Collections.singletonMap("value", "OD202612030010"));
        rendered.put("amount2", Collections.singletonMap("value", "86.00元"));
        when(quotaService.renderTemplateDataByMapping(anyString(), anyMap())).thenReturn(rendered);

        R res = service.sendPaymentReminder("OD202612030010", 1, 10, "小李");
        assertEquals(0, res.get("code"));
        assertEquals(1, service.wechatPostCalls);
        assertEquals("openid_u1", service.lastRequestBody.get("touser"));
        assertEquals("TMPL_UNPAID_REAL_001", service.lastRequestBody.get("template_id"));
        assertEquals("packageOther/order-details/details?order_no=OD202612030010", service.lastRequestBody.get("page"));

        verify(quotaService, times(1)).handleSendResult(
                eq("openid_u1"),
                eq("ORDER_UNPAID"),
                eq("TMPL_UNPAID_REAL_001"),
                eq(0),
                eq("ok"),
                eq("OD202612030010"),
                anyLong(),
                contains("operator=小李")
        );
    }

    @Test
    public void testSendReminder_wechat43101ReturnsQuotaExhausted() {
        Order order = makeUnpaidOrder("OD202612030011", 1, "openid_u1");
        when(orderService.getOne(any())).thenReturn(order);
        when(quotaService.getAvailableTemplateForUser("openid_u1", "ORDER_UNPAID")).thenReturn(makeActiveTemplate());
        when(quotaService.hasAvailableQuota("openid_u1", "ORDER_UNPAID")).thenReturn(true);
        when(quotaService.listSendLogs(eq("OD202612030011"), isNull(), eq("ORDER_UNPAID"), eq("SUCCESS"), anyInt()))
                .thenReturn(Collections.emptyList());
        service.fakeWechatResponse.put("errcode", 43101);
        service.fakeWechatResponse.put("errmsg", "user refuse to accept the msg");

        R res = service.sendPaymentReminder("OD202612030011", 1, 10, "小李");
        assertEquals(409, res.get("code"));
        assertEquals("WECHAT_QUOTA_EXHAUSTED", res.get("reason"));
        verify(quotaService, times(1)).handleSendResult(
                eq("openid_u1"),
                eq("ORDER_UNPAID"),
                eq("TMPL_UNPAID_REAL_001"),
                eq(43101),
                contains("refuse"),
                eq("OD202612030011"),
                anyLong(),
                anyString()
        );
    }
}
