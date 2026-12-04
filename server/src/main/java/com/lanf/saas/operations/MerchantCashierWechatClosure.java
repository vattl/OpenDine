package com.lanf.saas.operations;

import com.lanf.access.model.AccessContext;
import com.lanf.access.service.ApprovalService;
import com.lanf.common.ApiException;
import com.lanf.payment.service.CashierWechatAdmission;
import com.lanf.payment.service.PaymentCapabilityService;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.saas.tenant.service.TenantContextResolver;
import com.lanf.saas.tenant.service.TenantAccessDeniedException;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static com.lanf.saas.operations.OperationJson.*;

@Component
@ConditionalOnProperty(name="opendine.v21.payment-closure.enabled",havingValue="true")
public class MerchantCashierWechatClosure implements MerchantOperationHandler {
    private static final String PERMISSION="payment:config:write";
    private final JdbcTemplate jdbc;
    private final CashierWechatAdmission admission;
    private final PaymentCapabilityService payment;
    private final ApprovalService approvals;
    private final IAdminShopAccessService grants;
    private final IAdminPermissionService permissions;
    private final TenantContextResolver tenants;

    public MerchantCashierWechatClosure(JdbcTemplate jdbc,CashierWechatAdmission admission,PaymentCapabilityService payment,
                                       ApprovalService approvals,IAdminShopAccessService grants,IAdminPermissionService permissions,TenantContextResolver tenants) {
        this.jdbc=jdbc; this.admission=admission; this.payment=payment; this.approvals=approvals; this.grants=grants; this.permissions=permissions; this.tenants=tenants;
    }
    @Override public String actionId() { return "payment.channel.update"; }

    @Override public void validate(TenantContext ctx,Map<String,Object> args) {
        if (!"CASHIER".equals(args.get("terminal")) || !"WECHAT".equals(args.get("channel")) || !Boolean.FALSE.equals(args.get("enabled")))
            throw invalid("仅支持关闭本门店收银端在线微信支付");
        Integer shop=ctx.getLegacyShopId();
        Set<Integer> allowed=grants.listAccessibleShopIds(ctx.getAdminId());
        if (!"OWNER".equals(ctx.getRoleCode()) || shop==null || shop<=0 || allowed==null || !allowed.contains(shop))
            throw denied();
        admission.lockStore(shop);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT cashier_pay_enabled,cashier_wechat_enabled,cashier_balance_enabled FROM t_payment_capability WHERE shop_id=? FOR UPDATE",shop);
        if (rows.size()!=1 || !on(rows.get(0).get("cashier_pay_enabled")) || !on(rows.get(0).get("cashier_wechat_enabled")))
            throw conflict("需要已有、明确启用的门店收银端微信配置");
        // Stored balance is an internal supported payment rail. An inherited or unverified rail cannot prove availability.
        if (!on(rows.get(0).get("cashier_balance_enabled"))) throw new ApiException(409,"PAYMENT_ALTERNATIVE_REQUIRED","未确认可用的替代收款渠道，不能停用微信支付");
        if (hasPending("t_wechat_micropay_attempt","'SUCCESS','REVERSED','FAILED'",shop)
                || hasPending("t_wechat_native_payment_attempt","'CLOSED','PAYERROR','REVOKED','SUCCESS'",shop))
            throw new ApiException(409,"PAYMENT_ATTEMPTS_PENDING","当前门店仍有待确认微信支付交易");
        if (!jdbc.queryForList("SELECT id FROM t_order WHERE shop_id=? AND transac_status='unsettled' "
                + "AND (payment_method IN ('微信支付','online_wechat','wechat','wechat_pay') OR pay_amount_wechat>0) LIMIT 1 FOR UPDATE",Integer.class,shop).isEmpty())
            throw new ApiException(409,"PAYMENT_ORDERS_PENDING","当前门店有待结算微信订单");
    }

