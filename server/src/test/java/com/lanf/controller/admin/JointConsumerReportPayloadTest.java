package com.lanf.controller.admin;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
/** Actual final controller serialization; upstream financial vectors explicitly controlled, not database E2E. */
public class JointConsumerReportPayloadTest {
 @Test void serializeActualControllerReportContract() throws Exception {
  String output=System.getenv("WI124_CONSUMER_PAYLOAD_DIR");assertNotNull(output);
  Path root=Paths.get(output).toAbsolutePath().normalize();assertTrue(root.toString().replace('\\','/').contains("/.ai-runtime/wi124/backend-payloads/"));Files.createDirectories(root);
  AdminReportFinancialAvailabilityTest f=new AdminReportFinancialAvailabilityTest();ObjectMapper mapper=new ObjectMapper();
  for(Long amount:Arrays.asList(null,0L,-250L,12345L))for(boolean detail:new boolean[]{false,true}){
   String status=amount==null?"NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT":"LEGACY_RECORDED";
   Map<?,?> report=f.report(f.facts(amount,status),detail);
   assertEquals(amount,report.get("totalCollectionsFen"));
   Files.write(root.resolve("daily-"+(amount==null?"unknown":amount)+"-"+detail+".json"),mapper.writeValueAsBytes(report),StandardOpenOption.CREATE_NEW);
  }
 }
}
