package com.lanf.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.controller.admin.AdminCouponController;
import com.lanf.entity.Coupon;
import com.lanf.interceptor.SysInterceptor;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import java.util.Date;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Current existing Admin endpoints and production MyBatis; declared DB default from server/docs schema. */
public class CouponTemplateCounterMySqlTest {
 CouponGrantConservationMySqlTest fixture=new CouponGrantConservationMySqlTest();
 AdminCouponController controller;
 @BeforeAll static void start() throws Exception {CouponGrantConservationMySqlTest.start();}
 @AfterAll static void stop(){CouponGrantConservationMySqlTest.close();}
 @BeforeEach void setup(){fixture.schema();CouponGrantConservationMySqlTest.db.execute("ALTER TABLE t_coupon MODIFY COLUMN granted_count INT NOT NULL DEFAULT 0");controller=new AdminCouponController();MockHttpServletRequest request=new MockHttpServletRequest();request.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID,1);ReflectionTestUtils.setField(controller,"couponMapper",CouponGrantConservationMySqlTest.coupons);ReflectionTestUtils.setField(controller,"httpServletRequest",request);}
 @Test void actualCreationUsesDeclaredDatabaseDefaultDespiteForgedCounter(){assertEquals("0",CouponGrantConservationMySqlTest.db.queryForObject("SELECT COLUMN_DEFAULT FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='t_coupon' AND COLUMN_NAME='granted_count'",String.class));Coupon c=new Coupon();c.setCoupon_name("new-template");c.setCoupon_type("direct_reduction");c.setDiscount_value(BigDecimal.ONE);c.setMin_amount(BigDecimal.ZERO);c.setStart_time(new Date());c.setEnd_time(new Date(System.currentTimeMillis()+86400000));c.setValidity_time(48);c.setStock(25);c.setGranted_count(999);c.setDescription("operator description");assertEquals(0,controller.add(c).get("code"));assertNotNull(c.getId());assertEquals(0,CouponGrantConservationMySqlTest.db.queryForObject("SELECT granted_count FROM t_coupon WHERE id=?",Integer.class,c.getId()));assertEquals(25,CouponGrantConservationMySqlTest.db.queryForObject("SELECT stock FROM t_coupon WHERE id=?",Integer.class,c.getId()));}
 @Test void staleAdminDescriptionEditCannotResetDerivedCount(){Coupon stale=CouponGrantConservationMySqlTest.coupons.selectById(1L);stale.setStock(null);stale.setDescription("changed description");assertTrue(fixture.receive("original",1));assertEquals(0,controller.update(stale).get("code"));assertEquals(1,fixture.granted(),"derived count must survive stale generic template update");assertEquals(9,fixture.stock());assertEquals("changed description",CouponGrantConservationMySqlTest.db.queryForObject("SELECT description FROM t_coupon WHERE id=1",String.class));}
 @Test void explicitOperatorStockAndDescriptionRemainEditableWithoutCounterReset(){Coupon stale=CouponGrantConservationMySqlTest.coupons.selectById(1L);stale.setStock(25);stale.setDescription("intentional remaining stock adjustment");assertTrue(fixture.receive("original",1));assertEquals(0,controller.update(stale).get("code"));assertEquals(1,fixture.granted());assertEquals(25,fixture.stock());assertEquals("intentional remaining stock adjustment",CouponGrantConservationMySqlTest.db.queryForObject("SELECT description FROM t_coupon WHERE id=1",String.class));}
 @Test void metricRemainsVisibleWhileJsonCannotSupplyHistory() throws Exception {ObjectMapper m=new ObjectMapper();Coupon c=new Coupon();c.setGranted_count(7);assertEquals(7,m.readTree(m.writeValueAsString(c)).get("granted_count").asInt());Coupon input=m.readValue("{\"coupon_name\":\"test\",\"granted_count\":999}",Coupon.class);assertNull(input.getGranted_count(),"client JSON cannot supply derived grant history");}
 @Test void concurrentStaleMetadataSaveAfterGrantKeepsRealCount() throws Exception {Coupon stale=CouponGrantConservationMySqlTest.coupons.selectById(1L);stale.setStock(null);stale.setDescription("concurrent operator metadata");ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch committed=new CountDownLatch(1);try{Future<Boolean>g=pool.submit(()->{boolean success=fixture.receive("original",1);committed.countDown();return success;});Future<?>u=pool.submit(()->{committed.await();return controller.update(stale);});assertTrue(g.get(20,TimeUnit.SECONDS));u.get(20,TimeUnit.SECONDS);assertEquals(1,fixture.count());assertEquals(1,fixture.granted());assertEquals(9,fixture.stock());assertEquals("concurrent operator metadata",CouponGrantConservationMySqlTest.db.queryForObject("SELECT description FROM t_coupon WHERE id=1",String.class));}finally{pool.shutdownNow();}}
}
