package com.lanf.saas.tenant.service;

import com.lanf.saas.tenant.entity.SaasStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class TenantIsolationGuardTest {

    @AfterEach
    void cleanup() {
        TenantContextHolder.clear();
    }

    private static TenantContext context(Long tenantId, Integer legacyShopId, List<SaasStore> stores) {
        return new TenantContext(
                tenantId,
                "T" + tenantId,
                1L,
                1,
                "OWNER",
                100L,
                legacyShopId,
                "POS",
                "Asia/Shanghai",
                "06:00",
                stores);
    }

    @Test
    void disabledGuardIsTransparentNoOpForV1Compatibility() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        TenantIsolationGuard guard = new TenantIsolationGuard(jdbc, false);

        TenantContextHolder.set(context(1L, 1, Collections.emptyList()));

        assertDoesNotThrow(() -> guard.assertShopAccessible(999));
        assertDoesNotThrow(() -> guard.assertCategoryAccessible(10));
        verifyNoInteractions(jdbc);
    }

    @Test
    void enabledGuardBlocksCrossTenantShopCategoryDishAndAdminAccess() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        TenantIsolationGuard guard = new TenantIsolationGuard(jdbc, true);

        SaasStore ownStore = new SaasStore();
        ownStore.setId(100L);
        ownStore.setTenant_id(1L);
        ownStore.setLegacy_shop_id(1);

        TenantContextHolder.set(context(1L, 1, Collections.singletonList(ownStore)));

        assertDoesNotThrow(() -> guard.assertShopAccessible(1));
        assertThrows(TenantAccessDeniedException.class, () -> guard.assertShopAccessible(2));

        when(jdbc.queryForList(contains("t_category"), eq(Long.class), eq(55)))
                .thenReturn(Collections.singletonList(2L));
        assertThrows(TenantAccessDeniedException.class, () -> guard.assertCategoryAccessible(55));

        when(jdbc.queryForList(contains("t_category"), eq(Long.class), eq(56)))
                .thenReturn(Collections.singletonList(null));
        assertThrows(TenantAccessDeniedException.class, () -> guard.assertCategoryAccessible(56));

        when(jdbc.queryForList(contains("t_dish"), eq(Long.class), eq(88)))
                .thenReturn(Collections.singletonList(1L));
        assertDoesNotThrow(() -> guard.assertDishAccessible(88));

        when(jdbc.queryForList(contains("t_admin"), eq(Long.class), eq(9)))
                .thenReturn(Collections.singletonList(2L));
        assertThrows(TenantAccessDeniedException.class, () -> guard.assertAdminAccessible(9));
    }

    @Test
    void enabledGuardAssignsCurrentTenantIdOnNewRecords() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        TenantIsolationGuard guard = new TenantIsolationGuard(jdbc, true);

        TenantContextHolder.set(context(7L, 7, Collections.emptyList()));

        guard.assignCategoryTenant(12);
        verify(jdbc).update(contains("UPDATE `t_category` SET v2_saas_tenant_id = ?"), eq(7L), eq(12));
    }
}
