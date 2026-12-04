package com.lanf.controller;

import com.lanf.entity.User;
import com.lanf.service.IUserService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerProfileContractTest {
    @Test void databaseDetailsNeverReachProfileResponse() {
        com.lanf.service.CustomerProfileService profiles = new com.lanf.service.CustomerProfileService();
        IUserService users = mock(IUserService.class);
        ReflectionTestUtils.setField(profiles,"userService",users);
        when(users.getUserByOpenid("profile-test")).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("jdbc-secret-host SQL SELECT password"));
        User input = new User(); input.setOpenid("profile-test");
        String response = profiles.updateUser(input).toString();
        assertFalse(response.contains("jdbc-secret-host"));
        assertFalse(response.contains("SELECT password"));
    }
    @Test void birthdayRemainsWriteOnceAndNicknameCanChange() {
        com.lanf.service.CustomerProfileService controller = new com.lanf.service.CustomerProfileService();
        IUserService users = mock(IUserService.class);
        ReflectionTestUtils.setField(controller,"userService",users);
        User persisted = new User(); persisted.setId(7); persisted.setBirthday("2000-01-01");
        when(users.getUserByOpenid("profile-test")).thenReturn(persisted);
        when(users.updateProfileMetadata(7,"New name",null,"2001-02-02",null)).thenAnswer(i->{persisted.setName("New name");return true;});
        when(users.getById(7)).thenReturn(persisted);
        User input = new User(); input.setOpenid("profile-test");
        input.setName(" New name "); input.setBirthday("2001-02-02");
        assertEquals(0,controller.updateUser(input).get("code"));
        assertEquals("2000-01-01",persisted.getBirthday());
        assertEquals("New name",persisted.getName());
        verify(users).updateProfileMetadata(7,"New name",null,"2001-02-02",null);
        verify(users,never()).updateById(any(User.class));
    }

    @Test void updateUserRejectsManualPhoneModification() {
        com.lanf.service.CustomerProfileService service = new com.lanf.service.CustomerProfileService();
        IUserService users = mock(IUserService.class);
        ReflectionTestUtils.setField(service, "userService", users);
        User persisted = new User();
        persisted.setId(11);
        persisted.setOpenid("u-no-phone");
        persisted.setPhone(null);
        when(users.getUserByOpenid("u-no-phone")).thenReturn(persisted);

        User input = new User();
        input.setOpenid("u-no-phone");
        input.setPhone("13800009999");
        com.lanf.entity.R res = service.updateUser(input);
        assertEquals(403, res.get("code"));
        verify(users, never()).updateProfileMetadata(anyInt(), any(), any(), any(), any());
    }

    @Test void updateUserResolvesMergedAliasToActivePrimary() {
        com.lanf.service.CustomerProfileService service = new com.lanf.service.CustomerProfileService();
        IUserService users = mock(IUserService.class);
        ReflectionTestUtils.setField(service, "userService", users);
        User alias = new User();
        alias.setId(21);
        alias.setOpenid("alias-oid");
        alias.setMerged_into_user_id(20);
        User primary = new User();
        primary.setId(20);
        primary.setOpenid("primary-oid");
        primary.setPhone("13800135521");
        when(users.getUserByOpenid("alias-oid")).thenReturn(alias);
        when(users.getById(20)).thenReturn(primary);
        when(users.updateProfileMetadata(20, "小王", null, null, null)).thenAnswer(i -> {
            primary.setName("小王");
            return true;
        });

        User input = new User();
        input.setOpenid("alias-oid");
        input.setName("小王");
        input.setPhone("+86 138-0013-5521"); // same normalized phone -> allowed without modifying phone
        com.lanf.entity.R res = service.updateUser(input);
        assertEquals(0, res.get("code"));
        verify(users).updateProfileMetadata(20, "小王", null, null, null);
    }
}
