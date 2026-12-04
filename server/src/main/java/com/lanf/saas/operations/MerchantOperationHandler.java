package com.lanf.saas.operations;

import com.lanf.saas.tenant.service.TenantContext;
import java.util.Map;

/** Spring discovers typed, deployed business actions. Credentials are never proposal arguments. */
public interface MerchantOperationHandler {
    String actionId();
    void validate(TenantContext ctx, Map<String,Object> arguments);
    default Map<String,Object> resourceVersion(TenantContext ctx,Map<String,Object> arguments) { return java.util.Collections.emptyMap(); }
    default Map<String,Object> authorize(TenantContext ctx, String proposalId, int version, String terminal, String token) { return java.util.Collections.emptyMap(); }
    Map<String,Object> execute(TenantContext ctx, String proposalId, Map<String,Object> arguments);
}
