package com.lanf.service.support;

import com.lanf.common.ApiException;
import com.lanf.entity.User;
import com.lanf.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.List;
import java.util.ArrayList;
import java.math.RoundingMode;
import java.sql.SQLTransactionRollbackException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * WI-105 Shared Member Asset Ownership & Locking Coordinator.
 *
 * <h3>Concurrency & Locking Contract</h3>
 * <ul>
 *   <li><b>Database-backed row locking only</b>: Phone writers first validate snapshot epochs under
 *       sorted {@code t_member_phone_guard.phone_key} locks; member asset operations retain MySQL InnoDB
 *       {@code SELECT ... FOR UPDATE} in strict ascending {@code t_user.id ASC} order. Never uses
 *       process-local Java locks as a substitute for database row locks.</li>
 *   <li><b>Never lock a lower user ID after a higher user ID</b>: Alias chains ({@code merged_into_user_id})
 *       are first discovered unlocked, then all candidate IDs in the chain are locked together in a single
 *       {@code ORDER BY id ASC FOR UPDATE} query. After locking, the chain is re-verified against the locked
 *       snapshots. If a concurrent merge mutated {@code merged_into_user_id} before lock acquisition such that
 *       a newly referenced target ID was not in the locked set, this coordinator throws
 *       {@link OwnershipChainChangedException} so the enclosing top-level transaction rolls back completely
 *       and retries from scratch with the updated candidate set.</li>
 *   <li><b>Bounded whole-transaction retry</b>: When invoked with no pre-existing active Spring transaction,
 *       this coordinator starts a {@code PROPAGATION_REQUIRED} transaction via {@link TransactionTemplate}
 *       and performs bounded retries (up to {@link #MAX_TX_ATTEMPTS}) on {@link OwnershipChainChangedException}
 *       or transient InnoDB deadlock/lock-wait exceptions, rolling back the entire transaction between attempts.
 *       When invoked inside an already-active outer transaction, it joins {@code PROPAGATION_REQUIRED} (never
 *       {@code REQUIRES_NEW}, which would break outer rollback) and propagates any rollback exception to the
 *       outer transaction owner.</li>
 *   <li><b>Trusted credit vs. debit vs. merge semantics</b>:
 *       <ul>
 *         <li>Trusted credits (recharge, refund, admin/order credit) resolve and lock the canonical active
 *             primary user via {@link #lockCanonicalUserForCredit(UserMapper, Integer)}.</li>
 *         <li>Debits lock only the requested user via {@link #lockActiveUserForDebit(UserMapper, Integer)}
 *             and fail closed if {@code merged_into_user_id != null} (never silently debiting another user).</li>
 *         <li>Merges lock the exact requested pair in ascending ID order via
 *             {@link #lockMergePair(UserMapper, Integer, Integer)} and reject already-merged principals or
 *             conflicting merge targets.</li>
 *       </ul>
 *   </li>
 * </ul>
 */
@Component
public class MemberAssetCoordinator {

    public static final int MAX_TX_ATTEMPTS = 4;
    public static final int MAX_ALIAS_CHAIN_DEPTH = 8;

    /** Existing lookup comparison semantics, never proof of ownership. */
    public static String normalizeMemberPhone(String phone) {
        if (phone == null) return null;
        String p = phone.trim().replaceAll("\\s+", "");
        if (p.startsWith("+86")) p = p.substring(3);
        else if (p.length() == 13 && p.startsWith("86")) p = p.substring(2);
        p = p.replace("-", "");
        return p.isEmpty() ? null : p;
    }

    private static String memberPhoneKey(String phone) {
        String normalized = normalizeMemberPhone(phone);
        if (normalized == null) return null;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
            StringBuilder key = new StringBuilder(64);
            for (byte value : digest) key.append(String.format("%02x", value & 255));
            return key.toString();
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    public static List<User> findMemberPhoneHolders(UserMapper mapper, String phone, boolean activeOnly) {
        String normalized = normalizeMemberPhone(phone);
        if (normalized == null) return Collections.emptyList();
        QueryWrapper<User> query = new QueryWrapper<User>()
                .select("id", "phone", "merged_into_user_id")
                .isNotNull("phone")
                .apply("REPLACE(REPLACE(TRIM(phone), ' ', ''), '-', '') IN ({0}, {1}, {2})",
                        normalized, "+86" + normalized, "86" + normalized);
        if (activeOnly) query.isNull("merged_into_user_id");
        List<User> rows = mapper.selectList(query);
        List<User> matches = new ArrayList<>();
        if (rows != null) for (User row : rows) {
            if (row != null && normalized.equals(normalizeMemberPhone(row.getPhone()))
                    && (!activeOnly || row.getMerged_into_user_id() == null)) matches.add(row);
        }
        return matches;
    }

    public static final class LockedMemberPhones {
        private final Set<String> keys;
        private LockedMemberPhones(Set<String> keys) { this.keys = keys; }
        public void requireCovers(String phone) {
            String key = memberPhoneKey(phone);
            if (key != null && !keys.contains(key))
                throw new OwnershipChainChangedException("Concurrent phone change requires a new transaction");
        }
    }

    /** All snapshot reads precede sorted current writes; phone keys precede user locks. */
    public static LockedMemberPhones lockMemberPhoneKeys(UserMapper mapper, Collection<String> phones) {
        TreeSet<String> keys = new TreeSet<>();
        for (String phone : phones) { String key = memberPhoneKey(phone); if (key != null) keys.add(key); }
        Map<String, Long> snapshots = new LinkedHashMap<>();
        for (String key : keys) { Long epoch = mapper.selectMemberPhoneEpoch(key); snapshots.put(key, epoch == null ? 0L : epoch); }
        for (String key : keys) {
            mapper.advanceMemberPhoneEpoch(key);
            long previous = mapper.selectMemberPhonePreviousEpochForUpdate(key);
            if (previous != snapshots.get(key))
                throw new OwnershipChainChangedException("Member phone snapshot changed before serialization");
        }
        return new LockedMemberPhones(keys);
    }

    private final PlatformTransactionManager transactionManager;

    @Autowired
    public MemberAssetCoordinator(PlatformTransactionManager transactionManager) {
        this.transactionManager = Objects.requireNonNull(transactionManager,
                "PlatformTransactionManager is required for MemberAssetCoordinator");
    }

    /**
     * Raised when a locked reread reveals that {@code merged_into_user_id} changed before lock acquisition,
     * requiring a full transaction rollback and fresh ascending lock acquisition.
     */
    public static class OwnershipChainChangedException extends RuntimeException {
        public OwnershipChainChangedException(String message) {
            super(message);
        }
    }

    /**
     * Pair of locked user snapshots returned by {@link #lockMergePair(UserMapper, Integer, Integer)}.
     */
    public static final class LockedMergePair {
        private final User primary;
        private final User secondary;
        private final boolean alreadyMergedToSamePrimary;

        public LockedMergePair(User primary, User secondary, boolean alreadyMergedToSamePrimary) {
            this.primary = primary;
            this.secondary = secondary;
            this.alreadyMergedToSamePrimary = alreadyMergedToSamePrimary;
        }

        public User getPrimary() {
            return primary;
        }

        public User getSecondary() {
            return secondary;
        }

        public boolean isAlreadyMergedToSamePrimary() {
            return alreadyMergedToSamePrimary;
        }
    }

    /**
     * Executes {@code action} inside a {@code PROPAGATION_REQUIRED} transaction.
     * If no outer transaction is active at entry and {@code transactionManager} is available,
     * owns bounded whole-transaction retries on {@link OwnershipChainChangedException} or
     * transient InnoDB deadlocks. If an outer transaction is already active, joins it directly
     * without hidden inner retries or {@code REQUIRES_NEW}.
     */
    public <T> T executeInTransactionWithRetry(Function<Integer, T> action) {
        return executeInTransactionWithRetry(this.transactionManager, action);
    }

    public <T> T executeInTransactionWithRetry(PlatformTransactionManager fallbackTxManager,
                                               Function<Integer, T> action) {
        PlatformTransactionManager effectiveTxm = this.transactionManager != null
                ? this.transactionManager
                : fallbackTxManager;
        if (effectiveTxm == null) {
            throw new IllegalStateException("PlatformTransactionManager is required; unlocked execution is forbidden");
        }

        TransactionTemplate template = new TransactionTemplate(effectiveTxm);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);

        boolean outerTxActive = TransactionSynchronizationManager.isActualTransactionActive();
        if (outerTxActive) {
            return template.execute(status -> action.apply(1));
        }

        RuntimeException lastRetryable = null;
        for (int attempt = 1; attempt <= MAX_TX_ATTEMPTS; attempt++) {
            final int currentAttempt = attempt;
            try {
                return template.execute(status -> action.apply(currentAttempt));
            } catch (RuntimeException ex) {
                if (isRetryableConcurrencySignal(ex) && attempt < MAX_TX_ATTEMPTS) {
                    lastRetryable = ex;
                    continue;
                }
                if (ex instanceof OwnershipChainChangedException) {
                    throw new ApiException(409, "MEMBER_MERGE_CHAIN_CHANGED", "会员主副账号归属状态并发变更，请重试");
                }
                throw ex;
            }
        }
        throw new ApiException(409, "MEMBER_CONCURRENCY_RETRY_EXHAUSTED",
                "会员资产并发冲突重试超限: " + (lastRetryable != null ? lastRetryable.getMessage() : "unknown"));
    }

    public static boolean isRetryableConcurrencySignal(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof OwnershipChainChangedException
                    || cursor instanceof DeadlockLoserDataAccessException
                    || cursor instanceof CannotAcquireLockException
                    || cursor instanceof SQLTransactionRollbackException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    /**
     * Discovers the alias chain starting at {@code requestedUserId}, locks all discovered user IDs in
     * strict ascending {@code id ASC} order via {@code SELECT ... FOR UPDATE}, and re-verifies the
     * locked chain.
     *
     * @return the locked active canonical primary {@link User} whose {@code merged_into_user_id} is {@code null}
     * @throws OwnershipChainChangedException if a concurrent merge redirected any node in the chain to an
     *                                        unlocked user ID before row locks were acquired
     */
    public User lockCanonicalUserForCredit(UserMapper userMapper, Integer requestedUserId) {
        if (userMapper == null || requestedUserId == null || requestedUserId <= 0) {
            throw new ApiException(400, "INVALID_USER_ID", "无效的会员ID");
        }

        TreeSet<Integer> sortedIds = discoverCandidateChainIds(userMapper, requestedUserId);
        if (sortedIds.isEmpty()) {
            throw new ApiException(404, "USER_NOT_FOUND", "入账会员不存在: " + requestedUserId);
        }

        Map<Integer, User> lockedById = lockUsersAscending(userMapper, sortedIds);
        User current = lockedById.get(requestedUserId);
        if (current == null) {
            throw new ApiException(404, "USER_NOT_FOUND", "入账会员不存在: " + requestedUserId);
        }

        Set<Integer> visited = new LinkedHashSet<>();
        visited.add(current.getId());
        while (current.getMerged_into_user_id() != null) {
            Integer nextId = current.getMerged_into_user_id();
            if (nextId <= 0 || !visited.add(nextId) || visited.size() > MAX_ALIAS_CHAIN_DEPTH) {
                throw new ApiException(409, "MEMBER_MERGE_CHAIN_CYCLE", "会员合并归属链异常或存在环路: userId=" + requestedUserId);
            }
            User nextLocked = lockedById.get(nextId);
            if (nextLocked == null) {
                throw new OwnershipChainChangedException(
                        "Concurrent merge updated merged_into_user_id to unlocked user " + nextId + " from " + current.getId());
            }
            current = nextLocked;
        }

        validateUserAssetConsistency(current, "入账目标会员");
        return current;
    }

    /**
     * Locks the exact requested user row {@code FOR UPDATE} for a debit/deduction operation.
     * Never follows {@code merged_into_user_id}; if the user has been merged into another user,
     * returns {@code null} so the debit caller fails closed immediately.
     */
    public User lockActiveUserForDebit(UserMapper userMapper, Integer userId) {
        if (userMapper == null || userId == null || userId <= 0) {
            return null;
        }
        User locked = userMapper.selectByIdForUpdate(userId);
        if (locked == null || locked.getMerged_into_user_id() != null) {
            return null;
        }
        if (!isUserAssetSplitConsistent(locked)) {
            return null;
        }
        return locked;
    }

    /**
     * Locks the exact {@code (primaryUserId, secondaryUserId)} pair in ascending {@code id ASC} order
     * and validates merge eligibility and idempotency.
     */
    public LockedMergePair lockMergePair(UserMapper userMapper, Integer primaryUserId, Integer secondaryUserId) {
        if (userMapper == null || primaryUserId == null || secondaryUserId == null) {
            throw new ApiException(400, "INVALID_MERGE_USERS", "主账号与被合并副账号ID不能为空");
        }
        if (primaryUserId.equals(secondaryUserId)) {
            throw new ApiException(400, "SELF_MERGE_FORBIDDEN", "不能将同一会员账号与自身合并");
        }

        TreeSet<Integer> ids = new TreeSet<>();
        ids.add(primaryUserId);
        ids.add(secondaryUserId);
        Map<Integer, User> locked = lockUsersAscending(userMapper, ids);

        User primary = locked.get(primaryUserId);
        User secondary = locked.get(secondaryUserId);
        if (primary == null || secondary == null) {
            throw new ApiException(404, "MERGE_USER_NOT_FOUND", "待合并的主账号或副账号不存在");
        }

        if (primary.getMerged_into_user_id() != null) {
            throw new ApiException(409, "PRIMARY_ALREADY_MERGED",
                    "目标主账号已被合并至其他账号(target=" + primary.getMerged_into_user_id() + ")，不允许作为合并主账号");
        }

        if (secondary.getMerged_into_user_id() != null) {
            if (primaryUserId.equals(secondary.getMerged_into_user_id())) {
                validateUserAssetConsistency(primary, "主账号");
                return new LockedMergePair(primary, secondary, true);
            }
            throw new ApiException(409, "SECONDARY_MERGED_TO_OTHER",
                    "被合并副账号已合并至其他主账号(target=" + secondary.getMerged_into_user_id() + ")，拒绝重复合并");
        }

        validateUserAssetConsistency(primary, "主账号");
        validateUserAssetConsistency(secondary, "被合并副账号");
        return new LockedMergePair(primary, secondary, false);
    }

    /**
     * Validates that a user's principal, gift, total balance, and points are non-negative and
     * {@code balance == principal_balance + gift_balance} (rounded to 2 decimal places).
     */
    public static void validateUserAssetConsistency(User user, String roleLabel) {
        if (user == null) {
            throw new ApiException(404, "USER_NOT_FOUND", roleLabel + "不存在");
        }
        BigDecimal principal = normalizeMoney(user.getPrincipal_balance());
        BigDecimal gift = normalizeMoney(user.getGift_balance());
        BigDecimal total = normalizeMoney(user.getBalance());
        int points = user.getPoints() != null ? user.getPoints() : 0;

        if (principal.compareTo(BigDecimal.ZERO) < 0
                || gift.compareTo(BigDecimal.ZERO) < 0
                || total.compareTo(BigDecimal.ZERO) < 0
                || points < 0) {
            throw new ApiException(409, "MEMBER_ASSET_NEGATIVE", roleLabel + "资产存在负数异常，拒绝合并或入账");
        }
        if (principal.add(gift).compareTo(total) != 0) {
            throw new ApiException(409, "MEMBER_ASSET_MISMATCH",
                    roleLabel + "总余额与本金+赠送金不一致(balance=" + total
                            + ", principal=" + principal + ", gift=" + gift + ")");
        }
    }

    public static boolean isUserAssetSplitConsistent(User user) {
        if (user == null) {
            return false;
        }
        BigDecimal principal = normalizeMoney(user.getPrincipal_balance());
        BigDecimal gift = normalizeMoney(user.getGift_balance());
        BigDecimal total = normalizeMoney(user.getBalance());
        int points = user.getPoints() != null ? user.getPoints() : 0;
        return principal.compareTo(BigDecimal.ZERO) >= 0
                && gift.compareTo(BigDecimal.ZERO) >= 0
                && total.compareTo(BigDecimal.ZERO) >= 0
                && points >= 0
                && principal.add(gift).compareTo(total) == 0;
    }

    public static BigDecimal normalizeMoney(BigDecimal value) {
        return (value != null ? value : BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    private TreeSet<Integer> discoverCandidateChainIds(UserMapper userMapper, Integer startUserId) {
        TreeSet<Integer> ids = new TreeSet<>();
        Set<Integer> visited = new LinkedHashSet<>();
        Integer cursorId = startUserId;
        while (cursorId != null && cursorId > 0 && visited.add(cursorId) && visited.size() <= MAX_ALIAS_CHAIN_DEPTH) {
            ids.add(cursorId);
            User snapshot = userMapper.selectById(cursorId);
            if (snapshot == null) {
                break;
            }
            cursorId = snapshot.getMerged_into_user_id();
        }
        if (visited.size() > MAX_ALIAS_CHAIN_DEPTH) {
            throw new ApiException(409, "MEMBER_MERGE_CHAIN_DEPTH_EXCEEDED", "会员合并链深度超限: userId=" + startUserId);
        }
        return ids;
    }

    /**
     * Locks each user ID individually in strict ascending primary-key order via
     * {@code selectByIdForUpdate}, guaranteeing deterministic InnoDB primary-key row lock ordering.
     */
    public Map<Integer, User> lockUsersAscending(UserMapper userMapper, TreeSet<Integer> sortedIds) {
        if (sortedIds == null || sortedIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Integer, User> result = new LinkedHashMap<>();
        for (Integer id : sortedIds) {
            if (id != null && id > 0) {
                User locked = userMapper.selectByIdForUpdate(id);
                if (locked != null && locked.getId() != null) {
                    result.put(locked.getId(), locked);
                }
            }
        }
        return result;
    }
}
