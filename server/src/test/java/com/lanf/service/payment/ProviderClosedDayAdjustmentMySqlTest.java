package com.lanf.service.payment;
import com.lanf.entity.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
/** Positive closed-day financial hook composition; provider verification is separately exercised by signed SQL tests. */
public class ProviderClosedDayAdjustmentMySqlTest extends BillVoidFinancialMySqlTest {
 @Test void confirmedMixedRefundAddsCurrentAdjustmentWithoutRewritingClosedSnapshot(){
  db.execute("CREATE TABLE IF NOT EXISTS wi126_sealed_snapshot(id BIGINT PRIMARY KEY,business_day VARCHAR(10),total_fen BIGINT,state VARCHAR(20)) ENGINE=InnoDB");db.update("DELETE FROM wi126_sealed_snapshot");db.update("INSERT INTO wi126_sealed_snapshot VALUES(90,'2023-11-15',1500,'CLOSED')");
  when(f.closes.selectOne(any())).thenAnswer(i->db.queryForObject("SELECT * FROM wi126_sealed_snapshot WHERE id=90",(r,n)->DailyCloseSnapshot.builder().id(r.getLong("id")).shop_id(1).business_day(r.getString("business_day")).state(r.getString("state")).build()));
  pay("CASH",500);pay("WECHAT",1000);List<Map<String,Object>> original=db.queryForList("SELECT * FROM wi123_ledger WHERE type='PAYMENT' ORDER BY id"),closed=db.queryForList("SELECT * FROM wi126_sealed_snapshot");
  assertEquals("PROCESSING",submit().getStatus());assertEquals(0,count("wi123_adjustment"));
  db.update("INSERT INTO wi123_ledger(channel,type,amount,status) VALUES('WECHAT','REFUND',-1000,'SUCCEEDED')");
  service.onPaymentRefundSettled("WI123_SYNTHETIC","WECHAT",1000);
  assertEquals("COMPLETED",db.queryForObject("SELECT status FROM wi123_void",String.class));assertEquals(1,count("wi123_adjustment"));assertEquals(1,count("wi123_daily"));assertEquals(-1500L,db.queryForObject("SELECT amount FROM wi123_adjustment",Long.class));assertEquals(-1500L,db.queryForObject("SELECT amount FROM wi123_daily",Long.class));assertEquals(original,db.queryForList("SELECT * FROM wi123_ledger WHERE type='PAYMENT' ORDER BY id"));assertEquals(closed,db.queryForList("SELECT * FROM wi126_sealed_snapshot"));
  service.onPaymentRefundSettled("WI123_SYNTHETIC","WECHAT",1000);assertEquals(1,count("wi123_adjustment"));assertEquals(1,count("wi123_daily"));assertEquals(1,count("wi123_movement"));verify(f.closes,never()).updateById(any());
 }
}
