package com.lanf.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.lanf.common.ApiException;
import com.lanf.dto.DuplicateMemberGroupDTO;
import com.lanf.dto.MemberMergeResultDTO;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.service.IMemberMergeService;
import com.lanf.service.support.MemberAssetCoordinator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
public class MemberMergeServiceImpl implements IMemberMergeService {

    @Autowired
    private MemberAssetCoordinator assetCoordinator;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private MemberMergeLogMapper memberMergeLogMapper;

    @Autowired
    private ShopMemberWalletMapper shopMemberWalletMapper;

    @Autowired
    private UserCouponMapper userCouponMapper;

    @Autowired
    private OrderMapper orderMapper;

    @Autowired
    private MemberRechargeMapper memberRechargeMapper;

    private void requireDependencies() {
        if (assetCoordinator == null || userMapper == null || memberMergeLogMapper == null
                || shopMemberWalletMapper == null || userCouponMapper == null
                || orderMapper == null || memberRechargeMapper == null) {
            throw new IllegalStateException("MemberMergeServiceImpl required dependencies are not fully initialized");
        }
    }

    @Override
    public List<DuplicateMemberGroupDTO> getDuplicateMembers() {
        List<User> allUsers = userMapper.selectList(
                new LambdaQueryWrapper<User>()
                        .isNull(User::getMerged_into_user_id)
                        .isNotNull(User::getPhone)
                        .ne(User::getPhone, "")
        );
        if (allUsers == null || allUsers.isEmpty()) {
            return Collections.emptyList();
        }

        Map<String, List<User>> grouped = allUsers.stream()
                .filter(u -> u.getMerged_into_user_id() == null && MemberAssetCoordinator.normalizeMemberPhone(u.getPhone()) != null)
                .collect(Collectors.groupingBy(u -> MemberAssetCoordinator.normalizeMemberPhone(u.getPhone())));

        List<DuplicateMemberGroupDTO> result = new ArrayList<>();
        for (Map.Entry<String, List<User>> entry : grouped.entrySet()) {
            if (entry.getValue().size() > 1) {
                for (User u : entry.getValue()) {
                    if (u.getPoints() == null) {
                        u.setPoints(0);
                    }
                    if (u.getBalance() == null) {
                        u.setBalance(BigDecimal.ZERO);
                    }
                    if (u.getPrincipal_balance() == null) {
                        u.setPrincipal_balance(BigDecimal.ZERO);
                    }
                    if (u.getGift_balance() == null) {
                        u.setGift_balance(BigDecimal.ZERO);
                    }
                }
                BigDecimal totalBal = entry.getValue().stream()
                        .map(u -> u.getBalance() != null ? u.getBalance() : BigDecimal.ZERO)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                int totalPts = entry.getValue().stream()
                        .mapToInt(u -> u.getPoints() != null ? u.getPoints() : 0)
                        .sum();
                result.add(DuplicateMemberGroupDTO.builder()
                        .phone(entry.getKey())
                        .duplicateCount(entry.getValue().size())
                        .totalBalance(totalBal)
                        .totalPoints(totalPts)
                        .accounts(entry.getValue())
                        .build());
            }
        }
        return result;
    }

    @Override
    public MemberMergeResultDTO mergeUsers(Integer primaryUserId, Integer secondaryUserId, String operator, String reason) {
        requireDependencies();
        if (primaryUserId == null || secondaryUserId == null) {
            throw new ApiException(400, "INVALID_ARGS", "主账号与次账号ID均不能为空");
        }
        if (primaryUserId.equals(secondaryUserId)) {
            throw new ApiException(400, "SAME_ACCOUNT", "同一账号无需合并");
        }

        return assetCoordinator.executeInTransactionWithRetry(null, attempt ->
                doMergeUsersInLockedTx(primaryUserId, secondaryUserId, operator, reason));
    }

