package com.lanf.service;

import com.lanf.entity.Coupon;
import com.lanf.entity.UserCoupon;
import com.lanf.mapper.RealtimeNotificationMapper;
import com.lanf.notify.service.UnifiedNotificationService;
import com.lanf.realtime.UnifiedSessionRegistry;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Actual unchanged shared notifier + actual notification SQL; only remote session transport is mocked. */
public class CouponGrantAfterCommitMySqlTest {
 CouponGrantConservationMySqlTest fixture=new CouponGrantConservationMySqlTest();
 UnifiedSessionRegistry registry; UnifiedNotificationService notifier; Object authority;
 @BeforeAll static void start() throws Exception {CouponGrantConservationMySqlTest.start();CouponGrantConservationMySqlTest.ss.getSqlSessionFactory().getConfiguration().addMapper(RealtimeNotificationMapper.class);}
 @AfterAll static void stop(){CouponGrantConservationMySqlTest.close();}
 @BeforeEach void setup() throws Exception {
  fixture.schema();CouponGrantConservationMySqlTest.wireServices();
  String sql=new String(org.springframework.util.StreamUtils.copyToByteArray(new ClassPathResource("db/migration/V053__unified_realtime_notification_channel.sql").getInputStream()),StandardCharsets.UTF_8).split("-- 2\\.")[0];
  try(Connection c=CouponGrantConservationMySqlTest.ds.getConnection()){ScriptUtils.executeSqlScript(c,new ByteArrayResource(sql.getBytes(StandardCharsets.UTF_8)));}
  CouponGrantConservationMySqlTest.db.update("DELETE FROM t_realtime_notification");
  registry=mock(UnifiedSessionRegistry.class);when(registry.sendToUser(anyString(),isNull(),any())).thenReturn(1);
  notifier=spy(new UnifiedNotificationService(CouponGrantConservationMySqlTest.ss.getMapper(RealtimeNotificationMapper.class),registry,null));
  Object target=AopTestUtils.getTargetObject(CouponGrantConservationMySqlTest.service);authority=ReflectionTestUtils.getField(target,"couponIssuanceService");
  CouponGrantConservationMySqlTest.wire(authority,"transactionManager",CouponGrantConservationMySqlTest.tm);
  ReflectionTestUtils.setField(authority,"notificationService",notifier);
 }
 @Test void committedGrantActuallyDispatchesThroughExistingNotifier(){assertTrue(fixture.receive("original",1));assertEquals(1,fixture.count());verify(registry,times(1)).sendToUser(eq("original"),isNull(),any());assertEquals(1,CouponGrantConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_realtime_notification WHERE event_type='COUPON_GRANTED'",Integer.class));}
 @Test void outerRollbackCreatesNeitherNoticeNorDispatch(){new TransactionTemplate(CouponGrantConservationMySqlTest.tm).execute(s->{assertTrue(fixture.receive("original",1));s.setRollbackOnly();return null;});fixture.zero();verifyNoInteractions(registry);assertEquals(0,CouponGrantConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_realtime_notification",Integer.class));}
 @Test void failedPostcommitNoticeNeverFailsOrRetriesCommittedCoupon(){AtomicInteger attempts=new AtomicInteger();doAnswer(a->{attempts.incrementAndGet();a.callRealMethod();throw new IllegalStateException("synthetic failure after notification SQL");}).when(notifier).publishCouponGranted(any(UserCoupon.class),any(Coupon.class));assertTrue(fixture.receive("original",1));assertEquals(1,attempts.get());assertEquals(1,fixture.count());assertEquals(1,fixture.granted());assertEquals(9,fixture.stock());assertEquals(0,CouponGrantConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_realtime_notification",Integer.class));verifyNoInteractions(registry);}
}
