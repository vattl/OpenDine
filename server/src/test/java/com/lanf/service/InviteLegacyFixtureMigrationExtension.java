package com.lanf.service;

import org.junit.jupiter.api.extension.BeforeTestExecutionCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.core.io.ClassPathResource;
import java.nio.file.Paths;

/** TEST_ONLY: keep original frozen fixture/assertions byte-identical while installing actual new schema. */
public final class InviteLegacyFixtureMigrationExtension implements BeforeTestExecutionCallback {
 @Override public void beforeTestExecution(ExtensionContext context) throws Exception {
  if(context.getRequiredTestClass()!=CouponGrantConservationMySqlTest.class)return;
  String observed=CouponGrantConservationMySqlTest.db.queryForObject("SELECT @@datadir",String.class);
  if(!Paths.get(observed).toAbsolutePath().normalize().equals(Paths.get(System.getenv("WI130_MYSQL_DATADIR")).toAbsolutePath().normalize()))throw new IllegalStateException("Owned fixture datadir mismatch");
  if(!new ClassPathResource("db/migration/V083__invite_coupon_event_role_authority.sql").exists())throw new IllegalStateException("Actual V083 required; adapter cannot invent schema");
  int columns=CouponGrantConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='t_invite_record' AND COLUMN_NAME='inviter_user_coupon_id'",Integer.class);
  if(columns==0&&CouponGrantConservationMySqlTest.db.queryForObject("SELECT COUNT(*) FROM t_invite_record",Integer.class)!=0)throw new IllegalStateException("Frozen fixture must have an empty old invite table before migration");
  InviteEventFixtureSchema.ensure();
 }
}
