package com.lanf.service.support;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.Coupon;
import com.lanf.entity.InviteRecord;
import com.lanf.entity.Order;
import com.lanf.entity.User;
import com.lanf.mapper.InviteRecordMapper;
import com.lanf.mapper.OrderMapper;
import com.lanf.mapper.UserMapper;
import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 领券中心优惠券自助领取条件评估器（列表展示资格/进度与领券事务内强校验共用）。
 */
@Component
public class CouponClaimConditionEvaluator {

    public static final String COND_NONE = "NONE";
    public static final String COND_NEW_USER = "NEW_USER";
    public static final String COND_BIND_PHONE = "BIND_PHONE";
    public static final String COND_MEMBER_ONLY = "MEMBER_ONLY";
    public static final String COND_BIRTHDAY_MONTH = "BIRTHDAY_MONTH";
    public static final String COND_MIN_ORDERS = "MIN_ORDERS";
    public static final String COND_INVITE_COUNT = "INVITE_COUNT";

    private static final Set<String> VALID_TYPES = new HashSet<>(Arrays.asList(
            COND_NONE, COND_NEW_USER, COND_BIND_PHONE, COND_MEMBER_ONLY,
            COND_BIRTHDAY_MONTH, COND_MIN_ORDERS, COND_INVITE_COUNT
    ));

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    @Autowired(required = false)
    private UserMapper userMapper;
    @Autowired(required = false)
    private OrderMapper orderMapper;
    @Autowired(required = false)
    private InviteRecordMapper inviteRecordMapper;

    public static String normalizeType(String raw) {
        if (!StringUtils.hasText(raw)) {
            return COND_NONE;
        }
        String upper = raw.trim().toUpperCase();
        return VALID_TYPES.contains(upper) ? upper : COND_NONE;
    }

    public static int normalizeValue(String normalizedType, Integer rawValue) {
        if (COND_MIN_ORDERS.equals(normalizedType) || COND_INVITE_COUNT.equals(normalizedType)) {
            return (rawValue != null && rawValue > 0) ? rawValue : 1;
        }
        return 0;
    }

    public static String conditionSummaryLabel(String rawType, Integer rawValue) {
        String type = normalizeType(rawType);
        int val = normalizeValue(type, rawValue);
        switch (type) {
            case COND_NEW_USER:
                return "新客专享";
            case COND_BIND_PHONE:
                return "绑定手机号可领";
            case COND_MEMBER_ONLY:
                return "会员专享";
            case COND_BIRTHDAY_MONTH:
                return "生日月专享";
            case COND_MIN_ORDERS:
                return "消费满" + val + "单可领";
            case COND_INVITE_COUNT:
                return "邀请" + val + "位好友可领";
            default:
                return "无门槛领取";
        }
    }

    /** 单次请求可复用的用户画像快照，避免列表遍历 N+1 查库。 */
    @Data
    public static class UserContext {
        private String openid;
        private User user;
        private Set<String> familyOpenids;
        private Integer paidOrderCount;
        private Integer inviteCount;
    }

    @Data
    public static class EvaluationResult {
        private String conditionType;
        private int conditionValue;
        private String conditionLabel;
        private boolean eligible;
        private String ineligibleReason;
        private String guideAction; // none / bind_phone / edit_profile / order / invite
        private int currentProgress;
        private int targetProgress;
    }

    public UserContext buildContext(String openid, User preloadedUser) {
        UserContext ctx = new UserContext();
        ctx.setOpenid(openid != null ? openid.trim() : null);
        if (preloadedUser != null) {
            ctx.setUser(preloadedUser);
        } else if (StringUtils.hasText(ctx.getOpenid()) && userMapper != null) {
            ctx.setUser(userMapper.selectOne(
                    new QueryWrapper<User>()
                            .apply("BINARY openid = BINARY {0}", ctx.getOpenid())
                            .last("ORDER BY CASE WHEN merged_into_user_id IS NULL THEN 0 ELSE 1 END ASC, id ASC LIMIT 1")
            ));
        }
        Set<String> family = new LinkedHashSet<>();
        if (StringUtils.hasText(ctx.getOpenid())) {
            family.add(ctx.getOpenid());
        }
        User u = ctx.getUser();
        if (u != null) {
            if (StringUtils.hasText(u.getOpenid())) {
                family.add(u.getOpenid().trim());
            }
            if (u.getId() != null && u.getId() > 0 && userMapper != null) {
                List<User> aliases = userMapper.selectList(
                        new QueryWrapper<User>().eq("merged_into_user_id", u.getId())
                );
                if (aliases != null) {
                    for (User alias : aliases) {
                        if (alias != null && StringUtils.hasText(alias.getOpenid())) {
                            family.add(alias.getOpenid().trim());
                        }
                    }
                }
            }
        }
        ctx.setFamilyOpenids(family);
        return ctx;
    }

