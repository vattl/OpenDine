package com.lanf.controller.cashier;

import com.lanf.controller.admin.AdminAppVersionController;
import com.lanf.controller.admin.AdminController;
import com.lanf.controller.admin.AdminDishController;
import com.lanf.controller.admin.AdminLoginController;
import com.lanf.controller.admin.AdminTakeoutController;
import com.lanf.entity.Admin;
import com.lanf.entity.PageBean;
import com.lanf.entity.R;
import com.lanf.util.AdminShopRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;

/** Legacy cashier paths backed by the current authentication and shop authorities. */
@RestController
@RequestMapping("/cashier")
@org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass("com.lanf.controller.cashier.CashierAuthController")
@ConditionalOnProperty(prefix = "opendine.v2.cashier-compatibility", name = "enabled", havingValue = "true")
public class CashierV2CompatibilityController {
    private final AdminDishController menu;
    private final AdminTakeoutController takeout;
    private final AdminAppVersionController version;
    private final AdminLoginController login;
    private final AdminController session;

    public CashierV2CompatibilityController(AdminDishController menu, AdminTakeoutController takeout,
            AdminAppVersionController version, AdminLoginController login, AdminController session) {
        this.menu = menu;
        this.takeout = takeout;
        this.version = version;
        this.login = login;
        this.session = session;
    }

    @GetMapping("/menu/dishes")
    public R menuFromQuery(HttpServletRequest request,
            @RequestParam(value = "pageNum", defaultValue = "1") int page,
            @RequestParam(value = "pageSize", defaultValue = "10") int size) {
        return listMenu(request, page, size);
    }

    @PostMapping("/menu/dishes")
    public R menuFromBody(HttpServletRequest request, @RequestBody(required = false) PageBean body) {
        return body == null ? listMenu(request, 1, 10)
                : listMenu(request, body.getPageNum(), body.getPageSize());
    }

    private R listMenu(HttpServletRequest request, int page, int size) {
        if (AdminShopRequest.getResolvedShopId(request) == null) {
            return R.error(4001, "缺少门店上下文");
        }
        int pageNumber = Math.max(1, page);
        int pageSize = size < 1 ? 10 : Math.min(size, 100);
        if ((long) (pageNumber - 1) * pageSize > Integer.MAX_VALUE) {
            return R.error(400, "页码超出范围");
        }
        return menu.list(new PageBean(pageNumber, pageSize));
    }

    @GetMapping("/takeout/delivery/list")
    public R deliveryFromQuery(@RequestParam(value = "pageNum", defaultValue = "1") int page,
            @RequestParam(value = "pageSize", defaultValue = "20") int size,
            @RequestParam Map<String, String> query) {
        Map<String, Object> filters = new HashMap<>(query);
        filters.put("pageNum", page);
        filters.put("pageSize", size);
        return takeout.deliveryList(filters);
    }

    @PostMapping("/takeout/delivery/list")
    public R deliveryFromBody(@RequestBody(required = false) Map<String, Object> body) {
        return takeout.deliveryList(body);
    }

    @GetMapping("/app/version")
    public R version(@RequestParam("platform") String platform, @RequestParam(value = "channel", required = false) String channel,
            @RequestParam(value = "current_version", required = false) String currentVersion,
            @RequestParam(value = "currentVersion", required = false) String currentVersionAlias,
            @RequestParam(value = "version_code", required = false) Integer versionCode,
            @RequestParam(value = "versionCode", required = false) Integer versionCodeAlias,
            @RequestParam(value = "shop_id", required = false) Integer shopId,
            @RequestParam(value = "shopId", required = false) Integer shopIdAlias) {
        return version.version(platform, channel, currentVersion, currentVersionAlias,
                versionCode, versionCodeAlias, shopId, shopIdAlias);
    }

    @PostMapping("/auth/login")
    public R login(@RequestBody Admin credentials, HttpServletRequest request) {
        return login.adminLogin(credentials, request);
    }

    @GetMapping("/auth/me/permissions")
    public R myPermissions(HttpServletRequest request) {
        return session.getMyPermissions(request);
    }

    @GetMapping("/auth/me/shops")
    public R myShops(HttpServletRequest request,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "pageSize", defaultValue = "20") int size,
            @RequestParam(value = "keyword", required = false) String keyword) {
        int safePage = Math.max(1, page);
        int safeSize = size < 1 ? 20 : Math.min(size, 200);
        if ((long) (safePage - 1) * safeSize > Integer.MAX_VALUE - safeSize) {
            return R.error(400, "页码超出范围");
        }
        return session.getMyShops(request, safePage, safeSize, keyword);
    }
}
