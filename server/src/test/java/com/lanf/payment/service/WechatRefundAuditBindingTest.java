package com.lanf.payment.service;
import com.lanf.audit.diff.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class WechatRefundAuditBindingTest {
 @Test void auditResolvesImmutableRequestOrderForBothSnapshots(){PaymentRefundLedger ledger=mock(PaymentRefundLedger.class);OrderRefundDiffProvider order=mock(OrderRefundDiffProvider.class);WechatRefundDiffProvider provider=new WechatRefundDiffProvider();ReflectionTestUtils.setField(provider,"refundLedger",ledger);ReflectionTestUtils.setField(provider,"orderDiff",order);when(ledger.findByOutRefundNo("RF-1")).thenReturn(new PaymentRefundLedger.Entry("ORIGINAL-ORDER","KEY","RF-1",400,0,"REQUESTED"));Map<String,Object> snap=Collections.singletonMap("refundAmount",4);when(order.captureBefore("ORIGINAL-ORDER")).thenReturn(snap);when(order.captureAfter("ORIGINAL-ORDER")).thenReturn(snap);assertSame(snap,provider.captureBefore("RF-1"));assertSame(snap,provider.captureAfter("RF-1"));assertNull(provider.captureBefore("UNKNOWN"));verify(order).captureBefore("ORIGINAL-ORDER");verify(order).captureAfter("ORIGINAL-ORDER");}
}
