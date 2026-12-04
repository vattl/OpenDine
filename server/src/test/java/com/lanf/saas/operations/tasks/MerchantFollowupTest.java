package com.lanf.saas.operations.tasks;

import com.lanf.interceptor.SysInterceptor;
import org.springframework.beans.factory.ObjectProvider;
import com.lanf.saas.operations.MerchantProposalService;
import com.lanf.saas.operations.MerchantActionDomains;
import com.lanf.saas.operations.MerchantAttemptAudit;
import com.lanf.saas.operations.MerchantExpenseService;
import com.lanf.saas.operations.CapabilityRegistry;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MerchantFollowupTest {
    private final TenantContext ctx=context(1,2,3,"OWNER");
    private JdbcTemplate db;
    private MerchantFollowupService service;

    private static TenantContext context(long tenant,long store,long member,String role) {
        return new TenantContext(tenant,"T",member,20,role,store,1,"POS","UTC","06:00",null);
    }

    @BeforeEach void setup() {
        DriverManagerDataSource ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+
                ";MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1","sa","");
        db=new JdbcTemplate(ds);
        db.execute("CREATE TABLE t_api_permission(method VARCHAR(8),path_pattern VARCHAR(160) UNIQUE,permission_code VARCHAR(80),remark VARCHAR(100))");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V203__merchant_operations_followup.sql")).execute(ds);
        db.execute("CREATE TABLE v2_saas_tenant(id BIGINT, status VARCHAR(12))");
        db.execute("CREATE TABLE v2_saas_store(id BIGINT, tenant_id BIGINT,status VARCHAR(12))");
        db.update("INSERT INTO v2_saas_tenant VALUES (1,'ACTIVE')");
        db.update("INSERT INTO v2_saas_store VALUES (2,1,'ACTIVE')");
        db.execute("CREATE TABLE v2_saas_member(id BIGINT, tenant_id BIGINT, status VARCHAR(12),role_code VARCHAR(12))");
        db.execute("CREATE TABLE v2_saas_member_store(member_id BIGINT, saas_store_id BIGINT)");
        db.execute("CREATE TABLE v2_saas_ai_diagnosis_report(id BIGINT,tenant_id BIGINT,saas_store_id BIGINT)");
        db.execute("CREATE TABLE saas_member(id BIGINT, tenant_id BIGINT, status VARCHAR(12), role_code VARCHAR(12))");
        db.execute("CREATE TABLE saas_member_store(member_id BIGINT, saas_store_id BIGINT)");
        db.execute("CREATE TABLE saas_ai_diagnosis_report(id BIGINT,tenant_id BIGINT,saas_store_id BIGINT)");
        db.update("INSERT INTO saas_member VALUES(5,1,'ACTIVE','OWNER'),(8,1,'ACTIVE','STAFF')");
        db.update("INSERT INTO saas_member_store VALUES(8,2)");
        db.update("INSERT INTO saas_ai_diagnosis_report VALUES(7,1,2)");
        db.update("INSERT INTO saas_ops_rollout VALUES(1,2,'ADVISOR',1),(1,2,'MARKET',1),(1,2,'INVENTORY',1)");
        db.update("INSERT INTO v2_saas_member VALUES(3,1,'ACTIVE','OWNER'),(4,1,'ACTIVE','MANAGER'),(5,2,'ACTIVE','OWNER')");
        db.update("INSERT INTO v2_saas_member_store VALUES(4,2)");
        db.update("INSERT INTO v2_saas_ai_diagnosis_report VALUES(6,1,2),(7,1,9)");
        service=new MerchantFollowupService(db);
    }

    private MerchantFollowupService.CreateTask request() {
        MerchantFollowupService.CreateTask r=new MerchantFollowupService.CreateTask();
        r.title="核对退款明细"; r.domain="ADVISOR"; r.reviewMetric="晚市退款率"; r.ownerMemberId=4L;
        r.dueDate="2026-11-30";r.reportId=6L;r.requestKey="followup-test-001";
        return r;
    }
    @Test void taskHasScopedEvidenceAssignmentIdempotenceAndReview() {
        MerchantFollowupService.CreateTask r=request();
        Map<String,Object> task=service.create(ctx,r);
        long id=((Number) task.get("id")).longValue();
        assertEquals(id,service.create(ctx,r).get("id"));
        assertEquals(1,service.tasks(ctx,Long.MAX_VALUE).size());
        assertEquals(0,service.tasks(ctx,id).size());
        assertEquals(2,service.assignees(ctx,"ADVISOR",0).size());
        r.title="不同内容";
        assertEquals(409,assertThrows(TenantAccessDeniedException.class,()->service.create(ctx,r)).getCode());
        MerchantFollowupService.ReviewTask rev=new MerchantFollowupService.ReviewTask();
        rev.expectedVersion=1;rev.reviewNote="与当班人员核对退款单 12 笔";
        assertEquals("REVIEWED",service.review(ctx,id,rev).get("status"));
        assertEquals(409,assertThrows(TenantAccessDeniedException.class,()->service.review(ctx,id,rev)).getCode());
        assertEquals(3L,service.task(ctx,id).get("reviewedBy"));
        assertThrows(TenantAccessDeniedException.class,()->service.task(context(1,9,3,"OWNER"),id));
        assertThrows(TenantAccessDeniedException.class,()->service.task(context(2,2,3,"OWNER"),id));
        db.update("UPDATE saas_ops_rollout SET enabled=0");
        assertTrue(service.tasks(ctx,Long.MAX_VALUE).isEmpty());
        assertThrows(TenantAccessDeniedException.class,()->service.task(ctx,id));
    }

    @Test void onlyAuthorizedSourceAssigneeDomainAndRoleAreAccepted() {
        MerchantFollowupService.CreateTask r=request();
        r.ownerMemberId=5L;
        assertThrows(TenantAccessDeniedException.class,()->service.create(ctx,r));
        r.ownerMemberId=8L;
        assertThrows(TenantAccessDeniedException.class,()->service.create(ctx,r));
        r.ownerMemberId=4L;r.reportId=7L;
        assertThrows(TenantAccessDeniedException.class,()->service.create(ctx,r));
        r.reportId=null;
        assertThrows(IllegalArgumentException.class,()->service.create(ctx,r));
        r.domain="MARKETING";
        assertThrows(TenantAccessDeniedException.class,()->service.create(ctx,r));
        r.domain="INVENTORY";
        assertThrows(TenantAccessDeniedException.class,()->service.create(context(1,2,99,"STAFF"),r));
        assertEquals("INVENTORY",service.create(ctx,r).get("domain"));
    }

    @Test void staffCanOnlyReviewTheirAssignment() {
        db.update("UPDATE v2_saas_member SET role_code='STAFF' WHERE id=4");
        Map<String,Object> row=service.create(ctx,request());
        long id=((Number) row.get("id")).longValue();
        TenantContext assigned=context(1,2,4,"STAFF"), other=context(1,2,8,"STAFF");
        assertTrue(service.tasks(other,Long.MAX_VALUE).isEmpty());
        assertThrows(TenantAccessDeniedException.class,()->service.task(other,id));
        assertThrows(TenantAccessDeniedException.class,()->service.assignees(assigned,"ADVISOR",0));
        assertEquals(id,service.tasks(assigned,Long.MAX_VALUE).get(0).get("id"));
        MerchantFollowupService.ReviewTask review=new MerchantFollowupService.ReviewTask();
        review.expectedVersion=1;review.reviewNote="复核完成";
        assertEquals(4L,service.review(assigned,id,review).get("reviewedBy"));
    }

    @Test void signalsMustHaveVerifiableSourceAndCannotLeakAcrossStores() {
        long now=System.currentTimeMillis();
        db.update("INSERT INTO saas_ops_market_source(tenant_id,saas_store_id,source_key,provider,applicability,license_terms,authorization_ref," +
                "valid_from_ms,valid_until_ms,created_by,authorized) VALUES (1,2,'public','provider','local','internal','license',0,?,3,1)",now+500000);
        String insert="INSERT INTO saas_ops_market_signal(source_id,created_by,external_key,tenant_id,saas_store_id,kind,summary,provider,source_ref,applicability,"+
                "license_terms,collected_at_ms,expires_at_ms,authorized) VALUES(1,3,?,?,?,?,?,?,?,?,?,?,?,?)";
        for(int i=0;i<6;i++) db.update(insert,"row"+i,1,i==4?3:2,"WEATHER","test",i==5?"":"provider","source:id","local area","internal",
                i==3?now+100000:now-200000,i==1?now-50000:now+200000,i==2?0:1);
        List<Map<String,Object>> live=service.signals(ctx,false,Long.MAX_VALUE);
        assertEquals(1,live.size());assertEquals("CURRENT",live.get(0).get("freshness"));
        List<Map<String,Object>> all=service.signals(ctx,true,Long.MAX_VALUE);
        assertEquals(2,all.size());assertEquals("EXPIRED",all.get(0).get("freshness"));
        assertEquals("provider",all.get(0).get("provider"));
    }

    @Test void merchantHttpFlowReturnsPersistedReceipt() throws Exception {
        TenantContextResolver resolver=mock(TenantContextResolver.class);
        when(resolver.resolveForAdmin(20,2L,null)).thenReturn(ctx);
        EntitlementService entitlement=mock(EntitlementService.class);
        MockMvc mvc=MockMvcBuilders.standaloneSetup(new MerchantFollowupController(resolver,entitlement,service,null,null,true)).build();
        String base="/api/saas/v1/operations/tasks";
        String body=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(request());
        mvc.perform(post(base).param("saasStoreId","2").requestAttr(SysInterceptor.ATTR_ADMIN_ID,20)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.task.id").value(1)).andExpect(jsonPath("$.task.status").value("OPEN"));
        mvc.perform(post(base+"/1/review").param("saasStoreId","2").requestAttr(SysInterceptor.ATTR_ADMIN_ID,20)
                .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":1,\"reviewNote\":\"checked\"}"))
                .andExpect(jsonPath("$.task.version").value(2));
        mvc.perform(get(base+"/1").param("saasStoreId","2").requestAttr(SysInterceptor.ATTR_ADMIN_ID,20))
                .andExpect(jsonPath("$.task.reviewNote").value("checked")).andExpect(jsonPath("$.task.status").value("REVIEWED"));
        mvc.perform(get(base).param("saasStoreId","2")).andExpect(jsonPath("$.code").value(401));
    }

    @Test void disabledFeatureMissingIdentityAndMismatchedContextBlockAccess() {
        TenantContextResolver resolver=mock(TenantContextResolver.class);
        EntitlementService entitlement=mock(EntitlementService.class);
        MockHttpServletRequest req=new MockHttpServletRequest();
        MerchantFollowupController off=new MerchantFollowupController(resolver,entitlement,service,null,null,false);
        assertEquals(401,assertThrows(TenantAccessDeniedException.class,()->off.tasks(req,2L,30)).getCode());
        req.setAttribute(SysInterceptor.ATTR_ADMIN_ID,20);
        assertEquals(503,assertThrows(TenantAccessDeniedException.class,()->off.tasks(req,2L,30)).getCode());
        MerchantFollowupController on=new MerchantFollowupController(resolver,entitlement,service,null,null,true);
        when(resolver.resolveForAdmin(20,9L,null)).thenReturn(ctx);
        assertEquals(403,assertThrows(TenantAccessDeniedException.class,()->on.tasks(req,9L,30)).getCode());
        when(resolver.resolveForAdmin(20,2L,null)).thenReturn(ctx);
        on.tasks(req,2L,30);
        verify(entitlement).requireFeature(1L,2L,"ai.diagnosis.run");
    }
