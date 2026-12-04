package com.lanf.service;

import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import java.sql.Connection;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** Executes the actual additive V082 against an old-shaped table with an unknown historical source. */
public class CouponGrantMigrationMySqlTest {
 @BeforeAll static void start() throws Exception {CouponGrantConservationMySqlTest.start();}
 @AfterAll static void stop(){CouponGrantConservationMySqlTest.close();}
 @Test void migrationPreservesUnknownHistoryAndEnablesFutureProvenance() throws Exception {
  CouponGrantConservationMySqlTest f=new CouponGrantConservationMySqlTest();f.schema();InviteEventFixtureSchema.ensure();
  CouponGrantConservationMySqlTest.db.execute("ALTER TABLE t_user_coupon DROP COLUMN source_user_id,DROP COLUMN source_user_openid");
  CouponGrantConservationMySqlTest.db.update("INSERT INTO t_user_coupon(user_openid,coupon_id,get_time,status,expire_time) VALUES('original',1,NOW(),2,NOW())");
  Long old=CouponGrantConservationMySqlTest.db.queryForObject("SELECT id FROM t_user_coupon",Long.class);
  Map<String,Object> before=CouponGrantConservationMySqlTest.db.queryForMap("SELECT id,user_openid,coupon_id,get_time,status,expire_time FROM t_user_coupon WHERE id=?",old);
  try(Connection c=CouponGrantConservationMySqlTest.ds.getConnection()){ScriptUtils.executeSqlScript(c,new ClassPathResource("db/migration/V082__coupon_issuance_original_provenance.sql"));}
  assertEquals(before,CouponGrantConservationMySqlTest.db.queryForMap("SELECT id,user_openid,coupon_id,get_time,status,expire_time FROM t_user_coupon WHERE id=?",old));
  assertNull(CouponGrantConservationMySqlTest.db.queryForObject("SELECT source_user_id FROM t_user_coupon WHERE id=?",Integer.class,old));
  assertNull(CouponGrantConservationMySqlTest.db.queryForObject("SELECT source_user_openid FROM t_user_coupon WHERE id=?",String.class,old));
  assertTrue(f.receive("original",1));assertEquals(2,f.count());assertEquals(1,f.granted());assertEquals(9,f.stock());
  assertEquals(1,CouponGrantConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_user_coupon WHERE id<>? AND source_user_id=1 AND source_user_openid='original'",Integer.class,old));
 }
}
