package com.lanf.service;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.lanf.common.ApiException;
import com.lanf.dto.DuplicateMemberGroupDTO;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.service.support.MemberAssetCoordinator;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.session.*;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.opentest4j.MultipleFailuresError;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Focused real-MySQL current-source regression. One fixture, many independently named
 * business checks; unexpected runtime/SQL errors escape as JUnit errors, never RED.
 * Legacy fixture inserts intentionally seed historical raw variants, not runtime writers.
 */
public class MemberPhoneNormalizationMySqlTest extends MemberPrivateRecordMySqlTest {
    private JdbcTemplate db; private IUserService users; private IMemberMergeService merges;
    private SqlSessionTemplate sql; private TransactionTemplate tx; private PhoneTrace trace;
    private final List<Throwable> failed=new ArrayList<>();
    private final List<String> checked=new ArrayList<>();
    private interface Check { void run() throws Exception; }
    private static Object fixture(String name) throws Exception {
        Field f=MemberPrivateRecordMySqlTest.class.getDeclaredField(name);f.setAccessible(true);return f.get(null);
    }
    private User seed(String label,String phone) {
        return ReflectionTestUtils.invokeMethod(this,"insertUser",label,"wx_"+label,phone,"10.00","2.00",3);
    }
    private List<Map<String,Object>> business() {return ReflectionTestUtils.invokeMethod(this,"allRows");}
    private List<Map<String,Object>> privateRowsSnapshot() {return ReflectionTestUtils.invokeMethod(this,"privateRows");}
    private List<Map<String,Object>> assets() {return db.queryForList("SELECT id,openid,balance,principal_balance,gift_balance,points FROM t_user ORDER BY id");}
    private void check(String name,Check action) throws Exception {
        try {action.run();checked.add(name+":PASS");}
        catch(AssertionError e) {failed.add(new AssertionError(name+": "+e.getMessage(),e));checked.add(name+":ASSERTION_FAILURE");}
    }
    private void manual(Check action) throws Exception {
        List<Map<String,Object>> before=business();
        ApiException error=api(action);
        assertEquals("PHONE_REVIEW_REQUIRED",error.getErrorCode());assertEquals(before,business());
    }
    private ApiException api(Check action) throws Exception {
        ApiException seen=null;try{action.run();}catch(ApiException e){seen=e;}
        assertNotNull(seen,"expected explicit business refusal before effects");return seen;
    }
    private void stale(Check action) {
        boolean seen=false;try{action.run();}catch(MemberAssetCoordinator.OwnershipChainChangedException e){seen=true;}
        catch(RuntimeException e){throw e;}catch(Exception e){throw new RuntimeException(e);}
        assertTrue(seen,"expected stale snapshot business signal without inner retry");
    }
    private static String phone(int n) {return String.format("138%08d",n);}
    private static String alias(String s,int i) {
        if(i==0)return "+86 "+s;
        if(i==1)return s.substring(0,3)+" "+s.substring(3,7)+" "+s.substring(7);
        if(i==2)return s.substring(0,3)+"-"+s.substring(3,7)+"-"+s.substring(7);
        if(i==3)return "86"+s;
        return "+86 "+s.substring(0,3)+"-"+s.substring(3,7)+"-"+s.substring(7);
    }
    private static String key(String canonical) throws Exception {
        byte[] bytes=MessageDigest.getInstance("SHA-256").digest(canonical.getBytes("UTF-8"));
        StringBuilder b=new StringBuilder();for(byte v:bytes)b.append(String.format("%02x",v&255));return b.toString();
    }
    private String outcome(Check action) throws Exception {
        try {action.run();return "OK";}catch(ApiException e){return e.getErrorCode();}
    }
    private void pairRace(String prefix,Callable<String> a,Callable<String> b,List<String> outcomes) throws Exception {
        AtomicInteger counter=new AtomicInteger();ExecutorService pool=Executors.newFixedThreadPool(2,r->new Thread(r,prefix+counter.incrementAndGet()));
        CountDownLatch start=new CountDownLatch(1);
        try {
            Future<String> x=pool.submit(()->{start.await();return a.call();});
            Future<String> y=pool.submit(()->{start.await();return b.call();});start.countDown();
            try {outcomes.add(x.get(60,TimeUnit.SECONDS));outcomes.add(y.get(60,TimeUnit.SECONDS));}
            catch(ExecutionException e){if(e.getCause() instanceof AssertionError)throw (AssertionError)e.getCause();throw new RuntimeException("Unexpected race error",e.getCause());}
        } finally {pool.shutdownNow();}
    }
    @Test void normalizedPhoneBoundaries() throws Exception {
        MemberGrantMySqlTest.resetGrantSchema((DataSource)fixture("dataSource"));
        db=(JdbcTemplate)fixture("jdbcTemplate");users=(IUserService)fixture("userService");merges=(IMemberMergeService)fixture("mergeService");
        sql=(SqlSessionTemplate)fixture("sqlSessionTemplate");tx=new TransactionTemplate((PlatformTransactionManager)fixture("txManager"));
        if(TableInfoHelper.getTableInfo(User.class).getIdType()!=IdType.AUTO)throw new IllegalStateException("ENV_CONFIG_AUTO required; invalid metadata is not RED");
        if(!"REPEATABLE-READ".equalsIgnoreCase(db.queryForObject("SELECT @@transaction_isolation",String.class)))throw new IllegalStateException("ENV_CONFIG_RR required");
        Path ddl=Paths.get(System.getenv("WI128_TEST_ROOT")).resolve("docs/work-items/WI-128/phone-normalization-cycle/EXPECTED_PHONE_GUARD.sql");
        db.execute(new String(Files.readAllBytes(ddl),"UTF-8"));db.update("DELETE FROM t_member_phone_guard");
        trace=new PhoneTrace((DataSource)fixture("dataSource"));sql.getConfiguration().addInterceptor(trace);
        check("physical_openid_requires_exact_case_for_read_and_lock", () -> tx.execute(status -> {
            User registered = seed("CaseSensitiveIdentity", null);
            String exact = registered.getOpenid();
            String different = exact.toUpperCase(java.util.Locale.ROOT);
            com.lanf.mapper.UserMapper mapper = sql.getMapper(com.lanf.mapper.UserMapper.class);
            assertEquals(registered.getId(), mapper.selectByOpenid(exact).getId());
            assertNull(mapper.selectByOpenid(different));
            assertEquals(1, mapper.selectByOpenidForUpdate(exact).size());
            assertTrue(mapper.selectByOpenidForUpdate(different).isEmpty());
            status.setRollbackOnly();
            return null;
        }));
        final User[][] base=new User[1][];final User[][] legacy=new User[5][2];
        final User[] group=new User[3],other=new User[19];
        tx.execute(status->{
            base[0]=ReflectionTestUtils.invokeMethod(this,"pair");
            db.update("UPDATE t_user SET phone=? WHERE id=?","+86 "+base[0][0].getPhone(),base[0][1].getId());
            for(int i=0;i<5;i++){legacy[i][0]=seed("legacy_"+i,alias(phone(200+i),i));legacy[i][1]=seed("claim_"+i,null);}
            group[0]=seed("group_literal",phone(300));group[1]=seed("group_alias","+86 "+phone(300));group[2]=seed("group_hyphen",alias(phone(300),2));
            other[0]=seed("own_format","+86 "+phone(400));other[1]=seed("free",null);
            other[2]=seed("profile_claim",null);other[3]=seed("lookup_unique","+86 "+phone(401));
            other[4]=seed("lookup_bare86","86"+phone(402));other[5]=seed("international","+44"+phone(403));
            other[6]=seed("race_a",null);other[7]=seed("race_b",null);
            other[8]=seed("outer_claim",null);other[9]=seed("outer_writer",null);
            other[10]=seed("stale_old",phone(501));
            other[11]=seed("swap_a",phone(601));other[12]=seed("swap_b",phone(602));
            other[13]=seed("epoch_fault",null);other[14]=seed("missing_guard",null);
            other[15]=seed("unsupported_bare86_hyphen","86"+alias(phone(404),2));
            other[16]=seed("profile_legacy","+86 "+phone(210));other[17]=seed("save_legacy","+86 "+phone(211));other[18]=seed("new_bind_legacy","+86 "+phone(212));return null;
        });trace.reset(null);
        for(int i=0;i<5;i++) {
            final int index=i;
            check("alias_bind_"+i,()->manual(()->merges.bindOrMergeOfficialPhoneNumber(legacy[index][1],phone(200+index))));
        }
        check("normalized_group_visible_raw_phones_unchanged",()->{
            List<Map<String,Object>> before=business();
            DuplicateMemberGroupDTO g=merges.getDuplicateMembers().stream().filter(v->phone(300).equals(v.getPhone())).findFirst().orElse(null);
            assertNotNull(g,"NORMALIZED_GROUP must include equivalent raw formats");assertEquals(3,g.getDuplicateCount());assertEquals(3,g.getAccounts().size());assertEquals(before,business());
        });
        check("bulk_must_not_report_false_zero",()->manual(()->merges.mergeAllDuplicates("HQ_VERIFIED_OPERATOR")));
        check("lookup_ambiguity_even_literal_first",()->manual(()->users.getUserByPhone(phone(300))));
        check("bind_claimant_literal_does_not_hide_other_holders",()->manual(()->merges.bindOrMergeOfficialPhoneNumber(group[0],phone(300))));
        check("profile_writer_conflict_no_name_or_phone_write",()->manual(()->users.updateProfileMetadata(other[2].getId(),"must_not_commit",null,null,phone(210))));
        check("phone_bearing_save_conflict_no_insert",()->manual(()->{
            User u=new User();u.setOpenid("wx_rejected_save");u.setPhone(phone(211));u.setName("rejected");users.save(u);
        }));
        check("new_identity_bind_conflict_no_insert_or_session_write",()->manual(()->users.bindPhoneToOpenid("wx_rejected_new_bind",phone(212),"synthetic_never_commit")));
        check("unique_lookup_controls",()->{
            assertEquals(other[3].getId(),users.getUserByPhone(phone(401)).getId());
            User bare=users.getUserByPhone(phone(402));assertNotNull(bare,"unique leading86 must use established Java semantics");assertEquals(other[4].getId(),bare.getId());
            assertNull(users.getUserByPhone(phone(403)),"do not infer +44 equivalence");assertNull(users.getUserByPhone(phone(404)),"preserve exact established leading86-before-hyphen limit");
        });
        check("own_formatted_phone_no_backfill",()->{
            List<Map<String,Object>> before=business();User result=merges.bindOrMergeOfficialPhoneNumber(other[0],phone(400));assertEquals(other[0].getId(),result.getId());assertEquals(before,business());
        });
        check("free_bind_preserves_original_identity",()->{
            List<Map<String,Object>> before=privateRowsSnapshot();User result=users.bindPhoneToOpenid(other[1].getOpenid(),phone(405),"synthetic_session");
            assertEquals(other[1].getId(),result.getId());assertEquals(other[1].getOpenid(),result.getOpenid());assertEquals(before,privateRowsSnapshot());
        });
        check("phone_bearing_save_unique_original_identity",()->{
            List<Map<String,Object>> before=privateRowsSnapshot();User u=new User();u.setOpenid("wx_unique_save");u.setPhone("+86 "+phone(213));u.setName("unique save");assertTrue(users.save(u));assertNotNull(u.getId());assertEquals(u.getId(),users.getUserByOpenid("wx_unique_save").getId());assertEquals("+86 "+phone(213),users.getUserByOpenid("wx_unique_save").getPhone());assertEquals(before,privateRowsSnapshot());
        });
        check("new_free_bind_idempotently_keeps_own_identity",()->{
            List<Map<String,Object>> before=privateRowsSnapshot();User u=users.bindPhoneToOpenid("wx_unique_new_bind",phone(214),"synthetic_new");assertNotNull(u);assertEquals("wx_unique_new_bind",u.getOpenid());assertEquals(phone(214),u.getPhone());assertEquals(u.getId(),users.bindPhoneToOpenid("wx_unique_new_bind",phone(214),"synthetic_new").getId());assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_user WHERE openid='wx_unique_new_bind'",Integer.class));assertEquals(before,privateRowsSnapshot());
        });
        check("coupon_phone_lookup_ambiguity_no_grant",()->{
            com.lanf.controller.admin.AdminCouponController controller=new com.lanf.controller.admin.AdminCouponController();
            CouponMapper coupons=mock(CouponMapper.class);Coupon coupon=new Coupon();coupon.setId(1L);when(coupons.selectById(1L)).thenReturn(coupon);
            ICouponService grant=mock(ICouponService.class);when(grant.receiveCoupon(anyString(),anyLong())).thenReturn(com.lanf.dto.R.success());
            ReflectionTestUtils.setField(controller,"couponMapper",coupons);ReflectionTestUtils.setField(controller,"couponService",grant);
            ReflectionTestUtils.setField(controller,"userMapper",sql.getMapper(UserMapper.class));ReflectionTestUtils.setField(controller,"httpServletRequest",new MockHttpServletRequest());
            Field f=org.springframework.util.ReflectionUtils.findField(controller.getClass(),"userService");if(f!=null){f.setAccessible(true);f.set(controller,users);}
            Map<String,Object> body=new HashMap<>();body.put("couponId",1L);body.put("phone",phone(300));
            ApiException error=api(()->controller.userCouponGrant(body));assertEquals("PHONE_REVIEW_REQUIRED",error.getErrorCode());verify(grant,never()).receiveCoupon(anyString(),anyLong());
        });
        check("absent_key_race_whole_transaction_retry",()->{
            String canonical=phone(700);trace.reset(key(canonical));List<Map<String,Object>> money=assets(),privateBefore=privateRowsSnapshot();List<String> outcomes=new ArrayList<>();
            pairRace("wi128_race_",()->outcome(()->assertTrue(users.updateProfileMetadata(other[6].getId(),null,null,null,"+86 "+canonical))),()->outcome(()->assertNotNull(merges.bindOrMergeOfficialPhoneNumber(other[7],canonical))),outcomes);
            assertEquals(1,Collections.frequency(outcomes,"OK"));assertEquals(1,Collections.frequency(outcomes,"PHONE_REVIEW_REQUIRED"));assertTrue(trace.stale.get()>=1,"must observe actual stale locked epoch after both RR snapshots");assertTrue(trace.transactions.size()>=3,"owned retry uses a new transaction holder");
            assertEquals(money,assets());assertEquals(privateBefore,privateRowsSnapshot());trace.assertConnections();trace.reset(null);
        });
        check("generic_save_vs_new_bind_absent_key_race",()->{
            String canonical=phone(702);trace.reset(key(canonical));List<Map<String,Object>> privateBefore=privateRowsSnapshot();java.math.BigDecimal money=db.queryForObject("SELECT SUM(balance) FROM t_user",java.math.BigDecimal.class);List<String> outcomes=new ArrayList<>();
            User fresh=new User();fresh.setOpenid("wx_save_writer");fresh.setPhone("+86 "+canonical);fresh.setName("save race");
            pairRace("wi128_save_race_",()->outcome(()->assertTrue(users.save(fresh))),()->outcome(()->assertNotNull(users.bindPhoneToOpenid("wx_save_bind_race",canonical,"synthetic_race"))),outcomes);
            assertEquals(1,Collections.frequency(outcomes,"OK"));assertEquals(1,Collections.frequency(outcomes,"PHONE_REVIEW_REQUIRED"));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_user WHERE openid IN ('wx_save_writer','wx_save_bind_race')",Integer.class));assertEquals(money,db.queryForObject("SELECT SUM(balance) FROM t_user",java.math.BigDecimal.class));assertEquals(privateBefore,privateRowsSnapshot());assertTrue(trace.stale.get()>=1,"actual absent-key insert race must retry entire transaction");trace.assertConnections();trace.reset(null);
        });
        check("rr_snapshot_before_competing_commit_no_inner_retry",()->{
            String canonical=phone(701);trace.reset(null);List<Map<String,Object>> money=assets();
            tx.execute(status->{
                db.queryForObject("SELECT COUNT(*) FROM t_user",Integer.class);
                ExecutorService writer=Executors.newSingleThreadExecutor(r->new Thread(r,"wi128_outer_writer"));
                try {assertTrue(writer.submit(()->users.updateProfileMetadata(other[9].getId(),null,null,null,"+86 "+canonical)).get(60,TimeUnit.SECONDS));}
                catch(Exception e){throw new RuntimeException(e);}finally{writer.shutdownNow();}
                stale(()->merges.bindOrMergeOfficialPhoneNumber(other[8],canonical));status.setRollbackOnly();return null;
            });
            assertNull(users.getUserByOpenid(other[8].getOpenid()).getPhone());assertEquals("+86 "+canonical,users.getUserByOpenid(other[9].getOpenid()).getPhone());assertEquals(money,assets());assertEquals(1,trace.snapshotReads.getOrDefault(Thread.currentThread().getName(),0).intValue(),"ambient caller must not retry internally");trace.assertConnections();trace.reset(null);
        });
        check("stale_old_phone_key_requires_whole_rollback",()->{
            trace.reset(null);String replacement=phone(502),requested=phone(503);List<Map<String,Object>> money=assets();
            tx.execute(status->{
                db.queryForObject("SELECT phone FROM t_user WHERE id=?",String.class,other[10].getId());
                ExecutorService writer=Executors.newSingleThreadExecutor(r->new Thread(r,"wi128_old_writer"));
                try{assertTrue(writer.submit(()->users.updateProfileMetadata(other[10].getId(),null,null,null,replacement)).get(60,TimeUnit.SECONDS));}catch(Exception e){throw new RuntimeException(e);}finally{writer.shutdownNow();}
                stale(()->users.updateProfileMetadata(other[10].getId(),null,null,null,requested));status.setRollbackOnly();return null;
            });
            assertEquals(replacement,users.getUserByOpenid(other[10].getOpenid()).getPhone());assertEquals(money,assets());trace.assertConnections();trace.reset(null);
        });
        check("sorted_multikey_conflicts_do_not_swap_phone_owners",()->{
            trace.reset(null);List<Map<String,Object>> before=business();List<String> outcomes=new ArrayList<>();
            pairRace("wi128_swap_",()->outcome(()->users.updateProfileMetadata(other[11].getId(),null,null,null,"+86 "+phone(602))),()->outcome(()->users.updateProfileMetadata(other[12].getId(),null,null,null,"+86 "+phone(601))),outcomes);
            assertEquals(Arrays.asList("PHONE_REVIEW_REQUIRED","PHONE_REVIEW_REQUIRED"),outcomes);assertEquals(before,business());
            List<String> expected=Arrays.asList(key(phone(601)),key(phone(602)));Collections.sort(expected);assertEquals(2,trace.upserts.size());for(List<String> order:trace.upserts.values())assertEquals(expected,order);trace.assertConnections();trace.reset(null);
        });
        check("epoch_no_progress_fails_before_business_write",()->{
            String target=phone(800);db.update("INSERT INTO t_member_phone_guard(phone_key,epoch) VALUES (?,1)",key(target));List<Map<String,Object>> before=business();
            db.execute("CREATE TRIGGER wi128_stop_epoch BEFORE UPDATE ON t_member_phone_guard FOR EACH ROW SET NEW.epoch=OLD.epoch");
            try{ApiException error=api(()->merges.bindOrMergeOfficialPhoneNumber(other[13],target));assertEquals("MEMBER_MERGE_CHAIN_CHANGED",error.getErrorCode());assertEquals(before,business());}
            finally{db.execute("DROP TRIGGER wi128_stop_epoch");}
        });
        check("missing_guard_table_is_not_mock_zero_success",()->{
            List<Map<String,Object>> before=business();db.execute("RENAME TABLE t_member_phone_guard TO t_member_phone_guard_saved");
            try{org.springframework.jdbc.BadSqlGrammarException seen=null;try{merges.bindOrMergeOfficialPhoneNumber(other[14],phone(801));}catch(org.springframework.jdbc.BadSqlGrammarException e){seen=e;}assertNotNull(seen,"missing persistence must fail closed");assertEquals(1146,seen.getSQLException().getErrorCode());assertEquals(before,business());}
            finally{db.execute("RENAME TABLE t_member_phone_guard_saved TO t_member_phone_guard");}
        });
        check("explicit_verified_alias_pair_only_moves_assets",()->{
            List<Map<String,Object>> before=privateRowsSnapshot();com.lanf.dto.MemberMergeResultDTO result=null;
            try{result=merges.mergeUsers(base[0][0].getId(),base[0][1].getId(),"HQ_VERIFIED_OPERATOR","verified same established number");}
            catch(ApiException e){if("PHONE_MISMATCH".equals(e.getErrorCode()))fail("EXPLICIT_NORMALIZED_PAIR was incorrectly rejected as PHONE_MISMATCH");else throw e;}
            assertNotNull(result);
            assertEquals(0,result.getTransferredOrdersCount());assertEquals(new java.math.BigDecimal("36.00"),result.getMergedTotalBalance());assertEquals(before,privateRowsSnapshot());
            assertEquals(base[0][0].getId(),users.getUserByOpenid("wx_primary").getId());assertEquals(base[0][1].getId(),users.getUserByOpenid("wx_secondary").getId());ReflectionTestUtils.invokeMethod(this,"assertPrivate",before);
        });
        System.out.println("WI128_PHONE_CASES="+String.join(";",checked));
        if(!failed.isEmpty())throw new MultipleFailuresError("NORMALIZED_PHONE_BOUNDARIES",failed);
    }
    @Intercepts({@Signature(type=Executor.class,method="query",args={MappedStatement.class,Object.class,RowBounds.class,ResultHandler.class}),@Signature(type=Executor.class,method="update",args={MappedStatement.class,Object.class})})
    public static class PhoneTrace implements Interceptor {
        private final DataSource ds;private volatile String barrierKey;private volatile CountDownLatch snapshots;
        private final Set<String> barrierThreads=ConcurrentHashMap.newKeySet();
        final AtomicInteger stale=new AtomicInteger();final Set<String> transactions=ConcurrentHashMap.newKeySet();
        final Map<String,Set<Integer>> connections=new ConcurrentHashMap<>();final Map<String,Long> observed=new ConcurrentHashMap<>();
        final Map<String,Integer> snapshotReads=new ConcurrentHashMap<>();final Map<String,List<String>> upserts=new ConcurrentHashMap<>();
        PhoneTrace(DataSource ds){this.ds=ds;}
        void reset(String key){barrierKey=key;snapshots=new CountDownLatch(2);barrierThreads.clear();stale.set(0);transactions.clear();connections.clear();observed.clear();snapshotReads.clear();upserts.clear();}
        public Object intercept(Invocation call) throws Throwable {
            MappedStatement mapped=(MappedStatement)call.getArgs()[0];String id=mapped.getId(),thread=Thread.currentThread().getName();
            boolean guarded=id.contains("MemberPhone"),userLock=id.endsWith(".selectByIdForUpdate");
            Object resource=TransactionSynchronizationManager.getResource(ds);String scope=thread+":"+System.identityHashCode(resource);
            String key="";Object parameter=call.getArgs()[1];if(parameter instanceof Map && ((Map)parameter).containsKey("phoneKey")){Object value=((Map)parameter).get("phoneKey");if(value!=null)key=value.toString();}
            if(guarded||userLock){assertNotNull(resource,"guard/user lock must share actual transaction");transactions.add(scope);int connection=System.identityHashCode(((Executor)call.getTarget()).getTransaction().getConnection());connections.computeIfAbsent(scope,k->ConcurrentHashMap.newKeySet()).add(connection);}
            if(id.endsWith(".advanceMemberPhoneEpoch"))upserts.computeIfAbsent(thread,k->Collections.synchronizedList(new ArrayList<>())).add(key);
            Object result=call.proceed();Object value=result instanceof List?(((List)result).isEmpty()?null:((List)result).get(0)):result;
            if(id.endsWith(".selectMemberPhoneEpoch")){
                observed.put(scope+":"+key,value==null?0L:((Number)value).longValue());snapshotReads.merge(thread,1,Integer::sum);
                if(key.equals(barrierKey)&&barrierThreads.add(thread)){snapshots.countDown();if(!snapshots.await(40,TimeUnit.SECONDS))throw new IllegalStateException("ENV_CONFIG_RACE_BARRIER timeout");}
            }
            if(id.endsWith(".selectMemberPhonePreviousEpochForUpdate")){
                Long expected=observed.get(scope+":"+key);if(expected!=null&&value!=null&&expected.longValue()!=((Number)value).longValue())stale.incrementAndGet();
            }
            return result;
        }
        void assertConnections(){assertFalse(connections.isEmpty(),"actual guard SQL must be observed");for(Set<Integer> ids:connections.values())assertEquals(1,ids.size(),"same connection within one transaction");}
        public Object plugin(Object target){return Plugin.wrap(target,this);}public void setProperties(Properties properties){}
    }
}
