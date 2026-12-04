package com.lanf.saas.miniprogram.service;

import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.SystemConfig;
import com.lanf.mapper.SystemConfigMapper;
import com.lanf.payment.entity.PaymentMerchantConfigEntity;
import com.lanf.payment.mapper.PaymentMerchantConfigMapper;
import com.lanf.properties.WeixinProperties;
import com.lanf.saas.miniprogram.entity.SaasTenantMiniProgram;
import com.lanf.saas.miniprogram.mapper.SaasTenantMiniProgramMapper;
import com.lanf.saas.tenant.entity.SaasStore;
import com.lanf.saas.tenant.entity.SaasTenant;
import com.lanf.saas.tenant.mapper.SaasStoreMapper;
import com.lanf.saas.tenant.mapper.SaasTenantMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class TenantMiniProgramConfigServiceTest {

    private Map<Long, SaasTenantMiniProgram> store;
    private SaasTenantMiniProgramMapper mapper;
    private MiniProgramCredentialCipher cipher;
    private WeixinProperties weixinProperties;
    private WechatMiniProgramCredentialResolver resolver;
    private TenantMiniProgramConfigService service;

    @BeforeEach
    void setUp() {
        store = new ConcurrentHashMap<>();
        AtomicLong idGen = new AtomicLong(1);
        mapper = (SaasTenantMiniProgramMapper) Proxy.newProxyInstance(
                SaasTenantMiniProgramMapper.class.getClassLoader(),
                new Class<?>[]{SaasTenantMiniProgramMapper.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("selectOne".equals(name) || "selectList".equals(name)) {
                        SaasTenantMiniProgram matched = null;
                        if (args != null && args.length > 0 && args[0] instanceof AbstractWrapper<?, ?, ?>) {
                            AbstractWrapper<?, ?, ?> aw = (AbstractWrapper<?, ?, ?>) args[0];
                            aw.getSqlSegment();
                            Map<String, Object> params = aw.getParamNameValuePairs();
                            if (params != null) {
                                for (SaasTenantMiniProgram row : store.values()) {
                                    for (Object val : params.values()) {
                                        if (val == null) continue;
                                        if (String.valueOf(row.getTenant_id()).equals(String.valueOf(val))
                                                || (row.getApp_id() != null && row.getApp_id().equals(String.valueOf(val)))) {
                                            matched = row;
                                            break;
                                        }
                                    }
                                    if (matched != null) break;
                                }
                            }
                        }
                        if ("selectList".equals(name)) {
                            return matched != null ? java.util.Collections.singletonList(matched) : java.util.Collections.emptyList();
                        }
                        return matched;
                    }
                    if ("insert".equals(name)) {
                        SaasTenantMiniProgram row = (SaasTenantMiniProgram) args[0];
                        if (row.getId() == null) {
                            row.setId(idGen.getAndIncrement());
                        }
                        store.put(row.getTenant_id(), row);
                        return 1;
                    }
                    if ("updateById".equals(name)) {
                        SaasTenantMiniProgram row = (SaasTenantMiniProgram) args[0];
                        store.put(row.getTenant_id(), row);
                        return 1;
                    }
                    return null;
                });

        cipher = new MiniProgramCredentialCipher("unit-test-master-key-for-miniprogram-config");
        weixinProperties = new WeixinProperties();
        weixinProperties.setAppid("wx0000000000000001");
        weixinProperties.setSecret("globalfallbacksecret000000000001");

        resolver = new WechatMiniProgramCredentialResolver(mapper, null, cipher, weixinProperties);

        RestTemplate stubRest = new RestTemplate() {
            @Override
            public <T> T getForObject(String url, Class<T> responseType, Object... uriVariables) {
                if (url.contains("wx2222222222222222") && url.contains("validsecret1234567890abcdef1234")) {
                    return responseType.cast("{\"access_token\":\"tok_ok_123\",\"expires_in\":7200}");
                }
                if (url.contains("badip")) {
                    return responseType.cast("{\"errcode\":40164,\"errmsg\":\"invalid ip 1.2.3.4\"}");
                }
                return responseType.cast("{\"errcode\":40125,\"errmsg\":\"invalid appsecret\"}");
            }
        };

        service = new TenantMiniProgramConfigService(
                mapper, cipher, resolver, weixinProperties, stubRest, new ObjectMapper());
    }

    @Test
    void newTenantStartsUnconfiguredAndDoesNotBorrowGlobalFallback() {
        Map<String, Object> view = service.getConfigView(2L, "https://api.example.com");
        assertEquals("UNCONFIGURED", view.get("status"));
        assertEquals(false, view.get("configured"));
        assertEquals(false, view.get("usingGlobalFallback"));

        WechatMiniProgramCredentialResolver.ResolvedCredentials resolved = resolver.resolveForTenant(2L);
        assertFalse(resolved.isUsable());
        assertEquals("UNCONFIGURED", resolved.getSource());

        // 默认租户 (tenantId=1) 未配置时允许向后兼容回退到全局配置
        WechatMiniProgramCredentialResolver.ResolvedCredentials legacy = resolver.resolveForTenant(1L);
        assertTrue(legacy.isUsable());
        assertEquals("GLOBAL_FALLBACK", legacy.getSource());
        assertEquals("wx0000000000000001", legacy.getAppId());
    }

    @Test
    void saveEncryptsSecretPreservesOnBlankAndResolvesRuntimeCredentials() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("appId", "wx2222222222222222");
        payload.put("appSecret", "validsecret1234567890abcdef1234");
        payload.put("miniProgramName", "测试餐厅点餐");
        payload.put("originalId", "gh_1234567890ab");
        payload.put("envVersion", "release");
        payload.put("enabled", true);

        Map<String, Object> saved = service.saveConfig(2L, 99, payload, "https://api.example.com");
        assertEquals("ACTIVE", saved.get("status"));
        assertEquals(true, saved.get("configured"));
        assertEquals(true, saved.get("enabled"));
        assertEquals("vali****1234", saved.get("appSecretMasked"));

        // 确认落库为密文而非明文
        SaasTenantMiniProgram row = store.get(2L);
        assertNotNull(row);
        assertTrue(row.getApp_secret_cipher().startsWith("enc:mp:v1:"));
        assertFalse(row.getApp_secret_cipher().contains("validsecret1234567890abcdef1234"));

        // 运行时解析返回明文凭据
        WechatMiniProgramCredentialResolver.ResolvedCredentials resolved = resolver.resolveForTenant(2L);
        assertTrue(resolved.isUsable());
        assertEquals("TENANT_CONFIG", resolved.getSource());
        assertEquals("wx2222222222222222", resolved.getAppId());
        assertEquals("validsecret1234567890abcdef1234", resolved.getAppSecret());

        // 二次修改仅改名称、appSecret 留空时应保留原密钥
        Map<String, Object> updateOnlyName = new LinkedHashMap<>();
        updateOnlyName.put("appId", "wx2222222222222222");
        updateOnlyName.put("appSecret", "");
        updateOnlyName.put("miniProgramName", "测试餐厅点餐Pro");
        updateOnlyName.put("enabled", true);
        service.saveConfig(2L, 99, updateOnlyName, "https://api.example.com");
        assertEquals("validsecret1234567890abcdef1234", resolver.resolveForTenant(2L).getAppSecret());

        // 连通性测试通过并落库校验状态
        Map<String, Object> verifyOk = service.verifyConnectivity(2L, null);
        assertEquals(true, verifyOk.get("ok"));
        assertEquals("OK", store.get(2L).getLast_verify_status());

        // 停用后运行时解析立即失效
        service.toggleEnabled(2L, 99, false, "https://api.example.com");
        assertFalse(resolver.resolveForTenant(2L).isUsable());
        assertEquals("DISABLED", resolver.resolveForTenant(2L).getSource());
    }

    @Test
    void verifyTranslatesWechatErrorCodes() {
        String ipMsg = TenantMiniProgramConfigService.translateWechatErrCode(40164, "invalid ip 1.2.3.4");
        assertTrue(ipMsg.contains("白名单"));
        String appIdMsg = TenantMiniProgramConfigService.translateWechatErrCode(40013, "invalid appid");
        assertTrue(appIdMsg.contains("AppID 无效"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void autoDetectsSaasTenantMiniProgramFromMerchantConfigAndAdoptsSafely() {
        SaasTenant tenant1 = new SaasTenant();
        tenant1.setId(1L);
        tenant1.setTenant_code("TRIAL-001");
        tenant1.setName("老肥家烧烤");
        tenant1.setStatus("ACTIVE");

        SaasTenant tenant2 = new SaasTenant();
        tenant2.setId(2L);
        tenant2.setTenant_code("PRO-002");
        tenant2.setName("第二租户餐饮");
        tenant2.setStatus("ACTIVE");

        SaasTenantMapper tenantMapper = (SaasTenantMapper) Proxy.newProxyInstance(
                SaasTenantMapper.class.getClassLoader(),
                new Class<?>[]{SaasTenantMapper.class},
                (p, m, a) -> {
                    if ("selectById".equals(m.getName()) && a != null && a.length > 0) {
                        return Long.valueOf(1L).equals(a[0]) ? tenant1 : (Long.valueOf(2L).equals(a[0]) ? tenant2 : null);
                    }
                    return null;
                });

        SaasStore s1 = new SaasStore();
        s1.setId(1L);
        s1.setTenant_id(1L);
        s1.setLegacy_shop_id(10);
        s1.setName("大鹏路店");
        s1.setStatus("ACTIVE");

        SaasStore s2 = new SaasStore();
        s2.setId(2L);
        s2.setTenant_id(2L);
        s2.setLegacy_shop_id(20);
        s2.setName("二号租户旗舰店");
        s2.setStatus("ACTIVE");

        SaasStoreMapper storeMapper = (SaasStoreMapper) Proxy.newProxyInstance(
                SaasStoreMapper.class.getClassLoader(),
                new Class<?>[]{SaasStoreMapper.class},
                (p, m, a) -> {
                    if ("selectList".equals(m.getName()) && a != null && a.length > 0 && a[0] instanceof AbstractWrapper<?, ?, ?>) {
                        AbstractWrapper<?, ?, ?> aw = (AbstractWrapper<?, ?, ?>) a[0];
                        aw.getSqlSegment();
                        if (aw.getParamNameValuePairs().values().contains(1L)) {
                            return Collections.singletonList(s1);
                        }
                        if (aw.getParamNameValuePairs().values().contains(2L)) {
                            return Collections.singletonList(s2);
                        }
                    }
                    return Collections.emptyList();
                });

        PaymentMerchantConfigEntity mc1 = new PaymentMerchantConfigEntity();
        mc1.setId(1L);
        mc1.setShop_id(10);
        mc1.setChannel("wechat");
        mc1.setEnabled(1);
        mc1.setStatus("ACTIVE");
        mc1.setApp_id("wx0000000000000001");
        mc1.setMch_id("1113520882");

        PaymentMerchantConfigEntity mc2 = new PaymentMerchantConfigEntity();
        mc2.setId(2L);
        mc2.setShop_id(20);
        mc2.setChannel("wechat");
        mc2.setEnabled(1);
        mc2.setStatus("ACTIVE");
        mc2.setApp_id("wx3333333333333333");
        mc2.setMch_id("1999999999");

        PaymentMerchantConfigMapper merchantMapper = (PaymentMerchantConfigMapper) Proxy.newProxyInstance(
                PaymentMerchantConfigMapper.class.getClassLoader(),
                new Class<?>[]{PaymentMerchantConfigMapper.class},
                (p, m, a) -> {
                    if ("selectList".equals(m.getName()) && a != null && a.length > 0 && a[0] instanceof AbstractWrapper<?, ?, ?>) {
                        AbstractWrapper<?, ?, ?> aw = (AbstractWrapper<?, ?, ?>) a[0];
                        aw.getSqlSegment();
                        List<PaymentMerchantConfigEntity> out = new ArrayList<>();
                        if (aw.getParamNameValuePairs().values().contains(10)) out.add(mc1);
                        if (aw.getParamNameValuePairs().values().contains(20)) out.add(mc2);
                        return out;
                    }
                    return Collections.emptyList();
                });

        service.attachAuxiliaryServices(tenantMapper, storeMapper, null, merchantMapper, null, null, null, null, null);

        // Tenant 1: 从商户配置 + 系统运行凭据自动识别并一键激活
        Map<String, Object> view1 = service.getConfigView(1L, 10, "https://api.example.com");
        assertEquals(true, view1.get("autoDetected"));
        assertEquals("wx0000000000000001", view1.get("effectiveAppId"));
        assertEquals("1113520882", view1.get("effectiveMchId"));
        assertEquals(true, view1.get("canAdoptDetected"));
        List<Map<String, Object>> detected1 = (List<Map<String, Object>>) view1.get("detectedMiniPrograms");
        assertEquals(1, detected1.size());
        assertEquals("MERCHANT_PAYMENT_AND_RUNTIME", detected1.get(0).get("source"));

        Map<String, Object> adopted1 = service.adoptDetected(1L, 10, 10, null, "https://api.example.com");
        assertEquals(true, adopted1.get("activated"));
        assertEquals(false, adopted1.get("needsSecret"));
        assertEquals("wx0000000000000001", resolver.resolveForTenant(1L).getAppId());
        assertEquals("TENANT_CONFIG", resolver.resolveForTenant(1L).getSource());

        // Tenant 2: 自动识别商户 AppID，但不借用全局密钥，落草稿等待填写 AppSecret
        Map<String, Object> view2 = service.getConfigView(2L, 20, "https://api.example.com");
        assertEquals(true, view2.get("autoDetected"));
        assertEquals("wx3333333333333333", view2.get("effectiveAppId"));
        Map<String, Object> adopted2 = service.adoptDetected(2L, 10, 20, null, "https://api.example.com");
        assertEquals(false, adopted2.get("activated"));
        assertEquals(true, adopted2.get("needsSecret"));
        assertEquals("DRAFT", store.get(2L).getStatus());
        assertNull(store.get(2L).getApp_secret_cipher());
    }

    @Test
    void miniProgramOrderControlEnforcesGlobalAndPerSceneSwitches() {
        Map<String, SystemConfig> cfgStore = new ConcurrentHashMap<>();
        AtomicInteger idGen = new AtomicInteger(1);
        SystemConfigMapper cfgMapper = (SystemConfigMapper) Proxy.newProxyInstance(
                SystemConfigMapper.class.getClassLoader(),
                new Class<?>[]{SystemConfigMapper.class},
                (p, m, a) -> {
                    String name = m.getName();
                    if ("selectList".equals(name)) {
                        return new ArrayList<>(cfgStore.values());
                    }
                    if ("selectOne".equals(name) && a != null && a.length > 0 && a[0] instanceof AbstractWrapper<?, ?, ?>) {
                        AbstractWrapper<?, ?, ?> aw = (AbstractWrapper<?, ?, ?>) a[0];
                        aw.getSqlSegment();
                        for (SystemConfig row : cfgStore.values()) {
                            boolean shopMatch = aw.getParamNameValuePairs().values().contains(row.getShop_id());
                            boolean keyMatch = aw.getParamNameValuePairs().values().contains(row.getConfig_key());
                            if (shopMatch && keyMatch) {
                                return row;
                            }
                        }
                        return null;
                    }
                    if ("insert".equals(name)) {
                        SystemConfig row = (SystemConfig) a[0];
                        row.setId(idGen.getAndIncrement());
                        cfgStore.put(row.getShop_id() + ":" + row.getConfig_key(), row);
                        return 1;
                    }
                    if ("updateById".equals(name)) {
                        SystemConfig row = (SystemConfig) a[0];
                        cfgStore.put(row.getShop_id() + ":" + row.getConfig_key(), row);
                        return 1;
                    }
                    return null;
                });

        MiniProgramOrderControlService ctrl = new MiniProgramOrderControlService(cfgMapper);
        assertNull(ctrl.checkOrderAllowed(1, "堂食"));
        assertNull(ctrl.checkOrderAllowed(1, "打包"));

        // 关闭小程序点餐总开关
        ctrl.saveForShop(1, false, true, true, "今日仅支持前台人工点单");
        assertEquals("今日仅支持前台人工点单", ctrl.checkOrderAllowed(1, "堂食"));
        assertEquals("今日仅支持前台人工点单", ctrl.checkOrderAllowed(1, "打包"));

        // 恢复总开关，仅关闭堂食扫码
        ctrl.saveForShop(1, true, false, true, null);
        assertNotNull(ctrl.checkOrderAllowed(1, "堂食"));
        assertNull(ctrl.checkOrderAllowed(1, "打包"));
    }
}
