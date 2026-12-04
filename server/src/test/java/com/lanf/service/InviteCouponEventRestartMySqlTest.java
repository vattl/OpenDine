package com.lanf.service;

import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** Separate JVMs around a real same-datadir restart; event-role ID is persistent authority. */
public class InviteCouponEventRestartMySqlTest {
 @BeforeAll static void start() throws Exception {CouponGrantConservationMySqlTest.start();}
 @AfterAll static void close(){CouponGrantConservationMySqlTest.close();}
 @Test void inviteeRoleSurvivesDatabaseRestartAndLaterInviterCompletesOnlyItsOwnRole() throws Exception {
  CouponGrantConservationMySqlTest f=new CouponGrantConservationMySqlTest();String phase=System.getenv("WI130_INVITE_RESTART_PHASE");assertTrue("BEFORE".equals(phase)||"AFTER".equals(phase));
  if("BEFORE".equals(phase)){f.schema();InviteEventFixtureSchema.ensure();f.template(2,"新用户注册券",10);CouponGrantConservationMySqlTest.db.update("INSERT INTO t_invite_record(invite_code,inviter_openid,invitee_openid,status) VALUES('event','original','other',0)");CouponGrantConservationMySqlTest.invite.giveReward("event","other");}
  long id=CouponGrantConservationMySqlTest.db.queryForObject("SELECT invitee_user_coupon_id FROM t_invite_record",Long.class);assertTrue(id>0);assertEquals(1,f.count());assertEquals(0,CouponGrantConservationMySqlTest.db.queryForObject("SELECT status FROM t_invite_record",Integer.class));assertNull(CouponGrantConservationMySqlTest.db.queryForObject("SELECT reward_id FROM t_invite_record",Long.class));
  assertEquals("other",CouponGrantConservationMySqlTest.db.queryForObject("SELECT source_user_openid FROM t_user_coupon WHERE id=?",String.class,id));
  if("AFTER".equals(phase)){CouponGrantConservationMySqlTest.invite.giveReward("event","other");assertEquals(1,f.count());assertEquals(id,CouponGrantConservationMySqlTest.db.queryForObject("SELECT invitee_user_coupon_id FROM t_invite_record",Long.class));CouponGrantConservationMySqlTest.db.update("UPDATE t_coupon SET coupon_name='邀请好友奖励券' WHERE id=1");CouponGrantConservationMySqlTest.invite.giveReward("event","other");assertEquals(2,f.count());assertEquals(1,CouponGrantConservationMySqlTest.db.queryForObject("SELECT status FROM t_invite_record",Integer.class));assertEquals(1L,CouponGrantConservationMySqlTest.db.queryForObject("SELECT reward_id FROM t_invite_record",Long.class));assertTrue(CouponGrantConservationMySqlTest.db.queryForObject("SELECT inviter_user_coupon_id FROM t_invite_record",Long.class)>0);assertEquals(id,CouponGrantConservationMySqlTest.db.queryForObject("SELECT invitee_user_coupon_id FROM t_invite_record",Long.class));assertEquals(1,CouponGrantConservationMySqlTest.db.queryForObject("SELECT granted_count FROM t_coupon WHERE id=2",Integer.class));}
 }
}
