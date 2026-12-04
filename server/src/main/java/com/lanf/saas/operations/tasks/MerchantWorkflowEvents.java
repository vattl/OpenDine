package com.lanf.saas.operations.tasks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.saas.entitlement.service.EntitlementService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Durable business receipts can invite a member to verify a step. They cannot complete or approve it. */
@Component
@ConditionalOnProperty(name={"opendine.v21.operations.followup.enabled","opendine.v21.operations.followup.events.enabled"},havingValue="true")
public class MerchantWorkflowEvents {
    private final JdbcTemplate db;
    private final EntitlementService entitlement;
    private final ObjectMapper mapper;

    public MerchantWorkflowEvents(JdbcTemplate db,EntitlementService entitlement,ObjectMapper mapper) {
        this.db=db;
        this.entitlement=entitlement;
        this.mapper=mapper;
    }

    @Scheduled(initialDelayString="${opendine.v21.operations.followup.events.delay-ms:60000}",
               fixedDelayString="${opendine.v21.operations.followup.events.delay-ms:60000}")
    public void poll() {
        List<Map<String,Object>> events=db.queryForList(
                "SELECT task.id AS taskId,task.tenant_id AS tenantId,task.saas_store_id AS storeId,s.step_no AS stepNo,"+
                "s.proposal_version AS pinnedVersion,s.proposal_digest AS pinnedDigest,approved.snapshot_json AS approval,"+
                "executed.id AS eventId,proposal.readback_json AS readback FROM saas_ops_step s "+
                "JOIN saas_ops_task task ON task.id=s.task_id AND task.status='OPEN' "+
                "JOIN saas_ops_workflow w ON w.task_id=task.id AND w.cancelled_by IS NULL "+
                "JOIN saas_ops_rollout r ON r.tenant_id=task.tenant_id AND r.saas_store_id=task.saas_store_id AND r.domain=task.domain AND r.enabled=1 "+
                "JOIN v2_saas_tenant tenant ON tenant.id=task.tenant_id AND tenant.status='ACTIVE' "+
                "JOIN v2_saas_store store ON store.id=task.saas_store_id AND store.tenant_id=tenant.id AND store.status='ACTIVE' "+
                "JOIN v2_saas_member sm ON sm.id=task.owner_member_id AND sm.tenant_id=tenant.id AND sm.status='ACTIVE' "+
                "JOIN saas_operation_proposal proposal ON proposal.id=s.proposal_id AND proposal.tenant_id=task.tenant_id "+
                "AND proposal.store_id=task.saas_store_id AND proposal.status='EXECUTED' "+
                "JOIN saas_operation_audit executed ON executed.proposal_id=proposal.id AND executed.event_type='EXECUTED' "+
                "JOIN saas_operation_audit approved ON approved.proposal_id=proposal.id AND approved.event_type='APPROVED' AND approved.version=executed.version-1 "+
                "LEFT JOIN saas_ops_workflow_notice notice ON notice.task_id=task.id AND notice.step_no=s.step_no AND notice.event_id=executed.id "+
                "WHERE notice.event_id IS NULL AND s.completed_by IS NULL AND s.skipped_by IS NULL "+
                "AND (sm.role_code='OWNER' OR EXISTS (SELECT 1 FROM v2_saas_member_store g WHERE g.member_id=sm.id AND g.saas_store_id=store.id)) "+
                "AND NOT EXISTS (SELECT 1 FROM saas_ops_step earlier WHERE earlier.task_id=s.task_id AND earlier.step_no<s.step_no "+
                "AND earlier.completed_by IS NULL AND earlier.skipped_by IS NULL) ORDER BY executed.id,task.id LIMIT 100");
        for(Map<String,Object> event:events) {
            long tenant=((Number)event.get("tenantId")).longValue(), store=((Number)event.get("storeId")).longValue();
            String state=verified(event) && entitlement.checkFeature(tenant,store,"ai.diagnosis.run").isAllowed() ?
                    "READY_TO_VERIFY" : "IGNORED";
            db.update("INSERT INTO saas_ops_workflow_notice(task_id,step_no,event_id,status,created_at_ms) VALUES(?,?,?,?,?) "+
                    "ON DUPLICATE KEY UPDATE event_id=event_id",event.get("taskId"),event.get("stepNo"),event.get("eventId"),state,System.currentTimeMillis());
        }
    }

    private boolean verified(Map<String,Object> event) {
        try {
            String approval=(String)event.get("approval"), receipt=(String)event.get("readback");
            if(approval==null || receipt==null) return false;
            JsonNode original=mapper.readTree(approval), readback=mapper.readTree(receipt);
            return original!=null && readback!=null && readback.isObject() && readback.size()>0 &&
                    original.path("confirmedVersion").isIntegralNumber() &&
                    original.path("confirmedVersion").asInt()==((Number)event.get("pinnedVersion")).intValue() &&
                    original.path("confirmationDigest").isTextual() &&
                    original.path("confirmationDigest").asText().equals(event.get("pinnedDigest"));
        } catch (IOException invalidReceipt) { return false; }
    }
}
