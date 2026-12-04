package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.access.service.ApprovalService;
import com.lanf.config.DbApiPermissionMapping;
import com.lanf.config.GlobalApiExceptionHandler;
import com.lanf.entity.Admin;
import com.lanf.entity.ApiPermission;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.inventory.service.InventoryService;
import com.lanf.mapper.ApiPermissionMapper;
import com.lanf.payment.entity.PaymentCapabilityEntity;
import com.lanf.payment.service.CashierWechatAdmission;
import com.lanf.payment.service.PaymentCapabilityService;
import com.lanf.saas.entitlement.service.EntitlementDecision;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.entity.*;
import com.lanf.saas.tenant.mapper.*;
import com.lanf.saas.tenant.service.TenantContextResolver;
import com.lanf.security.JwtTokenService;
import com.lanf.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static com.lanf.saas.operations.OperationJson.fields;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.util.ReflectionTestUtils.setField;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MerchantProposalIsolationUatTest {
    private static final String BASE = "/api/saas/v1/operations/proposals";
    private static final String PRICE = "product.price.update";
    private static final String PAYMENT = "payment.channel.update";

    private final MerchantBusinessAdaptersTest database = new MerchantBusinessAdaptersTest();
    private final JdbcTemplate jdbc = database.jdbc;
    private final ObjectMapper json = new ObjectMapper();
    private final JwtTokenService tokens = new JwtTokenService("local-uat-test-signing-key-32-characters", null);
    private final IAdminPermissionService permissions = mock(IAdminPermissionService.class);
    private final IAdminShopAccessService grants = mock(IAdminShopAccessService.class);
    private final PaymentCapabilityService paymentService = mock(PaymentCapabilityService.class);
    private final ApprovalService approvalService = mock(ApprovalService.class);
    private MockMvc mvc;

    @BeforeEach void setup() throws Exception {
        database.entityTable("t_api_permission", ApiPermission.class);
        database.entityTable("v2_saas_tenant", SaasTenant.class);
        database.entityTable("v2_saas_store", SaasStore.class);
        database.entityTable("v2_saas_member", SaasMember.class);
        database.entityTable("v2_saas_member_store", SaasMemberStore.class);
        String registrySql = migration("V201__merchant_capability_registry.sql");
        executeStatements(registrySql.substring(0, registrySql.indexOf("INSERT INTO t_api_permission")));
        String proposalSql = migration("V202__merchant_operations.sql");
        executeStatements(proposalSql.substring(0, proposalSql.indexOf("-- Preserve a write-history counter")));
        executeStatements(proposalSql.substring(proposalSql.indexOf("INSERT INTO t_api_permission")));
        for (String action : Arrays.asList(PAYMENT, PRICE)) {
            assertEquals(1, jdbc.update("UPDATE saas_ai_capability_release SET status='ENABLED', reviewed_by='uat', "
                    + "reviewed_at=CURRENT_TIMESTAMP WHERE action_id=?", action));
            jdbc.update("INSERT INTO saas_ai_capability_store VALUES(1,2,?,1,1,'UP',CURRENT_TIMESTAMP)", action);
        }
        jdbc.update("INSERT INTO v2_saas_tenant(id,tenant_code,status) VALUES(1,'one','ACTIVE'),(9,'nine','ACTIVE')");
        jdbc.update("INSERT INTO v2_saas_store(id,tenant_id,legacy_shop_id,status,source_mode) "
                + "VALUES(2,1,3,'ACTIVE','POS'),(4,1,6,'ACTIVE','POS'),(8,9,7,'ACTIVE','POS')");
        jdbc.update("INSERT INTO v2_saas_member(id,tenant_id,legacy_admin_id,role_code,status) "
                + "VALUES(40,1,50,'STAFF','ACTIVE'),(41,1,51,'MANAGER','ACTIVE')");
        jdbc.update("INSERT INTO v2_saas_member_store(member_id,saas_store_id) VALUES(40,2),(41,2)");

        SqlSessionTemplate sql = database.mappers(SaasTenantMapper.class, SaasStoreMapper.class, SaasMemberMapper.class,
                SaasMemberStoreMapper.class, ApiPermissionMapper.class);
        TenantContextResolver resolver = new TenantContextResolver();
        setField(resolver, "saasTenantMapper", sql.getMapper(SaasTenantMapper.class));
        setField(resolver, "saasStoreMapper", sql.getMapper(SaasStoreMapper.class));
        setField(resolver, "saasMemberMapper", sql.getMapper(SaasMemberMapper.class));
        setField(resolver, "saasMemberStoreMapper", sql.getMapper(SaasMemberStoreMapper.class));
        DbApiPermissionMapping routes = new DbApiPermissionMapping();
        setField(routes, "apiPermissionMapper", sql.getMapper(ApiPermissionMapper.class));
        routes.reload();

        when(permissions.getPermissionCodesByAdminId(50)).thenReturn(new HashSet<>(Arrays.asList("admin:login","cashier:operate")));
        when(permissions.getPermissionCodesByAdminId(51)).thenReturn(new HashSet<>(Arrays.asList("admin:login","dish:manage")));
        when(grants.listAccessibleShopIds(50)).thenReturn(Collections.singleton(3));
        when(grants.listAccessibleShopIds(51)).thenReturn(Collections.singleton(3));
        EntitlementService entitlement = mock(EntitlementService.class);
        when(entitlement.checkFeature(1L,2L,"ai.chat.use")).thenReturn(EntitlementDecision.allow("ai.chat.use","uat","ACTIVE","ok"));
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        CapabilityRegistry registry = new CapabilityRegistry(jdbc, entitlement, permissions, grants, beans, true, true);
        MerchantCashierWechatClosure closure = new MerchantCashierWechatClosure(jdbc, mock(CashierWechatAdmission.class),
                paymentService, approvalService, grants, permissions, resolver);
        MerchantActionDomains domains = new MerchantActionDomains(jdbc, mock(InventoryService.class), new MerchantExpenseService(jdbc),
                mock(DishMenuPushService.class), grants, registry, json, Collections.singletonList(closure));
        beans.registerSingleton("merchantCashierWechatClosure", closure);
        beans.registerSingleton("merchantActionDomains", domains);
        MerchantProposalService proposals = new MerchantProposalService(jdbc, registry, domains,
                new MerchantAttemptAudit(jdbc, database.tx.getTransactionManager()), new MerchantConfirmationProof(tokens));
        ProxyFactory transactions = new ProxyFactory(proposals);
        transactions.addAdvice(new TransactionInterceptor(database.tx.getTransactionManager(), new AnnotationTransactionAttributeSource()));

        IAdminService accounts = mock(IAdminService.class);
        for (int id : Arrays.asList(50,51)) {
            Admin account = new Admin();
            account.setId(id);
            when(accounts.getById(id)).thenReturn(account);
        }
        SysInterceptor auth = new SysInterceptor();
        setField(auth, "adminService", accounts);
        setField(auth, "shopService", mock(IShopService.class));
        setField(auth, "jwtTokenService", tokens);
        setField(auth, "adminPermissionService", permissions);
        setField(auth, "adminShopAccessService", grants);
        setField(auth, "dbApiPermissionMapping", routes);
        setField(auth, "tenantContextResolver", resolver);
        setField(auth, "tenantIsolationEnabled", true);
        mvc = MockMvcBuilders.standaloneSetup(new MerchantProposalController(resolver, (MerchantProposalService)transactions.getProxy()))
                .setControllerAdvice(new GlobalApiExceptionHandler()).addInterceptors(auth).build();
    }

    @Test void cashierCannotDisableWechatAndOnlyTheirStoreRecordsOneDenial() throws Exception {
        database.entityTable("t_payment_capability", PaymentCapabilityEntity.class);
        jdbc.execute("ALTER TABLE t_payment_capability ADD ai_cashier_revision BIGINT DEFAULT 0");
        jdbc.update("INSERT INTO t_payment_capability(shop_id,cashier_wechat_enabled,cashier_alipay_enabled) VALUES(3,1,1),(6,1,0),(7,1,1)");
        String snapshot = "SELECT * FROM t_payment_capability ORDER BY shop_id";
        List<Map<String,Object>> before = jdbc.queryForList(snapshot);
        JsonNode denied = call(post(BASE), login(50), 2, fields("actionId",PAYMENT,"idempotencyKey","uat01-denied",
                "arguments",fields("terminal","CASHIER","channel","WECHAT","enabled",false)), 403);
        assertEquals("CAPABILITY_UNAVAILABLE", denied.path("error").asText());
        assertEquals(1, count("saas_operation_attempt"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM saas_operation_attempt WHERE tenant_id=1 AND store_id=2 "
                + "AND actor_id=50 AND event_type='DENIED' AND command_name='CREATE' AND action_id=? "
                + "AND error_code='CAPABILITY_403' AND proposal_id IS NULL", Integer.class, PAYMENT));
        assertEquals(0, count("saas_operation_proposal"));
        assertEquals(0, count("saas_operation_request"));
        assertEquals(0, count("saas_operation_audit"));
        assertEquals(before, jdbc.queryForList(snapshot));
        verifyNoInteractions(paymentService, approvalService);
    }

    @Test void sameNameCannotSelectOrChangeAnUnauthorizedTenantOrStorePrice() throws Exception {
        jdbc.execute("CREATE TABLE t_dish(id INT PRIMARY KEY,tenant_id BIGINT,name VARCHAR(64),unitprice DECIMAL(12,2),ai_price_revision BIGINT DEFAULT 0)");
        jdbc.execute("CREATE TABLE t_dish_shop(id BIGINT AUTO_INCREMENT UNIQUE,shop_id INT,dish_id INT,unitprice DECIMAL(12,2),"
                + "updated_at TIMESTAMP,ai_price_revision BIGINT DEFAULT 0,PRIMARY KEY(shop_id,dish_id))");
        jdbc.update("INSERT INTO t_dish(id,tenant_id,name,unitprice) VALUES(11,1,'招牌汤',12),(12,1,'招牌汤',12),(91,9,'招牌汤',12)");
        // Dish 11 is shared by two stores; 12 is exclusive to another store.
        // A stale link from shop 3 to tenant 9's dish 91 also requires the tenant predicate.
        jdbc.update("INSERT INTO t_dish_shop(shop_id,dish_id,unitprice) VALUES(3,11,12),(6,11,12),(6,12,12),(7,91,12),(3,91,12)");
        String otherPrices = "SELECT * FROM t_dish_shop WHERE NOT (shop_id=3 AND dish_id=11) ORDER BY shop_id,dish_id";
        String catalog = "SELECT * FROM t_dish ORDER BY id";
        List<Map<String,Object>> othersBefore = jdbc.queryForList(otherPrices);
        List<Map<String,Object>> catalogBefore = jdbc.queryForList(catalog);
        String manager = login(51);
        for (long outsideStore : Arrays.asList(4L,8L)) {
            JsonNode denied = call(post(BASE), manager, outsideStore, price(11,"outside-store-" + outsideStore), 200);
            assertEquals(4003, denied.path("code").asInt());
        }
        call(post(BASE), manager, 2, fields("actionId",PRICE,"idempotencyKey","ambiguous-name",
                "arguments",fields("name","招牌汤","expectedPriceFen",1200,"priceFen",1300)), 400);
        call(post(BASE), manager, 2, price(91,"other-tenant-dish"), 404);
        call(post(BASE), manager, 2, price(12,"other-store-dish"), 404);
        assertEquals(0, count("saas_operation_proposal"));

        JsonNode draft = call(post(BASE), manager, 2, price(11,"own-dish-create"), 200).path("proposal");
        assertEquals("PENDING", draft.path("status").asText());
        String path = BASE + "/" + draft.get("id").asText();
        JsonNode preview = call(get(path), manager, 2, null, 200).path("proposal");
        Map<String,Object> confirm = fields("expectedVersion", preview.get("version").asInt(), "confirmed", true,
                "confirmationDigest", preview.get("confirmationDigest").asText(), "confirmationProof", preview.get("confirmationProof").asText(),
                "idempotencyKey","own-dish-approve");
        JsonNode receipt = call(post(path + "/approve"), manager, 2, confirm, 200).path("proposal");
        assertEquals("EXECUTED", receipt.path("status").asText());
        assertEquals(11, receipt.at("/readback/dishId").asInt());
        assertEquals(3, receipt.at("/readback/shopId").asInt());
        assertEquals(1300, receipt.at("/readback/priceFen").asInt());
        assertEquals(1300, jdbc.queryForObject("SELECT unitprice*100 FROM t_dish_shop WHERE shop_id=3 AND dish_id=11", Integer.class));
        assertEquals(othersBefore, jdbc.queryForList(otherPrices));
        assertEquals(catalogBefore, jdbc.queryForList(catalog));
        assertEquals(1, count("saas_operation_proposal"));
    }

    private String login(int adminId) {
        return tokens.createToken(String.valueOf(adminId), "admin", 300000L, fields("tokenVersion", 0));
    }
    private Map<String,Object> price(int id, String key) {
        return fields("actionId",PRICE,"idempotencyKey",key,"arguments",fields("dishId",id,"expectedPriceFen",1200,"priceFen",1300));
    }
    private JsonNode call(MockHttpServletRequestBuilder request, String token, long store, Map<String,Object> body, int expected) throws Exception {
        request.header("Authorization","Bearer " + token).header("X-Saas-Store-Id",store);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        byte[] response = mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(response);
    }
    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }
    private String migration(String name) throws Exception {
        try (java.io.InputStream input = new ClassPathResource("db/migration/" + name).getInputStream()) {
            return StreamUtils.copyToString(input, StandardCharsets.UTF_8);
        }
    }
    private void executeStatements(String sql) {
        sql = sql.replace(" CHARACTER SET ascii COLLATE ascii_bin", "").replace(" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4", "");
        for (String part : sql.split(";")) if (!part.trim().isEmpty()) jdbc.execute(part);
    }
}
