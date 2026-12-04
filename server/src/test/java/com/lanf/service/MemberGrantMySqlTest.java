package com.lanf.service;

import com.lanf.common.ApiException;
import com.lanf.database.FreshInstallBootstrap;
import com.lanf.entity.User;
import com.lanf.mapper.UserMapper;
import com.lanf.security.*;
import com.lanf.service.support.MemberAssetCoordinator;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.StreamUtils;
import javax.sql.DataSource;
import java.sql.Connection;
import java.util.Date;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class MemberGrantMySqlTest extends MemberPrivateRecordMySqlTest {
    private static Object fixture(String field) {
        return ReflectionTestUtils.getField(MemberPrivateRecordMySqlTest.class, field);
    }
    static void migrate(Connection c, String name) throws Exception {
        try (java.io.InputStream in = new ClassPathResource("db/migration/" + name).getInputStream()) {
            ReflectionTestUtils.invokeMethod(FreshInstallBootstrap.class, "executeSql", c, StreamUtils.copyToByteArray(in));
        }
    }
    static void resetGrantSchema(DataSource ds) throws Exception {
        // The parent fixture already validated the loopback synthetic catalog, port and datadir.
        try(Connection c=ds.getConnection(); java.sql.Statement stmt=c.createStatement()) {
            assertEquals("wi128_synthetic",c.getCatalog());
            stmt.execute("DROP TABLE IF EXISTS t_user_identity_grant");
            stmt.execute("DROP TABLE IF EXISTS t_user_identity_anchor");
            stmt.execute("DROP TABLE IF EXISTS t_customer_identity_bootstrap");
            migrate(c,"V081__member_phone_serialization.sql");
            migrate(c,"V085__customer_identity_anchors.sql");
            migrate(c,"V086__member_asset_grants.sql");
        }
    }
    private User account(String openid, String phone) {
        return ReflectionTestUtils.invokeMethod(this,"insertUser",openid,openid,phone,"10.00","2.00",3);
    }
    private Claims claims(String physical, Map<String,Object> issued) {
        return Jwts.claims(issued).setId(physical).setSubject("user").setExpiration(new Date(System.currentTimeMillis()+100000));
    }
    @Test void newInvitationRequiresIssuedCodeAndRewardsOnlyOnce() throws Exception {
        JdbcTemplate db=(JdbcTemplate)fixture("jdbcTemplate");
        User inviter=account("wx_inviter_proven","13812345901");
        User invitee=account("wx_invitee_proven","13812345902");
        DataSource ds=(DataSource)fixture("dataSource");
        resetGrantSchema(ds);
        try {
            db.execute("DROP TABLE IF EXISTS t_customer_invite_code_origin");
            db.execute("DROP TABLE IF EXISTS t_parking_plate");
            db.execute("DROP TABLE IF EXISTS t_invite_record");
            db.execute("CREATE TABLE t_parking_plate(id INT PRIMARY KEY)");
            db.execute("CREATE TABLE t_invite_record(id BIGINT AUTO_INCREMENT PRIMARY KEY,inviter_openid VARCHAR(128),invitee_openid VARCHAR(128),invite_code VARCHAR(32),create_time DATETIME,status INT)");
            try(Connection c=ds.getConnection()){
                migrate(c,"V087__original_personal_record_provenance.sql");
                migrate(c,"V089__invitation_registration_idempotency.sql");
            }
            db.update("UPDATE t_user SET invite_code='legacy' WHERE id=?",inviter.getId());
            db.update("INSERT INTO t_invite_record(invite_code,invitee_openid) VALUES('legacy','legacy-person')");
            com.lanf.mapper.InviteRecordMapper mapper=((org.mybatis.spring.SqlSessionTemplate)fixture("sqlSessionTemplate")).getMapper(com.lanf.mapper.InviteRecordMapper.class);
            com.lanf.service.impl.InviteServiceImpl service=new com.lanf.service.impl.InviteServiceImpl(mapper,null,null,(IUserService)fixture("userService"),null,null,null);
            com.lanf.service.support.CouponIssuanceService rewards=org.mockito.Mockito.mock(com.lanf.service.support.CouponIssuanceService.class);
            ReflectionTestUtils.setField(service,"couponIssuanceService",rewards);
            org.springframework.transaction.support.TransactionTemplate tx=new org.springframework.transaction.support.TransactionTemplate(
                    (org.springframework.transaction.PlatformTransactionManager)fixture("txManager"));
            org.springframework.mock.web.MockHttpServletRequest req=new org.springframework.mock.web.MockHttpServletRequest();
            req.setAttribute(com.lanf.interceptor.UserIdentityInterceptor.ATTR_USER_OPENID,inviter.getOpenid());
            org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(new org.springframework.web.context.request.ServletRequestAttributes(req));
            String code;
            try {
                code=tx.execute(status->service.getInviteCode(inviter.getOpenid()).getData().getInvite_code());
                assertNotEquals("legacy",code);
                assertEquals(code,tx.execute(status->service.getInviteCode(inviter.getOpenid()).getData().getInvite_code()));
            } finally {
                org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
            }
            org.mockito.Mockito.doThrow(new IllegalStateException("synthetic reward failure")).doNothing().when(rewards).grantVerifiedInviteReward(org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.eq(code),org.mockito.ArgumentMatchers.eq(invitee.getOpenid()));
            assertThrows(IllegalStateException.class,()->tx.execute(status->{service.registerVerifiedInvitation(code,invitee.getOpenid());return null;}));
            assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_invite_record WHERE provenance='PROVEN'",Integer.class));
            for(int i=0;i<2;i++) tx.execute(status->{service.registerVerifiedInvitation(code,invitee.getOpenid());return null;});
            org.mockito.Mockito.verify(rewards,org.mockito.Mockito.times(2)).grantVerifiedInviteReward(org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.eq(code),org.mockito.ArgumentMatchers.eq(invitee.getOpenid()));
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_invite_record WHERE provenance='PROVEN' AND origin_user_id=?",Integer.class,inviter.getId()));
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_invite_record WHERE provenance='LEGACY_UNPROVEN' AND invite_code='legacy'",Integer.class));
        } finally {
            db.execute("DROP TABLE IF EXISTS t_customer_invite_code_origin,t_parking_plate,t_invite_record");
        }
    }
    @Test void officialGrantsRequireCurrentOriginPhoneAndEpoch() throws Exception {
        JdbcTemplate db=(JdbcTemplate)fixture("jdbcTemplate");
        User source=account("wx_grant_source",null);
        User owner=account("wx_grant_owner","13812345678");
        User legacy=account("wx_grant_legacy","13812345679");
        resetGrantSchema((DataSource)fixture("dataSource"));
        IMemberMergeService merges=(IMemberMergeService)fixture("mergeService");
        MemberAssetCoordinator coordinator=(MemberAssetCoordinator)ReflectionTestUtils.getField(merges,"assetCoordinator");
        OfficialMemberVerification service=new OfficialMemberVerification(db,coordinator,(UserMapper)fixture("userMapper"),merges);
        MemberGrantValidator validator=new MemberGrantValidator(db);
        String physical=source.getOpenid();
        assertEquals("PHONE_REVIEW_REQUIRED",assertThrows(ApiException.class,()->service.verifyOwn(
                service.capture(physical),legacy.getPhone())).getErrorCode());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_user_identity_grant",Integer.class));
        db.execute("CREATE TRIGGER wi131_fail_grant BEFORE INSERT ON t_user_identity_grant FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic grant rollback'");
        try {
            assertThrows(org.springframework.dao.DataAccessException.class,
                    () -> service.verifyOwn(service.capture(physical),"13812345555"));
        } finally {
            db.execute("DROP TRIGGER wi131_fail_grant");
        }
        assertNull(db.queryForObject("SELECT phone FROM t_user WHERE id=?",String.class,source.getId()));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_user_identity_grant",Integer.class));
        Claims original=claims(owner.getOpenid(),service.verifyOwn(service.capture(owner.getOpenid()),owner.getPhone()));
        validator.validate(original);
        Claims merged=claims(physical,service.verifyOwn(service.capture(physical),owner.getPhone()));
        validator.validate(merged);
        assertEquals(owner.getId(),merged.get("uid"));
        assertEquals(24,db.queryForObject("SELECT balance FROM t_user WHERE id=?",Integer.class,owner.getId()));
        assertThrows(IllegalArgumentException.class,()->validator.validate(original));
        Claims fresh=claims(physical,service.verifyOwn(service.capture(physical),owner.getPhone()));
        validator.validate(fresh);
        MemberAssetAccess access=new MemberAssetAccess(db,validator);
        org.springframework.mock.web.MockHttpServletRequest request=new org.springframework.mock.web.MockHttpServletRequest();
        request.setAttribute(com.lanf.interceptor.UserIdentityInterceptor.ATTR_USER_OPENID,physical);
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(new org.springframework.web.context.request.ServletRequestAttributes(request));
        try {
            request.setAttribute(MemberAssetAccess.VERIFIED_CLAIMS,Jwts.claims().setId(physical).setSubject("user"));
            assertThrows(ApiException.class,()->access.requireOwner(physical));
            request.setAttribute(MemberAssetAccess.VERIFIED_CLAIMS,fresh);
            org.springframework.transaction.support.TransactionTemplate tx=new org.springframework.transaction.support.TransactionTemplate(
                    (org.springframework.transaction.PlatformTransactionManager)fixture("txManager"));
            tx.execute(status->{
                int payer=access.requireOwner(physical);
                assertEquals(owner.getId().intValue(),payer);
                assertTrue(((IUserService)fixture("userService")).subtractBalanceSplitIfEnough(payer,java.math.BigDecimal.ONE,java.math.BigDecimal.ZERO));
                return null;
            });
            assertEquals(23,db.queryForObject("SELECT balance FROM t_user WHERE id=?",Integer.class,owner.getId()));
        } finally {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        }
        WechatMiniProgramAuthService provider = org.mockito.Mockito.mock(WechatMiniProgramAuthService.class);
        JwtTokenService signer = new JwtTokenService("wi131-test-only-key-length-32-or-more", "");
        ReflectionTestUtils.setField(signer,"memberGrants",validator);
        com.lanf.controller.MemberIdentityRenewalController renew = new com.lanf.controller.MemberIdentityRenewalController(provider, validator, signer, java.util.concurrent.TimeUnit.DAYS.toMillis(10));
        request.setAttribute(MemberAssetAccess.VERIFIED_CLAIMS,fresh);
        org.mockito.Mockito.when(provider.verifyExchangeOnly("fresh")).thenReturn(physical);
        String renewed=(String)renew.renew(java.util.Collections.singletonMap("code","fresh"),request).get("user_token");
        assertEquals(fresh.get("gid"),signer.parseToken(renewed).get("gid"));
        org.mockito.Mockito.when(provider.verifyExchangeOnly("wrong")).thenReturn("different");
        assertEquals(403, assertThrows(ApiException.class,()->renew.renew(java.util.Collections.singletonMap("code","wrong"),request)).getHttpStatus());
        long capped=validator.remainingMillis(fresh,java.util.concurrent.TimeUnit.DAYS.toMillis(10));
        assertTrue(capped>0 && capped<=java.util.concurrent.TimeUnit.DAYS.toMillis(7));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_member_merge_log",Integer.class));
        assertEquals(7,db.queryForObject("SELECT DATEDIFF(expires_at,issued_at) FROM t_user_identity_grant WHERE grant_id=?",Integer.class,fresh.get("gid")));
        db.update("UPDATE t_user_identity_grant SET expires_at=NOW() WHERE grant_id=?",fresh.get("gid"));
        assertThrows(IllegalArgumentException.class,()->validator.validate(fresh));
        db.update("UPDATE t_user SET phone='13812349999' WHERE id=?",owner.getId());
        db.update("UPDATE t_user SET phone=? WHERE id=?",owner.getPhone(),owner.getId());
        assertThrows(IllegalArgumentException.class,()->validator.validate(merged));
    }
}
