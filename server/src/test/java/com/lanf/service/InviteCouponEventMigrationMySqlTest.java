package com.lanf.service;

import com.lanf.entity.InviteRecord;
import com.lanf.mapper.InviteRecordMapper;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import java.sql.Connection;
import static org.junit.jupiter.api.Assertions.*;

/** Post-fix regression executes actual V083 with rows that predate its two-phase default change. */
public class InviteCouponEventMigrationMySqlTest {
 @BeforeAll static void start() throws Exception {CouponGrantConservationMySqlTest.start();}
 @AfterAll static void close(){CouponGrantConservationMySqlTest.close();}
 @Test void historicalRowsStayNullAndOnlyNewRecordsReceiveTrustedZeroDefaults() throws Exception {
  new CouponGrantConservationMySqlTest().schema();
  CouponGrantConservationMySqlTest.db.update("INSERT INTO t_invite_record(invite_code,inviter_openid,invitee_openid,status) VALUES('old-event','original','other',0)");
  long old=CouponGrantConservationMySqlTest.db.queryForObject("SELECT id FROM t_invite_record",Long.class);
  java.util.Map<String,Object> before=CouponGrantConservationMySqlTest.db.queryForMap("SELECT * FROM t_invite_record WHERE id=?",old);
  try(Connection c=CouponGrantConservationMySqlTest.ds.getConnection()){ScriptUtils.executeSqlScript(c,new ClassPathResource("db/migration/V083__invite_coupon_event_role_authority.sql"));}
  assertNull(CouponGrantConservationMySqlTest.db.queryForObject("SELECT inviter_user_coupon_id FROM t_invite_record WHERE id=?",Long.class,old));
  assertNull(CouponGrantConservationMySqlTest.db.queryForObject("SELECT invitee_user_coupon_id FROM t_invite_record WHERE id=?",Long.class,old));
  java.util.Map<String,Object> after=CouponGrantConservationMySqlTest.db.queryForMap("SELECT * FROM t_invite_record WHERE id=?",old);after.remove("inviter_user_coupon_id");after.remove("invitee_user_coupon_id");assertEquals(before,after);
  InviteRecord n=new InviteRecord();n.setInvite_code("new-event");n.setInviter_openid("original");n.setInvitee_openid("other");n.setStatus(0);
  assertEquals(1,CouponGrantConservationMySqlTest.ss.getMapper(InviteRecordMapper.class).insert(n));assertNotNull(n.getId());assertTrue(n.getId()>old);
  assertEquals(0L,CouponGrantConservationMySqlTest.db.queryForObject("SELECT inviter_user_coupon_id FROM t_invite_record WHERE id=?",Long.class,n.getId()));
  assertEquals(0L,CouponGrantConservationMySqlTest.db.queryForObject("SELECT invitee_user_coupon_id FROM t_invite_record WHERE id=?",Long.class,n.getId()));
 }
}