    private MemberMergeResultDTO doMergeUsersInLockedTx(Integer primaryUserId,
                                                        Integer secondaryUserId,
                                                        String operator,
                                                        String reason) {
        User primarySnapshot = userMapper.selectById(primaryUserId);
        User secondarySnapshot = userMapper.selectById(secondaryUserId);
        MemberAssetCoordinator.LockedMemberPhones phoneGuard = MemberAssetCoordinator.lockMemberPhoneKeys(userMapper,
                Arrays.asList(primarySnapshot == null ? null : primarySnapshot.getPhone(),
                        secondarySnapshot == null ? null : secondarySnapshot.getPhone()));
        MemberAssetCoordinator.LockedMergePair pair =
                assetCoordinator.lockMergePair(userMapper, primaryUserId, secondaryUserId);
        User primary = pair.getPrimary();
        User secondary = pair.getSecondary();
        phoneGuard.requireCovers(primary.getPhone());
        phoneGuard.requireCovers(secondary.getPhone());

        if (pair.isAlreadyMergedToSamePrimary()) {
            MemberMergeLog existingLog = memberMergeLogMapper.selectOne(
                    new QueryWrapper<MemberMergeLog>()
                            .eq("primary_user_id", primaryUserId)
                            .eq("secondary_user_id", secondaryUserId)
                            .orderByDesc("id")
                            .last("LIMIT 1")
            );
            if (existingLog == null || existingLog.getId() == null) {
                throw new ApiException(409, "MERGE_AUDIT_MISSING", "副账号已标记合并但缺少原始合并审计记录");
            }
            return MemberMergeResultDTO.builder()
                    .primaryUserId(primary.getId())
                    .secondaryUserId(secondary.getId())
                    .phone(primary.getPhone())
                    .mergedTotalBalance(MemberAssetCoordinator.normalizeMoney(primary.getBalance()))
                    .mergedPrincipalBalance(MemberAssetCoordinator.normalizeMoney(primary.getPrincipal_balance()))
                    .mergedGiftBalance(MemberAssetCoordinator.normalizeMoney(primary.getGift_balance()))
                    .mergedPoints(primary.getPoints() != null ? primary.getPoints() : 0)
                    .transferredCouponsCount(existingLog.getTransferred_coupons_count() != null ? existingLog.getTransferred_coupons_count() : 0)
                    .transferredOrdersCount(existingLog.getTransferred_orders_count() != null ? existingLog.getTransferred_orders_count() : 0)
                    .auditLogId(existingLog.getId())
                    .message("会员已合并（幂等返回）")
                    .build();
        }

        String pPhone = StringUtils.hasText(primary.getPhone()) ? primary.getPhone().trim() : null;
        String sPhone = StringUtils.hasText(secondary.getPhone()) ? secondary.getPhone().trim() : null;

        if (pPhone != null && sPhone != null && !Objects.equals(MemberAssetCoordinator.normalizeMemberPhone(pPhone), MemberAssetCoordinator.normalizeMemberPhone(sPhone))) {
            throw new ApiException(400, "PHONE_MISMATCH", "两个账号手机号不同 (" + pPhone + " vs " + sPhone + ")，禁止跨手机号合并");
        }

        String unifiedPhone = pPhone != null ? pPhone : sPhone;
        if (!StringUtils.hasText(unifiedPhone)) {
            throw new ApiException(400, "NO_VALID_PHONE", "主次账号均无有效手机号，无法执行手机号归并");
        }

        BigDecimal sPrin = MemberAssetCoordinator.normalizeMoney(secondary.getPrincipal_balance());
        BigDecimal sGift = MemberAssetCoordinator.normalizeMoney(secondary.getGift_balance());
        BigDecimal sBal = MemberAssetCoordinator.normalizeMoney(secondary.getBalance());
        int sPts = secondary.getPoints() != null ? secondary.getPoints() : 0;

        BigDecimal pPrin = MemberAssetCoordinator.normalizeMoney(primary.getPrincipal_balance());
        BigDecimal pGift = MemberAssetCoordinator.normalizeMoney(primary.getGift_balance());
        BigDecimal pBal = MemberAssetCoordinator.normalizeMoney(primary.getBalance());
        int pPts = primary.getPoints() != null ? primary.getPoints() : 0;

        long ptsSum = (long) pPts + (long) sPts;
        if (ptsSum < 0L || ptsSum > Integer.MAX_VALUE) {
            throw new ApiException(409, "POINTS_OVERFLOW", "合并后积分超出上限，拒绝合并");
        }
        int mergedPts = (int) ptsSum;
        BigDecimal mergedPrin = pPrin.add(sPrin);
        BigDecimal mergedGift = pGift.add(sGift);
        BigDecimal mergedBal = pBal.add(sBal);

        String pOpenid = StringUtils.hasText(primary.getOpenid()) ? primary.getOpenid().trim() : null;
        String sOpenid = StringUtils.hasText(secondary.getOpenid()) ? secondary.getOpenid().trim() : null;
        // Asset ownership is not a WeChat login identity. Inheriting the source OpenID
        // would leave two rows for one principal and expose the target's personal data.
        if (pOpenid == null && sOpenid != null) {
            throw new ApiException(409, "MERGE_IDENTITY_REVIEW_REQUIRED", "主账号缺少微信身份，请人工核验后处理，禁止继承次账号微信身份");
        }
        String targetOpenid = pOpenid;

        Date now = new Date();

        // 1. 门店专属钱包加锁、校验并归并 (按 shop_id ASC, id ASC 顺序锁定主次账号全部门店钱包)
        mergeShopWalletsLocked(primary.getId(), secondary.getId(), now);

        // 2. 优惠券归属列最小范围更新 (t_user_coupon.user_openid)
        int transferredCoupons = 0;
        if (sOpenid != null && targetOpenid != null && !sOpenid.equals(targetOpenid)) {
            transferredCoupons = userCouponMapper.update(
                    null,
                    new UpdateWrapper<UserCoupon>()
                            .eq("user_openid", sOpenid)
                            .set("user_openid", targetOpenid)
            );
        }

        // 3. Personal order history is owned by the original WeChat identity, not the
        // canonical asset account. Never update order.openid or immutable pay_openid.
        // New merges transfer no orders; historical audit facts remain unchanged on replay.
        int transferredOrders = 0;

        // 4. 充值流水归属列最小范围更新：更新所有渠道（wechat/admin/null 等）充值记录的 user_id 转移归属主账号；
        // 永久保留所有流水记录的原始 row.openid 作为原始支付付款人/凭据身份，严禁改写 openid。
        // 严禁写入非数据库列 phone，严禁改写商户单号、微信流水号、支付状态、钱箱会话等审计字段。
        memberRechargeMapper.update(
                null,
                new UpdateWrapper<MemberRecharge>()
                        .eq("user_id", secondary.getId())
                        .set("user_id", primary.getId())
        );

        // 5. 先将副账号手机号置为 SQL NULL、资产置零并写入合并墓碑，释放 V071 uk_user_phone
        int tombstoned = userMapper.tombstoneMergedSecondaryUser(secondary.getId(), primary.getId(), now);
        if (tombstoned != 1) {
            throw new ApiException(409, "SECONDARY_TOMBSTONE_FAILED", "副账号合并状态更新失败，可能已被并发修改");
        }

        // 6. 原子归并本金、赠送金、积分与手机号；openid 始终保留原主账号身份，不得继承次账号身份
        int primaryUpdated = userMapper.applyMergedAssetsAndIdentityToPrimary(
                primary.getId(), sPrin, sGift, sPts, unifiedPhone, targetOpenid);
        if (primaryUpdated != 1) {
            throw new ApiException(409, "PRIMARY_MERGE_UPDATE_FAILED", "主账号资产归并更新失败");
        }

        // 7. 写入审计日志台账 (t_member_merge_log)，必须成功否则整事务回滚
        MemberMergeLog mergeLog = MemberMergeLog.builder()
                .primary_user_id(primary.getId())
                .secondary_user_id(secondary.getId())
                .phone(unifiedPhone)
                .primary_openid(targetOpenid)
                .secondary_openid(sOpenid)
                .merged_balance(sBal)
                .merged_principal(sPrin)
                .merged_gift(sGift)
                .merged_points(sPts)
                .transferred_coupons_count(transferredCoupons)
                .transferred_orders_count(transferredOrders)
                .operator(StringUtils.hasText(operator) ? operator.trim() : "SYSTEM")
                .reason(StringUtils.hasText(reason) ? reason.trim() : "会员一键合并")
                .created_at(now)
                .build();

        int auditInserted = memberMergeLogMapper.insert(mergeLog);
        if (auditInserted != 1 || mergeLog.getId() == null) {
            throw new ApiException(500, "MERGE_AUDIT_INSERT_FAILED", "写入会员合并审计日志失败");
        }

        log.info("event=member_merged primaryUserId={} secondaryUserId={} phone={} mergedBalance={} transferredCoupons={}",
                primary.getId(), secondary.getId(), unifiedPhone, sBal, transferredCoupons);

        return MemberMergeResultDTO.builder()
                .primaryUserId(primary.getId())
                .secondaryUserId(secondary.getId())
                .phone(unifiedPhone)
                .mergedTotalBalance(mergedBal)
                .mergedPrincipalBalance(mergedPrin)
                .mergedGiftBalance(mergedGift)
                .mergedPoints(mergedPts)
                .transferredCouponsCount(transferredCoupons)
                .transferredOrdersCount(transferredOrders)
                .auditLogId(mergeLog.getId())
                .message("会员合并成功")
                .build();
    }

