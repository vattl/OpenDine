package com.lanf.service;

import com.lanf.entity.Admin;
import com.lanf.entity.AdminRole;
import com.lanf.entity.AdminShop;
import com.lanf.entity.R;
import com.lanf.entity.Role;
import com.lanf.entity.Shop;
import com.lanf.entity.Table;
import com.lanf.mapper.AdminRoleMapper;
import com.lanf.mapper.AdminShopMapper;
import com.lanf.mapper.RoleMapper;
import com.lanf.mapper.TableMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ShopOnboardingServiceTest {

    @Test
    void onboardingStatusReportsNeedsBootstrapWhenEmpty() {
        ShopOnboardingService service = new ShopOnboardingService();
        IAdminService adminService = mock(IAdminService.class);
        IShopService shopService = mock(IShopService.class);
        ReflectionTestUtils.setField(service, "adminService", adminService);
        ReflectionTestUtils.setField(service, "shopService", shopService);

        when(adminService.count()).thenReturn(0);
        when(shopService.count(any())).thenReturn(0);

        Map<String, Object> status = service.getOnboardingStatus();
        assertEquals(false, status.get("hasAdmin"));
        assertEquals(false, status.get("hasShop"));
        assertEquals(true, status.get("needsBootstrap"));
        assertEquals(true, status.get("allowPublicRegister"));
    }

    @Test
    void firstRegisterCreatesSuperAdminAndInitializesShopWithDefaultTables() {
        ShopOnboardingService service = new ShopOnboardingService();
        IAdminService adminService = mock(IAdminService.class);
        IShopService shopService = mock(IShopService.class);
        IAdminShopAccessService accessService = mock(IAdminShopAccessService.class);
        AdminJwtLoginService loginService = mock(AdminJwtLoginService.class);
        RoleMapper roleMapper = mock(RoleMapper.class);
        AdminRoleMapper adminRoleMapper = mock(AdminRoleMapper.class);
        AdminShopMapper adminShopMapper = mock(AdminShopMapper.class);
        TableMapper tableMapper = mock(TableMapper.class);

        ReflectionTestUtils.setField(service, "adminService", adminService);
        ReflectionTestUtils.setField(service, "shopService", shopService);
        ReflectionTestUtils.setField(service, "adminShopAccessService", accessService);
        ReflectionTestUtils.setField(service, "adminJwtLoginService", loginService);
        ReflectionTestUtils.setField(service, "roleMapper", roleMapper);
        ReflectionTestUtils.setField(service, "adminRoleMapper", adminRoleMapper);
        ReflectionTestUtils.setField(service, "adminShopMapper", adminShopMapper);
        ReflectionTestUtils.setField(service, "tableMapper", tableMapper);

        when(adminService.count()).thenReturn(0);
        when(adminService.count(any())).thenReturn(0);
        when(shopService.count()).thenReturn(0);
        when(shopService.count(any())).thenReturn(0);
        when(adminService.save(any(Admin.class))).thenAnswer(inv -> {
            Admin a = inv.getArgument(0);
            a.setId(1);
            return true;
        });
        when(shopService.save(any(Shop.class))).thenAnswer(inv -> {
            Shop s = inv.getArgument(0);
            s.setId(10);
            return true;
        });

        Role superAdminRole = new Role();
        superAdminRole.setId(1);
        superAdminRole.setRole_code("super_admin");
        when(roleMapper.selectOne(any())).thenReturn(superAdminRole);

        Map<String, Object> loginPayload = new HashMap<>();
        loginPayload.put("token", "jwt-first-admin");
        loginPayload.put("adminId", 1);
        when(loginService.buildLoginPayload(any(Admin.class))).thenReturn(loginPayload);

        Map<String, Object> req = new HashMap<>();
        req.put("username", "founder01");
        req.put("password", "Pass123456");
        req.put("realName", "张老板");
        req.put("shopName", "老肥家总店");
        req.put("defaultTableCount", 4);

        R res = service.registerAndInitShop(req, null);
        assertEquals(0, ((Number) res.get("code")).intValue());
        assertEquals("jwt-first-admin", res.get("token"));
        assertEquals(4, res.get("initializedTables"));

        ArgumentCaptor<AdminRole> roleCaptor = ArgumentCaptor.forClass(AdminRole.class);
        verify(adminRoleMapper).insert(roleCaptor.capture());
        assertEquals(1, roleCaptor.getValue().getRole_id());

        ArgumentCaptor<AdminShop> shopBindCaptor = ArgumentCaptor.forClass(AdminShop.class);
        verify(adminShopMapper).insert(shopBindCaptor.capture());
        assertEquals(1, shopBindCaptor.getValue().getAdmin_id());
        assertEquals(10, shopBindCaptor.getValue().getShop_id());

        verify(tableMapper, times(4)).insert(any(Table.class));
    }

    @Test
    void initShopForAuthenticatedAdminBindsShopAndReturnsUpdatedList() {
        ShopOnboardingService service = new ShopOnboardingService();
        IShopService shopService = mock(IShopService.class);
        IAdminShopAccessService accessService = mock(IAdminShopAccessService.class);
        AdminShopMapper adminShopMapper = mock(AdminShopMapper.class);
        TableMapper tableMapper = mock(TableMapper.class);

        ReflectionTestUtils.setField(service, "shopService", shopService);
        ReflectionTestUtils.setField(service, "adminShopAccessService", accessService);
        ReflectionTestUtils.setField(service, "adminShopMapper", adminShopMapper);
        ReflectionTestUtils.setField(service, "tableMapper", tableMapper);

        when(shopService.count()).thenReturn(1);
        when(shopService.count(any())).thenReturn(0);
        when(shopService.save(any(Shop.class))).thenAnswer(inv -> {
            Shop s = inv.getArgument(0);
            s.setId(22);
            return true;
        });

        Shop created = new Shop();
        created.setId(22);
        created.setName("南山分店");
        created.setCode("NS01");
        created.setStatus(1);
        when(accessService.listAccessibleShops(7)).thenReturn(Collections.singletonList(created));
        when(accessService.toShopSummaries(anyList())).thenReturn(Collections.singletonList(
                Collections.singletonMap("id", 22)
        ));

        Map<String, Object> req = new HashMap<>();
        req.put("shopName", "南山分店");
        req.put("shopCode", "NS01");
        req.put("defaultTableCount", 2);

        R res = service.initShopForAdmin(7, req);
        assertEquals(0, ((Number) res.get("code")).intValue());
        assertEquals(2, res.get("initializedTables"));
        verify(adminShopMapper).insert(any(AdminShop.class));
        verify(tableMapper, times(2)).insert(any(Table.class));
    }

    @Test
    void captchaAndEnterpriseApplicationSubmitWorksAndIsOneTimeUse() {
        ShopOnboardingService service = new ShopOnboardingService();
        Map<String, Object> cap = service.createCaptcha();
        String captchaId = (String) cap.get("captchaId");
        String question = (String) cap.get("question");
        assertNotNull(captchaId);
        assertNotNull(question);

        // Compute arithmetic answer from "A + B = ?" or "A - B = ?"
        String[] parts = question.split(" ");
        int a = Integer.parseInt(parts[0]);
        int b = Integer.parseInt(parts[2]);
        int ans = "+".equals(parts[1]) ? (a + b) : (a - b);

        Map<String, Object> req = new HashMap<>();
        req.put("captchaId", captchaId);
        req.put("captchaAnswer", String.valueOf(ans));
        req.put("brandName", "川香烧烤连锁");
        req.put("contactName", "李总");
        req.put("contactPhone", "13800138000");
        req.put("storeCountRange", "6-20家");

        R ok = service.submitApplication(req, null);
        assertEquals(0, ((Number) ok.get("code")).intValue());
        assertNotNull(ok.get("applicationNo"));
        assertEquals("PENDING", ok.get("status"));

        // Reusing the same captcha must fail (one-time consumption)
        R replay = service.submitApplication(req, null);
        assertEquals(400, ((Number) replay.get("code")).intValue());
    }
}
