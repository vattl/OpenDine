package com.lanf.entity;

import lombok.Value;
import java.math.BigDecimal;
import java.util.Date;

@Value
public class CourierCancellationView {
    String operationId;
    String cancellationState;
    Date lastQueryAt;
    BigDecimal liabilityFeeYuan;
    String reconciliationNote;
    boolean canRedispatch;
}