    private boolean hasPending(String table,String terminalStates,int shop) {
        // Unknown, NULL and future provider states fail closed. Only recognized final states permit closure.
        return !jdbc.queryForList("SELECT id FROM "+table+" WHERE shop_id=? AND (status IS NULL OR status NOT IN ("+terminalStates+")) LIMIT 1 FOR UPDATE",Long.class,shop).isEmpty();
    }
    private boolean on(Object value) { return value instanceof Number && ((Number)value).intValue()==1 || Boolean.TRUE.equals(value); }
    private ApiException denied() { return new ApiException(403,"PAYMENT_APPROVAL_REQUIRED","需要绑定本次提案及门店的有效二次授权"); }

    @Override public Map<String,Object> resourceVersion(TenantContext ctx,Map<String,Object> args) {
        return jdbc.queryForObject("SELECT id,ai_cashier_revision FROM t_payment_capability WHERE shop_id=? FOR UPDATE",
                (r,n)->fields("paymentConfigId",r.getLong(1),"paymentVersion",r.getLong(2)),ctx.getLegacyShopId());
    }

    @Override public Map<String,Object> authorize(TenantContext ctx,String id,int version,String terminal,String token) {
        if (terminal==null || terminal.trim().isEmpty() || terminal.length()>64 || token==null || token.length()>160) throw denied();
        String resource=id+":"+version;
        List<Integer> owners=jdbc.queryForList("SELECT authorizer_id FROM t_access_approval WHERE token_hash=? AND binding_version=2 AND status='APPROVED' "
                        + "AND operator_id=? AND shop_id=? AND permission_code=? AND biz_type='MERCHANT_PROPOSAL' AND biz_id=? AND terminal_id=? "
                        + "AND expires_at>CURRENT_TIMESTAMP FOR UPDATE",Integer.class,ApprovalService.sha256(token.trim()),ctx.getAdminId(),ctx.getLegacyShopId(),PERMISSION,resource,terminal);
        if (owners.size()!=1 || owners.get(0)==null || owners.get(0)<=0) throw denied();
        Integer signer=owners.get(0);
        Set<String> rights=permissions.getPermissionCodesByAdminId(signer);
        Set<Integer> stores=grants.listAccessibleShopIds(signer);
        if (rights==null || !rights.contains(PERMISSION+":approve") || stores==null || !stores.contains(ctx.getLegacyShopId())) throw denied();
        TenantContext signerScope;
        try { signerScope=tenants.resolveForAdmin(signer,ctx.getSaasStoreId(),ctx.getLegacyShopId()); }
        catch (TenantAccessDeniedException ex) {throw denied();}
        if (signerScope==null || !ctx.getTenantId().equals(signerScope.getTenantId())
                || !ctx.getSaasStoreId().equals(signerScope.getSaasStoreId()) || !signer.equals(signerScope.getAdminId())) throw denied();
        List<Integer> active=jdbc.queryForList("SELECT id FROM t_admin WHERE id=? AND (account_status IS NULL OR account_status IN ('ACTIVE','1')) FOR UPDATE",
                Integer.class,signer);
        if (active.isEmpty()) throw denied();
        AccessContext binding=AccessContext.builder().shopId(ctx.getLegacyShopId()).adminId(ctx.getAdminId()).permissionCode(PERMISSION)
                .resourceType("MERCHANT_PROPOSAL").resourceId(resource).terminalId(terminal).build();
        if (!approvals.validateAndConsume(token,binding)) throw denied();
        return fields("authorizerId",signer,"terminalId",terminal,"bindingVersion",2,"resource",resource);
    }

    @Override public Map<String,Object> execute(TenantContext ctx,String id,Map<String,Object> args) {
        int shop=ctx.getLegacyShopId();
        payment.upsert(shop,fields("clients",fields("cashier",fields("channelStates",fields("wechat",fields("enabled",false))))));
        Integer persisted=jdbc.queryForObject("SELECT cashier_wechat_enabled FROM t_payment_capability WHERE shop_id=? FOR UPDATE",Integer.class,shop);
        if (persisted==null || persisted!=0) throw conflict("支付渠道状态回读不一致");
        return fields("shopId",shop,"terminal","CASHIER","channel","WECHAT","enabled",false,"alternativeChannel","BALANCE");
    }
}
