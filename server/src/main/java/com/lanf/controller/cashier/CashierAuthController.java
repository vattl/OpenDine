package com.lanf.controller.cashier;

import com.lanf.constant.AdminDataScope;
import com.lanf.entity.Admin;
import com.lanf.entity.R;
import com.lanf.entity.Shop;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.security.SecurityAuditService;
import com.lanf.service.AdminJwtLoginService;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminService;
import com.lanf.service.IAdminShopAccessService;
import com.lanf.util.AdminNameResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 收银端专用认证与授权控制器 (/cashier/auth/**)。
 * 专注现场收银员登录、会话校验、权限拉取与门店列表拉取。
 */
@RestController
@RequestMapping("/cashier/auth")
public class CashierAuthController {

    @Autowired
    private AdminJwtLoginService adminJwtLoginService;
    @Autowired
    private SecurityAuditService securityAuditService;
    @Autowired
    private IAdminService adminService;
    @Autowired
    private IAdminPermissionService adminPermissionService;
    @Autowired
    private IAdminShopAccessService adminShopAccessService;

    /**
     * 收银员/店长工号登录入口
     */
    @PostMapping("/login")
    public R login(@RequestBody Admin admin, HttpServletRequest request) {
        R result = adminJwtLoginService.login(admin, request);
        if (!(result.get("code") instanceof Number) || ((Number) result.get("code")).intValue() != 0) {
            securityAuditService.recordAccessDenied(
                    request, null, null, 401, "cashier_login_failed", null);
        }
        return result;
    }

    /**
     * 获取当前登录收银员的权限列表与操作员身份信息
     */
    @GetMapping("/me/permissions")
    public R getMyPermissions(HttpServletRequest request) {
        Object adminIdObj = request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        if (adminIdObj == null) {
            return R.error(401, "未登录或登录已过期");
        }
        Integer adminId = (Integer) adminIdObj;
        Admin currentAdmin = adminService.getById(adminId);
        Set<String> permissions = adminPermissionService.getPermissionCodesByAdminId(adminId);
        Map<String, Object> data = new HashMap<>();
        data.put("permissions", permissions == null ? Collections.emptyList() : permissions.stream().sorted().collect(Collectors.toList()));
        data.put("adminId", adminId);
        data.put("isSuperAdmin", adminShopAccessService.isSuperAdmin(adminId));
        if (currentAdmin != null) {
            data.put("userName", currentAdmin.getUserName());
            data.put("workNo", currentAdmin.getWorkNo());
            data.put("work_no", currentAdmin.getWorkNo());
            data.put("realName", currentAdmin.getRealName());
            data.put("real_name", currentAdmin.getRealName());
            data.put("jobTitle", currentAdmin.getJobTitle());
            data.put("job_title", currentAdmin.getJobTitle());
            String displayName = AdminNameResolver.resolveDisplayName(currentAdmin);
            data.put("name", displayName);
            data.put("displayName", displayName);
        }
        AdminDataScope scope = adminShopAccessService.resolveScope(adminId);
        data.put("scope", scope.name());
        List<Shop> shops = adminShopAccessService.listAccessibleShops(adminId);
        data.put("shops", adminShopAccessService.toShopSummaries(shops));
        data.put("regionIds", adminShopAccessService.listAccessibleRegionIds(adminId));
        return R.ok(data);
    }

    /**
     * 当前收银员可操作的门店列表分页
     */
    @GetMapping("/me/shops")
    public R getMyShops(HttpServletRequest request,
                        @RequestParam(required = false, defaultValue = "1") Integer page,
                        @RequestParam(required = false, defaultValue = "20") Integer pageSize,
                        @RequestParam(required = false) String keyword) {
        Object adminIdObj = request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        if (adminIdObj == null) {
            return R.error(401, "未登录或登录已过期");
        }
        Integer adminId = (Integer) adminIdObj;
        int p = (page == null || page < 1) ? 1 : page;
        int ps = (pageSize == null || pageSize < 1) ? 20 : Math.min(pageSize, 200);
        String kw = keyword == null ? "" : keyword.trim().toLowerCase();

        List<Shop> all = adminShopAccessService.listAccessibleShops(adminId);
        List<Shop> filtered = all;
        if (!kw.isEmpty()) {
            filtered = all.stream().filter(s -> {
                String name = s.getName() == null ? "" : s.getName().toLowerCase();
                String code = s.getCode() == null ? "" : s.getCode().toLowerCase();
                return name.contains(kw) || code.contains(kw);
            }).collect(Collectors.toList());
        }

        int total = filtered.size();
        long offset = (long) (p - 1) * ps;
        if (offset > Integer.MAX_VALUE - ps) return R.error(400, "页码超出范围");
        int from = Math.min((int) offset, total);
        int to = Math.min(from + ps, total);
        List<Shop> pageList = filtered.subList(from, to);
        return R.ok().put("total", total).put("list", adminShopAccessService.toShopSummaries(pageList));
    }
}
