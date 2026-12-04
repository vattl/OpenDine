package com.lanf.payment.service;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.Advised;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
/** Real historical SUCCESS settlement/signed query -> real financial finalizer -> real closed-day mapper writes. */
public class ProviderSplitSettlementCallerMySqlTest extends ProviderLinkedRefundMoneyMySqlTest {
 static SqlSessionTemplate adjustments;
 @BeforeAll static void callerAdjustmentSchema() throws Exception {
  for(String name:Arrays.asList("t_daily_close_snapshot","t_daily_adjustment","t_financial_adjustment"))db.execute("DROP TABLE IF EXISTS "+name);
  entityTable(DailyCloseSnapshot.class,"t_daily_close_snapshot");entityTable(DailyAdjustment.class,"t_daily_adjustment");entityTable(FinancialAdjustment.class,"t_financial_adjustment");
  MybatisSqlSessionFactoryBean f=new MybatisSqlSessionFactoryBean();f.setDataSource(ds);MybatisConfiguration c=new MybatisConfiguration();c.setMapUnderscoreToCamelCase(false);c.addMapper(DailyCloseSnapshotMapper.class);c.addMapper(DailyAdjustmentMapper.class);c.addMapper(FinancialAdjustmentMapper.class);f.setConfiguration(c);GlobalConfig g=new GlobalConfig();g.setBanner(false);f.setGlobalConfig(g);adjustments=new SqlSessionTemplate(f.getObject());
 }
 @BeforeEach void callerFinancialWiring(TestInfo info) throws Exception {
  if(info.getTestMethod().get().getDeclaringClass()!=ProviderSplitSettlementCallerMySqlTest.class)return;
  for(String name:Arrays.asList("t_daily_close_snapshot","t_daily_adjustment","t_financial_adjustment"))db.update("DELETE FROM "+name);
  db.update("INSERT INTO t_daily_close_snapshot(id,shop_id,business_day,state) VALUES(70,7,'2026-11-15','CLOSED')");
  Object target=((Advised)actual).getTargetSource().getTarget();field(target,"dailyCloseSnapshotMapper",adjustments.getMapper(DailyCloseSnapshotMapper.class));field(target,"dailyAdjustmentMapper",adjustments.getMapper(DailyAdjustmentMapper.class));field(target,"financialAdjustmentMapper",adjustments.getMapper(FinancialAdjustmentMapper.class));field(target,"objectMapper",json);
  field(((Advised)settlement).getTargetSource().getTarget(),"billVoidService",actual);
  http=new com.lanf.config.RestTemplateConfig().restTemplate();remote=MockRestServiceServer.bindTo(http).build();field(channel,"restTemplate",http);
 }
 void historical(int a,int b,String out,long original){split(a,b,out,original);db.update("UPDATE t_order_void SET snapshot_json=? WHERE id=90","{\"originalBusinessDay\":\"2026-11-15\"}");}
 boolean settleFull(){return settlement.settleProvider(evidence("RF-B",1000,"SUCCESS"),"MCH-7","compensate");}
 void completedOnce(List<Map<String,Object>> moneyBefore,List<Map<String,Object>> sealedBefore){
  assertEquals("COMPLETED",db.queryForObject("SELECT status FROM t_order_void WHERE id=90",String.class),"actual full1000 settlement caller must finalize exact same-origin split200+800");
  assertEquals("SUCCESS",db.queryForObject("SELECT status FROM t_order_void_step WHERE id=91",String.class));assertEquals(moneyBefore,db.queryForList("SELECT * FROM t_payment_ledger ORDER BY id"));assertEquals(sealedBefore,db.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id"));
  assertEquals(1,count("t_financial_adjustment"));assertEquals(1,count("t_daily_adjustment"));assertEquals(-1000L,db.queryForObject("SELECT amount_fen FROM t_financial_adjustment",Long.class));assertEquals(-1000,db.queryForObject("SELECT amount_fen FROM t_daily_adjustment",Integer.class));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_financial_adjustment WHERE DATE(adjusted_stat_date)=CURRENT_DATE AND DATE(original_stat_date)='2026-11-15'",Integer.class));
 }
 void pendingUnchanged(Runnable invoke){List<Map<String,Object>> before=db.queryForList("SELECT * FROM t_payment_ledger ORDER BY id");try{invoke.run();}catch(RuntimeException explicitDiscrepancy){}assertEquals("PROCESSING",db.queryForObject("SELECT status FROM t_order_void WHERE id=90",String.class));assertEquals("PROCESSING",db.queryForObject("SELECT status FROM t_order_void_step WHERE id=91",String.class));assertEquals(before,db.queryForList("SELECT * FROM t_payment_ledger ORDER BY id"));assertEquals(0,count("t_financial_adjustment"));assertEquals(0,count("t_daily_adjustment"));}
 @Test void callerHistoricalFullAmountCompletesExactSplitAndReplay(){historical(-200,-800,"RF-B",10);List<Map<String,Object>> before=db.queryForList("SELECT * FROM t_payment_ledger ORDER BY id"),sealed=db.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id");assertFalse(settleFull());completedOnce(before,sealed);assertFalse(settleFull());completedOnce(before,sealed);}
 @Test void callerSignedSchedulerFullAmountCompletesExactSplitAndReplay() throws Exception {historical(-200,-800,"RF-B",10);List<Map<String,Object>> before=db.queryForList("SELECT * FROM t_payment_ledger ORDER BY id"),sealed=db.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id");String body=json.writeValueAsString(evidence("RF-B",1000,"SUCCESS"));remote.expect(ExpectedCount.once(),requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds/RF-B")).andRespond(withSuccess(body,MediaType.APPLICATION_JSON).headers(signed(body,false)));new com.lanf.schedule.WechatRefundQueryScheduler(reservations,orders,channel,settlement).reconcilePendingWechatRefunds();completedOnce(before,sealed);new com.lanf.schedule.WechatRefundQueryScheduler(reservations,orders,channel,settlement).reconcilePendingWechatRefunds();completedOnce(before,sealed);remote.verify();}
 @Test void callerRowZeroFinalVoidWriteRollsBackAdjustmentsAndRetries(){historical(-200,-800,"RF-B",10);List<Map<String,Object>> before=db.queryForList("SELECT * FROM t_payment_ledger ORDER BY id"),sealed=db.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id");zeroVoid=true;assertThrows(RuntimeException.class,this::settleFull,"full caller must reach checked final void persistence");pendingUnchanged(()->{});zeroVoid=false;assertFalse(settleFull());completedOnce(before,sealed);}
 @Test void callerOuterRollbackLeavesOriginalSplitAndRetryCompletes(){historical(-200,-800,"RF-B",10);List<Map<String,Object>> before=db.queryForList("SELECT * FROM t_payment_ledger ORDER BY id"),sealed=db.queryForList("SELECT * FROM t_daily_close_snapshot ORDER BY id");assertThrows(IllegalStateException.class,()->tx.execute(s->{settleFull();throw new IllegalStateException("controlled outer financial rollback");}));pendingUnchanged(()->{});assertFalse(settleFull());completedOnce(before,sealed);}
 @Test void callerDifferentOriginalCannotContribute(){historical(-200,-800,"RF-B",99);pendingUnchanged(this::settleFull);}
 @Test void callerDifferentRefundRequestCannotContribute(){historical(-200,-800,"RF-A",10);pendingUnchanged(this::settleFull);}
 @Test void callerWrongChannelCannotContribute(){historical(-200,-800,"RF-B",10);db.update("UPDATE t_payment_ledger SET channel='CASH' WHERE id=21");pendingUnchanged(this::settleFull);}
 @Test void callerWrongMerchantAndProviderAmountCannotFinalize(){historical(-200,-800,"RF-B",10);assertThrows(RuntimeException.class,()->settlement.settleProvider(evidence("RF-B",1000,"SUCCESS"),"OTHER-MERCHANT","compensate"));assertThrows(RuntimeException.class,()->settlement.settleProvider(evidence("RF-B",999,"SUCCESS"),"MCH-7","compensate"));pendingUnchanged(()->{});}
 @Test void callerIncompleteExcessWrongSignAndOverflowCannotFinalize(){historical(-200,-799,"RF-B",10);pendingUnchanged(this::settleFull);db.update("UPDATE t_payment_ledger SET amount_fen=-801 WHERE id=21");pendingUnchanged(this::settleFull);db.update("UPDATE t_payment_ledger SET amount_fen=800 WHERE id=21");pendingUnchanged(this::settleFull);db.update("UPDATE t_payment_ledger SET amount_fen=? WHERE id=21",Integer.MIN_VALUE);pendingUnchanged(this::settleFull);}
 @Test void callerWrongStepRequestedAmountCannotFinalize(){historical(-200,-800,"RF-B",10);db.update("UPDATE t_order_void_step SET amount_fen=999 WHERE id=91");pendingUnchanged(this::settleFull);}
}