    private void mergeShopWalletsLocked(Integer primaryUserId, Integer secondaryUserId, Date now) {
        List<ShopMemberWallet> lockedWallets = shopMemberWalletMapper.selectWalletsByPairForUpdate(primaryUserId, secondaryUserId);
        if (lockedWallets == null || lockedWallets.isEmpty()) {
            return;
        }

        Map<Integer, List<ShopMemberWallet>> primaryByShop = new TreeMap<>();
        Map<Integer, List<ShopMemberWallet>> secondaryByShop = new TreeMap<>();
        TreeSet<Integer> shopIds = new TreeSet<>();

        for (ShopMemberWallet w : lockedWallets) {
            if (w == null || w.getId() == null || w.getShop_id() == null || w.getUser_id() == null) {
                throw new ApiException(409, "WALLET_DATA_CORRUPTED", "门店钱包记录关键字段缺失");
            }
            BigDecimal wp = MemberAssetCoordinator.normalizeMoney(w.getPrincipal_balance());
            BigDecimal wg = MemberAssetCoordinator.normalizeMoney(w.getGift_balance());
            BigDecimal wtp = MemberAssetCoordinator.normalizeMoney(w.getTotal_recharge_principal());
            BigDecimal wtg = MemberAssetCoordinator.normalizeMoney(w.getTotal_recharge_gift());
            if (wp.compareTo(BigDecimal.ZERO) < 0
                    || wg.compareTo(BigDecimal.ZERO) < 0
                    || wtp.compareTo(BigDecimal.ZERO) < 0
                    || wtg.compareTo(BigDecimal.ZERO) < 0) {
                throw new ApiException(409, "WALLET_NEGATIVE_BALANCE", "门店钱包存在负数余额，拒绝合并");
            }
            shopIds.add(w.getShop_id());
            if (primaryUserId.equals(w.getUser_id())) {
                primaryByShop.computeIfAbsent(w.getShop_id(), k -> new ArrayList<>()).add(w);
            } else if (secondaryUserId.equals(w.getUser_id())) {
                secondaryByShop.computeIfAbsent(w.getShop_id(), k -> new ArrayList<>()).add(w);
            }
        }

        for (Integer shopId : shopIds) {
            List<ShopMemberWallet> secList = secondaryByShop.get(shopId);
            if (secList == null || secList.isEmpty()) {
                continue;
            }
            List<ShopMemberWallet> priList = primaryByShop.get(shopId);
            ShopMemberWallet targetWallet = (priList != null && !priList.isEmpty()) ? priList.get(0) : null;

            if (targetWallet == null && secList.size() == 1) {
                ShopMemberWallet onlySec = secList.get(0);
                int moved = shopMemberWalletMapper.reassignWalletOwner(onlySec.getId(), primaryUserId, secondaryUserId, now);
                if (moved != 1) {
                    throw new ApiException(409, "WALLET_REASSIGN_FAILED", "门店钱包归属转移失败: shopId=" + shopId);
                }
                continue;
            }

            BigDecimal addPrin = BigDecimal.ZERO.setScale(2, BigDecimal.ROUND_HALF_UP);
            BigDecimal addGift = BigDecimal.ZERO.setScale(2, BigDecimal.ROUND_HALF_UP);
            BigDecimal addTotalPrin = BigDecimal.ZERO.setScale(2, BigDecimal.ROUND_HALF_UP);
            BigDecimal addTotalGift = BigDecimal.ZERO.setScale(2, BigDecimal.ROUND_HALF_UP);
            List<ShopMemberWallet> toDelete = new ArrayList<>();

            if (targetWallet == null) {
                targetWallet = secList.get(0);
                int moved = shopMemberWalletMapper.reassignWalletOwner(targetWallet.getId(), primaryUserId, secondaryUserId, now);
                if (moved != 1) {
                    throw new ApiException(409, "WALLET_REASSIGN_FAILED", "门店钱包归属转移失败: shopId=" + shopId);
                }
                for (int i = 1; i < secList.size(); i++) {
                    toDelete.add(secList.get(i));
                }
            } else {
                toDelete.addAll(secList);
            }

            for (ShopMemberWallet sw : toDelete) {
                addPrin = addPrin.add(MemberAssetCoordinator.normalizeMoney(sw.getPrincipal_balance()));
                addGift = addGift.add(MemberAssetCoordinator.normalizeMoney(sw.getGift_balance()));
                addTotalPrin = addTotalPrin.add(MemberAssetCoordinator.normalizeMoney(sw.getTotal_recharge_principal()));
                addTotalGift = addTotalGift.add(MemberAssetCoordinator.normalizeMoney(sw.getTotal_recharge_gift()));
            }

            int updated = shopMemberWalletMapper.addWalletAssets(
                    targetWallet.getId(), addPrin, addGift, addTotalPrin, addTotalGift, now);
            if (updated != 1) {
                throw new ApiException(409, "WALLET_MERGE_UPDATE_FAILED", "主账号门店钱包累加失败: shopId=" + shopId);
            }
            for (ShopMemberWallet sw : toDelete) {
                int deleted = shopMemberWalletMapper.deleteById(sw.getId());
                if (deleted != 1) {
                    throw new ApiException(409, "WALLET_MERGE_DELETE_FAILED", "副账号门店钱包清理失败: walletId=" + sw.getId());
                }
            }
        }
    }

