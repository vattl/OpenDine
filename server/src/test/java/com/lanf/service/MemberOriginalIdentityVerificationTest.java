package com.lanf.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.controller.ParkingPlateController;
import com.lanf.entity.R;
import com.lanf.entity.User;
import com.lanf.interceptor.UserIdentityInterceptor;
import com.lanf.service.impl.WechatMiniProgramAuthServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Supplementary unchanged login/debit/controller guards; provider responses are controlled mocks.
 * Run only #originalLoginPrivateReadsAndDebitBoundaryBeforeAfterMerge; inherited frozen tests
 * are independently executed by the canonical WI128 runner, never edited or reclassified here.
 */
public class MemberOriginalIdentityVerificationTest extends MemberPrivateRecordMySqlTest {
    private static Object fixture(String name) throws Exception {
        Field field=MemberPrivateRecordMySqlTest.class.getDeclaredField(name);
        field.setAccessible(true);return field.get(null);
    }
    @Test void originalLoginPrivateReadsAndDebitBoundaryBeforeAfterMerge() throws Exception {
        User[] p=ReflectionTestUtils.invokeMethod(this,"pair");
        IUserService users=(IUserService)fixture("userService");
        IMemberMergeService merges=(IMemberMergeService)fixture("mergeService");
        IShopMemberWalletService wallets=(IShopMemberWalletService)fixture("walletService");
        org.springframework.jdbc.core.JdbcTemplate db=(org.springframework.jdbc.core.JdbcTemplate)fixture("jdbcTemplate");
        // Test-only base schemas are recreated by the inherited fixture. Install current migrations.

        db.execute("DROP TABLE IF EXISTS t_user_identity_anchor, t_customer_identity_bootstrap");
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource("db/migration/V085__customer_identity_anchors.sql"),
                new org.springframework.core.io.ClassPathResource("db/migration/V087__original_personal_record_provenance.sql")
        ).execute(db.getDataSource());
        for (int i=0;i<p.length;i++) {
            db.update("INSERT INTO t_parking_plate(id,user_id,plate_number,origin_user_id,physical_openid,provenance) VALUES(?,?,?,?,?,'PROVEN')",
                    10+i,p[i].getId(),"PROVEN_"+i,p[i].getId(),p[i].getOpenid());
        }
        // Legacy evidence stays hidden, even when its mutable owner text exactly matches.
        OriginalParkingRecords personalParking = new OriginalParkingRecords(db);
        assertFalse(personalParking.matches("wx_primary","PLATE_P"));
        assertTrue(personalParking.matches("wx_primary","PROVEN_0"));
        assertFalse(personalParking.matches("wx_secondary","PROVEN_0"));
        assertThrows(com.lanf.common.ApiException.class, () -> personalParking.update("wx_secondary",10L,true));
        assertEquals(0,db.queryForObject("SELECT is_delete FROM t_parking_plate WHERE id=10",Integer.class).intValue());

