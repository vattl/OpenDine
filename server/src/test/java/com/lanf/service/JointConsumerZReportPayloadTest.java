package com.lanf.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.*;
import com.lanf.mapper.DailyCloseSnapshotMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.file.*;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import static org.junit.jupiter.api.Assertions.*;
/** Actual final Z service serialization; controlled read-model facts, no claim of physical devices. */
public class JointConsumerZReportPayloadTest {
 @Test void serializeActualZServiceContract() throws Exception {
  String output=System.getenv("WI124_CONSUMER_PAYLOAD_DIR");assertNotNull(output);Path root=Paths.get(output).toAbsolutePath().normalize();assertTrue(root.toString().replace('\\','/').contains("/.ai-runtime/wi124/backend-payloads/"));Files.createDirectories(root);
  ObjectMapper mapper=new ObjectMapper();
  FinanceBridgeScopeTest f=new FinanceBridgeScopeTest();f.setup();
  DailyCloseSnapshot snap=DailyCloseSnapshot.builder().id(2L).state("CLOSED").snapshot_no("WI124-CONTROLLED-LEGACY").total_sales_fen(100L).discount_amount_fen(0L).refund_amount_fen(0L).net_sales_fen(100L).total_cash_variance_fen(0).merchant_key("small_amount").financial_bridge_json("{\"status\":\"OBSERVED\"}").build();
  DailyCloseSnapshotMapper m=(DailyCloseSnapshotMapper)ReflectionTestUtils.getField(f.s,"snapshotMapper");when(m.selectOne(any())).thenReturn(snap);
  Map<String,Object> legacy=f.s.generateZReport(1,"2026-10-01");assertNull(legacy.get("total_collections_fen"));Files.write(root.resolve("z-unknown.json"),mapper.writeValueAsBytes(legacy),StandardOpenOption.CREATE_NEW);
  for(int amount:new int[]{0,-250,12345}){
   f=new FinanceBridgeScopeTest();f.setup();when(f.funds.selectList(any())).thenReturn(Collections.singletonList(f.fund(1,"WIRE","CASH",amount)));
   Map<String,Object> actual=f.s.generateZReport(1,"2026-10-01");assertNotNull(actual.get("total_collections_fen"));Files.write(root.resolve("z-"+amount+".json"),mapper.writeValueAsBytes(actual),StandardOpenOption.CREATE_NEW);
  }
 }
}
