package com.lanf.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.lanf.entity.TakeoutDelivery;
import com.lanf.service.impl.TakeoutDeliveryServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TakeoutCancellationCommitNotificationTest {
    private final TakeoutDeliveryServiceImpl deliveries = spy(new TakeoutDeliveryServiceImpl());
    private final TakeoutDeliveryStatusNotifier notifier = mock(TakeoutDeliveryStatusNotifier.class);
    private final TakeoutDelivery before = new TakeoutDelivery();
    private final TakeoutDelivery after = new TakeoutDelivery();

    @Test
    void deliveryCancellationPublishesOnlyAfterTheOuterTransactionCommits() {
        stubScopedDeliveryUpdate();
        TransactionSynchronizationManager.initSynchronization();
        try {
            deliveries.markCancelledIfPresent("SYNTHETIC");
            verifyNoInteractions(notifier);
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(notifier).notifyIfChanged(before, after);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aRolledBackBillVoidDoesNotPublishCancelledDelivery() {
        stubScopedDeliveryUpdate();
        TransactionSynchronizationManager.initSynchronization();
        try {
            deliveries.markCancelledIfPresent("SYNTHETIC");
            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(callback -> callback.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
            verifyNoInteractions(notifier);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private void stubScopedDeliveryUpdate() {
        before.setDispatch_status("submitted");
        after.setDispatch_status("cancelled");
        doReturn(before, after).when(deliveries).getOne(any(Wrapper.class));
        doReturn(true).when(deliveries).update(any(Wrapper.class));
        ReflectionTestUtils.setField(deliveries, "deliveryStatusNotifier", notifier);
    }
}
