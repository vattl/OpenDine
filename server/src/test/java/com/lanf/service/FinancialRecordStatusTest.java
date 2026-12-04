package com.lanf.service;
import com.lanf.entity.DailyCloseSnapshot;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class FinancialRecordStatusTest {
 @Test void legacyFormatIsExplicitAcrossReadersAndIdempotentReplay(){LegacyClosedFinancialFactsTest f=new LegacyClosedFinancialFactsTest();DailyCloseSnapshot snap=f.legacy();FinanceBridgeScopeTest service=f.fixture(snap);assertEquals("LEGACY_RECORDED",service.s.generateZReport(1,"2026-10-01","small_amount").get("financial_record_status"));assertEquals("LEGACY_RECORDED",service.s.getDailyContext(1,7,"2026-10-01",30,"small_amount").get("financial_record_status"));assertEquals("LEGACY_RECORDED",service.s.settle(1,7,"2026-10-01",null,null,false,null,"small_amount").get("financial_record_status"));assertEquals(12345L,snap.getTotal_collections_fen());DailyCloseSnapshot shopSnap=f.legacy();shopSnap.setMerchant_key("ALL");Map<?,?> item=(Map<?,?>)((List<?>)f.fixture(shopSnap).s.listZReports(1,"2026-10-01","2026-10-01",null,20).get("items")).get(0);assertEquals("LEGACY_RECORDED",item.get("financial_record_status"));}
}
