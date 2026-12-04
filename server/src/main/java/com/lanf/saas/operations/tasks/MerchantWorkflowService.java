package com.lanf.saas.operations.tasks;

import com.lanf.saas.operations.MerchantProposalService;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class MerchantWorkflowService {
    private final JdbcTemplate db;
    private final MerchantFollowupService tasks;
    private final ObjectProvider<MerchantProposalService> proposals;

    public MerchantWorkflowService(JdbcTemplate db, MerchantFollowupService tasks, ObjectProvider<MerchantProposalService> proposals) {
        this.db=db;
        this.tasks=tasks;
        this.proposals=proposals;
    }

    @Transactional
    public Map<String,Object> start(TenantContext ctx,long id,Start req) {
        MerchantFollowupService.requireManager(ctx);
        if (req==null || req.steps==null || req.steps.size()<2 || req.steps.size()>20)
            throw new IllegalArgumentException("请提供 2 至 20 个有序步骤");
        validateRequest(req.expectedVersion,req.requestKey);
        Map<String,Object> task=lock(ctx,id);
        List<Map<String,Object>> existing=db.queryForList("SELECT request_key AS requestKey, created_by AS createdBy " +
                "FROM saas_ops_workflow WHERE task_id=?",id);
        if (!existing.isEmpty()) {
            Map<String,Object> header=existing.get(0);
            List<Map<String,Object>> steps=steps(id);
            if (!req.requestKey.equals(header.get("requestKey")) || !ctx.getMemberId().equals(header.get("createdBy"))
                    || steps.size()!=req.steps.size()) throw conflict();
            for(int i=0;i<steps.size();i++) {
                Step step=req.steps.get(i);
                if(step==null || !Objects.equals(steps.get(i).get("title"),title(step)) ||
                        !Objects.equals(steps.get(i).get("proposalId"),step.proposalId) ||
                        !Objects.equals(steps.get(i).get("onIssueStep"),step.onIssueStep) ||
                        !Objects.equals(steps.get(i).get("onOkStep"),step.onOkStep) ||
                        !Objects.equals(steps.get(i).get("compensatesStep"),step.compensatesStep)) throw conflict();
            }
            return snapshot(task,steps);
        }
        checkOpen(task,req.expectedVersion);
        db.update("INSERT INTO saas_ops_workflow(task_id,request_key,created_by) VALUES(?,?,?)",id,req.requestKey,ctx.getMemberId());
        java.util.Set<String> references=new java.util.HashSet<>();
        for(int i=0;i<req.steps.size();i++) {
            Step spec=req.steps.get(i);
            if(spec==null) throw new IllegalArgumentException("步骤不能为空");
            if(!validNext(spec.onIssueStep,i+1,req.steps.size()) || !validNext(spec.onOkStep,i+1,req.steps.size()))
                throw new IllegalArgumentException("分支须指向后续步骤或结束位置");
            if(spec.compensatesStep!=null && (spec.compensatesStep<1 || spec.compensatesStep>=i+1 || spec.proposalId!=null))
                throw new IllegalArgumentException("人工补偿须关联之前的步骤");
            Integer version=null;
            String digest=null;
            if(spec.proposalId!=null) {
                if(!references.add(spec.proposalId)) throw new IllegalArgumentException("同一提案不能绑定多个步骤");
                Map<String,Object> proposal=proposal(ctx,spec.proposalId);
                if(!"PENDING".equals(proposal.get("status"))) throw conflict();
                version=((Number)proposal.get("version")).intValue();
                Object previewDigest=proposal.get("confirmationDigest");
                if(!(previewDigest instanceof String) || !((String)previewDigest).matches("[A-Fa-f0-9]{64}"))
                    throw new TenantAccessDeniedException(409,"请重新预览提案");
                digest=(String)previewDigest;
            }
            db.update("INSERT INTO saas_ops_step(task_id,step_no,title,proposal_id,proposal_version,proposal_digest,step_kind,on_issue_step,on_ok_step,compensates_step) VALUES(?,?,?,?,?,?,?,?,?,?)",
                    id,i+1,title(spec),spec.proposalId,version,digest,spec.compensatesStep!=null?"MANUAL_COMPENSATION":spec.proposalId!=null?"PROPOSAL":"CHECK",spec.onIssueStep,spec.onOkStep,spec.compensatesStep);
        }
        bump(id,req.expectedVersion);
        return resume(ctx,id);
    }

    @Transactional(readOnly=true)
    public Map<String,Object> resume(TenantContext ctx,long id) {
        Map<String,Object> task=tasks.task(ctx,id);
        return snapshot(task,steps(id));
    }

    @Transactional
    public Map<String,Object> complete(TenantContext ctx,long id,int no,Complete req) {
        if(req==null) throw new IllegalArgumentException("缺少步骤结果");
        validateRequest(req.expectedVersion,req.requestKey);
        String evidence=MerchantFollowupService.field(req.evidence,512,"步骤依据");
        String outcome=req.outcome==null?"OK":req.outcome;
        if(!"OK".equals(outcome) && !"ISSUE".equals(outcome)) throw new IllegalArgumentException("步骤结果无效");
        Map<String,Object> task=lock(ctx,id);
        List<Map<String,Object>> rows=steps(id);
        if(no<1 || no>rows.size()) throw new TenantAccessDeniedException(404,"步骤不存在");
        Map<String,Object> selected=rows.get(no-1);
        if(selected.get("completedBy")!=null) {
            int prior=db.queryForObject("SELECT COUNT(*) FROM saas_ops_step WHERE task_id=? AND step_no=? AND completion_key=?",
                    Integer.class,id,no,req.requestKey);
            if(prior==1 && ctx.getMemberId().equals(selected.get("completedBy")) && evidence.equals(selected.get("evidence")) && outcome.equals(selected.get("outcome")))
                return snapshot(task,rows);
            throw conflict();
        }
        checkOpen(task,req.expectedVersion);
        if (cancelled(id)) throw conflict();
        if(selected.get("skippedBy")!=null) throw conflict();
        for(int i=0;i<no-1;i++) {
            if(rows.get(i).get("completedBy")==null && rows.get(i).get("skippedBy")==null)
                throw new TenantAccessDeniedException(409,"请先完成前一步骤");
        }
        if(selected.get("compensatesStep") instanceof Number) {
            int target=((Number)selected.get("compensatesStep")).intValue();
            if(rows.get(target-1).get("completedBy")==null) throw new TenantAccessDeniedException(409,"待补偿的原步骤尚未发生");
        }
        if(db.queryForObject("SELECT COUNT(*) FROM saas_ops_step WHERE task_id=? AND completion_key=?",
                Integer.class,id,req.requestKey)>0) throw conflict();
        if(selected.get("proposalId")!=null) {
            Map<String,Object> proposal=proposal(ctx,(String)selected.get("proposalId"));
            int expected=((Number)selected.get("proposalVersion")).intValue();
            Object raw=proposal.get("readback");
            String digest=db.queryForObject("SELECT proposal_digest FROM saas_ops_step WHERE task_id=? AND step_no=?",String.class,id,no);
            if(!"EXECUTED".equals(proposal.get("status")) || !(raw instanceof Map) || ((Map<?,?>)raw).isEmpty()
                    || !hasApproval(proposal.get("audit"),expected,digest))
                throw new TenantAccessDeniedException(409,"原提案尚无匹配的执行回执");
        }
        db.update("UPDATE saas_ops_step SET completed_by=?,completed_at_ms=?,completion_key=?,evidence=?,outcome=? WHERE task_id=? AND step_no=?",
                ctx.getMemberId(),System.currentTimeMillis(),req.requestKey,evidence,outcome,id,no);
        Object nextStep=selected.get("ISSUE".equals(outcome)?"onIssueStep":"onOkStep");
        if(nextStep instanceof Number) {
            int next=((Number)nextStep).intValue();
            db.update("UPDATE saas_ops_step SET skipped_by=?,skip_reason=? WHERE task_id=? AND step_no>? AND step_no<? AND completed_by IS NULL",
                    ctx.getMemberId(),outcome+"_AT_STEP_"+no,id,no,next);
        }
        bump(id,req.expectedVersion);
        return resume(ctx,id);
    }

    @Transactional
    public Map<String,Object> cancel(TenantContext ctx,long id,Complete req) {
        MerchantFollowupService.requireManager(ctx);
        if(req==null) throw new IllegalArgumentException("缺少取消理由");
        validateRequest(req.expectedVersion,req.requestKey);
        String reason=MerchantFollowupService.field(req.evidence,512,"取消理由");
        Map<String,Object> task=lock(ctx,id);
        if(db.queryForObject("SELECT COUNT(*) FROM saas_ops_workflow WHERE task_id=? AND cancelled_by=? AND cancel_key=? AND cancel_note=?",
                Integer.class,id,ctx.getMemberId(),req.requestKey,reason)>0) return resume(ctx,id);
        checkOpen(task,req.expectedVersion);
        int changed=db.update("UPDATE saas_ops_workflow SET cancelled_by=?,cancelled_at_ms=?,cancel_note=?,cancel_key=? WHERE task_id=? AND cancelled_by IS NULL " +
                "AND EXISTS (SELECT 1 FROM saas_ops_step s WHERE s.task_id=? AND s.completed_by IS NULL AND s.skipped_by IS NULL)",
                ctx.getMemberId(),System.currentTimeMillis(),reason,req.requestKey,id,id);
        if(changed!=1) throw conflict();
        bump(id,req.expectedVersion);
        return resume(ctx,id);
    }

    private boolean cancelled(long id) {
        return db.queryForObject("SELECT COUNT(*) FROM saas_ops_workflow WHERE task_id=? AND cancelled_by IS NOT NULL",Integer.class,id)>0;
    }

    private static boolean hasApproval(Object audit,int version,String digest) {
        if(!(audit instanceof List) || digest==null) return false;
        for(Object entry:(List<?>)audit) {
            if(!(entry instanceof Map)) continue;
            Map<?,?> event=(Map<?,?>)entry;
            if(!"APPROVED".equals(event.get("event")) || !(event.get("snapshot") instanceof Map)) continue;
            Map<?,?> snapshot=(Map<?,?>)event.get("snapshot");
            Object confirmed=snapshot.get("confirmedVersion");
            if(confirmed instanceof Number && ((Number)confirmed).intValue()==version && digest.equals(snapshot.get("confirmationDigest"))) return true;
        }
        return false;
    }

    private Map<String,Object> lock(TenantContext ctx,long id) {
        List<Long> ids=db.queryForList("SELECT id FROM saas_ops_task WHERE tenant_id=? AND saas_store_id=? AND id=? FOR UPDATE",
                Long.class,ctx.getTenantId(),ctx.getSaasStoreId(),id);
        if(ids.isEmpty()) throw new TenantAccessDeniedException(404,"找不到可访问的任务");
        return tasks.task(ctx,id);
    }
    private Map<String,Object> proposal(TenantContext ctx,String id) {
        if(id.trim().isEmpty() || id.length()>64) throw new IllegalArgumentException("提案编号无效");
        MerchantProposalService service=proposals.getIfAvailable();
        if(service==null) throw new TenantAccessDeniedException(503,"提案回读服务不可用");
        return service.detail(ctx,id);
    }
    private void bump(long id,int version) {
        if(db.update("UPDATE saas_ops_task SET version=version+1 WHERE id=? AND version=? AND status='OPEN'",id,version)!=1)
            throw conflict();
    }
    private static void checkOpen(Map<String,Object> task,int version) {
        if(!"OPEN".equals(task.get("status")) || ((Number)task.get("version")).intValue()!=version) throw conflict();
    }
    private static boolean validNext(Integer next,int current,int size) {return next==null || next>current && next<=size+1;}
    private static String title(Step step) {return MerchantFollowupService.field(step.title,160,"步骤名称");}
    static void validateRequest(Integer version,String key) {
        if(version==null || version<1 || key==null || !key.matches("[A-Za-z0-9_-]{8,64}")) throw new IllegalArgumentException("版本或请求标识无效");
    }
    private static TenantAccessDeniedException conflict() {return new TenantAccessDeniedException(409,"任务已更改，请重新读取进度");}
    private List<Map<String,Object>> steps(long id) {
        return db.queryForList("SELECT step_no AS stepNo,title,proposal_id AS proposalId,proposal_version AS proposalVersion," +
                "step_kind AS kind,on_issue_step AS onIssueStep,on_ok_step AS onOkStep,compensates_step AS compensatesStep,outcome,skipped_by AS skippedBy,skip_reason AS skipReason," +
                "completed_by AS completedBy,completed_at_ms AS completedAtMs,evidence FROM saas_ops_step WHERE task_id=? ORDER BY step_no",id);
    }
    private Map<String,Object> snapshot(Map<String,Object> task,List<Map<String,Object>> steps) {
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("task",task);
        result.put("steps",steps);
        result.put("notices",db.queryForList("SELECT n.step_no AS stepNo,n.event_id AS eventId,n.status,n.created_at_ms AS createdAtMs " +
                "FROM saas_ops_workflow_notice n JOIN saas_ops_step s ON s.task_id=n.task_id AND s.step_no=n.step_no JOIN saas_ops_workflow w ON w.task_id=n.task_id WHERE n.task_id=? AND n.status='READY_TO_VERIFY' AND s.completed_by IS NULL AND s.skipped_by IS NULL AND w.cancelled_by IS NULL ORDER BY n.step_no",task.get("id")));
        result.put("nextStep",steps.stream().filter(s->s.get("completedBy")==null && s.get("skippedBy")==null).map(s->s.get("stepNo")).findFirst().orElse(null));
        result.put("state",steps.isEmpty()?"NOT_STARTED":result.get("nextStep")==null?"STEPS_COMPLETED":"IN_PROGRESS");
        if("STEPS_COMPLETED".equals(result.get("state")) && steps.stream().anyMatch(s->s.get("skippedBy")!=null))
            result.put("state","COMPLETED_WITH_SKIPS");
        if(!steps.isEmpty()) {
            List<Map<String,Object>> cancelled=db.queryForList("SELECT cancelled_by AS cancelledBy,cancelled_at_ms AS cancelledAtMs,cancel_note AS reason " +
                    "FROM saas_ops_workflow WHERE task_id=? AND cancelled_by IS NOT NULL",task.get("id"));
            if(!cancelled.isEmpty()) {
                result.put("state","CANCELLED");
                result.put("nextStep",null);
                result.put("cancellation",cancelled.get(0));
            }
        }
        return result;
    }

    public static class Start {public Integer expectedVersion; public String requestKey; public List<Step> steps;}
    public static class Step {public String title,proposalId; public Integer onIssueStep,onOkStep,compensatesStep;}
    public static class Complete {public Integer expectedVersion; public String requestKey,evidence,outcome;}
}