    public EvaluationResult evaluate(Coupon coupon, UserContext ctx) {
        String type = normalizeType(coupon != null ? coupon.getClaim_condition_type() : null);
        int target = normalizeValue(type, coupon != null ? coupon.getClaim_condition_value() : null);

        EvaluationResult res = new EvaluationResult();
        res.setConditionType(type);
        res.setConditionValue(target);
        res.setConditionLabel(conditionSummaryLabel(type, target));
        res.setTargetProgress(target);

        if (COND_NONE.equals(type)) {
            res.setEligible(true);
            res.setGuideAction("none");
            return res;
        }

        User user = ctx != null ? ctx.getUser() : null;
        String openid = ctx != null ? ctx.getOpenid() : null;

        switch (type) {
            case COND_NEW_USER: {
                int paidCount = resolvePaidOrderCount(ctx);
                res.setCurrentProgress(paidCount);
                if (paidCount == 0) {
                    res.setEligible(true);
                    res.setGuideAction("none");
                } else {
                    res.setEligible(false);
                    res.setIneligibleReason("仅限未在本店消费过的新客领取");
                    res.setGuideAction("none");
                }
                return res;
            }
            case COND_BIND_PHONE: {
                boolean hasPhone = user != null && isValidBoundPhone(user.getPhone());
                res.setCurrentProgress(hasPhone ? 1 : 0);
                res.setTargetProgress(1);
                if (hasPhone) {
                    res.setEligible(true);
                    res.setGuideAction("none");
                } else {
                    res.setEligible(false);
                    res.setIneligibleReason("请先绑定手机号后再领取");
                    res.setGuideAction("bind_phone");
                }
                return res;
            }
            case COND_MEMBER_ONLY: {
                boolean isMember = user != null && Integer.valueOf(1).equals(user.getUser_type());
                res.setCurrentProgress(isMember ? 1 : 0);
                res.setTargetProgress(1);
                if (isMember) {
                    res.setEligible(true);
                    res.setGuideAction("none");
                } else {
                    res.setEligible(false);
                    res.setIneligibleReason("仅限本店注册会员领取，请先绑定手机号开通会员");
                    res.setGuideAction("bind_phone");
                }
                return res;
            }
            case COND_BIRTHDAY_MONTH: {
                String birthday = user != null ? user.getBirthday() : null;
                int currentMonth = LocalDate.now(BUSINESS_ZONE).getMonthValue();
                Integer birthMonth = parseBirthdayMonth(birthday);
                res.setTargetProgress(1);
                if (birthMonth == null) {
                    res.setCurrentProgress(0);
                    res.setEligible(false);
                    res.setIneligibleReason("请先完善个人生日资料，生日当月可领取");
                    res.setGuideAction("edit_profile");
                } else if (birthMonth == currentMonth) {
                    res.setCurrentProgress(1);
                    res.setEligible(true);
                    res.setGuideAction("none");
                } else {
                    res.setCurrentProgress(0);
                    res.setEligible(false);
                    res.setIneligibleReason("该券仅限生日当月（" + birthMonth + "月）领取");
                    res.setGuideAction("none");
                }
                return res;
            }
            case COND_MIN_ORDERS: {
                int paidCount = resolvePaidOrderCount(ctx);
                res.setCurrentProgress(paidCount);
                if (paidCount >= target) {
                    res.setEligible(true);
                    res.setGuideAction("none");
                } else {
                    int remain = target - paidCount;
                    res.setEligible(false);
                    res.setIneligibleReason("累计消费满" + target + "单可领（当前" + paidCount + "/" + target + "单，还差" + remain + "单）");
                    res.setGuideAction("order");
                }
                return res;
            }
            case COND_INVITE_COUNT: {
                int invited = resolveInviteCount(ctx, openid);
                res.setCurrentProgress(invited);
                if (invited >= target) {
                    res.setEligible(true);
                    res.setGuideAction("none");
                } else {
                    int remain = target - invited;
                    res.setEligible(false);
                    res.setIneligibleReason("邀请" + target + "位好友即可领取（当前" + invited + "/" + target + "人，还差" + remain + "人）");
                    res.setGuideAction("invite");
                }
                return res;
            }
            default:
                res.setEligible(true);
                res.setGuideAction("none");
                return res;
        }
    }

