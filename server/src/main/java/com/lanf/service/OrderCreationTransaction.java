package com.lanf.service;

import com.lanf.entity.R;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class OrderCreationTransaction {
    private final TransactionTemplate transaction;
    private final TransactionTemplate fulfillment;
    private final Set<String> occupiedTables = ConcurrentHashMap.newKeySet();

    public OrderCreationTransaction(PlatformTransactionManager manager) {
        transaction = new TransactionTemplate(manager);
        fulfillment = new TransactionTemplate(manager);
        fulfillment.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void afterAiOrderCommit(Runnable dispatch) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try {
                    fulfillment.execute(status -> { dispatch.run(); return null; });
                } catch (RuntimeException failed) {
                    org.slf4j.LoggerFactory.getLogger(OrderCreationTransaction.class)
                            .error("AI 订单已提交，出餐分发失败", failed);
                }
            }
        });
    }

    public R execute(String tableKey, Supplier<R> createOrder) {
        return transaction.execute(status -> {
            if (tableKey != null) {
                if (!occupiedTables.add(tableKey)) return R.error("该桌台正在处理订单，请稍后再试");
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int completionStatus) {
                        occupiedTables.remove(tableKey);
                    }
                });
            }
            return createOrder.get();
        });
    }
}
