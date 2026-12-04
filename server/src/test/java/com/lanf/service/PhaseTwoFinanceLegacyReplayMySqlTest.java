package com.lanf.service;

import com.lanf.common.ApiException;
import com.lanf.service.impl.DailyCloseServiceImpl;
import com.lanf.util.AdminPasswordUtil;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PhaseTwoFinanceLegacyReplayMySqlTest {
    private static DailyCloseServiceImpl service(JointMemberWalletPrivacyFixture fixture) {
        return ReflectionTestUtils.invokeMethod(PhaseTwoMerchantCloseMySqlTest.class,
                "reportService", fixture);
    }

    private static void snapshot(JointMemberWalletPrivacyFixture fixture, String day, String merchant, String key) {
        ReflectionTestUtils.invokeMethod(PhaseTwoMerchantCloseMySqlTest.class,
                "snapshot", fixture, day, merchant, 1000);
        fixture.jdbc.update("UPDATE t_daily_close_snapshot SET settle_idempotency_key=? "
                + "WHERE shop_id=1 AND business_day=? AND merchant_key=?", key, day, merchant);
    }

    private static void administrator(JointMemberWalletPrivacyFixture fixture) {
        fixture.jdbc.update("INSERT INTO t_admin (id,userName,password) VALUES (1,?,?)",
                "finance-" + fixture.token.substring(0, 8), AdminPasswordUtil.encode("synthetic-manager"));
    }

    @Test void historicalNamedContextRemainsReadableBeyondEarlierAllGap() throws Exception {
        try (JointMemberWalletPrivacyFixture fixture = new JointMemberWalletPrivacyFixture()) {
            fixture.rollbackOnly(() -> {
                String first = LocalDate.now().minusDays(3).toString();
                String second = LocalDate.now().minusDays(2).toString();
                snapshot(fixture, first, "small_amount", fixture.token + "first");
                snapshot(fixture, second, "small_amount", fixture.token + "second");
                List<Map<String, Object>> original = fixture.jdbc.queryForList(
                        "SELECT * FROM t_daily_close_snapshot WHERE shop_id=1 ORDER BY id");
                DailyCloseServiceImpl close = service(fixture);
                Map<String, Object> context = assertDoesNotThrow(
                        () -> close.getDailyContext(1, 1, second, 30, "small_amount"),
                        "A stored named close must stay readable beyond the earlier ALL gap");
                assertEquals(second, context.get("stat_date"));
                assertEquals(true, context.get("settled"));
                assertEquals(false, context.get("can_settle"));
                assertNull(context.get("precheck_token"), "Immutable context must not mint a new-close token");
                assertEquals(first, context.get("next_close_business_day"));
                ApiException publicPrecheck = assertThrows(ApiException.class,
                        () -> close.precheck(1, 1, second));
                assertEquals("DAILY_CLOSE_OUT_OF_SEQUENCE", publicPrecheck.getErrorCode());
                assertEquals(original, fixture.jdbc.queryForList(
                        "SELECT * FROM t_daily_close_snapshot WHERE shop_id=1 ORDER BY id"));
            });
        }
    }

    @Test void historicalNamedRetryPreservesIdentityWhileNewClosesStayOrdered() throws Exception {
        try (JointMemberWalletPrivacyFixture fixture = new JointMemberWalletPrivacyFixture()) {
            fixture.rollbackOnly(() -> {
                String first = LocalDate.now().minusDays(3).toString();
                String second = LocalDate.now().minusDays(2).toString();
                String key = fixture.token + "second";
                snapshot(fixture, first, "small_amount", fixture.token + "first");
                snapshot(fixture, second, "small_amount", key);
                String future = LocalDate.now().plusDays(2).toString();
                snapshot(fixture, future, "small_amount", fixture.token + "future");
                List<Map<String, Object>> original = fixture.jdbc.queryForList(
                        "SELECT * FROM t_daily_close_snapshot WHERE shop_id=1 ORDER BY id");
                DailyCloseServiceImpl close = service(fixture);
                Map<String, Object> replay = assertDoesNotThrow(
                        () -> close.settle(1, 1, second, null, null, false, key, "small_amount"),
                        "The exact original named key must return the historical close");
                assertEquals(true, replay.get("idempotent"));
                ApiException conflict = assertThrows(ApiException.class,
                        () -> close.settle(1, 1, second, null, null, false, key + "other", "small_amount"));
                assertEquals("DAILY_ALREADY_SETTLED", conflict.getErrorCode());
                ApiException futureRetry = assertThrows(ApiException.class,
                        () -> close.settle(1, 1, future, null, null, false, fixture.token + "future", "small_amount"));
                assertEquals("DAILY_CLOSE_OUT_OF_SEQUENCE", futureRetry.getErrorCode());
                ApiException futureContext = assertThrows(ApiException.class,
                        () -> close.getDailyContext(1, 1, future, 30, "small_amount"));
                assertEquals("DAILY_CLOSE_OUT_OF_SEQUENCE", futureContext.getErrorCode());
                for (String merchant : new String[]{"default", "ALL"}) {
                    ApiException outOfSequence = assertThrows(ApiException.class,
                            () -> close.settle(1, 1, second, null, null, false, key + merchant, merchant));
                    assertEquals("DAILY_CLOSE_OUT_OF_SEQUENCE", outOfSequence.getErrorCode());
                }
                assertEquals(first, close.precheck(1, 1, null).get("next_close_business_day"));
                assertEquals(original, fixture.jdbc.queryForList(
                        "SELECT * FROM t_daily_close_snapshot WHERE shop_id=1 ORDER BY id"));
            });
        }
    }

    @Test void authorizedReopenChangesOnlyTheLatestConsolidatedSnapshot() throws Exception {
        try (JointMemberWalletPrivacyFixture fixture = new JointMemberWalletPrivacyFixture()) {
            fixture.rollbackOnly(() -> {
                String first = LocalDate.now().minusDays(3).toString();
                String second = LocalDate.now().minusDays(2).toString();
                administrator(fixture);
                snapshot(fixture, first, "default", fixture.token + "default");
                snapshot(fixture, first, "ALL", fixture.token + "all");
                snapshot(fixture, second, "small_amount", fixture.token + "small");
                List<Map<String, Object>> named = fixture.jdbc.queryForList(
                        "SELECT * FROM t_daily_close_snapshot WHERE shop_id=1 AND merchant_key<>'ALL' ORDER BY id");
                DailyCloseServiceImpl close = service(fixture);
                assertEquals(true, close.getDailyContext(1, 1, first, 30, "ALL").get("can_reopen"),
                        "Later named close cannot hide latest consolidated reopen");
                assertEquals(false, assertDoesNotThrow(
                        () -> close.getDailyContext(1, 1, second, 30, "small_amount")).get("can_reopen"));
                ApiException wrongPassword = assertThrows(ApiException.class,
                        () -> close.reopen(1, 1, first, "incorrect", "test"));
                assertEquals("AUTH_FAILED", wrongPassword.getErrorCode());
                assertDoesNotThrow(() -> close.reopen(1, 1, first, "synthetic-manager", "scoped reopen"));
                assertEquals("REOPENED", fixture.jdbc.queryForObject("SELECT state FROM t_daily_close_snapshot "
                        + "WHERE shop_id=1 AND business_day=? AND merchant_key='ALL'", String.class, first));
                assertEquals(named, fixture.jdbc.queryForList(
                        "SELECT * FROM t_daily_close_snapshot WHERE shop_id=1 AND merchant_key<>'ALL' ORDER BY id"));
                assertEquals(first, close.precheck(1, 1, null).get("next_close_business_day"));
            });
        }
    }

    @Test void wholeShopReopenDoesNotSelectANamedOnlySnapshot() throws Exception {
        try (JointMemberWalletPrivacyFixture fixture = new JointMemberWalletPrivacyFixture()) {
            fixture.rollbackOnly(() -> {
                String day = LocalDate.now().minusDays(2).toString();
                administrator(fixture);
                snapshot(fixture, day, "small_amount", fixture.token + "named");
                List<Map<String, Object>> original = fixture.jdbc.queryForList(
                        "SELECT * FROM t_daily_close_snapshot WHERE shop_id=1 ORDER BY id");
                ApiException absent = assertThrows(ApiException.class,
                        () -> service(fixture).reopen(1, 1, day, "synthetic-manager", "whole-shop only"));
                assertEquals("SNAPSHOT_NOT_FOUND", absent.getErrorCode());
                assertEquals(original, fixture.jdbc.queryForList(
                        "SELECT * FROM t_daily_close_snapshot WHERE shop_id=1 ORDER BY id"));
            });
        }
    }
}