        db.update("INSERT INTO t_order(order_no,openid) VALUES('NEW_ORIGIN','wx_primary')");
        Integer newOrder=db.queryForObject("SELECT id FROM t_order WHERE order_no='NEW_ORIGIN'", Integer.class);
        OrderRecordOrigin orderOrigin = new OrderRecordOrigin(db);
        assertThrows(com.lanf.common.ApiException.class, () -> orderOrigin.record(newOrder,"wx_secondary"));
        assertEquals("LEGACY_UNPROVEN",db.queryForObject("SELECT provenance FROM t_order WHERE id=?",String.class,newOrder));
        orderOrigin.record(newOrder,"wx_primary");
        assertEquals("PROVEN",db.queryForObject("SELECT provenance FROM t_order WHERE id=?",String.class,newOrder));
        assertEquals("LEGACY_UNPROVEN",db.queryForObject("SELECT provenance FROM t_order WHERE order_no='OWN_P'",String.class));
        org.mybatis.spring.SqlSessionTemplate sql = (org.mybatis.spring.SqlSessionTemplate) fixture("sqlSessionTemplate");
        com.lanf.mapper.InviteRecordMapper invites = sql.getMapper(com.lanf.mapper.InviteRecordMapper.class);
        assertTrue(invites.listOwnProven("wx_primary",false).isEmpty());
        assertEquals(1, invites.recordCodeOrigin("NEWCODE","wx_primary",p[0].getId()));
        db.update("INSERT INTO t_invite_record(id,inviter_openid,invitee_openid,invite_code) VALUES(23,'wx_primary','wx_secondary','NEWCODE')");
        assertEquals(1,invites.stampNewInvitation(23L));
        assertEquals(1,invites.listOwnProven("wx_primary",false).size());
        assertTrue(invites.listOwnProven("wx_secondary",false).isEmpty());
        RestTemplate provider=mock(RestTemplate.class);
        when(provider.getForObject(anyString(),eq(String.class))).thenAnswer(call->{
            String oid=call.<String>getArgument(0).contains("js_code=code_p")?"wx_primary":"wx_secondary";
            return "{\"openid\":\""+oid+"\",\"session_key\":\"synthetic_"+oid+"\"}";
        });
        WechatMiniProgramAuthServiceImpl auth=new WechatMiniProgramAuthServiceImpl(provider,new ObjectMapper(),users);
        ReflectionTestUtils.setField(auth,"appid","synthetic_wi128");
        ReflectionTestUtils.setField(auth,"appsecret","synthetic_not_secret");
        List<Map<String,Object>> before=ReflectionTestUtils.invokeMethod(this,"privateRows");
        for(int phase=0;phase<2;phase++) {
            if(phase==1) merges.mergeUsers(p[0].getId(),p[1].getId(),"HQ_VERIFIED_OPERATOR","supplementary original identity test");
            assertEquals("wx_primary",auth.exchangeCodeForOpenid("code_p"));
            assertEquals("wx_secondary",auth.exchangeCodeForOpenid("code_s"));
            assertEquals(p[0].getId(),users.getUserByOpenid("wx_primary").getId());
            assertEquals(p[1].getId(),users.getUserByOpenid("wx_secondary").getId());
            ParkingPlateController controller=new ParkingPlateController();
            ReflectionTestUtils.setField(controller,"records",new OriginalParkingRecords(db));
            for(int owner=0;owner<2;owner++) {
                MockHttpServletRequest request=new MockHttpServletRequest();
                request.setAttribute(UserIdentityInterceptor.ATTR_USER_OPENID,p[owner].getOpenid());
                R response=controller.list(p[1-owner].getOpenid(),p[1-owner].getId().longValue(),request);
                assertEquals(0,((Number)response.get("code")).intValue());
                List<Map<String,Object>> own=(List<Map<String,Object>>)response.get("list");
                assertEquals(1,own.size());assertEquals("PROVEN_"+owner,own.get(0).get("plate_number"));
                assertFalse(own.get(0).containsKey("user_id"));
            }
            assertEquals(before,ReflectionTestUtils.invokeMethod(this,"privateRows"),"merge must preserve original and legacy records");
        }
        List<Map<String,Object>> after=ReflectionTestUtils.invokeMethod(this,"allRows");
        assertFalse(users.subtractBalanceIfEnough(p[1].getId(),BigDecimal.ONE));
        assertFalse(users.subtractBalanceSplitIfEnough(p[1].getId(),BigDecimal.ONE,BigDecimal.ZERO));
        assertNull(users.debitWalletProportionalIfEnough(p[1].getId(),BigDecimal.ONE));
        assertFalse(wallets.deductBalance(p[1].getId(),1,BigDecimal.ONE));
        assertFalse(wallets.deductAndClearBalance(p[1].getId(),1,BigDecimal.ONE,BigDecimal.ZERO,"SYNTHETIC_NO_SPEND"));
        assertEquals(after,ReflectionTestUtils.invokeMethod(this,"allRows"));
        verify(provider,times(4)).getForObject(anyString(),eq(String.class));
    }
}