    @Override
    public int mergeAllDuplicates(String operator) {
        requireDependencies();
        List<DuplicateMemberGroupDTO> duplicates = getDuplicateMembers();
        if (duplicates == null || duplicates.isEmpty()) {
            return 0;
        }

        // A shared historical phone number is not proof that these identities belong
        // to one person. Require separately verified, explicitly selected pairs instead.
        throw new ApiException(409, "PHONE_REVIEW_REQUIRED", "历史重复手机号需逐对人工核验，禁止自动合并资产");
    }

    @Override
    public User bindOrMergeOfficialPhoneNumber(User currentUser, String phoneNumber) {
        requireDependencies();
        if (currentUser == null || currentUser.getId() == null) {
            throw new ApiException(400, "INVALID_USER", "当前登录用户不能为空");
        }
        if (!StringUtils.hasText(phoneNumber)) {
            return currentUser;
        }
        final String normalizedPhone = MemberAssetCoordinator.normalizeMemberPhone(phoneNumber);
        if (!StringUtils.hasText(normalizedPhone)) {
            throw new ApiException(400, "INVALID_PHONE", "手机号格式无效");
        }
        final Integer currentUserId = currentUser.getId();

        return assetCoordinator.executeInTransactionWithRetry(null, attempt -> {
            User snapshot = userMapper.selectById(currentUserId);
            if (snapshot == null) throw new ApiException(404, "USER_NOT_FOUND", "当前用户不存在");
            if (snapshot.getMerged_into_user_id() != null)
                throw new ApiException(409, "CURRENT_USER_ALREADY_MERGED", "当前账号已合并，需人工核验");
            MemberAssetCoordinator.LockedMemberPhones phoneGuard = MemberAssetCoordinator.lockMemberPhoneKeys(
                    userMapper, Arrays.asList(snapshot.getPhone(), normalizedPhone));
            TreeSet<Integer> candidateIds = discoverPhoneBindCandidateIds(currentUserId, normalizedPhone);

            Map<Integer, User> lockedById = assetCoordinator.lockUsersAscending(userMapper, candidateIds);
            User lockedCurrent = lockedById.get(currentUserId);
            if (lockedCurrent == null) {
                throw new ApiException(404, "USER_NOT_FOUND", "当前用户不存在: " + currentUserId);
            }

            phoneGuard.requireCovers(lockedCurrent.getPhone());

            // 校验已加锁快照的归属链及当前手机号占用者是否仍在已加锁集合内，严禁在高 ID 锁后补锁低 ID
            for (User lockedUser : lockedById.values()) {
                Integer nextId = lockedUser.getMerged_into_user_id();
                if (nextId != null && !lockedById.containsKey(nextId)) {
                    throw new MemberAssetCoordinator.OwnershipChainChangedException(
                            "Phone bind candidate chain changed to unlocked user " + nextId);
                }
            }

            List<User> currentPhoneHolders = MemberAssetCoordinator.findMemberPhoneHolders(userMapper, normalizedPhone, false);
            if (currentPhoneHolders != null) {
                for (User holder : currentPhoneHolders) {
                    if (holder != null && holder.getId() != null && !lockedById.containsKey(holder.getId())) {
                        throw new MemberAssetCoordinator.OwnershipChainChangedException(
                                "Phone owner changed before lock acquisition: userId=" + holder.getId());
                    }
                }
            }

            if (lockedCurrent.getMerged_into_user_id() != null) {
                throw new ApiException(409, "CURRENT_USER_ALREADY_MERGED", "当前账号已合并，无法绑定其他手机号");
            }

            MemberAssetCoordinator.validateUserAssetConsistency(lockedCurrent, "当前授权用户");

            User existingOtherOwner = null;
            for (User u : lockedById.values()) {
                if (StringUtils.hasText(u.getPhone())
                        && Objects.equals(MemberAssetCoordinator.normalizeMemberPhone(normalizedPhone), MemberAssetCoordinator.normalizeMemberPhone(u.getPhone()))) {
                    if (!u.getId().equals(lockedCurrent.getId())) {
                        existingOtherOwner = u;
                        break;
                    }
                }
            }

            if (existingOtherOwner == null) {
                String curPhone = StringUtils.hasText(lockedCurrent.getPhone()) ? lockedCurrent.getPhone().trim() : null;
                if (!Objects.equals(MemberAssetCoordinator.normalizeMemberPhone(normalizedPhone), MemberAssetCoordinator.normalizeMemberPhone(curPhone))) {
                    int updated = userMapper.update(
                            null,
                            new UpdateWrapper<User>()
                                    .eq("id", lockedCurrent.getId())
                                    .isNull("merged_into_user_id")
                                    .set("phone", normalizedPhone)
                    );
                    if (updated != 1) {
                        throw new ApiException(409, "PHONE_BIND_FAILED", "手机号绑定更新失败");
                    }
                }
                return userMapper.selectById(lockedCurrent.getId());
            }

            // Official verification proves only the current claimant's phone. It does
            // not establish ownership of another historical holder or authorize its assets.
            throw new ApiException(409, "PHONE_REVIEW_REQUIRED", "手机号关联其他历史账号，需人工核验，未合并或转移任何资产");
        });
    }

    private TreeSet<Integer> discoverPhoneBindCandidateIds(Integer currentUserId, String normalizedPhone) {
        TreeSet<Integer> ids = new TreeSet<>();
        collectChainIds(currentUserId, ids);
        List<User> phoneMatches = MemberAssetCoordinator.findMemberPhoneHolders(userMapper, normalizedPhone, false);
        if (phoneMatches != null) {
            for (User u : phoneMatches) {
                if (u != null && u.getId() != null) {
                    collectChainIds(u.getId(), ids);
                }
            }
        }
        return ids;
    }

    private void collectChainIds(Integer startId, TreeSet<Integer> target) {
        Set<Integer> visited = new LinkedHashSet<>();
        Integer cursor = startId;
        while (cursor != null && cursor > 0 && visited.add(cursor)
                && visited.size() <= MemberAssetCoordinator.MAX_ALIAS_CHAIN_DEPTH) {
            target.add(cursor);
            User snapshot = userMapper.selectById(cursor);
            if (snapshot == null) {
                break;
            }
            cursor = snapshot.getMerged_into_user_id();
        }
    }

}
