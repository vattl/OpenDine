package com.lanf.controller.admin;
import com.lanf.entity.R;
import com.lanf.report.service.ReportOrderAggregate;
import com.lanf.service.IDailyCloseService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.junit.jupiter.api.Assertions.*;
class AdminReportFinancialAvailabilityTest {
 AdminReportController fixture(Map<String,Object> z){AdminReportControllerDailyReportTest f=new AdminReportControllerDailyReportTest();f.setUp();AdminReportController c=(AdminReportController)ReflectionTestUtils.getField(f,"controller");ReportOrderAggregate a=(ReportOrderAggregate)ReflectionTestUtils.getField(f,"aggregate");when(a.row(any(),anyString(),anyString(),anyString())).thenReturn(Arrays.asList("day","2","95.00","91.00","10.00","5.00","3.00"));IDailyCloseService d=(IDailyCloseService)ReflectionTestUtils.getField(f,"dailyCloseService");when(d.generateZReport(any(),anyString())).thenReturn(z);return c;}
 Map<String,Object> facts(Long total,String status){Map<String,Object> ar=new LinkedHashMap<>();for(String k:Arrays.asList("charged_fen","collected_fen","writeoff_fen","reversed_fen","outstanding_fen","cutoff_ledger_id"))ar.put(k,total==null?null:400L);ar.put("status",status);Map<String,Object> z=new LinkedHashMap<>();z.put("is_closed",true);z.put("total_collections_fen",total);z.put("receivable_summary",ar);z.put("financial_record_status",status.equals("LEGACY_RECORDED")?status:"RECORDED_CURRENT");return z;}
 Map<?,?> report(Map<String,Object> z,boolean detail){R response=fixture(z).daily("2026-10-02",null,null,null,detail);return (Map<?,?>)response.get("report");}
 void unknown(boolean detail){Map<?,?> r=report(facts(null,"NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT"),detail);assertNull(r.get("totalCollectionsFen"),"facade cannot replace explicit unknown with sales/channel inference");assertNull(r.get("totalCollections"));Map<?,?> ar=(Map<?,?>)r.get("receivableSummary");assertNull(ar.get("collectedFen"));assertEquals("NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT",ar.get("status"));}
 @Test void simpleDailyPreservesExplicitUnknown(){unknown(false);}
 @Test void detailedDailyPreservesExplicitUnknown(){unknown(true);}
 @Test void absentConfirmedCollectionsNeverFallBackToSales(){for(boolean detail:new boolean[]{false,true}){Map<?,?> r=report(null,detail);assertNull(r.get("totalCollectionsFen"));assertNull(r.get("totalCollections"));}}
 @Test void actualZeroNegativeAndLegacyRecordedMoneyAndStatusRemainFacts(){for(boolean detail:new boolean[]{false,true})for(long total:new long[]{0,-250,12345}){Map<?,?> r=report(facts(total,"LEGACY_RECORDED"),detail);assertEquals(total,r.get("totalCollectionsFen"));assertEquals(total/100.0,((Number)r.get("totalCollections")).doubleValue(),0.00001);assertEquals("LEGACY_RECORDED",((Map<?,?>)r.get("receivableSummary")).get("status"));}}
}
