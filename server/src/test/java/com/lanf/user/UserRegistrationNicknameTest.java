package com.lanf.user;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.R;
import com.lanf.entity.User;
import com.lanf.mapper.UserMapper;
import com.lanf.service.CustomerProfileService;
import com.lanf.service.ICouponService;
import com.lanf.service.impl.IUserServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserRegistrationNicknameTest {

    private IUserServiceImpl userService;
    private UserMapper userMapper;
    private CustomerProfileService customerProfileService;
    private ICouponService couponService;

    @BeforeEach
    void setUp() {
        userService = new IUserServiceImpl();
        userMapper = mock(UserMapper.class);
        ReflectionTestUtils.setField(userService, "baseMapper", userMapper);
        ReflectionTestUtils.setField(userService, "UserMapper", userMapper);
        com.lanf.service.support.MemberAssetCoordinator coordinator=mock(com.lanf.service.support.MemberAssetCoordinator.class);
        when(coordinator.executeInTransactionWithRetry(any())).thenAnswer(i->((java.util.function.Function<Integer,Object>)i.getArgument(0)).apply(0));
        when(coordinator.lockActiveUserForDebit(eq(userMapper),anyInt())).thenAnswer(i->userMapper.selectById((Integer)i.getArgument(1)));
        ReflectionTestUtils.setField(userService,"assetCoordinator",coordinator);
        com.lanf.service.IMemberMergeService merges=mock(com.lanf.service.IMemberMergeService.class);
        when(merges.bindOrMergeOfficialPhoneNumber(any(),anyString())).thenAnswer(i->{User u=i.getArgument(0);u.setPhone(i.getArgument(1));return u;});
        ReflectionTestUtils.setField(userService,"memberMergeService",merges);
        when(userMapper.update(isNull(),any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class))).thenAnswer(i->{
            com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<User> update=i.getArgument(1);
            String sql=update.getSqlSet(); update.getSqlSegment();
            java.util.Map<String,Object> values=update.getParamNameValuePairs();
            java.util.regex.Matcher id=java.util.regex.Pattern.compile("id = #[{]ew.paramNameValuePairs.([^}]+)[}]").matcher(update.getSqlSegment());
            if(id.find()) {
                User u=userMapper.selectById(((Number)values.get(id.group(1))).intValue());
                if(u!=null) {java.util.regex.Matcher field=java.util.regex.Pattern.compile("(name|avatar|birthday|phone)=#[{]ew.paramNameValuePairs.([^}]+)[}]").matcher(sql);
                    while(field.find()) {if("name".equals(field.group(1)))u.setName((String)values.get(field.group(2)));else ReflectionTestUtils.setField(u,field.group(1),values.get(field.group(2)));}
                }
            }
            return 1;
        });

        customerProfileService = new CustomerProfileService();
        couponService = mock(ICouponService.class);
        ReflectionTestUtils.setField(customerProfileService, "userService", userService);
        ReflectionTestUtils.setField(customerProfileService, "CouponService", couponService);
        ReflectionTestUtils.setField(customerProfileService, "objectMapper", new ObjectMapper());
    }

    @Test
    void testNewUserRegistration_AssignsDefaultNickname() {
        User newUser = new User();
        newUser.setOpenid("wx_new_001");

        when(userMapper.insert(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            u.setId(10086);
            return 1;
        });

        boolean result = userService.save(newUser);

        assertTrue(result);
        assertEquals(10086, newUser.getId());
        assertEquals("老肥吃货10086", newUser.getName());
        assertEquals("老肥吃货10086", newUser.getNickname());
        verify(userMapper).insert(newUser);
        verify(userMapper).update(isNull(),any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class));
        verify(userMapper,never()).updateById(any(User.class));
    }

    @Test
    void testNewUserRegistration_ExplicitNicknamePreserved() {
        User newUser = new User();
        newUser.setOpenid("wx_new_002");
        newUser.setName("显式自定义昵称");

        when(userMapper.insert(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            u.setId(10087);
            return 1;
        });

        boolean result = userService.save(newUser);

        assertTrue(result);
        assertEquals(10087, newUser.getId());
        assertEquals("显式自定义昵称", newUser.getName());
        assertEquals("显式自定义昵称", newUser.getNickname());
        verify(userMapper).insert(newUser);
        verify(userMapper, never()).updateById(newUser);
    }

    @Test
    void testUpdateUser_ModifiesNickname() {
        User existingUser = new User();
        existingUser.setId(10088);
        existingUser.setOpenid("wx_update_001");
        existingUser.setName("老肥吃货10088");

        when(userMapper.selectByOpenid("wx_update_001")).thenReturn(existingUser);
        when(userMapper.selectById(10088)).thenReturn(existingUser);

        User updateReq = new User();
        updateReq.setOpenid("wx_update_001");
        updateReq.setNickname("饕餮客");

        R r = customerProfileService.updateUser(updateReq);

        assertEquals(0, r.get("code"));
        assertEquals("饕餮客", existingUser.getName());
        assertEquals("饕餮客", existingUser.getNickname());
        verify(userMapper).update(isNull(),any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class));
        verify(userMapper,never()).updateById(any(User.class));

        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) r.get("data");
        assertEquals("饕餮客", data.get("nickname"));
    }

    @Test
    void testUpdateAvatar_ModifiesNickname() {
        User existingUser = new User();
        existingUser.setId(10089);
        existingUser.setOpenid("wx_avatar_001");
        existingUser.setName("老肥吃货10089");

        when(userMapper.selectByOpenid("wx_avatar_001")).thenReturn(existingUser);
        when(userMapper.selectById(10089)).thenReturn(existingUser);

        R r = customerProfileService.updateAvatar(null, "新食神", "wx_avatar_001", null);

        assertEquals(0, r.get("code"));
        assertEquals("新食神", existingUser.getName());
        verify(userMapper).update(isNull(),any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class));
        verify(userMapper,never()).updateById(any(User.class));

        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) r.get("data");
        assertEquals("新食神", data.get("nickname"));
    }

    @Test
    void testGetUserInfo_ReturnsBothNameAndNickname() {
        User existingUser = new User();
        existingUser.setId(10090);
        existingUser.setOpenid("wx_info_001");
        existingUser.setName("老肥吃货10090");

        existingUser.setSession_key("must-stay-on-server");
        com.lanf.security.MemberAssetAccess access = mock(com.lanf.security.MemberAssetAccess.class);
        ReflectionTestUtils.setField(customerProfileService, "memberAssets", access);
        when(access.requireOwner("wx_info_001")).thenReturn(10090)
                .thenThrow(new com.lanf.common.ApiException(403, "MEMBER_ACCESS_REQUIRED", "verify"));
        when(userMapper.selectByOpenid("wx_info_001")).thenReturn(existingUser);
        when(couponService.getAvailableCouponCount("wx_info_001")).thenReturn(3);

        Map<String, String> params = new HashMap<>();
        params.put("openid", "wx_info_001");
        R r = customerProfileService.getUserInfo(params);

        assertEquals(0, r.get("code"));
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) r.get("data");
        assertEquals("老肥吃货10090", data.get("nickname"));
        assertEquals("老肥吃货10090", data.get("name"));
        assertEquals(3, data.get("couponCount"));
        assertFalse(data.containsKey("session_key"));
        existingUser.setMerged_into_user_id(777);
        Map<?, ?> restricted = (Map<?, ?>) customerProfileService.getUserInfo(params).get("data");
        assertEquals(true, restricted.get("memberAccessRequired"));
        assertFalse(restricted.containsKey("memberSummary"));
        assertFalse(restricted.containsKey("points"));
        assertFalse(restricted.containsKey("balance"));
        assertFalse(restricted.containsKey("couponCount"));
        verify(couponService, times(1)).getAvailableCouponCount("wx_info_001");
    }

    @Test
    void testBindPhone_DoesNotOverwriteExistingNickname() {
        User existingUser = new User();
        existingUser.setId(10091);
        existingUser.setOpenid("wx_bind_001");
        existingUser.setName("自定义不重置");

        // Raw original identity lookup used by the existing service.
        when(userMapper.selectByOpenid("wx_bind_001")).thenReturn(existingUser);
        when(userMapper.selectById(10091)).thenReturn(existingUser);

        User bound = userService.bindPhoneToOpenid("wx_bind_001", "13800138000", "session123");

        assertNotNull(bound);
        assertEquals("自定义不重置", bound.getName());
        assertEquals("13800138000", bound.getPhone());
    }
}
