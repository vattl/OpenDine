package com.lanf.util;

import com.lanf.interceptor.SysInterceptor;

import javax.servlet.http.HttpServletRequest;
import org.springframework.util.StringUtils;

/**
 * 运营端当前请求解析后的门店（由 {@link SysInterceptor} 写入，来自 X-Shop-Id / X-Shop-Code 等）。
 */
public final class AdminShopRequest {

    private AdminShopRequest() {
    }

    public static Integer getResolvedShopId(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        Object o = request.getAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID);
        return o instanceof Integer ? (Integer) o : null;
    }

    public static Integer getExplicitResolvedShopId(HttpServletRequest request) {
        if (request == null || (!StringUtils.hasText(request.getHeader("X-Shop-Id"))
                && !StringUtils.hasText(request.getHeader("X-Shop-Code")))) {
            return null;
        }
        return getConsistentResolvedShopId(request);
    }

    public static Integer getConsistentResolvedShopId(HttpServletRequest request) {
        Integer shopId = getResolvedShopId(request);
        if (shopId == null || shopId <= 0) {
            return null;
        }
        try {
            for (String parameter : new String[]{"shopId", "shop_id"}) {
                String[] values = request.getParameterValues(parameter);
                if (values == null) continue;
                for (String value : values) {
                    if (!shopId.equals(ShopChainSupport.parseBodyShopId(value))) return null;
                }
            }
        } catch (RuntimeException invalidShopId) {
            return null;
        }
        return shopId;
    }
}
