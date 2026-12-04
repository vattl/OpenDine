package com.lanf.kds.job;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.dao.DeadlockLoserDataAccessException;
import java.sql.SQLException;
import java.util.function.IntSupplier;

/** 后台单批归档的有限死锁恢复；每次尝试均使用新事务，不持有会话级锁。 */
public final class KdsArchiveBatchExecutor {
    public static final int BATCH_SIZE = 200;
    private static final int MAX_ATTEMPTS = 3;
    private KdsArchiveBatchExecutor() { }
    public static int execute(PlatformTransactionManager manager, IntSupplier batch) {
        if (manager == null || batch == null) throw new IllegalArgumentException("归档必须提供事务管理器和批次");
        TransactionTemplate transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setTimeout(15);
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.execute(status -> batch.getAsInt());
            } catch (RuntimeException ex) {
                if (attempt >= MAX_ATTEMPTS || !isDeadlock(ex)) throw ex;
            }
        }
    }

    private static boolean isDeadlock(Throwable failure) {
        // 锁等待超时、约束错误与网络错误不属于可盲目重试的死锁。
        for (int depth = 0; failure != null && depth < 16; depth++, failure = failure.getCause()) {
            if (failure instanceof DeadlockLoserDataAccessException) return true;
            if (failure instanceof SQLException) {
                SQLException sql = (SQLException) failure;
                if (sql.getErrorCode() == 1213 && "40001".equals(sql.getSQLState())) return true;
            }
        }
        return false;
    }
}
