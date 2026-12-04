package com.lanf.payment.service;
import com.lanf.entity.R;
import com.lanf.service.CashierCheckoutService;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static com.lanf.payment.service.ProviderRefundProtocolMySqlTest.*;
/** Actual signed provider settlement and public uncheckout responses serialized for exact consumers. */
public class JointConsumerProviderPayloadMySqlTest {
 @BeforeAll static void start() throws Exception {JointProviderUncheckoutMySqlTest.open();}
 @AfterAll static void stop(){JointProviderUncheckoutMySqlTest.close();}
 @Test void serializeActualConfirmedAndPendingResponses() throws Exception {
  String output=System.getenv("WI124_CONSUMER_PAYLOAD_DIR");assertNotNull(output);Path root=Paths.get(output).toAbsolutePath().normalize();assertTrue(root.toString().replace('\\','/').contains("/.ai-runtime/wi124/backend-payloads/"));Files.createDirectories(root);
  JointProviderUncheckoutMySqlTest k=new JointProviderUncheckoutMySqlTest();k.setup();CashierCheckoutService cashier=ReflectionTestUtils.invokeMethod(k,"cashier");ReflectionTestUtils.invokeMethod(k,"actualRefund",1000,"CONSUMER-FULL");R done=cashier.unCheckout(7,"ORD-1",true,"actual confirmed contract");assertEquals(0,done.get("code"));Files.write(root.resolve("uncheckout-confirmed.json"),json.writeValueAsBytes(done),StandardOpenOption.CREATE_NEW);
  k.setup();cashier=ReflectionTestUtils.invokeMethod(k,"cashier");ReflectionTestUtils.invokeMethod(k,"actualRefund",300,"CONSUMER-PARTIAL");String out=com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo("ORD-1","UNCHECKOUT_TX-1");String body=json.writeValueAsString(k.f.evidence(out,700,"PROCESSING"));
  k.f.remote.expect(ExpectedCount.once(),requestTo("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds")).andRespond(withSuccess(body,MediaType.APPLICATION_JSON).headers(k.f.signed(body,false)));
  R pending=cashier.unCheckout(7,"ORD-1",true,"actual pending contract");assertEquals(40913,pending.get("code"));Files.write(root.resolve("uncheckout-pending.json"),json.writeValueAsBytes(pending),StandardOpenOption.CREATE_NEW);k.f.remote.verify();
 }
}
