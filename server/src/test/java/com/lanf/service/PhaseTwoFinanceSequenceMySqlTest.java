package com.lanf.service;

import com.lanf.common.ApiException;
import com.lanf.service.impl.DailyCloseServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class PhaseTwoFinanceSequenceMySqlTest {
    private static DailyCloseServiceImpl service(JointMemberWalletPrivacyFixture fixture) {
        return ReflectionTestUtils.invokeMethod(PhaseTwoMerchantCloseMySqlTest.class,
                "reportService", fixture);
    }

    private static void snapshot(JointMemberWalletPrivacyFixture fixture, String day, String merchant) {
        ReflectionTestUtils.invokeMethod(PhaseTwoMerchantCloseMySqlTest.class,
                "snapshot", fixture, day, merchant, 0);
    }

    @Test void namedCloseDoesNotAdvanceImplicitShopDay() throws Exception {
        try (JointMemberWalletPrivacyFixture fixture = new JointMemberWalletPrivacyFixture()) {
            fixture.rollbackOnly(() -> {
                String day = LocalDate.now().minusDays(2).toString();
                snapshot(fixture, day, "small_amount");
                Map<String, Object> result = service(fixture).precheck(1, 1, null);
                assertEquals(day, result.get("stat_date"),
                        "Named merchant closure must not complete the shop-wide day");
                assertEquals(day, result.get("next_close_business_day"));
            });
        }
    }

    @Test void namedClosedSnapshotCannotHideReopenedConsolidatedDay() throws Exception {
        try (JointMemberWalletPrivacyFixture fixture = new JointMemberWalletPrivacyFixture()) {
            fixture.rollbackOnly(() -> {
                String day = LocalDate.now().minusDays(2).toString();
                snapshot(fixture, day, "ALL");
                fixture.jdbc.update("UPDATE t_daily_close_snapshot SET state='REOPENED' "
                        + "WHERE shop_id=1 AND business_day=? AND merchant_key='ALL'", day);
                snapshot(fixture, day, "default");
                assertEquals(day, service(fixture).precheck(1, 1, null).get("stat_date"),
                        "Reopened consolidated state must survive a later named close");
            });
        }
    }

    @Test void consolidatedCloseAdvancesToTheFirstMissingDay() throws Exception {
        try (JointMemberWalletPrivacyFixture fixture = new JointMemberWalletPrivacyFixture()) {
            fixture.rollbackOnly(() -> {
                LocalDate first = LocalDate.now().minusDays(3);
                snapshot(fixture, first.toString(), "ALL");
                snapshot(fixture, first.plusDays(2).toString(), "ALL");
                assertEquals(first.plusDays(1).toString(),
                        service(fixture).precheck(1, 1, null).get("stat_date"));
            });
        }
    }

    @Test void consolidatedContextDoesNotUseNamedMerchantSnapshots() throws Exception {
        try (JointMemberWalletPrivacyFixture fixture = new JointMemberWalletPrivacyFixture()) {
            fixture.rollbackOnly(() -> {
                String day = LocalDate.now().minusDays(2).toString();
                snapshot(fixture, day, "small_amount");
                snapshot(fixture, day, "default");
                Map<String, Object> context = assertDoesNotThrow(
                        () -> service(fixture).getDailyContext(1, 1, day, 30, "ALL"),
                        "Consolidated context must distinguish merchant snapshots");
                assertEquals(false, context.get("settled"));
                Map<String, Object> list = assertDoesNotThrow(
                        () -> service(fixture).listZReports(1, day, day, null, 20));
                java.util.List<?> items = (java.util.List<?>) list.get("items");
                assertEquals(1, items.size(), "Named-only history must retain the earliest report day");
            });
        }
    }

    @Test void concurrentDuplicateSettlementUsesOneImmutableSnapshot() throws Exception {
        try (JointMemberWalletPrivacyFixture fixture = new JointMemberWalletPrivacyFixture()) {
            String day = LocalDate.now().minusDays(5).toString();
            assertEquals(0, fixture.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM t_daily_close_snapshot WHERE shop_id=1", Integer.class));
            ProxyFactory factory = new ProxyFactory(service(fixture));
            factory.addAdvice(new TransactionInterceptor(fixture.transactions,
                    new AnnotationTransactionAttributeSource()));
            IDailyCloseService transactional = (IDailyCloseService) factory.getProxy();
            String token = (String) transactional.precheck(1, 1, day).get("precheck_token");
            assertNotNull(token);
            String key = fixture.token + "concurrent";
            ExecutorService workers = Executors.newFixedThreadPool(2);
            CountDownLatch start = new CountDownLatch(1);
            java.util.concurrent.Callable<Boolean> attempt = () -> {
                assertTrue(start.await(10, TimeUnit.SECONDS));
                try {
                    transactional.settle(1, 1, day, token, null, false, key, "small_amount");
                    return true;
                } catch (ConcurrencyFailureException | DuplicateKeyException exception) {
                    return false;
                } catch (ApiException exception) {
                    if (exception.getHttpStatus() != 409 && exception.getHttpStatus() != 400) throw exception;
                    return false;
                }
            };
            try {
                Future<Boolean> first = workers.submit(attempt);
                Future<Boolean> second = workers.submit(attempt);
                start.countDown();
                boolean firstSuccess = first.get(45, TimeUnit.SECONDS);
                boolean secondSuccess = second.get(45, TimeUnit.SECONDS);
                assertTrue(firstSuccess || secondSuccess, "At least one transaction must commit");
                assertEquals(1, fixture.jdbc.queryForObject("SELECT COUNT(*) FROM t_daily_close_snapshot "
                        + "WHERE shop_id=1 AND business_day=? AND merchant_key='small_amount'",
                        Integer.class, day));
                Map<String, Object> original = fixture.jdbc.queryForMap("SELECT * FROM t_daily_close_snapshot "
                        + "WHERE shop_id=1 AND business_day=? AND merchant_key='small_amount'", day);
                assertEquals(true, transactional.settle(1, 1, day, token, null, false, key, "small_amount")
                        .get("idempotent"));
                assertEquals(original, fixture.jdbc.queryForMap("SELECT * FROM t_daily_close_snapshot WHERE id=?",
                        original.get("id")), "Committed snapshot must survive retry byte-for-value");
            } finally {
                workers.shutdownNow();
                assertTrue(workers.awaitTermination(10, TimeUnit.SECONDS));
                fixture.jdbc.update("DELETE FROM t_daily_close_snapshot WHERE shop_id=1 AND business_day=? "
                        + "AND settle_idempotency_key=?", day, key);
            }
        }
    }
}