    private int resolvePaidOrderCount(UserContext ctx) {
        if (ctx == null || !StringUtils.hasText(ctx.getOpenid())) {
            return 0;
        }
        if (ctx.getPaidOrderCount() != null) {
            return ctx.getPaidOrderCount();
        }
        List<String> openids = resolveOpenidFamily(ctx, ctx.getOpenid());
        int count = 0;
        if (orderMapper != null && !openids.isEmpty()) {
            Integer cnt = orderMapper.selectCount(
                    new QueryWrapper<Order>()
                            .eq("transac_status", "success")
                            .and(w -> {
                                for (int i = 0; i < openids.size(); i++) {
                                    if (i > 0) w.or();
                                    String oid = openids.get(i);
                                    w.apply("BINARY openid = BINARY {0}", oid)
                                            .or()
                                            .apply("BINARY pay_openid = BINARY {0}", oid);
                                }
                            })
            );
            count = cnt != null ? cnt : 0;
        }
        ctx.setPaidOrderCount(count);
        return count;
    }

    private int resolveInviteCount(UserContext ctx, String openid) {
        if (ctx == null || !StringUtils.hasText(openid)) {
            return 0;
        }
        if (ctx.getInviteCount() != null) {
            return ctx.getInviteCount();
        }
        List<String> openids = resolveOpenidFamily(ctx, openid);
        int count = 0;
        if (inviteRecordMapper != null && !openids.isEmpty()) {
            Integer cnt = inviteRecordMapper.selectCount(
                    new QueryWrapper<InviteRecord>()
                            .and(w -> {
                                for (int i = 0; i < openids.size(); i++) {
                                    if (i > 0) w.or();
                                    w.apply("BINARY inviter_openid = BINARY {0}", openids.get(i));
                                }
                            })
            );
            count = cnt != null ? cnt : 0;
        }
        ctx.setInviteCount(count);
        return count;
    }

    private static List<String> resolveOpenidFamily(UserContext ctx, String fallbackOpenid) {
        Set<String> set = new LinkedHashSet<>();
        if (ctx != null && ctx.getFamilyOpenids() != null) {
            set.addAll(ctx.getFamilyOpenids());
        }
        if (StringUtils.hasText(fallbackOpenid)) {
            set.add(fallbackOpenid.trim());
        }
        return new ArrayList<>(set);
    }

    static boolean isValidBoundPhone(String raw) {
        if (!StringUtils.hasText(raw)) {
            return false;
        }
        String trimmed = raw.trim();
        if (trimmed.contains("未绑定") || "null".equalsIgnoreCase(trimmed) || "undefined".equalsIgnoreCase(trimmed)) {
            return false;
        }
        String digits = trimmed.replaceAll("[^0-9]", "");
        if (digits.length() == 11) {
            return digits.startsWith("1");
        }
        return digits.length() >= 8 && digits.length() <= 15;
    }

    static Integer parseBirthdayMonth(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String s = raw.trim();
        String[] parts = s.split("[-/.]");
        try {
            if (parts.length == 3) {
                int m = Integer.parseInt(parts[1]);
                return (m >= 1 && m <= 12) ? m : null;
            }
            if (parts.length == 2) {
                int m = Integer.parseInt(parts[0]);
                return (m >= 1 && m <= 12) ? m : null;
            }
        } catch (NumberFormatException ignored) {
        }
        return null;
    }
}
