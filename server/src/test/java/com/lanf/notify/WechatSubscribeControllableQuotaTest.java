package com.lanf.notify;

import com.lanf.controller.WechatSubscribeController;
import com.lanf.controller.admin.AdminSubscribeConfigController;
import com.lanf.entity.R;
import com.lanf.entity.SubscribeSceneTemplate;
import com.lanf.entity.SubscribeSendLog;
import com.lanf.entity.UserSubscribeQuota;
import com.lanf.mapper.SubscribeSceneTemplateMapper;
import com.lanf.mapper.SubscribeSendLogMapper;
import com.lanf.mapper.UserSubscribeQuotaMapper;
import com.lanf.service.impl.WechatSubscribeQuotaServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public class WechatSubscribeControllableQuotaTest {

    private WechatSubscribeQuotaServiceImpl quotaService;
    private SubscribeSceneTemplateMapper sceneTemplateMapper;
    private UserSubscribeQuotaMapper quotaMapper;
    private SubscribeSendLogMapper sendLogMapper;

    private WechatSubscribeController cController;
    private AdminSubscribeConfigController adminController;

    @BeforeEach
    public void setup() {
        quotaService = new WechatSubscribeQuotaServiceImpl();
        sceneTemplateMapper = mock(SubscribeSceneTemplateMapper.class);
        quotaMapper = mock(UserSubscribeQuotaMapper.class);
        sendLogMapper = mock(SubscribeSendLogMapper.class);

        ReflectionTestUtils.setField(quotaService, "sceneTemplateMapper", sceneTemplateMapper);
        ReflectionTestUtils.setField(quotaService, "quotaMapper", quotaMapper);
        ReflectionTestUtils.setField(quotaService, "sendLogMapper", sendLogMapper);

        cController = new WechatSubscribeController();
        ReflectionTestUtils.setField(cController, "subscribeQuotaService", quotaService);

        adminController = new AdminSubscribeConfigController();
        ReflectionTestUtils.setField(adminController, "subscribeQuotaService", quotaService);
    }

    @Test
    public void testPromptDecision_noQuota_needsPrompt() {
        SubscribeSceneTemplate template = new SubscribeSceneTemplate();
        template.setScene_code("ORDER_PICKUP");
        template.setTemplate_id("TMPL_PICKUP_001");
        template.setTitle("取餐通知");
        template.setIs_active(1);

        when(sceneTemplateMapper.selectList(any())).thenReturn(Collections.singletonList(template));
        when(quotaMapper.selectList(any())).thenReturn(Collections.emptyList());

        Map<String, Object> decision = quotaService.getPromptDecision("test_openid_123", "ORDER_PICKUP");

        assertTrue((Boolean) decision.get("need_prompt"));
        List<?> tmplIds = (List<?>) decision.get("tmpl_ids");
        assertEquals(1, tmplIds.size());
        assertEquals("TMPL_PICKUP_001", tmplIds.get(0));

        R controllerRes = cController.getPromptDecision("test_openid_123", "ORDER_PICKUP");
        assertEquals(0, controllerRes.get("code"));
    }

    @Test
    public void testPromptDecision_hasQuota_noPromptNeeded() {
        SubscribeSceneTemplate template = new SubscribeSceneTemplate();
        template.setScene_code("ORDER_PICKUP");
        template.setTemplate_id("TMPL_PICKUP_001");
        template.setTitle("取餐通知");
        template.setIs_active(1);

        UserSubscribeQuota userQuota = new UserSubscribeQuota();
        userQuota.setScene_code("ORDER_PICKUP");
        userQuota.setAvailable_quota(3);
        userQuota.setBan_status(0);

        when(sceneTemplateMapper.selectList(any())).thenReturn(Collections.singletonList(template));
        when(quotaMapper.selectList(any())).thenReturn(Collections.singletonList(userQuota));

        Map<String, Object> decision = quotaService.getPromptDecision("test_openid_123", "ORDER_PICKUP");

        assertFalse((Boolean) decision.get("need_prompt"));
        List<?> tmplIds = (List<?>) decision.get("tmpl_ids");
        assertEquals(0, tmplIds.size());
    }

    @Test
    public void testPromptDecision_userBanned_noPromptNeeded() {
        SubscribeSceneTemplate template = new SubscribeSceneTemplate();
        template.setScene_code("ORDER_PICKUP");
        template.setTemplate_id("TMPL_PICKUP_001");
        template.setIs_active(1);

        UserSubscribeQuota userQuota = new UserSubscribeQuota();
        userQuota.setScene_code("ORDER_PICKUP");
        userQuota.setAvailable_quota(0);
        userQuota.setBan_status(1);

        when(sceneTemplateMapper.selectList(any())).thenReturn(Collections.singletonList(template));
        when(quotaMapper.selectList(any())).thenReturn(Collections.singletonList(userQuota));

        Map<String, Object> decision = quotaService.getPromptDecision("test_openid_123", "ORDER_PICKUP");

        assertFalse((Boolean) decision.get("need_prompt"));
    }

    @Test
    public void testReportAuthResult_acceptAndReject() {
        Map<String, String> results = new HashMap<>();
        results.put("TMPL_PICKUP_001", "accept");
        results.put("TMPL_STATUS_002", "reject");

        Map<String, Object> res = quotaService.reportAuthResult("test_openid_123", "ORDER_PICKUP", results);

        assertEquals("SUCCESS", res.get("status"));
        assertEquals(1, res.get("accepted"));
        assertEquals(1, res.get("rejected"));

        verify(quotaMapper, times(1)).recordAccept("test_openid_123", "ORDER_PICKUP", "TMPL_PICKUP_001");
        verify(quotaMapper, times(1)).recordReject("test_openid_123", "ORDER_PICKUP", "TMPL_STATUS_002", 0);
    }

    @Test
    public void testHandleSendResult_success_decrementQuota() {
        UserSubscribeQuota cur = new UserSubscribeQuota();
        cur.setAvailable_quota(2);
        UserSubscribeQuota stored = new UserSubscribeQuota();
        stored.setAvailable_quota(1);
        when(quotaMapper.selectForSendResult("test_openid_123", "ORDER_PICKUP", "TMPL_PICKUP_001")).thenReturn(cur, stored);
        when(sendLogMapper.insert(any(SubscribeSendLog.class))).thenReturn(1);

        quotaService.handleSendResult("test_openid_123", "ORDER_PICKUP", "TMPL_PICKUP_001",
                0, "ok", "ORD_20261031_001", 120L, "pickupCode=101");

        verify(quotaMapper, times(1)).decrementQuotaByTemplate("test_openid_123", "ORDER_PICKUP", "TMPL_PICKUP_001");

        ArgumentCaptor<SubscribeSendLog> logCaptor = ArgumentCaptor.forClass(SubscribeSendLog.class);
        verify(sendLogMapper, times(1)).insert(logCaptor.capture());

        SubscribeSendLog captured = logCaptor.getValue();
        assertEquals("SUCCESS", captured.getSend_status());
        assertEquals(0, captured.getErrcode());
        assertEquals(2, captured.getQuota_before());
        assertEquals(1, captured.getQuota_after());
    }

    @Test
    public void testHandleSendResult_43101_resetQuota() {
        UserSubscribeQuota cur = new UserSubscribeQuota();
        cur.setAvailable_quota(2);
        UserSubscribeQuota stored = new UserSubscribeQuota();
        stored.setAvailable_quota(0);
        when(quotaMapper.selectForSendResult("test_openid_123", "ORDER_PICKUP", "TMPL_PICKUP_001")).thenReturn(cur, stored);
        when(sendLogMapper.insert(any(SubscribeSendLog.class))).thenReturn(1);

        quotaService.handleSendResult("test_openid_123", "ORDER_PICKUP", "TMPL_PICKUP_001",
                43101, "user refuse to accept the msg", "ORD_20261031_002", 95L, "pickupCode=102");

        verify(quotaMapper, times(1)).resetQuotaToZeroByTemplate("test_openid_123", "ORDER_PICKUP", "TMPL_PICKUP_001");

        ArgumentCaptor<SubscribeSendLog> logCaptor = ArgumentCaptor.forClass(SubscribeSendLog.class);
        verify(sendLogMapper, times(1)).insert(logCaptor.capture());

        SubscribeSendLog captured = logCaptor.getValue();
        assertEquals("FAILED", captured.getSend_status());
        assertEquals(43101, captured.getErrcode());
        assertEquals(2, captured.getQuota_before());
        assertEquals(0, captured.getQuota_after());
    }

    @Test
    public void testAdminController_endpoints() {
        SubscribeSceneTemplate template = new SubscribeSceneTemplate();
        template.setScene_code("ORDER_PICKUP");
        template.setTemplate_id("TMPL_PICKUP_001");
        template.setTitle("取餐通知");

        when(sceneTemplateMapper.selectList(any())).thenReturn(Collections.singletonList(template));
        when(sceneTemplateMapper.selectOne(any())).thenReturn(template);
        when(sceneTemplateMapper.updateById(any())).thenReturn(1);

        R scenesRes = adminController.listScenes();
        assertEquals(0, scenesRes.get("code"));

        R updateRes = adminController.updateScene("ORDER_PICKUP", template);
        assertEquals(0, updateRes.get("code"));

        when(sendLogMapper.selectList(any())).thenReturn(Collections.emptyList());
        R logsRes = adminController.listLogs("ORD001", null, null, null, 10);
        assertEquals(0, logsRes.get("code"));
    }

    @Test
    public void testRenderTemplateData_fiveCoreScenes() {
        // 1. 订单配送通知
        String deliveryMapping = "{\"thing3\":\"{shop_name}\",\"time6\":\"{delivery_time}\",\"thing7\":\"{rider_name}\",\"thing10\":\"{delivery_company}\",\"phrase2\":\"{order_status}\"}";
        Map<String, Object> deliveryVars = new HashMap<>();
        deliveryVars.put("shop_name", "吉事屋");
        deliveryVars.put("delivery_time", "2026-11-01 16:32:06");
        deliveryVars.put("rider_name", "张三");
        deliveryVars.put("delivery_company", "顺丰快递");
        deliveryVars.put("order_status", "已完成");

        Map<String, Object> deliveryData = quotaService.renderTemplateDataByMapping(deliveryMapping, deliveryVars);
        assertEquals("吉事屋", ((Map<?, ?>) deliveryData.get("thing3")).get("value"));
        assertEquals("2026-11-01 16:32:06", ((Map<?, ?>) deliveryData.get("time6")).get("value"));
        assertEquals("张三", ((Map<?, ?>) deliveryData.get("thing7")).get("value"));
        assertEquals("顺丰快递", ((Map<?, ?>) deliveryData.get("thing10")).get("value"));
        assertEquals("已完成", ((Map<?, ?>) deliveryData.get("phrase2")).get("value"));

        // 2. 外卖接单成功通知
        String takeoutMapping = "{\"thing1\":\"{shop_name}\",\"character_string6\":\"{order_no}\",\"thing7\":\"{user_name}\",\"thing3\":\"{delivery_address}\",\"thing5\":\"{order_remark}\"}";
        Map<String, Object> takeoutVars = new HashMap<>();
        takeoutVars.put("shop_name", "张三家的小店");
        takeoutVars.put("order_no", "FSAFWEWDADQR1234");
        takeoutVars.put("user_name", "张三");
        takeoutVars.put("delivery_address", "上海市黄浦区蛇口路2号");
        takeoutVars.put("order_remark", "多加辣");

        Map<String, Object> takeoutData = quotaService.renderTemplateDataByMapping(takeoutMapping, takeoutVars);
        assertEquals("张三家的小店", ((Map<?, ?>) takeoutData.get("thing1")).get("value"));
        assertEquals("FSAFWEWDADQR1234", ((Map<?, ?>) takeoutData.get("character_string6")).get("value"));
        assertEquals("张三", ((Map<?, ?>) takeoutData.get("thing7")).get("value"));
        assertEquals("上海市黄浦区蛇口路2号", ((Map<?, ?>) takeoutData.get("thing3")).get("value"));
        assertEquals("多加辣", ((Map<?, ?>) takeoutData.get("thing5")).get("value"));

        // 3. 账户积分变动提醒
        String pointsMapping = "{\"number8\":\"{current_points}\",\"character_string2\":\"{change_points}\",\"date6\":\"{change_date}\",\"thing4\":\"{remark}\"}";
        Map<String, Object> pointsVars = new HashMap<>();
        pointsVars.put("current_points", "500");
        pointsVars.put("change_points", "+20");
        pointsVars.put("change_date", "2026-11-01 12:12:12");
        pointsVars.put("remark", "订票返积分已到账啦");

        Map<String, Object> pointsData = quotaService.renderTemplateDataByMapping(pointsMapping, pointsVars);
        assertEquals("500", ((Map<?, ?>) pointsData.get("number8")).get("value"));
        assertEquals("+20", ((Map<?, ?>) pointsData.get("character_string2")).get("value"));
        assertEquals("2026-11-01 12:12:12", ((Map<?, ?>) pointsData.get("date6")).get("value"));
        assertEquals("订票返积分已到账啦", ((Map<?, ?>) pointsData.get("thing4")).get("value"));

        // 4. 中奖结果通知
        String lotteryMapping = "{\"thing1\":\"{activity_name}\",\"thing6\":\"{prize_name}\",\"time7\":\"{win_time}\",\"thing16\":\"{shop_name}\",\"thing10\":\"{remark}\"}";
        Map<String, Object> lotteryVars = new HashMap<>();
        lotteryVars.put("activity_name", "乔安无线摄像头wifi网络");
        lotteryVars.put("prize_name", "海报");
        lotteryVars.put("win_time", "2026-11-01 18:00:00");
        lotteryVars.put("shop_name", "某某门店");
        lotteryVars.put("remark", "请携带好身份证等证件现场出示");

        Map<String, Object> lotteryData = quotaService.renderTemplateDataByMapping(lotteryMapping, lotteryVars);
        assertEquals("乔安无线摄像头wifi网络", ((Map<?, ?>) lotteryData.get("thing1")).get("value"));
        assertEquals("海报", ((Map<?, ?>) lotteryData.get("thing6")).get("value"));
        assertEquals("某某门店", ((Map<?, ?>) lotteryData.get("thing16")).get("value"));

        // 5. 订单退款通知
        String refundMapping = "{\"amount9\":\"{refund_amount}\",\"time10\":\"{refund_time}\",\"phrase11\":\"退款成功\",\"thing1\":\"{shop_name}\",\"character_string6\":\"{order_no}\"}";
        Map<String, Object> refundVars = new HashMap<>();
        refundVars.put("refund_amount", "1999.99");
        refundVars.put("refund_time", "2026-11-01 10:10:10");
        refundVars.put("shop_name", "凸凸养生");
        refundVars.put("order_no", "1912131036465997");

        Map<String, Object> refundData = quotaService.renderTemplateDataByMapping(refundMapping, refundVars);
        assertEquals("1999.99", ((Map<?, ?>) refundData.get("amount9")).get("value"));
        assertEquals("2026-11-01 10:10:10", ((Map<?, ?>) refundData.get("time10")).get("value"));
        assertEquals("退款成功", ((Map<?, ?>) refundData.get("phrase11")).get("value"));
        assertEquals("凸凸养生", ((Map<?, ?>) refundData.get("thing1")).get("value"));
        assertEquals("1912131036465997", ((Map<?, ?>) refundData.get("character_string6")).get("value"));

        // 6. 取餐提醒 (ORDER_PICKUP, No. 1820)
        String pickupMapping = "{\"thing2\":\"{shop_name}\",\"character_string4\":\"{pickup_code}\",\"time21\":\"{complete_time}\",\"character_string1\":\"{order_no}\",\"thing11\":\"餐品已备齐，请速来取餐\"}";
        Map<String, Object> pickupVars = new HashMap<>();
        pickupVars.put("shop_name", "饭来了财富中心店");
        pickupVars.put("pickup_code", "ASDE123");
        pickupVars.put("complete_time", "2023-03-22 10:42:49");
        pickupVars.put("order_no", "Y1243451");
        Map<String, Object> pickupData = quotaService.renderTemplateDataByMapping(pickupMapping, pickupVars);
        assertEquals("饭来了财富中心店", ((Map<?, ?>) pickupData.get("thing2")).get("value"));
        assertEquals("ASDE123", ((Map<?, ?>) pickupData.get("character_string4")).get("value"));
        assertEquals("2023-03-22 10:42:49", ((Map<?, ?>) pickupData.get("time21")).get("value"));
        assertEquals("Y1243451", ((Map<?, ?>) pickupData.get("character_string1")).get("value"));
        assertEquals("餐品已备齐，请速来取餐", ((Map<?, ?>) pickupData.get("thing11")).get("value"));

        // 7. 点餐成功通知 (ORDER_STATUS, No. 1818)
        String orderStatusMapping = "{\"character_string3\":\"{pickup_code}\",\"phrase5\":\"{order_status}\",\"thing6\":\"{shop_name}\",\"time4\":\"{order_time}\",\"thing9\":\"{order_remark}\"}";
        Map<String, Object> orderStatusVars = new HashMap<>();
        orderStatusVars.put("pickup_code", "ATSHD123");
        orderStatusVars.put("order_status", "待接单");
        orderStatusVars.put("shop_name", "饭来了财富中心店");
        orderStatusVars.put("order_time", "2026-03-22 10:25:00");
        orderStatusVars.put("order_remark", "多加辣");
        Map<String, Object> statusData = quotaService.renderTemplateDataByMapping(orderStatusMapping, orderStatusVars);
        assertEquals("ATSHD123", ((Map<?, ?>) statusData.get("character_string3")).get("value"));
        assertEquals("待接单", ((Map<?, ?>) statusData.get("phrase5")).get("value"));
        assertEquals("饭来了财富中心店", ((Map<?, ?>) statusData.get("thing6")).get("value"));
        assertEquals("2026-03-22 10:25:00", ((Map<?, ?>) statusData.get("time4")).get("value"));
        assertEquals("多加辣", ((Map<?, ?>) statusData.get("thing9")).get("value"));

        // 8. 优惠券过期提醒 (COUPON_EXPIRING, No. 24977)
        String couponExpireMapping = "{\"thing1\":\"{coupon_name}\",\"thing2\":\"您的优惠券即将过期，请尽快使用\",\"time4\":\"{expire_time}\"}";
        Map<String, Object> couponExpireVars = new HashMap<>();
        couponExpireVars.put("coupon_name", "满20减5优惠券");
        couponExpireVars.put("expire_time", "2026-04-17 23:59:59");
        Map<String, Object> expireData = quotaService.renderTemplateDataByMapping(couponExpireMapping, couponExpireVars);
        assertEquals("满20减5优惠券", ((Map<?, ?>) expireData.get("thing1")).get("value"));
        assertEquals("您的优惠券即将过期，请尽快使用", ((Map<?, ?>) expireData.get("thing2")).get("value"));
        assertEquals("2026-04-17 23:59:59", ((Map<?, ?>) expireData.get("time4")).get("value"));

        // 9. 优惠券到账通知 (COUPON_RECEIVED, No. 57234)
        String couponReceivedMapping = "{\"thing7\":\"{shop_name}\",\"thing1\":\"{coupon_name}\",\"short_thing2\":\"{coupon_type}\",\"time5\":\"{expire_time}\",\"thing6\":\"优惠券已入账，快去使用吧\"}";
        Map<String, Object> couponReceivedVars = new HashMap<>();
        couponReceivedVars.put("shop_name", "潮汕小吃美食店");
        couponReceivedVars.put("coupon_name", "送你一张3折优惠券");
        couponReceivedVars.put("coupon_type", "折扣券");
        couponReceivedVars.put("expire_time", "2026-01-01 12:00:00");
        Map<String, Object> receivedData = quotaService.renderTemplateDataByMapping(couponReceivedMapping, couponReceivedVars);
        assertEquals("潮汕小吃美食店", ((Map<?, ?>) receivedData.get("thing7")).get("value"));
        assertEquals("送你一张3折优惠券", ((Map<?, ?>) receivedData.get("thing1")).get("value"));
        assertEquals("折扣券", ((Map<?, ?>) receivedData.get("short_thing2")).get("value"));
        assertEquals("2026-01-01 12:00:00", ((Map<?, ?>) receivedData.get("time5")).get("value"));
        assertEquals("优惠券已入账，快去使用吧", ((Map<?, ?>) receivedData.get("thing6")).get("value"));
    }

    @Test
    public void testPromptDecision_multiScenes_aggregatesTemplates() {
        SubscribeSceneTemplate t1 = new SubscribeSceneTemplate();
        t1.setScene_code("ORDER_PICKUP");
        t1.setTemplate_id("TMPL_PICKUP_001");
        t1.setTitle("取餐通知");
        t1.setIs_active(1);

        SubscribeSceneTemplate t2 = new SubscribeSceneTemplate();
        t2.setScene_code("ORDER_DELIVERY");
        t2.setTemplate_id("TMPL_DELIVERY_002");
        t2.setTitle("订单配送通知");
        t2.setIs_active(1);

        List<SubscribeSceneTemplate> allTemplates = Arrays.asList(t1, t2);
        when(sceneTemplateMapper.selectList(any())).thenReturn(allTemplates);

        // 模拟用户 ORDER_PICKUP 已有配额，ORDER_DELIVERY 无配额
        UserSubscribeQuota q1 = new UserSubscribeQuota();
        q1.setScene_code("ORDER_PICKUP");
        q1.setAvailable_quota(2);
        q1.setBan_status(0);
        when(quotaMapper.selectList(any())).thenReturn(Collections.singletonList(q1));

        // 查询多场景 ORDER_PICKUP,ORDER_DELIVERY
        Map<String, Object> decision = quotaService.getPromptDecision("test_openid_multi", "ORDER_PICKUP,ORDER_DELIVERY");

        assertTrue((Boolean) decision.get("need_prompt"));
        @SuppressWarnings("unchecked")
        List<String> tmplIds = (List<String>) decision.get("tmpl_ids");
        assertEquals(1, tmplIds.size(), "Only ORDER_DELIVERY should need prompt since ORDER_PICKUP has quota");
        assertEquals("TMPL_DELIVERY_002", tmplIds.get(0));

        // 控制器入口测试多场景与别名参数
        R controllerRes = cController.getPromptDecision("test_openid_multi", null, "ORDER_PICKUP,ORDER_DELIVERY", null, null);
        assertEquals(0, controllerRes.get("code"));
    }

    @Test
    public void testPromptDecision_triggerPoint_filtersCorrectly() {
        SubscribeSceneTemplate t1 = new SubscribeSceneTemplate();
        t1.setScene_code("ORDER_PICKUP");
        t1.setTemplate_id("TMPL_PICKUP_001");
        t1.setTitle("取餐通知");
        t1.setTrigger_point("SUBMIT_ORDER");
        t1.setIs_active(1);

        when(sceneTemplateMapper.selectList(any())).thenReturn(Collections.singletonList(t1));
        when(quotaMapper.selectList(any())).thenReturn(Collections.emptyList());

        Map<String, Object> decision = quotaService.getPromptDecision("test_openid_tp", null, "SUBMIT_ORDER");
        assertTrue((Boolean) decision.get("need_prompt"));
        @SuppressWarnings("unchecked")
        List<String> tmplIds = (List<String>) decision.get("tmpl_ids");
        assertEquals(1, tmplIds.size());
        assertEquals("TMPL_PICKUP_001", tmplIds.get(0));
    }

    @Test
    public void testReportAuthResult_multiTemplates_mapsToRespectiveScenes() {
        SubscribeSceneTemplate t1 = new SubscribeSceneTemplate();
        t1.setScene_code("ORDER_PICKUP");
        t1.setTemplate_id("TMPL_PICKUP_001");
        t1.setIs_active(1);

        SubscribeSceneTemplate t2 = new SubscribeSceneTemplate();
        t2.setScene_code("ORDER_DELIVERY");
        t2.setTemplate_id("TMPL_DELIVERY_002");
        t2.setIs_active(1);

        when(sceneTemplateMapper.selectList(any())).thenReturn(Arrays.asList(t1, t2));

        Map<String, String> results = new HashMap<>();
        results.put("TMPL_PICKUP_001", "accept");
        results.put("TMPL_DELIVERY_002", "accept");

        // 即使前端传入组合场景名，后端也能精准将各模板归因到各自的业务场景
        Map<String, Object> res = quotaService.reportAuthResult("test_openid_multi", "ORDER_PICKUP,ORDER_DELIVERY", results);
        assertEquals("SUCCESS", res.get("status"));
        assertEquals(2, res.get("accepted"));

        verify(quotaMapper, times(1)).recordAccept("test_openid_multi", "ORDER_PICKUP", "TMPL_PICKUP_001");
        verify(quotaMapper, times(1)).recordAccept("test_openid_multi", "ORDER_DELIVERY", "TMPL_DELIVERY_002");
    }

    @Test
    public void testPromptDecision_sameSceneMultipleTemplates_returnsAllNeedingQuota() {
        // 同一场景 ORDER_PICKUP 下配置了两个不同模板
        SubscribeSceneTemplate t1 = new SubscribeSceneTemplate();
        t1.setId(1);
        t1.setScene_code("ORDER_PICKUP");
        t1.setTemplate_id("TMPL_PICKUP_PRIMARY");
        t1.setPriority(10);
        t1.setIs_active(1);

        SubscribeSceneTemplate t2 = new SubscribeSceneTemplate();
        t2.setId(2);
        t2.setScene_code("ORDER_PICKUP");
        t2.setTemplate_id("TMPL_PICKUP_SECONDARY");
        t2.setPriority(5);
        t2.setIs_active(1);

        when(sceneTemplateMapper.selectList(any())).thenReturn(Arrays.asList(t1, t2));

        // 1. 当用户两个模板均无额度时，同场景一次性返回两个模板 ID
        when(quotaMapper.selectList(any())).thenReturn(Collections.emptyList());

        Map<String, Object> decision = quotaService.getPromptDecision("test_openid_same_scene", "ORDER_PICKUP");
        assertTrue((Boolean) decision.get("need_prompt"));
        @SuppressWarnings("unchecked")
        List<String> tmplIds = (List<String>) decision.get("tmpl_ids");
        assertEquals(2, tmplIds.size());
        assertEquals("TMPL_PICKUP_PRIMARY", tmplIds.get(0));
        assertEquals("TMPL_PICKUP_SECONDARY", tmplIds.get(1));

        // 2. 当用户已拥有 TMPL_PICKUP_PRIMARY 额度，仅需补授权 TMPL_PICKUP_SECONDARY
        UserSubscribeQuota q1 = new UserSubscribeQuota();
        q1.setScene_code("ORDER_PICKUP");
        q1.setTemplate_id("TMPL_PICKUP_PRIMARY");
        q1.setAvailable_quota(1);
        q1.setBan_status(0);
        when(quotaMapper.selectList(any())).thenReturn(Collections.singletonList(q1));

        Map<String, Object> decisionPartial = quotaService.getPromptDecision("test_openid_same_scene", "ORDER_PICKUP");
        assertTrue((Boolean) decisionPartial.get("need_prompt"));
        @SuppressWarnings("unchecked")
        List<String> partialIds = (List<String>) decisionPartial.get("tmpl_ids");
        assertEquals(1, partialIds.size());
        assertEquals("TMPL_PICKUP_SECONDARY", partialIds.get(0));
    }

    @Test
    public void testAvailableTemplateForUser_picksTemplateWithPositiveQuota() {
        SubscribeSceneTemplate t1 = new SubscribeSceneTemplate();
        t1.setId(1);
        t1.setScene_code("ORDER_PICKUP");
        t1.setTemplate_id("TMPL_PICKUP_A");
        t1.setPriority(10);
        t1.setIs_active(1);

        SubscribeSceneTemplate t2 = new SubscribeSceneTemplate();
        t2.setId(2);
        t2.setScene_code("ORDER_PICKUP");
        t2.setTemplate_id("TMPL_PICKUP_B");
        t2.setPriority(5);
        t2.setIs_active(1);

        when(sceneTemplateMapper.selectList(any())).thenReturn(Arrays.asList(t1, t2));

        // 用户仅持有 TMPL_PICKUP_B 的额度
        UserSubscribeQuota qB = new UserSubscribeQuota();
        qB.setScene_code("ORDER_PICKUP");
        qB.setTemplate_id("TMPL_PICKUP_B");
        qB.setAvailable_quota(3);
        when(quotaMapper.selectList(any())).thenReturn(Collections.singletonList(qB));

        SubscribeSceneTemplate chosen = quotaService.getAvailableTemplateForUser("test_openid_b", "ORDER_PICKUP");
        assertNotNull(chosen);
        assertEquals("TMPL_PICKUP_B", chosen.getTemplate_id(), "Should choose the template where user actually has available quota");
    }

    @Test
    public void testSaveOrUpdateSceneTemplate_sameSceneDifferentTemplates() {
        SubscribeSceneTemplate t1 = new SubscribeSceneTemplate();
        t1.setScene_code("ORDER_PICKUP");
        t1.setTemplate_id("TMPL_PICKUP_NEW_1");

        when(sceneTemplateMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(sceneTemplateMapper.insert(any())).thenReturn(1);

        boolean ok = quotaService.saveOrUpdateSceneTemplate(t1);
        assertTrue(ok);
        verify(sceneTemplateMapper, times(1)).insert(t1);
    }
}
