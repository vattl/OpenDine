package com.lanf.service;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import java.sql.Connection;

/** Test-only additive schema support, never a production writer or assertion substitute. */
public final class InviteEventFixtureSchema {
 private InviteEventFixtureSchema() { }
 public static void ensure() throws Exception {
  Integer count=CouponGrantConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='t_invite_record' AND COLUMN_NAME='inviter_user_coupon_id'",Integer.class);
  if(count==1)return;
  ClassPathResource actual=new ClassPathResource("db/migration/V083__invite_coupon_event_role_authority.sql");
  if(actual.exists()){
   try(Connection c=CouponGrantConservationMySqlTest.ds.getConnection()){ScriptUtils.executeSqlScript(c,actual);}
  }else{
   // Pre-fix current-source RED scaffold only: approved future columns, not fake issuance logic.
   // Existing production ignores them and must fail ordinary business assertions. V083 is NEW_AFTER_RED.
   CouponGrantConservationMySqlTest.db.execute("ALTER TABLE t_invite_record ADD COLUMN inviter_user_coupon_id BIGINT NULL DEFAULT NULL, ADD COLUMN invitee_user_coupon_id BIGINT NULL DEFAULT NULL");
   CouponGrantConservationMySqlTest.db.execute("ALTER TABLE t_invite_record ALTER COLUMN inviter_user_coupon_id SET DEFAULT 0, ALTER COLUMN invitee_user_coupon_id SET DEFAULT 0");
  }
 }
}
