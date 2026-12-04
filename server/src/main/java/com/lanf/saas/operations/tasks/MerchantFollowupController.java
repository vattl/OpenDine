package com.lanf.saas.operations.tasks;

import com.lanf.entity.R;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.saas.entitlement.service.EntitlementDeniedException;
import com.lanf.saas.entitlement.service.EntitlementService;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/saas/v1/operations")
public class MerchantFollowupController {
    private final TenantContextResolver resolver;
    private final EntitlementService entitlement;
    private final MerchantFollowupService service;
    private final boolean enabled;
    private final MerchantWorkflowService workflows;
    private final MerchantMarketService market;

    public MerchantFollowupController(TenantContextResolver resolver, EntitlementService entitlement, MerchantFollowupService service,
                                     MerchantWorkflowService workflows, MerchantMarketService market,
                                     @Value("${opendine.v21.operations.followup.enabled:false}") boolean enabled) {
        this.resolver=resolver;
        this.entitlement=entitlement;
        this.service=service;
        this.enabled=enabled;
        this.workflows=workflows;
        this.market=market;
    }

    private TenantContext context(HttpServletRequest req, Long store) {
        Object admin=req.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        if (!(admin instanceof Number)) throw new TenantAccessDeniedException(401,"请重新登录");
        if (!enabled) throw new TenantAccessDeniedException(503,"经营跟进尚未开放");
        if (store == null || store <= 0) throw new IllegalArgumentException("请选择门店");
        TenantContext ctx=resolver.resolveForAdmin(((Number)admin).intValue(),store,null);
        if (!store.equals(ctx.getSaasStoreId()) || ctx.getTenantId()==null || ctx.getMemberId()==null)
            throw new TenantAccessDeniedException(403,"当前账号无权访问此门店");
        entitlement.requireFeature(ctx.getTenantId(),store,"ai.diagnosis.run");
        return ctx;
    }

    @GetMapping("/tasks")
    public R tasks(HttpServletRequest req, @RequestParam("saasStoreId") Long saasStoreId,
                   @RequestParam(name="beforeId", defaultValue="9223372036854775807") long beforeId) {
        return R.ok().put("items",service.tasks(context(req,saasStoreId),beforeId));
    }
    @GetMapping("/tasks/{id}")
    public R task(HttpServletRequest req, @RequestParam("saasStoreId") Long saasStoreId, @PathVariable("id") long id) {
        return R.ok().put("task",service.task(context(req,saasStoreId),id));
    }
    @GetMapping("/assignees")
    public R assignees(HttpServletRequest req, @RequestParam("saasStoreId") Long saasStoreId, @RequestParam("domain") String domain,
                       @RequestParam(name="afterId", defaultValue="0") long afterId) {
        return R.ok().put("items",service.assignees(context(req,saasStoreId),domain,afterId));
    }
    @PostMapping("/tasks")
    public R create(HttpServletRequest req, @RequestParam("saasStoreId") Long saasStoreId, @RequestBody MerchantFollowupService.CreateTask task) {
        return R.ok().put("task",service.create(context(req,saasStoreId),task));
    }
    @PostMapping("/tasks/{id}/review")
    public R review(HttpServletRequest req, @RequestParam("saasStoreId") Long saasStoreId, @PathVariable("id") long id,
                    @RequestBody MerchantFollowupService.ReviewTask review) {
        return R.ok().put("task",service.review(context(req,saasStoreId),id,review));
    }
    @GetMapping("/market-signals")
    public R signals(HttpServletRequest req, @RequestParam("saasStoreId") Long saasStoreId, @RequestParam(name="includeExpired", defaultValue="false") boolean includeExpired,
                     @RequestParam(name="beforeId", defaultValue="9223372036854775807") long beforeId) {
        return R.ok().put("items",service.signals(context(req,saasStoreId),includeExpired,beforeId));
    }

@PostMapping("/tasks/{id}/workflow")
    public R start(HttpServletRequest req, @RequestParam("saasStoreId") Long store, @PathVariable("id") long id,
                   @RequestBody MerchantWorkflowService.Start input) {
        return R.ok().put("workflow",workflows.start(context(req,store),id,input));
    }
    @GetMapping("/tasks/{id}/workflow")
    public R resume(HttpServletRequest req, @RequestParam("saasStoreId") Long store, @PathVariable("id") long id) {
        return R.ok().put("workflow",workflows.resume(context(req,store),id));
    }
    @PostMapping("/tasks/{id}/workflow/steps/{step}/complete")
    public R complete(HttpServletRequest req, @RequestParam("saasStoreId") Long store, @PathVariable("id") long id,
                      @PathVariable("step") int step, @RequestBody MerchantWorkflowService.Complete input) {
        return R.ok().put("workflow",workflows.complete(context(req,store),id,step,input));
    }
    @PostMapping("/tasks/{id}/workflow/cancel")
    public R cancel(HttpServletRequest req, @RequestParam("saasStoreId") Long store, @PathVariable("id") long id,
                    @RequestBody MerchantWorkflowService.Complete input) {
        return R.ok().put("workflow",workflows.cancel(context(req,store),id,input));
    }
    @GetMapping("/market-sources")
    public R marketSources(HttpServletRequest req,@RequestParam("saasStoreId") Long store,
                           @RequestParam(name="beforeId",defaultValue="9223372036854775807") long beforeId) {
        return R.ok().put("items",market.sources(context(req,store),beforeId));
    }
    @PostMapping("/market-sources")
    public R registerSource(HttpServletRequest req,@RequestParam("saasStoreId") Long store,@RequestBody MerchantMarketService.Source body) {
        return R.ok().put("source",market.register(context(req,store),body));
    }
    @PostMapping("/market-sources/{id}/revoke")
    public R revokeSource(HttpServletRequest req,@RequestParam("saasStoreId") Long store,@PathVariable("id") long id) {
        return R.ok().put("source",market.revoke(context(req,store),id));
    }
    @PostMapping("/market-signals")
    public R ingestSignal(HttpServletRequest req,@RequestParam("saasStoreId") Long store,@RequestBody MerchantMarketService.Signal body) {
        return R.ok().put("signal",market.ingest(context(req,store),body));
    }


    @ExceptionHandler(TenantAccessDeniedException.class)
    public R denied(TenantAccessDeniedException e) { return R.error(e.getCode(),e.getMessage()); }
    @ExceptionHandler(EntitlementDeniedException.class)
    public R notEntitled(EntitlementDeniedException e) { return R.error(403,e.getMessage()); }
    @ExceptionHandler(IllegalArgumentException.class)
    public R invalid(IllegalArgumentException e) { return R.error(400,e.getMessage()); }
}
