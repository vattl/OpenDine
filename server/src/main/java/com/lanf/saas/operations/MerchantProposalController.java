package com.lanf.saas.operations;

import com.lanf.common.ApiException;
import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;

@RestController
@RequestMapping("/api/saas/v1/operations/proposals")
public class MerchantProposalController {
    private final TenantContextResolver resolver;
    private final MerchantProposalService proposals;

    public MerchantProposalController(TenantContextResolver resolver, MerchantProposalService proposals) {
        this.resolver=resolver;
        this.proposals=proposals;
    }

    @GetMapping
    public R list(HttpServletRequest request) { return R.ok().put("items", proposals.list(scope(request))); }
    @GetMapping("/{id}")
    public R detail(HttpServletRequest request,@PathVariable String id) { return R.ok().put("proposal",proposals.preview(scope(request),id,sessionBinding(request))); }
    @PostMapping
    public R create(HttpServletRequest request,@RequestBody Map<String,Object> body) {
        return R.ok().put("proposal",proposals.create(scope(request),body));
    }
    @PostMapping("/{id}/{command:revise|approve|reject}")
    public R change(HttpServletRequest request,@PathVariable String id,@PathVariable String command,@RequestBody Map<String,Object> body) {
        return R.ok().put("proposal",proposals.change(scope(request),id,command,body,
                request.getHeader("X-Terminal-Id"), request.getHeader("X-Approval-Token"),sessionBinding(request)));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public org.springframework.http.ResponseEntity<R> registryError(ResponseStatusException ex) {
        int status=ex.getStatus().value();
        return org.springframework.http.ResponseEntity.status(status).body(R.error(status,ex.getReason()).put("error","CAPABILITY_UNAVAILABLE"));
    }

    private String sessionBinding(HttpServletRequest request) {
        Object session=request.getAttribute("authenticatedMerchantSession");
        return session instanceof String ? MerchantProposalService.hash((String)session) : null;
    }

    private TenantContext scope(HttpServletRequest req) {
        Object principal=req.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        if (!(principal instanceof Integer)) throw new ApiException(401,"OPERATION_AUTH_REQUIRED","请登录商户后台");
        String store=req.getHeader("X-Saas-Store-Id");
        String shop=req.getHeader("X-Shop-Id");
        try {
            if (store==null || !store.matches("[1-9][0-9]{0,18}") || (shop!=null && !shop.matches("[1-9][0-9]{0,9}")))
                throw OperationJson.invalid("请选择有效的当前门店");
            TenantContext ctx=resolver.resolveForAdmin((Integer)principal,Long.valueOf(store),shop==null?null:Integer.valueOf(shop));
            if (ctx==null || ctx.getMemberId()==null || ctx.getTenantId()==null || !Long.valueOf(store).equals(ctx.getSaasStoreId())
                    || !principal.equals(ctx.getAdminId())) throw new ApiException(403,"OPERATION_STORE_DENIED","缺少门店授权");
            return ctx;
        } catch (TenantAccessDeniedException e) {
            throw new ApiException(403,"OPERATION_STORE_DENIED","门店不在授权范围内");
        } catch (NumberFormatException e) { throw OperationJson.invalid("门店编号超出范围"); }
    }
}
