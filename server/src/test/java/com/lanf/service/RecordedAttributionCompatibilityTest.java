package com.lanf.service;
import com.lanf.entity.DailyCloseSnapshot;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
class RecordedAttributionCompatibilityTest {
 @Test void legacyStatusAndPrintedNumbersRemainRecordedNotUnavailable(){LegacyClosedFinancialFactsTest f=new LegacyClosedFinancialFactsTest();DailyCloseSnapshot snap=f.legacy();Map<String,Object> r=f.fixture(snap).s.generateZReport(1,"2026-10-01","small_amount");assertEquals("LEGACY_RECORDED",((Map<?,?>)r.get("receivable_summary")).get("status"));assertEquals("LEGACY_RECORDED",((Map<?,?>)r.get("member_recharge_summary")).get("status"));assertTrue(((String)r.get("printable_text")).contains("¥123.45"));assertEquals(12345L,snap.getTotal_collections_fen());}
 @Test void actualNewNonDefaultSealStillRecordsNullAndPrintsUnavailable(){FinanceBridgeScopeTest f=new FinanceBridgeScopeTest();f.setup();String token=(String)f.s.precheck(1,7,"2026-10-01").get("precheck_token");assertNotNull(token);Map<String,Object> result=f.s.settle(1,7,"2026-10-01",token,null,false,"new-nondefault","small_amount");DailyCloseSnapshot snap=(DailyCloseSnapshot)result.get("snapshot");assertNull(snap.getTotal_collections_fen());assertNull(snap.getMember_recharge_fen());assertNull(snap.getMember_recharge_count());assertNull(snap.getReceivable_collected_fen());assertNotNull(snap.getFinancial_bridge_json());assertTrue(snap.getFinancial_bridge_json().contains("NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT"));assertEquals(64,snap.getSnapshot_hash().length());}
}
