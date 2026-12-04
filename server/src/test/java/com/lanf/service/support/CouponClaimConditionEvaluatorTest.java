package com.lanf.service.support;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.Coupon;
import com.lanf.entity.User;
import com.lanf.mapper.InviteRecordMapper;
import com.lanf.mapper.OrderMapper;
import com.lanf.mapper.UserMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CouponClaimConditionEvaluatorTest {

    @Test
    void evaluatesAllSevenClaimConditionsAccurately() {
        CouponClaimConditionEvaluator evaluator = new CouponClaimConditionEvaluator();
        UserMapper userMapper = mock(UserMapper.class);
        OrderMapper orderMapper = mock(OrderMapper.class);
        InviteRecordMapper inviteRecordMapper = mock(InviteRecordMapper.class);
        ReflectionTestUtils.setField(evaluator, "userMapper", userMapper);
        ReflectionTestUtils.setField(evaluator, "orderMapper", orderMapper);
        ReflectionTestUtils.setField(evaluator, "inviteRecordMapper", inviteRecordMapper);

        User user = new User();
        user.setOpenid("wx_cond_1");
        user.setPhone("");
        user.setUser_type(0);
        int curMonth = LocalDate.now(ZoneId.of("Asia/Shanghai")).getMonthValue();
        user.setBirthday(String.format("1995-%02d-12", curMonth));

        when(orderMapper.selectCount(any(QueryWrapper.class))).thenReturn(1);
        when(inviteRecordMapper.selectCount(any(QueryWrapper.class))).thenReturn(0);

        CouponClaimConditionEvaluator.UserContext ctx = evaluator.buildContext("wx_cond_1", user);

        // 1. NONE
        Coupon noneCoupon = new Coupon();
        noneCoupon.setClaim_condition_type("NONE");
        assertTrue(evaluator.evaluate(noneCoupon, ctx).isEligible());

        // 2. NEW_USER -> ineligible because paidOrderCount = 1
        Coupon newUserCoupon = new Coupon();
        newUserCoupon.setClaim_condition_type("NEW_USER");
        CouponClaimConditionEvaluator.EvaluationResult newRes = evaluator.evaluate(newUserCoupon, ctx);
        assertFalse(newRes.isEligible());
        assertEquals("none", newRes.getGuideAction());

        // 3. BIND_PHONE -> ineligible because phone is blank
        Coupon bindPhoneCoupon = new Coupon();
        bindPhoneCoupon.setClaim_condition_type("BIND_PHONE");
        CouponClaimConditionEvaluator.EvaluationResult phoneRes = evaluator.evaluate(bindPhoneCoupon, ctx);
        assertFalse(phoneRes.isEligible());
        assertEquals("bind_phone", phoneRes.getGuideAction());

        // 4. MEMBER_ONLY -> ineligible because user_type = 0
        Coupon memberCoupon = new Coupon();
        memberCoupon.setClaim_condition_type("MEMBER_ONLY");
        CouponClaimConditionEvaluator.EvaluationResult memRes = evaluator.evaluate(memberCoupon, ctx);
        assertFalse(memRes.isEligible());
        assertEquals("bind_phone", memRes.getGuideAction());

        // 5. BIRTHDAY_MONTH -> eligible because birthday month matches current month
        Coupon bdayCoupon = new Coupon();
        bdayCoupon.setClaim_condition_type("BIRTHDAY_MONTH");
        assertTrue(evaluator.evaluate(bdayCoupon, ctx).isEligible());

        // 6. MIN_ORDERS(3) -> ineligible, progress 1/3, guideAction = order
        Coupon minOrderCoupon = new Coupon();
        minOrderCoupon.setClaim_condition_type("MIN_ORDERS");
        minOrderCoupon.setClaim_condition_value(3);
        CouponClaimConditionEvaluator.EvaluationResult orderRes = evaluator.evaluate(minOrderCoupon, ctx);
        assertFalse(orderRes.isEligible());
        assertEquals(1, orderRes.getCurrentProgress());
        assertEquals(3, orderRes.getTargetProgress());
        assertEquals("order", orderRes.getGuideAction());

        // 7. INVITE_COUNT(2) -> ineligible, progress 0/2, guideAction = invite
        Coupon inviteCoupon = new Coupon();
        inviteCoupon.setClaim_condition_type("INVITE_COUNT");
        inviteCoupon.setClaim_condition_value(2);
        CouponClaimConditionEvaluator.EvaluationResult invRes = evaluator.evaluate(inviteCoupon, ctx);
        assertFalse(invRes.isEligible());
        assertEquals(0, invRes.getCurrentProgress());
        assertEquals(2, invRes.getTargetProgress());
        assertEquals("invite", invRes.getGuideAction());

        // 8. "未绑定手机" placeholder must NOT pass BIND_PHONE, real phone passes
        user.setPhone("未绑定手机");
        assertFalse(evaluator.evaluate(bindPhoneCoupon, ctx).isEligible());
        user.setPhone("13800138000");
        assertTrue(evaluator.evaluate(bindPhoneCoupon, ctx).isEligible());
    }
}
