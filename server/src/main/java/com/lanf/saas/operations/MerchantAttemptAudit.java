package com.lanf.saas.operations;

import com.lanf.common.ApiException;
import com.lanf.saas.tenant.service.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

@Service
public class MerchantAttemptAudit {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate independent;
    public MerchantAttemptAudit(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc=jdbc;
        this.independent=new TransactionTemplate(transactions);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    void failed(TenantContext ctx,String id,String action,String command,Map<String,Object> request,RuntimeException ex) {
        final String error=ex instanceof ApiException ? ((ApiException)ex).getErrorCode() :
                ex instanceof ResponseStatusException ? "CAPABILITY_" + ((ResponseStatusException)ex).getStatus().value() : "OPERATION_FAILED";
        int status=ex instanceof ApiException ? ((ApiException)ex).getHttpStatus() :
                ex instanceof ResponseStatusException ? ((ResponseStatusException)ex).getStatus().value() : 500;
        Object expected=request==null?null:request.get("expectedVersion");
        Integer version=expected instanceof Integer?(Integer)expected:null;
        String event=status==401 || status==403?"DENIED":"FAILED";
        Runnable persist=()->independent.execute(t->{
            jdbc.update("INSERT INTO saas_operation_attempt(tenant_id,store_id,actor_id,proposal_id,action_id,command_name,expected_version,error_code,event_type) "
                            + "VALUES (?,?,?,?,?,?,?,?,?)",ctx.getTenantId(),ctx.getSaasStoreId(),ctx.getAdminId(),
                    id!=null && id.length()==36?id:null,action!=null && action.matches("[A-Za-z0-9.]{1,64}")?action:null,command,version,error,event);
            return null;
        });
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int outcome) { persist.run(); }
            });
        } else { persist.run(); }
    }
}
