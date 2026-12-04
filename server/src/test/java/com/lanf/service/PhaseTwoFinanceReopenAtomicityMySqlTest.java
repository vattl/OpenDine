package com.lanf.service;

import com.lanf.common.ApiException;
import com.lanf.entity.DailyCloseSnapshot;
import com.lanf.mapper.DailyCloseSnapshotMapper;
import com.lanf.service.impl.DailyCloseServiceImpl;
import com.lanf.util.AdminPasswordUtil;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class PhaseTwoFinanceReopenAtomicityMySqlTest {
    private static DailyCloseServiceImpl rawService(JointMemberWalletPrivacyFixture fixture) {
        return ReflectionTestUtils.invokeMethod(PhaseTwoMerchantCloseMySqlTest.class,
                "reportService", fixture);
    }

    private static IDailyCloseService transactional(DailyCloseServiceImpl service,
                                                   JointMemberWalletPrivacyFixture fixture) {
        ProxyFactory proxy = new ProxyFactory(service);
        proxy.addAdvice(new TransactionInterceptor(fixture.transactions,
                new AnnotationTransactionAttributeSource()));
        return (IDailyCloseService) proxy.getProxy();
    }

    private static void administrator(JointMemberWalletPrivacyFixture fixture) {
        fixture.jdbc.update("INSERT INTO t_admin (id,userName,password) VALUES (1,?,?)",
                "atomic-" + fixture.token.substring(0, 8), AdminPasswordUtil.encode("synthetic-manager"));
    }

    private static Map<String, Object> close(IDailyCloseService service, String day, String key) {
        String token = (String) service.precheck(1, 1, day).get("precheck_token");
        assertNotNull(token, "Real ALL settlement requires a signed production precheck token");
        return service.settle(1, 1, day, token, null, false, key, "ALL");
    }

    @Test void reopeningAFormallySettledDayClearsTheSameDailyStatRow() throws Exception {
        try (JointMemberWalletPrivacyFixture fixture = new JointMemberWalletPrivacyFixture()) {
            fixture.rollbackOnly(() -> {
                administrator(fixture);
                IDailyCloseService service = transactional(rawService(fixture), fixture);
                String day = LocalDate.now().minusDays(5).toString();
                DailyCloseSnapshot snapshot = (DailyCloseSnapshot) close(
                        service, day, fixture.token + "projection").get("snapshot");
                Map<String, Object> before = fixture.jdbc.queryForMap(
                        "SELECT * FROM t_daily_stat WHERE shop_id=1 AND snapshot_id=?", snapshot.getId());
                assertNotNull(before.get("settled_at"), "The formal settlement must persist its timestamp");
                service.reopen(1, 1, day, "synthetic-manager", "clear persisted projection");
                Map<String, Object> after = fixture.jdbc.queryForMap(
                        "SELECT * FROM t_daily_stat WHERE id=?", before.get("id"));
                assertEquals(before.get("id"), after.get("id"));
                assertEquals(before.get("snapshot_id"), after.get("snapshot_id"));
                assertNull(after.get("settled_at"), "Actual MyBatis update must persist SQL NULL on reopen");
                assertEquals("REOPENED", fixture.jdbc.queryForObject(
                        "SELECT state FROM t_daily_close_snapshot WHERE id=?", String.class, snapshot.getId()));
            });
        }
    }

    @Test void competingNextDayCloseCannotCommitAfterAnEarlierDayReopens() throws Exception {
        try (JointMemberWalletPrivacyFixture fixture = new JointMemberWalletPrivacyFixture()) {
            if (fixture.jdbc.queryForObject("SELECT COUNT(*) FROM t_daily_close_snapshot WHERE shop_id=1",
                    Integer.class) != 0) {
                throw new IllegalStateException("Owned transaction fixture must start without snapshots");
            }
            // Prove the observer is supported before orchestrating either transaction.
            fixture.jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.innodb_trx WHERE 1=0", Integer.class);
            String first = LocalDate.now().minusDays(5).toString();
            String second = LocalDate.parse(first).plusDays(1).toString();
            String firstKey = fixture.token + "first";
            String secondKey = fixture.token + "second";
            CountDownLatch releaseReopen = new CountDownLatch(1);
            ExecutorService workers = Executors.newFixedThreadPool(2);
            try {
                administrator(fixture);
                IDailyCloseService setup = transactional(rawService(fixture), fixture);
                close(setup, first, firstKey);
                String nextToken = (String) setup.precheck(1, 1, second).get("precheck_token");
                assertNotNull(nextToken);

                DailyCloseServiceImpl raw = rawService(fixture);
                DailyCloseSnapshotMapper snapshots = (DailyCloseSnapshotMapper) ReflectionTestUtils.getField(raw, "snapshotMapper");
                IShopService shops = (IShopService) ReflectionTestUtils.getField(raw, "shopService");
                CountDownLatch latestRead = new CountDownLatch(1);
                AtomicReference<Thread> reopenThread = new AtomicReference<>();
                AtomicReference<Thread> settleThread = new AtomicReference<>();
                AtomicLong settlementConnection = new AtomicLong();
                AtomicBoolean paused = new AtomicBoolean();

                DailyCloseSnapshotMapper observedSnapshots = (DailyCloseSnapshotMapper) Proxy.newProxyInstance(
                        DailyCloseSnapshotMapper.class.getClassLoader(), new Class<?>[]{DailyCloseSnapshotMapper.class},
                        (proxy, method, arguments) -> {
                            Object result;
                            try { result = method.invoke(snapshots, arguments); }
                            catch (InvocationTargetException exception) { throw exception.getCause(); }
                            if (Thread.currentThread() == reopenThread.get()
                                    && "selectList".equals(method.getName()) && paused.compareAndSet(false, true)) {
                                System.out.println("PAUSED_AFTER_REAL_REOPEN_LATEST_SELECT");
                                latestRead.countDown();
                                if (!releaseReopen.await(40, TimeUnit.SECONDS)) {
                                    throw new IllegalStateException("Controlled reopen was not released");
                                }
                            }
                            return result;
                        });
                IShopService observedShops = (IShopService) Proxy.newProxyInstance(
                        IShopService.class.getClassLoader(), new Class<?>[]{IShopService.class},
                        (proxy, method, arguments) -> {
                            if (Thread.currentThread() == settleThread.get() && settlementConnection.get() == 0) {
                                settlementConnection.set(fixture.jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class));
                            }
                            try { return method.invoke(shops, arguments); }
                            catch (InvocationTargetException exception) { throw exception.getCause(); }
                        });
                ReflectionTestUtils.setField(raw, "snapshotMapper", observedSnapshots);
                ReflectionTestUtils.setField(raw, "shopService", observedShops);
                IDailyCloseService service = transactional(raw, fixture);
                Future<Map<String, Object>> reopen = workers.submit(() -> {
                    reopenThread.set(Thread.currentThread());
                    return service.reopen(1, 1, first, "synthetic-manager", "controlled competing close");
                });
                if (!latestRead.await(25, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("The real latest-day query did not execute");
                }
                Future<String> settle = workers.submit(() -> {
                    settleThread.set(Thread.currentThread());
                    try {
                        service.settle(1, 1, second, nextToken, null, false, secondKey, "ALL");
                        return "COMMITTED";
                    } catch (ApiException exception) {
                        return exception.getErrorCode();
                    }
                });
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                boolean waiting = false;
                while (!settle.isDone() && System.nanoTime() < deadline) {
                    long connection = settlementConnection.get();
                    if (connection > 0) {
                        waiting = fixture.jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.innodb_trx "
                                + "WHERE trx_mysql_thread_id=? AND trx_state='LOCK WAIT'", Integer.class, connection) > 0;
                    }
                    if (waiting) break;
                    Thread.sleep(30);
                }
                if (!settle.isDone() && !waiting) {
                    throw new IllegalStateException("Could not observe settlement completion or database lock wait");
                }
                System.out.println("OBSERVED_SETTLEMENT_LOCK_WAIT=" + waiting);
                releaseReopen.countDown();
                assertEquals(true, reopen.get(35, TimeUnit.SECONDS).get("reopened"));
                String closeResult = settle.get(35, TimeUnit.SECONDS);
                String earlier = fixture.jdbc.queryForObject("SELECT state FROM t_daily_close_snapshot "
                        + "WHERE shop_id=1 AND business_day=? AND merchant_key='ALL'", String.class, first);
                Integer laterClosed = fixture.jdbc.queryForObject("SELECT COUNT(*) FROM t_daily_close_snapshot "
                        + "WHERE shop_id=1 AND business_day=? AND merchant_key='ALL' AND state='CLOSED'",
                        Integer.class, second);
                System.out.println("COMPETING_TIMELINE=" + earlier + ",laterClosed=" + laterClosed + ",settle=" + closeResult);
                assertFalse("REOPENED".equals(earlier) && laterClosed > 0,
                        "A next-day close must not commit across an earlier authorized reopen");
                assertEquals("DAILY_CLOSE_OUT_OF_SEQUENCE", closeResult);
            } finally {
                releaseReopen.countDown();
                workers.shutdownNow();
                if (!workers.awaitTermination(40, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Controlled transaction workers did not terminate");
                }
                List<Long> ids = fixture.jdbc.queryForList("SELECT id FROM t_daily_close_snapshot "
                        + "WHERE shop_id=1 AND settle_idempotency_key IN (?,?)", Long.class, firstKey, secondKey);
                for (Long id : ids) fixture.jdbc.update("DELETE FROM t_daily_stat WHERE shop_id=1 AND snapshot_id=?", id);
                fixture.jdbc.update("DELETE FROM t_daily_close_snapshot WHERE shop_id=1 AND settle_idempotency_key IN (?,?)",
                        firstKey, secondKey);
                fixture.jdbc.update("DELETE FROM t_admin WHERE id=1 AND userName=?", "atomic-" + fixture.token.substring(0, 8));
            }
        }
    }
}
