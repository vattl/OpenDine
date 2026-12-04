package com.lanf.ai.service;

import com.lanf.common.ApiException;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.security.AdminShopScopeGuard;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import javax.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.*;

/** Private tools require the trusted context established by the normal SysInterceptor. */
@Component
public class McpMerchantGuard {
    public static final String VIEW = "ai:ops:view";
    public static final String MANAGE = "ai:strategy:manage";
    public static final Set<String> TOOLS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "get_store_operation_metrics", "analyze_menu_profit_matrix", "get_kds_load_and_bottleneck",
        "apply_profit_boost_strategy", "calc_factory_supply_plan")));
    public static final String DISH_MANAGE = "dish:manage";
    private final IAdminPermissionService permissions;
    private final IAdminShopAccessService shops;
    public McpMerchantGuard(IAdminPermissionService permissions, IAdminShopAccessService shops) {
        this.permissions=permissions; this.shops=shops;
    }
    public int require(Map<String,Object> args, boolean write) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes))
            throw denied("MCP_ADMIN_REQUIRED");
        HttpServletRequest request=((ServletRequestAttributes)RequestContextHolder.getRequestAttributes()).getRequest();
        Object actor=request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        Object shop=request.getAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID);
        if (!request.getRequestURI().startsWith(request.getContextPath()+"/admin/mcp/v1/")
                || !(actor instanceof Integer) || !(shop instanceof Integer) || ((Integer)shop)<=0)
            throw denied("MCP_ADMIN_REQUIRED");
        int shopId=(Integer)shop, adminId=(Integer)actor;
        for (String key: Arrays.asList("shop_id","store_id","shopId","storeId")) {
            if (args.containsKey(key) && number(args.get(key),key)!=shopId) throw denied("MCP_SHOP_MISMATCH");
        }
        int[] target=new int[1];
        if (new AdminShopScopeGuard(request,shops).resolveTargetShopId(shopId,target)!=null)
            throw denied("MCP_SHOP_DENIED");
        Set<String> codes=permissions.getPermissionCodesByAdminId(adminId);
        if (!shops.isSuperAdmin(adminId) && (codes==null || !codes.contains(VIEW) || (write && !codes.contains(MANAGE))))
            throw denied("MCP_PERMISSION_DENIED");
        if (shopId!=3) throw denied("SHOP_NOT_SUPPORTED_FOR_MCP");
        return shopId;
    }
    /** 菜品画像 MCP 写入鉴权：支持任意已授权门店，严格校验管理员登录态、门店越权及 dish:manage 权限 */
    public int requireDishProfileWrite(Map<String, Object> args) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes))
            throw denied("MCP_ADMIN_REQUIRED");
        HttpServletRequest request = ((ServletRequestAttributes) RequestContextHolder.getRequestAttributes()).getRequest();
        Object actor = request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        Object shop = request.getAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID);
        if (!request.getRequestURI().startsWith(request.getContextPath() + "/admin/mcp/v1/")
                || !(actor instanceof Integer) || !(shop instanceof Integer) || ((Integer) shop) <= 0)
            throw denied("MCP_ADMIN_REQUIRED");
        int shopId = (Integer) shop, adminId = (Integer) actor;
        for (String key : Arrays.asList("shop_id", "store_id", "shopId", "storeId")) {
            if (args.containsKey(key) && number(args.get(key), key) != shopId) throw denied("MCP_SHOP_MISMATCH");
        }
        int[] target = new int[1];
        if (new AdminShopScopeGuard(request, shops).resolveTargetShopId(shopId, target) != null)
            throw denied("MCP_SHOP_DENIED");
        Set<String> codes = permissions.getPermissionCodesByAdminId(adminId);
        if (!shops.isSuperAdmin(adminId) && (codes == null || !codes.contains(DISH_MANAGE)))
            throw denied("MCP_PERMISSION_DENIED");
        return shopId;
    }
    public int actor() {
        return (Integer)((ServletRequestAttributes)RequestContextHolder.currentRequestAttributes()).getRequest()
            .getAttribute(SysInterceptor.ATTR_ADMIN_ID);
    }
    public static long number(Object value,String name) {
        try { long n=new BigDecimal(String.valueOf(value)).longValueExact(); if(n<0) throw new ArithmeticException(); return n; }
        catch(RuntimeException e) { throw new ApiException(400,"MCP_INVALID_ARGUMENT",name+" must be a nonnegative integer"); }
    }
    public static String text(Map<String,Object> args,String name,int max) {
        Object v=args.get(name);
        if (!(v instanceof String) || ((String)v).isEmpty() || ((String)v).length()>max
                || !((String)v).matches("[A-Za-z0-9_.:-]+"))
            throw new ApiException(400,"MCP_INVALID_ARGUMENT",name+" is required (ASCII letters, numbers, _ . : -)");
        return (String)v;
    }
    private static ApiException denied(String code) { return new ApiException(403,code,"Merchant access denied"); }
}
