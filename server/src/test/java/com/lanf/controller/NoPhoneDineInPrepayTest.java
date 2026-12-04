package com.lanf.controller;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import com.lanf.entity.User;
import com.lanf.service.IOrderService;
import com.lanf.service.IUserService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NoPhoneDineInPrepayTest {

    @Test
    @SuppressWarnings("unchecked")
    void dineInWithoutBoundPhoneRequiresPrepayBeforeKitchen() {
        OrderController controller = new OrderController();
        IUserService userService = mock(IUserService.class);
        ReflectionTestUtils.setField(controller, "userService", userService);

        User guest = new User();
        guest.setId(10);
        guest.setOpenid("guest_openid");
        guest.setPhone(null);
        when(userService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(guest));

        Order dineIn = new Order();
        dineIn.setDineInOrTakeOut("堂食");
        dineIn.setOpenid("guest_openid");
        dineIn.setOrder_channel("mini_program");

        assertTrue(controller.requiresDineInPrepayForNoPhone(dineIn));

        // 收银台开单不受限制
        Order cashierOrder = new Order();
        cashierOrder.setDineInOrTakeOut("堂食");
        cashierOrder.setOpenid("guest_openid");
        cashierOrder.setOrder_channel("cashier");
        assertFalse(controller.requiresDineInPrepayForNoPhone(cashierOrder));
    }

    @Test
    @SuppressWarnings("unchecked")
    void dineInWithBoundPhoneOrMergedPrimaryPhoneAllowsPostPay() {
        OrderController controller = new OrderController();
        IUserService userService = mock(IUserService.class);
        ReflectionTestUtils.setField(controller, "userService", userService);

        User member = new User();
        member.setId(20);
        member.setOpenid("member_openid");
        member.setPhone("13800138000");
        when(userService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(member));

        Order dineIn = new Order();
        dineIn.setDineInOrTakeOut("堂食");
        dineIn.setOpenid("member_openid");
        dineIn.setOrder_channel("mini_program");
        assertFalse(controller.requiresDineInPrepayForNoPhone(dineIn));

        // 已合并到有手机号的主账号也允许先吃后付
        User secondary = new User();
        secondary.setId(21);
        secondary.setOpenid("merged_openid");
        secondary.setMerged_into_user_id(20);
        when(userService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(secondary));
        when(userService.getById(20)).thenReturn(member);

        Order mergedOrder = new Order();
        mergedOrder.setDineInOrTakeOut("堂食");
        mergedOrder.setOpenid("merged_openid");
        mergedOrder.setOrder_channel("mini_program");
        assertFalse(controller.requiresDineInPrepayForNoPhone(mergedOrder));
    }

    @Test
    @SuppressWarnings("unchecked")
    void autoAcceptAndPrintRejectsUnpaidNoPhoneDineInOrder() {
        OrderController controller = new OrderController();
        IUserService userService = mock(IUserService.class);
        IOrderService orderService = mock(IOrderService.class);
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "orderService", orderService);

        User guest = new User();
        guest.setId(30);
        guest.setOpenid("guest_unpaid");
        guest.setPhone(null);
        when(userService.list(any(Wrapper.class))).thenReturn(Collections.singletonList(guest));

        Order unpaid = new Order();
        unpaid.setId(9001);
        unpaid.setDineInOrTakeOut("堂食");
        unpaid.setTransac_status("unsettled");
        unpaid.setOpenid("guest_unpaid");
        unpaid.setOrder_channel("mini_program");
        when(orderService.getById(9001)).thenReturn(unpaid);

        R res = controller.autoAcceptAndPrint(9001);
        assertEquals(403, res.get("code"));
    }
}