private <T> T inTransaction(T target) {
        org.springframework.aop.framework.ProxyFactory proxy=new org.springframework.aop.framework.ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(db.getDataSource()),
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        @SuppressWarnings("unchecked") T wrapped=(T)proxy.getProxy();
        return wrapped;
    }

    @Test void workflowResumesAndRequiresVerifiedProposalBeforeFinalReview() {
        @SuppressWarnings("unchecked")
        ObjectProvider<MerchantProposalService> provider=mock(ObjectProvider.class);
        MerchantProposalService proposals=mock(MerchantProposalService.class);
        when(provider.getIfAvailable()).thenReturn(proposals);
        Map<String,Object> preview=new java.util.HashMap<>();
        String digest=String.join("",java.util.Collections.nCopies(64,"a"));
        preview.put("status","PENDING");preview.put("version",4);preview.put("confirmationDigest",digest);
        when(proposals.detail(ctx,"proposal-42")).thenReturn(preview);
        MerchantWorkflowService workflows=inTransaction(new MerchantWorkflowService(db,service,provider));
        long id=((Number)service.create(ctx,request()).get("id")).longValue();
        MerchantWorkflowService.Start create=new MerchantWorkflowService.Start();
        create.expectedVersion=1;create.requestKey="start-workflow-001";
        MerchantWorkflowService.Step a=new MerchantWorkflowService.Step(),b=new MerchantWorkflowService.Step();
        a.title="核对证据";b.title="核验已批准的变更";b.proposalId="proposal-42";
        create.steps=java.util.Arrays.asList(a,b);
        assertEquals(1,workflows.start(ctx,id,create).get("nextStep"));
        assertEquals(1,workflows.start(ctx,id,create).get("nextStep"));
        MerchantWorkflowService.Complete cmd=new MerchantWorkflowService.Complete();
        cmd.requestKey="complete-first-001";cmd.expectedVersion=2;cmd.evidence="report 6";
        assertThrows(TenantAccessDeniedException.class,()->workflows.complete(ctx,id,2,cmd));
        assertEquals(2,workflows.complete(ctx,id,1,cmd).get("nextStep"));
        assertEquals(2,workflows.complete(ctx,id,1,cmd).get("nextStep"));
        MerchantWorkflowService restarted=inTransaction(new MerchantWorkflowService(db,service,provider));
        assertEquals(2,restarted.resume(ctx,id).get("nextStep"));
        assertThrows(TenantAccessDeniedException.class,()->restarted.resume(context(1,9,3,"OWNER"),id));
        MerchantFollowupService.ReviewTask review=new MerchantFollowupService.ReviewTask();
        review.expectedVersion=3;review.reviewNote="复盘";
        assertThrows(TenantAccessDeniedException.class,()->service.review(ctx,id,review));
        cmd.expectedVersion=3;cmd.requestKey="complete-second-002";cmd.evidence="提案回执";
        assertThrows(TenantAccessDeniedException.class,()->restarted.complete(ctx,id,2,cmd));
        preview.put("status","EXECUTED");preview.put("version",7);preview.put("readback",java.util.Collections.singletonMap("priceFen",123));
        assertThrows(TenantAccessDeniedException.class,()->restarted.complete(ctx,id,2,cmd));
        Map<String,Object> event=new java.util.LinkedHashMap<>(), approval=new java.util.LinkedHashMap<>();
        event.put("event","APPROVED");event.put("snapshot",approval);
        approval.put("confirmedVersion",4);approval.put("confirmationDigest","wrong");
        preview.put("audit",java.util.Collections.singletonList(event));
        assertThrows(TenantAccessDeniedException.class,()->restarted.complete(ctx,id,2,cmd));
        approval.put("confirmationDigest",digest);
        preview.put("version",6);
        assertEquals("STEPS_COMPLETED",restarted.complete(ctx,id,2,cmd).get("state"));
        review.expectedVersion=4;
        assertEquals("REVIEWED",service.review(ctx,id,review).get("status"));
    }

    @Test void workflowRollsBackInvalidSetupAndCanCancelWithRecordedReason() {
        @SuppressWarnings("unchecked") ObjectProvider<MerchantProposalService> provider=mock(ObjectProvider.class);
        MerchantWorkflowService workflows=inTransaction(new MerchantWorkflowService(db,service,provider));
        long id=((Number)service.create(ctx,request()).get("id")).longValue();
        MerchantWorkflowService.Start start=new MerchantWorkflowService.Start();
        start.requestKey="workflow-invalid-001";start.expectedVersion=1;
        MerchantWorkflowService.Step one=new MerchantWorkflowService.Step(),two=new MerchantWorkflowService.Step();
        one.title="核对";start.steps=java.util.Arrays.asList(one,two);
        assertThrows(IllegalArgumentException.class,()->workflows.start(ctx,id,start));
        assertEquals("NOT_STARTED",workflows.resume(ctx,id).get("state"));
        two.title="记录结果";workflows.start(ctx,id,start);
        MerchantWorkflowService.Complete cancel=new MerchantWorkflowService.Complete();
        cancel.expectedVersion=2;cancel.requestKey="cancel-workflow";cancel.evidence="原数据已更正";
        assertEquals("CANCELLED",workflows.cancel(ctx,id,cancel).get("state"));
        cancel.expectedVersion=3;
        assertThrows(TenantAccessDeniedException.class,()->workflows.complete(ctx,id,1,cancel));
    }

    @Test void ownerCanRegisterIngestReadRevokeMarketSourceOverHttp() throws Exception {
        MerchantMarketService market=inTransaction(new MerchantMarketService(db,service));
        TenantContextResolver resolver=mock(TenantContextResolver.class);
        when(resolver.resolveForAdmin(20,2L,null)).thenReturn(ctx);
        MockMvc mvc=MockMvcBuilders.standaloneSetup(new MerchantFollowupController(resolver,mock(EntitlementService.class),service,null,market,true)).build();
        String path="/api/saas/v1/operations";
        long now=System.currentTimeMillis();
        MerchantMarketService.Source source=new MerchantMarketService.Source();
        source.sourceKey="feed-1";source.provider="许可提供者";source.authorizationRef="contract-15";source.applicability="本店所在城区";
        source.licenseTerms="仅内部查看";source.validFromMs=now-100000;source.validUntilMs=now+100000;source.authorizationConfirmed=true;
        com.fasterxml.jackson.databind.ObjectMapper json=new com.fasterxml.jackson.databind.ObjectMapper();
        mvc.perform(post(path+"/market-sources").requestAttr(SysInterceptor.ATTR_ADMIN_ID,20).param("saasStoreId","2")
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(source))).andExpect(jsonPath("$.source.id").value(1));
        MerchantMarketService.Signal signal=new MerchantMarketService.Signal();signal.kind="WEATHER";
        signal.sourceId=1L;signal.summary="公开天气记录";signal.sourceRef="weather:117";signal.externalKey="w117";
        signal.collectedAtMs=now-10000;signal.expiresAtMs=now+50000;
        mvc.perform(post(path+"/market-signals").requestAttr(SysInterceptor.ATTR_ADMIN_ID,20).param("saasStoreId","2")
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(signal))).andExpect(jsonPath("$.signal.id").value(1));
        assertEquals(1L,market.ingest(ctx,signal).get("id"));
        mvc.perform(get(path+"/market-signals").requestAttr(SysInterceptor.ATTR_ADMIN_ID,20).param("saasStoreId","2"))
                .andExpect(jsonPath("$.items[0].provider").value("许可提供者")).andExpect(jsonPath("$.items[0].freshness").value("CURRENT"));
        signal.summary="变更内容";
        assertEquals(409,assertThrows(TenantAccessDeniedException.class,()->market.ingest(ctx,signal)).getCode());
        signal.externalKey="w118";signal.expiresAtMs=now+200000;
        assertThrows(IllegalArgumentException.class,()->market.ingest(ctx,signal));
        assertThrows(TenantAccessDeniedException.class,()->market.revoke(context(1,2,4,"MANAGER"),1L));
        mvc.perform(post(path+"/market-sources/1/revoke").requestAttr(SysInterceptor.ATTR_ADMIN_ID,20).param("saasStoreId","2"))
                .andExpect(jsonPath("$.source.authorized").value(0));
        assertTrue(service.signals(ctx,true,Long.MAX_VALUE).isEmpty());
        assertThrows(TenantAccessDeniedException.class,()->market.ingest(ctx,signal));
    }


