package com.lanf.util;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.Order;
import com.lanf.entity.TakeoutDelivery;
import com.lanf.entity.User;
import com.lanf.service.ITakeoutDeliveryService;
import com.lanf.service.IUserService;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 账单/订单列表的手机号填充与按手机号/关键词反查关联用户及外卖订单工具。
 */
public final class OrderMemberPhoneEnricher {

    private static final int MAX_LOOKUP_ROWS = 500;

    private OrderMemberPhoneEnricher() {
    }

    /**
     * 批量填充订单的 {@code member_phone}（优先匹配 {@code openid}，次选 {@code pay_openid}）。
     */
    public static void enrichOrdersMemberPhone(Collection<Order> orders, IUserService userService) {
        if (orders == null || orders.isEmpty() || userService == null) {
            return;
        }
        Set<String> openids = new LinkedHashSet<>();
        for (Order order : orders) {
            if (order == null) {
                continue;
            }
            String openid = trimToNull(order.getOpenid());
            if (openid != null) {
                openids.add(openid);
            }
            String payOpenid = trimToNull(order.getPay_openid());
            if (payOpenid != null) {
                openids.add(payOpenid);
            }
        }
        if (openids.isEmpty()) {
            return;
        }
        List<User> users = userService.list(
                new QueryWrapper<User>()
                        .select("openid", "phone")
                        .in("openid", openids)
        );
        if (users == null || users.isEmpty()) {
            return;
        }
        Map<String, String> phoneByOpenid = new HashMap<>();
        for (User user : users) {
            if (user == null) {
                continue;
            }
            String openid = trimToNull(user.getOpenid());
            String phone = trimToNull(user.getPhone());
            if (openid != null && phone != null) {
                phoneByOpenid.put(openid, phone);
            }
        }
        for (Order order : orders) {
            if (order == null) {
                continue;
            }
            if (trimToNull(order.getMember_phone()) != null) {
                continue;
            }
            String openid = trimToNull(order.getOpenid());
            String phone = openid != null ? phoneByOpenid.get(openid) : null;
            if (phone == null) {
                String payOpenid = trimToNull(order.getPay_openid());
                if (payOpenid != null) {
                    phone = phoneByOpenid.get(payOpenid);
                }
            }
            if (phone != null) {
                order.setMember_phone(phone);
            }
        }
    }

    /**
     * 按手机号模糊反查用户 openid 集合。
     */
    public static Set<String> findUserOpenidsByPhone(String phone, IUserService userService) {
        String clean = trimToNull(phone);
        if (clean == null || userService == null) {
            return Collections.emptySet();
        }
        List<User> users = userService.list(
                new QueryWrapper<User>()
                        .select("openid")
                        .like("phone", clean)
                        .last("LIMIT " + MAX_LOOKUP_ROWS)
        );
        return extractOpenids(users);
    }

    /**
     * 按综合关键词（手机号或昵称）模糊反查用户 openid 集合。
     */
    public static Set<String> findUserOpenidsByKeyword(String keyword, IUserService userService) {
        String clean = trimToNull(keyword);
        if (clean == null || userService == null) {
            return Collections.emptySet();
        }
        List<User> users = userService.list(
                new QueryWrapper<User>()
                        .select("openid")
                        .and(w -> w.like("phone", clean).or().like("name", clean))
                        .last("LIMIT " + MAX_LOOKUP_ROWS)
        );
        return extractOpenids(users);
    }

    /**
     * 按外卖收货手机号模糊反查外卖订单 ID 集合。
     */
    public static Set<Integer> findTakeoutOrderIdsByPhone(Integer shopId,
                                                          String phoneLike,
                                                          ITakeoutDeliveryService takeoutDeliveryService) {
        String clean = trimToNull(phoneLike);
        if (clean == null || takeoutDeliveryService == null) {
            return Collections.emptySet();
        }
        QueryWrapper<TakeoutDelivery> qw = new QueryWrapper<TakeoutDelivery>()
                .select("order_id")
                .like("receiver_phone", clean)
                .last("LIMIT " + MAX_LOOKUP_ROWS);
        if (shopId != null) {
            qw.eq("shop_id", shopId);
        }
        List<TakeoutDelivery> rows = takeoutDeliveryService.list(qw);
        if (rows == null || rows.isEmpty()) {
            return Collections.emptySet();
        }
        Set<Integer> ids = new LinkedHashSet<>();
        for (TakeoutDelivery row : rows) {
            if (row != null && row.getOrder_id() != null) {
                ids.add(row.getOrder_id());
            }
        }
        return ids;
    }

    private static Set<String> extractOpenids(List<User> users) {
        if (users == null || users.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> openids = new LinkedHashSet<>();
        for (User user : users) {
            if (user == null) {
                continue;
            }
            String openid = trimToNull(user.getOpenid());
            if (openid != null) {
                openids.add(openid);
            }
        }
        return openids;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
