package com.lanf.wi085;

import com.lanf.entity.*;
import com.lanf.kds.service.*;
import com.lanf.notify.service.UnifiedNotificationService;
import com.lanf.service.*;
import com.lanf.service.impl.WechatSubscribeQuotaServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;
import java.text.SimpleDateFormat;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class Wi085PickupMappingTest {
    static final String MAPPING="{\"thing2\":\"{shop_name}\",\"character_string4\":\"{pickup_code}\",\"time21\":\"{complete_time}\",\"character_string1\":\"{order_no}\",\"thing11\":\"餐品已备齐，请速来取餐\"}";
    KdsCustomerPickupNoticeService service; IWechatSubscribeQuotaService quota; IOrderService orders; IShopService shops;
    DishMenuPushService menu; KdsPushService kds; UnifiedNotificationService unified;
    Order order; Shop shop; SubscribeSceneTemplate selected;
    List<Map<String,Object>> sends; List<Map<String,Object>> variables; int responseCode;
    @BeforeEach void setup() {
        service=new KdsCustomerPickupNoticeService(); quota=mock(IWechatSubscribeQuotaService.class);
        orders=mock(IOrderService.class); shops=mock(IShopService.class); menu=mock(DishMenuPushService.class); kds=mock(KdsPushService.class); unified=mock(UnifiedNotificationService.class);
        ReflectionTestUtils.setField(service,"orderService",orders);ReflectionTestUtils.setField(service,"dishMenuPushService",menu);ReflectionTestUtils.setField(service,"kdsPushService",kds);
        ReflectionTestUtils.setField(service,"subscribeQuotaService",quota);ReflectionTestUtils.setField(service,"unifiedNotificationService",unified);
        OwnedMySql.injectWhenDeclared(service,"shopService",shops);
        ReflectionTestUtils.setField(service,"appid","synthetic-app");ReflectionTestUtils.setField(service,"appsecret","synthetic-not-a-real-secret");
        ReflectionTestUtils.setField(service,"pickupNoticeTemplateId","explicit-legacy-fallback");
        order=new Order(); order.setId(71); order.setShop_id(1);order.setOrder_no("SYNTH-71");order.setOpenid("synthetic-openid");order.setTable_number("A1");order.setDineInOrTakeOut("dineIn");
        when(orders.getById(71)).thenReturn(order);when(orders.updateById(any())).thenReturn(true);
        shop=new Shop();shop.setId(1);shop.setName("合成门店名称仅测试");when(shops.getById(1)).thenReturn(shop);
        selected=new SubscribeSceneTemplate();selected.setId(12);selected.setTemplate_id("selected-template-B");selected.setScene_code("ORDER_PICKUP");selected.setIs_active(1);selected.setParam_mapping_json(MAPPING);
        when(quota.getAvailableTemplateForUser("synthetic-openid","ORDER_PICKUP")).thenAnswer(inv->selected);
        sends=new ArrayList<>();variables=new ArrayList<>();
        WechatSubscribeQuotaServiceImpl renderer=new WechatSubscribeQuotaServiceImpl();
        when(quota.renderTemplateDataByMapping(anyString(),anyMap())).thenAnswer(inv->{
            Map<String,Object> vars=inv.getArgument(1); variables.add(new LinkedHashMap<>(vars)); return renderer.renderTemplateDataByMapping(inv.getArgument(0),vars);
        });
        RestTemplate http=mock(RestTemplate.class);ReflectionTestUtils.setField(service,"restTemplate",http);
        when(http.postForObject(anyString(),any(),eq(Map.class))).thenAnswer(inv->{
            String url=inv.getArgument(0);
            if(url.endsWith("/stable_token")){Map<String,Object> token=new HashMap<>();token.put("access_token","synthetic-access-token");token.put("expires_in",7200);return token;}
            if(!url.startsWith("https://api.weixin.qq.com/cgi-bin/message/subscribe/send?"))throw new IllegalArgumentException("未知mock HTTP目标");
            HttpEntity<Map<String,Object>> entity=inv.getArgument(1);sends.add(entity.getBody());
            Map<String,Object> result=new HashMap<>();result.put("errcode",responseCode);result.put("errmsg",responseCode==0?"ok":"synthetic-rejection");return result;
        });
    }
    Map<?,?> data() {return sends.isEmpty()?Collections.emptyMap():(Map<?,?>)sends.get(0).get("data");}
    String value(String key) {Object item=data().get(key);return item instanceof Map?String.valueOf(((Map<?,?>)item).get("value")):"";}
    @Test void selectedTemplateMappingAndAuthoritativeVariablesDriveActualRequest() throws Exception {
        long before=System.currentTimeMillis();assertTrue(service.notifyCustomerPickup(1,71));
        assertEquals(1,sends.size());assertEquals("selected-template-B",sends.get(0).get("template_id"));
        assertEquals(new HashSet<>(Arrays.asList("thing2","character_string4","time21","character_string1","thing11")),data().keySet(),"WI085_SELECTED_TEMPLATE_MAPPING");
        assertEquals(shop.getName(),value("thing2"));assertEquals("71",value("character_string4"));assertEquals("SYNTH-71",value("character_string1"));
        assertEquals("餐品已备齐，请速来取餐",value("thing11"));
        Date complete=new SimpleDateFormat("yyyy-MM-dd HH:mm").parse(value("time21"));
        assertTrue(complete.getTime()>=before-60000&&complete.getTime()<=System.currentTimeMillis());
        assertFalse(variables.isEmpty());assertEquals(shop.getName(),variables.get(0).get("shop_name"));
        verify(quota).renderTemplateDataByMapping(eq(MAPPING),anyMap());
        verify(quota,never()).getActiveTemplateByScene(anyString());verify(quota,never()).renderTemplateData(anyString(),anyMap());
        verify(quota).handleSendResult(eq("synthetic-openid"),eq("ORDER_PICKUP"),eq("selected-template-B"),eq(0),eq("ok"),eq("SYNTH-71"),anyLong(),anyString());
        assertFalse(service.notifyCustomerPickup(1,71));assertEquals(1,sends.size());
        verify(menu).notifyMealPickupReady(eq(1),eq(71),eq("SYNTH-71"),eq("A1"),any(),eq("71"));verify(unified).publishCustomerOrderPickupReady(order,"71");
    }
    @Test void anotherSelectedTemplateKeepsItsOwnKeysAndSanitization() {
        selected.setTemplate_id("selected-template-C");selected.setParam_mapping_json("{\"thing8\":\"{shop_name}\",\"character_string9\":\"{order_no}\",\"phrase6\":\"已出餐！\"}");
        shop.setName("合成门店超长名称用于验证既有渲染服务二十字符裁剪规则确实被复用");
        service.notifyCustomerPickup(1,71);
        assertEquals(1,sends.size());assertEquals("selected-template-C",sends.get(0).get("template_id"));
        assertEquals(new HashSet<>(Arrays.asList("thing8","character_string9","phrase6")),data().keySet(),"WI085_MULTIPLE_TEMPLATE_SELECTION");
        assertEquals(shop.getName().substring(0,20),value("thing8"));assertEquals("已出餐",value("phrase6"));
    }
    @Test void missingAuthoritativeShopOrUnresolvedRequiredVariableMustNotSend() {
        when(shops.getById(1)).thenReturn(null);service.notifyCustomerPickup(1,71);
        assertEquals(0,sends.size(),"WI085_NO_FAKE_SHOP_NAME");
        order.setNotice(0);when(shops.getById(1)).thenReturn(shop);selected.setParam_mapping_json("{\"thing2\":\"{missing_required}\"}");
        service.notifyCustomerPickup(1,71);assertEquals(0,sends.size(),"WI085_EMPTY_RENDERED_VALUE");
    }
    @Test void invalidSelectedMappingDoesNotSilentlyUseLegacySchemaOrOtherTemplate() {
        for(String mapping:Arrays.asList(null,"","{}","not-json","{\"thing2\":\"\"}")) {
            order.setNotice(0);selected.setParam_mapping_json(mapping);service.notifyCustomerPickup(1,71);
            assertEquals(0,sends.size(),"WI085_INVALID_SELECTED_MAPPING: "+mapping);
        }
    }
    @Test void rejectedWechatResultIsRecordedAgainstExactSelectedTemplate() {
        responseCode=43101;service.notifyCustomerPickup(1,71);
        assertEquals(1,sends.size());
        verify(quota).handleSendResult(eq("synthetic-openid"),eq("ORDER_PICKUP"),eq("selected-template-B"),eq(43101),eq("synthetic-rejection"),eq("SYNTH-71"),anyLong(),anyString());
        verify(quota,never()).handleSendResult(anyString(),anyString(),anyString(),eq(0),anyString(),anyString(),anyLong(),anyString());
    }
    @Test void explicitlyConfiguredLegacyFallbackOnlyAppliesWhenNoDatabaseTemplateSelected() {
        selected=null;service.notifyCustomerPickup(1,71);
        assertEquals(1,sends.size());assertEquals("explicit-legacy-fallback",sends.get(0).get("template_id"));
        assertEquals(new HashSet<>(Arrays.asList("character_string1","phrase2","thing3","thing4")),data().keySet());
        order.setNotice(0);ReflectionTestUtils.setField(service,"pickupNoticeTemplateId","");service.notifyCustomerPickup(1,71);assertEquals(1,sends.size());
    }
}