@Test void workflowConsumesActualExpenseProposalOnlyAfterHumanConfirmedOriginalPreview() throws Exception {
        String ddl=org.springframework.util.StreamUtils.copyToString(
                new ClassPathResource("db/migration/V202__merchant_operations.sql").getInputStream(),
                java.nio.charset.StandardCharsets.UTF_8);
        ddl=ddl.substring(0,ddl.indexOf("-- Preserve a write-history counter"))
                .replace(" CHARACTER SET ascii COLLATE ascii_bin","").replace(" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4","");
        for(String statement:ddl.split(";")) if(!statement.trim().isEmpty()) db.execute(statement);
        CapabilityRegistry registry=mock(CapabilityRegistry.class);
        when(registry.requireCurrent(any(),anyString(),any())).thenReturn(1);
        doCallRealMethod().when(registry).validateArguments(anyString(),any());
        com.fasterxml.jackson.databind.ObjectMapper json=new com.fasterxml.jackson.databind.ObjectMapper();
        com.lanf.service.IAdminShopAccessService grants=mock(com.lanf.service.IAdminShopAccessService.class);
        when(grants.listAccessibleShopIds(20)).thenReturn(java.util.Collections.singleton(1));
        MerchantActionDomains domains=new MerchantActionDomains(db,mock(com.lanf.inventory.service.InventoryService.class),
                new MerchantExpenseService(db),mock(com.lanf.service.DishMenuPushService.class),grants,registry,json,java.util.Collections.emptyList());
        MerchantAttemptAudit attempts=new MerchantAttemptAudit(db,new org.springframework.jdbc.datasource.DataSourceTransactionManager(db.getDataSource()));
        com.lanf.saas.operations.MerchantConfirmationProof proof=new com.lanf.saas.operations.MerchantConfirmationProof(
                new com.lanf.security.JwtTokenService("a-test-only-secret-of-at-least-32-bytes",null));
        MerchantProposalService proposalService=inTransaction(new MerchantProposalService(db,registry,domains,attempts,proof));
        @SuppressWarnings("unchecked") ObjectProvider<MerchantProposalService> provider=mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(proposalService);
        Map<String,Object> create=new java.util.LinkedHashMap<>();
        create.put("actionId","expense.create");create.put("idempotencyKey","draft-expense-917");
        Map<String,Object> args=new java.util.LinkedHashMap<>();
        args.put("amountFen",913);args.put("category","RENT");args.put("businessDate","2026-11-23");create.put("arguments",args);
        Map<String,Object> proposal=proposalService.create(ctx,create);
        String proposalId=(String)proposal.get("id");
        TenantContextResolver resolver=mock(TenantContextResolver.class);
        when(resolver.resolveForAdmin(20,2L,null)).thenReturn(ctx);
        MockMvc http=MockMvcBuilders.standaloneSetup(new com.lanf.saas.operations.MerchantProposalController(resolver,proposalService)).build();
        String path="/api/saas/v1/operations/proposals/"+proposalId;
        EntitlementService eventEntitlement=mock(EntitlementService.class);
        when(eventEntitlement.checkFeature(1L,2L,"ai.diagnosis.run")).thenReturn(
                com.lanf.saas.entitlement.service.EntitlementDecision.allow("ai.diagnosis.run","AI","ACTIVE","GRANTED"));
        MerchantWorkflowEvents events=new MerchantWorkflowEvents(db,eventEntitlement,json);
        String session="Bearer test-session-917";
        String response=http.perform(get(path).requestAttr(SysInterceptor.ATTR_ADMIN_ID,20)
                .requestAttr("authenticatedMerchantSession",session).header("X-Saas-Store-Id","2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.proposal.confirmationProof").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        com.fasterxml.jackson.databind.JsonNode preview=json.readTree(response).get("proposal");
        MerchantWorkflowService workflows=inTransaction(new MerchantWorkflowService(db,service,provider));
        long id=((Number)service.create(ctx,request()).get("id")).longValue();
        MerchantWorkflowService.Start start=new MerchantWorkflowService.Start();
        start.expectedVersion=1;start.requestKey="workflow-expense-917";
        MerchantWorkflowService.Step one=new MerchantWorkflowService.Step(),two=new MerchantWorkflowService.Step();
        one.title="核对房租费用";two.title="核验费用单";two.proposalId=proposalId;
        start.steps=java.util.Arrays.asList(one,two);workflows.start(ctx,id,start);
        MerchantWorkflowService.Complete step=new MerchantWorkflowService.Complete();
        step.requestKey="check-first-917";step.expectedVersion=2;step.evidence="租金凭证";
        workflows.complete(ctx,id,1,step);
        step.expectedVersion=3;step.requestKey="verify-expense-917";step.evidence="已核对原始提案";
        assertThrows(TenantAccessDeniedException.class,()->workflows.complete(ctx,id,2,step));
        events.poll();
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM saas_ops_workflow_notice",Integer.class).intValue());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM saas_store_expense",Integer.class).intValue());
        Map<String,Object> approve=new java.util.LinkedHashMap<>();
        approve.put("expectedVersion",preview.get("version").asInt());approve.put("confirmationDigest",preview.get("confirmationDigest").asText());
        approve.put("confirmed",true);approve.put("confirmationProof",preview.get("confirmationProof").asText());approve.put("idempotencyKey","human-confirm-917");
        http.perform(post(path+"/approve").requestAttr(SysInterceptor.ATTR_ADMIN_ID,20)
                .requestAttr("authenticatedMerchantSession",session).header("X-Saas-Store-Id","2")
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(approve)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.proposal.status").value("EXECUTED"));
        events.poll();events.poll();
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM saas_ops_workflow_notice",Integer.class).intValue());
        Map<String,Object> executionNotice=workflows.resume(ctx,id);
        assertEquals(2,executionNotice.get("nextStep"));
        assertEquals("READY_TO_VERIFY",((Map<?,?>)((List<?>)executionNotice.get("notices")).get(0)).get("status"));
        assertEquals("STEPS_COMPLETED",workflows.complete(ctx,id,2,step).get("state"));
        assertEquals("STEPS_COMPLETED",workflows.complete(ctx,id,2,step).get("state"));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM saas_store_expense",Integer.class).intValue());
    }


