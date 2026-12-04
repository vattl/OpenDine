package com.lanf.service;

import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** Run BEFORE and AFTER a verified same-datadir private MySQL restart in separate JVMs. */
public class CouponGrantRestartMySqlTest {
 @BeforeAll static void start() throws Exception {CouponGrantConservationMySqlTest.start();}
 @AfterAll static void stop(){CouponGrantConservationMySqlTest.close();}
 @Test void durableCodeAndCanonicalIssuanceAcrossDatabaseRestart() throws Exception {
  CouponGrantConservationMySqlTest f=new CouponGrantConservationMySqlTest();String phase=System.getenv("WI130_RESTART_PHASE");
  assertTrue("BEFORE".equals(phase)||"AFTER".equals(phase),"Explicit private restart verification phase required");
  if("BEFORE".equals(phase)){
   f.schema();InviteEventFixtureSchema.ensure();assertTrue(f.ok(CouponGrantConservationMySqlTest.service.receiveCouponByRedeemCode("original","one-use")));f.actualMerge();assertTrue(f.trusted("original",1));
  }
  assertEquals(2,f.count());assertEquals(2,f.granted());assertEquals(8,f.stock());
  assertEquals(2,CouponGrantConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_user_coupon WHERE user_openid='canonical' AND source_user_id=1 AND source_user_openid='original'",Integer.class));
  assertEquals(1,CouponGrantConservationMySqlTest.db.queryForObject("SELECT status FROM t_coupon_redeem_code WHERE redeem_code='one-use'",Integer.class));
  assertEquals("original",CouponGrantConservationMySqlTest.db.queryForObject("SELECT used_openid FROM t_coupon_redeem_code WHERE redeem_code='one-use'",String.class));
  assertEquals("original",CouponGrantConservationMySqlTest.db.queryForObject("SELECT openid FROM t_private_record",String.class));
  if("AFTER".equals(phase)){
   assertFalse(f.ok(CouponGrantConservationMySqlTest.service.receiveCouponByRedeemCode("canonical","one-use")));
   assertFalse(f.receive("original",1));assertEquals(2,f.count());
   assertTrue(f.trusted("original",1));assertEquals(3,f.count());assertEquals(3,f.granted());assertEquals(7,f.stock());
   assertEquals(3,CouponGrantConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_user_coupon WHERE user_openid='canonical' AND source_user_openid='original'",Integer.class));
  }
 }
}
