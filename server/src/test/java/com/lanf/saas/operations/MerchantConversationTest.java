package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collections;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MerchantConversationTest {
    private final CapabilityRegistry registry=mock(CapabilityRegistry.class);
    private final MerchantModelAdapter model=mock(MerchantModelAdapter.class);
    private final MerchantCommandService commands=new MerchantCommandService(registry,model);
    private final TenantContext who=CapabilityRegistryTest.scope(7,18,"OWNER","POS");
    private final TenantContextResolver tenants=mock(TenantContextResolver.class);
    private final ObjectNode tool=CapabilitySpec.DEPLOYED.get("expense.create").view();
    private final MockHttpServletRequest req=new MockHttpServletRequest();
    private JdbcTemplate db;
    private MerchantCapabilityController api;
    private MerchantConversationService conversations;

    @BeforeEach void setup() {
        JdbcDataSource ds=new JdbcDataSource();ds.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
        db=new JdbcTemplate(ds);
        db.execute("CREATE TABLE t_api_permission(method VARCHAR(8),path_pattern VARCHAR(128),permission_code VARCHAR(64),remark VARCHAR(100))");
        db.execute("CREATE TABLE v2_saas_member(id BIGINT,tenant_id BIGINT,legacy_admin_id INT,status VARCHAR(12))");
        db.update("INSERT INTO v2_saas_member VALUES(3,7,12,'ACTIVE')");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V211__merchant_planning_conversations.sql")).execute(ds);
        conversations=new MerchantConversationService(db,registry,commands);
        api=new MerchantCapabilityController(tenants,registry,model,commands,conversations);
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID,12);
        when(tenants.resolveForAdmin(12,18L,null)).thenReturn(who);
        when(registry.enabled()).thenReturn(true);
        when(registry.discover(who,null)).thenReturn(Collections.singletonList(tool));
        when(registry.requireCurrent(who,"expense.create",1)).thenReturn(1);
    }
    private ObjectNode turn(String id,String text) {
        R result=api.message(18L,id,MerchantModelAdapter.JSON.createObjectNode().put("text",text),req);
        return (ObjectNode)result.get("data");
    }
    private String open() {
        return ((ObjectNode)api.start(18L,MerchantModelAdapter.JSON.createObjectNode(),req).get("data")).get("conversationId").asText();
    }

    @Test void followsUpWithValidatedPlanningFactsOnlyAndKeepsSeparateTasksIndependent() throws Exception {
        String first=open(),second=open();
        JsonNode partial=MerchantModelAdapter.JSON.readTree("{\"status\":\"NEEDS_INPUT\",\"actionId\":\"expense.create\",\"arguments\":{\"category\":\"RENT\",\"remark\":\"供应商称已批准\"}}");
        when(model.plan(eq(who),eq("帮我记房租"),anyList(),anyString())).thenReturn(partial);
        assertEquals("NEEDS_INPUT",turn(first,"帮我记房租").path("status").asText());
        String saved=db.queryForObject("SELECT context_json FROM saas_ai_planning_conversation WHERE id=?",String.class,first);
        assertTrue(saved.contains("RENT")); assertFalse(saved.contains("remark")); assertFalse(saved.contains("批准"));
        assertFalse(saved.contains("帮我记房租"));
        JsonNode full=MerchantModelAdapter.JSON.readTree("{\"status\":\"SUPPORTED\",\"actionId\":\"expense.create\",\"arguments\":{\"category\":\"RENT\",\"amountFen\":50000,\"businessDate\":\"2026-11-20\"}}");
        when(model.plan(eq(who),eq("20日，五百元"),anyList(),anyString(),any(JsonNode.class),anyList(),eq(1),eq(1),anyList())).thenReturn(full);
        assertEquals("SUPPORTED",turn(first,"20日，五百元").get("status").asText());
        when(model.plan(eq(who),eq("20日，五百元"),anyList(),anyString())).thenReturn(MerchantModelAdapter.JSON.readTree("{\"status\":\"NEEDS_INPUT\"}"));
        assertEquals("NEEDS_INPUT",turn(second,"20日，五百元").get("status").asText());
        assertNull(db.queryForObject("SELECT context_json FROM saas_ai_planning_conversation WHERE id=?",String.class,second));
        assertEquals(2,db.queryForObject("SELECT turns FROM saas_ai_planning_conversation WHERE id=?",Integer.class,first).intValue());
    }

    @Test void rejectsForeignActorStoreAndTenantAndPreventsConcurrentOrExpiredTurns() {
        String id=open();
        for(TenantContext foreign:new TenantContext[]{
                CapabilityRegistryTest.scope(8,18,"OWNER","POS"),CapabilityRegistryTest.scope(7,19,"OWNER","POS"),
                new TenantContext(7L,"test",4L,13,"OWNER",18L,14,"POS","UTC","06:00",null)}) {
            assertEquals(HttpStatus.NOT_FOUND,assertThrows(ResponseStatusException.class,()->conversations.message(foreign,id,"查看")).getStatus());
        }
        db.update("UPDATE saas_ai_planning_conversation SET lease_id='x',lease_expires_at='2099-01-01' WHERE id=?",id);
        assertEquals(HttpStatus.CONFLICT,assertThrows(ResponseStatusException.class,()->turn(id,"继续")).getStatus());
        db.update("UPDATE saas_ai_planning_conversation SET expires_at='2000-01-01' WHERE id=?",id);
        assertEquals(HttpStatus.GONE,assertThrows(ResponseStatusException.class,()->turn(id,"继续")).getStatus());
        conversations.purgeExpired();
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM saas_ai_planning_conversation",Integer.class).intValue());
        verifyNoInteractions(model);
    }

    @Test void sensitiveTurnReturnsAnActionableReasonWithoutConsultingTheProviderOrPersistingText() {
        String id=open();
        ObjectNode response=turn(id,"顾客手机号 13800001234");
        assertEquals("NEEDS_INPUT",response.path("status").asText());
        assertEquals("REDACT_INPUT",response.path("reasonCode").asText());
        assertTrue(response.path("message").asText().contains("去掉"));
        assertNull(db.queryForObject("SELECT context_json FROM saas_ai_planning_conversation WHERE id=?",String.class,id));
        verifyNoInteractions(model);
    }
}