@Test void branchPathsKeepSkippedRecordsAndManualCompensationEvidence() {
        @SuppressWarnings("unchecked") ObjectProvider<MerchantProposalService> provider=mock(ObjectProvider.class);
        MerchantWorkflowService workflows=inTransaction(new MerchantWorkflowService(db,service,provider));
        long id=((Number)service.create(ctx,request()).get("id")).longValue();
        MerchantWorkflowService.Start start=new MerchantWorkflowService.Start();
        start.expectedVersion=1;start.requestKey="branch-flow-test";
        MerchantWorkflowService.Step first=new MerchantWorkflowService.Step(), check=new MerchantWorkflowService.Step(),
                ordinary=new MerchantWorkflowService.Step(), correction=new MerchantWorkflowService.Step();
        first.title="核对订单";check.title="核验异常";check.onIssueStep=4;
        ordinary.title="常规记录";ordinary.onOkStep=5;
        correction.title="记录人工纠正结果";correction.compensatesStep=1;
        start.steps=java.util.Arrays.asList(first,check,ordinary,correction);
        workflows.start(ctx,id,start);
        MerchantWorkflowService.Complete c=new MerchantWorkflowService.Complete();
        c.expectedVersion=2;c.requestKey="first-business-check";c.evidence="报告 6";
        workflows.complete(ctx,id,1,c);
        c.expectedVersion=3;c.requestKey="check-abnormal";c.evidence="复核有出入";c.outcome="ISSUE";
        assertEquals(4,workflows.complete(ctx,id,2,c).get("nextStep"));
        c.expectedVersion=4;c.requestKey="manual-correction";c.evidence="已人工复核并联系当班负责人，记录号 97";c.outcome="OK";
        assertThrows(TenantAccessDeniedException.class,()->workflows.complete(ctx,id,3,c));
        Map<String,Object> progress=workflows.complete(ctx,id,4,c);
        assertEquals("COMPLETED_WITH_SKIPS",progress.get("state"));
        List<?> steps=(List<?>)progress.get("steps");
        assertEquals("ISSUE_AT_STEP_2",((Map<?,?>)steps.get(2)).get("skipReason"));
        assertEquals("MANUAL_COMPENSATION",((Map<?,?>)steps.get(3)).get("kind"));
        assertEquals(1,((Map<?,?>)steps.get(3)).get("compensatesStep"));
        assertEquals("已人工复核并联系当班负责人，记录号 97",((Map<?,?>)steps.get(3)).get("evidence"));
        MerchantFollowupService.CreateTask another=request();another.requestKey="normal-branch-task";
        long normal=((Number)service.create(ctx,another).get("id")).longValue();
        workflows.start(ctx,normal,start);
        c.outcome="OK";c.expectedVersion=2;c.requestKey="normal-step-one";
        workflows.complete(ctx,normal,1,c);
        c.expectedVersion=3;c.requestKey="normal-step-two";
        assertEquals(3,workflows.complete(ctx,normal,2,c).get("nextStep"));
        c.expectedVersion=4;c.requestKey="normal-step-three";
        Map<String,Object> completed=workflows.complete(ctx,normal,3,c);
        assertEquals("COMPLETED_WITH_SKIPS",completed.get("state"));
        assertEquals("OK_AT_STEP_3",((Map<?,?>)((List<?>)completed.get("steps")).get(3)).get("skipReason"));
    }


}
