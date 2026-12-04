package com.lanf.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.lanf.common.ApiException;
import com.lanf.entity.MemberCrossShopClearing;
import com.lanf.entity.ShopMemberWallet;
import com.lanf.entity.SystemConfig;
import com.lanf.entity.User;
import com.lanf.mapper.MemberCrossShopClearingMapper;
import com.lanf.mapper.ShopMemberWalletMapper;
import com.lanf.mapper.SystemConfigMapper;
import com.lanf.mapper.UserMapper;
import com.lanf.service.IShopMemberWalletService;
import com.lanf.service.IUserService;
import com.lanf.service.support.MemberAssetCoordinator;
import com.lanf.util.SystemConfigTableSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

@Service
public class ShopMemberWalletServiceImpl extends ServiceImpl<ShopMemberWalletMapper, ShopMemberWallet>
        implements IShopMemberWalletService {

    private static final Logger log = LoggerFactory.getLogger(ShopMemberWalletServiceImpl.class);

    @Autowired
    private MemberAssetCoordinator assetCoordinator;

    @Autowired
    private com.lanf.service.WalletRefundAuthority walletRefundAuthority;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private SystemConfigMapper systemConfigMapper;

    @Autowired
    private SystemConfigTableSupport systemConfigTableSupport;

    @Autowired
    private MemberCrossShopClearingMapper crossShopClearingMapper;

    @Autowired(required = false)
    private IUserService userService;

    private void requireWalletDependencies() {
        if (assetCoordinator == null || userMapper == null || baseMapper == null) {
            throw new IllegalStateException("ShopMemberWalletServiceImpl required dependencies are not initialized");
        }
    }

    @Override
    public boolean isCrossShopBalanceEnabled(Integer shopId) {
        int targetShopId = (shopId != null && shopId > 0) ? shopId : 0;
        try {
            SystemConfig cfg = systemConfigMapper.selectByShopAndKey(targetShopId, CONFIG_KEY_CROSS_SHOP_BALANCE);
            if (cfg == null && targetShopId != 0) {
                cfg = systemConfigMapper.selectByShopAndKey(0, CONFIG_KEY_CROSS_SHOP_BALANCE);
            }
            if (cfg == null) {
                // 默认开启跨店互通（连锁共享模式）
                return true;
            }
            String val = cfg.getConfig_value();
            return "1".equals(val) || "true".equalsIgnoreCase(val);
        } catch (Exception e) {
            log.warn("Failed to check cross-shop balance config for shop {}, defaulting to true: {}", shopId, e.getMessage());
            return true;
        }
    }

    @Override
    public void setCrossShopBalanceEnabled(int shopId, boolean enabled) {
        String val = enabled ? "1" : "0";
        String remark = enabled ? "允许跨店使用会员余额" : "禁止跨店使用会员余额（单店专属）";
        if (systemConfigTableSupport.hasShopIdColumn()) {
            SystemConfig existing = systemConfigMapper.selectByShopAndKey(shopId, CONFIG_KEY_CROSS_SHOP_BALANCE);
            if (existing == null) {
                SystemConfig cfg = new SystemConfig();
                cfg.setShop_id(shopId);
                cfg.setConfig_key(CONFIG_KEY_CROSS_SHOP_BALANCE);
                cfg.setConfig_value(val);
                cfg.setRemark(remark);
                systemConfigMapper.insert(cfg);
            } else {
                existing.setConfig_value(val);
                existing.setRemark(remark);
                systemConfigMapper.updateById(existing);
            }
        } else {
            SystemConfig legacy = systemConfigMapper.selectLegacyByKey(CONFIG_KEY_CROSS_SHOP_BALANCE);
            if (legacy == null) {
                systemConfigMapper.insertLegacy(CONFIG_KEY_CROSS_SHOP_BALANCE, val, remark);
            } else {
                systemConfigMapper.updateLegacy(CONFIG_KEY_CROSS_SHOP_BALANCE, val, remark);
            }
        }
    }

    @Override
    public BigDecimal getAvailableBalanceForShop(Integer userId, Integer shopId) {
        BigDecimal zero = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if (userId == null || userId <= 0 || shopId == null || shopId <= 0) {
            return zero;
        }
        User u = userMapper != null ? userMapper.selectById(userId) : (userService != null ? userService.getById(userId) : null);
        if (u == null || u.getMerged_into_user_id() != null) {
            return zero;
        }
        ShopMemberWallet wallet = baseMapper.selectByUserAndShop(userId, shopId);
        if (wallet != null) {
            if (!isWalletRowNonNegative(wallet)) {
                return zero;
            }
            BigDecimal p = MemberAssetCoordinator.normalizeMoney(wallet.getPrincipal_balance());
            BigDecimal g = MemberAssetCoordinator.normalizeMoney(wallet.getGift_balance());
            return p.add(g).setScale(2, RoundingMode.HALF_UP);
        }
        // 如果该用户在 t_shop_member_wallet 无任何记录，可能是历史活跃未合并用户，检查总余额
        List<ShopMemberWallet> anyWallets = baseMapper.selectWalletsWithBalance(userId);
        if ((anyWallets == null || anyWallets.isEmpty()) && shopId == 1) {
            if (MemberAssetCoordinator.isUserAssetSplitConsistent(u)
                    && u.getBalance() != null
                    && u.getBalance().compareTo(BigDecimal.ZERO) > 0) {
                return u.getBalance().setScale(2, RoundingMode.HALF_UP);
            }
        }
        return zero;
    }

    @Override
    public void addBalance(Integer userId, Integer shopId, BigDecimal principal, BigDecimal gift) {
        requireWalletDependencies();
        if (userId == null || userId <= 0) {
            throw new ApiException(400, "INVALID_USER_ID", "门店钱包入账会员ID无效");
        }
        final int targetShopId = (shopId != null && shopId > 0) ? shopId : 1;
        final BigDecimal p = principal != null
                ? principal.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        final BigDecimal g = gift != null
                ? gift.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if (p.compareTo(BigDecimal.ZERO) < 0 || g.compareTo(BigDecimal.ZERO) < 0) {
            throw new ApiException(400, "NEGATIVE_WALLET_CREDIT", "门店钱包入账本金或赠送金不能为负数");
        }
        if (p.compareTo(BigDecimal.ZERO) == 0 && g.compareTo(BigDecimal.ZERO) == 0) {
            return;
        }

        assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User canonical = assetCoordinator.lockCanonicalUserForCredit(userMapper, userId);
            Integer canonicalUserId = canonical.getId();
            ShopMemberWallet wallet = baseMapper.selectByUserAndShopForUpdate(canonicalUserId, targetShopId);
            Date now = new Date();
            if (wallet == null) {
                ShopMemberWallet created = ShopMemberWallet.builder()
                        .user_id(canonicalUserId)
                        .shop_id(targetShopId)
                        .principal_balance(p)
                        .gift_balance(g)
                        .total_recharge_principal(p)
                        .total_recharge_gift(g)
                        .created_at(now)
                        .updated_at(now)
                        .build();
                int inserted = baseMapper.insert(created);
                if (inserted != 1) {
                    throw new ApiException(409, "WALLET_INSERT_FAILED",
                            "创建门店会员钱包失败: userId=" + canonicalUserId + ", shopId=" + targetShopId);
                }
            } else {
                validateWalletRowOrThrow(wallet);
                int updated = baseMapper.addWalletAssets(wallet.getId(), p, g, p, g, now);
                if (updated != 1) {
                    throw new ApiException(409, "WALLET_CREDIT_UPDATE_FAILED",
                            "门店会员钱包原子入账失败: walletId=" + wallet.getId());
                }
            }
            return null;
        });
    }

    @Override
    public boolean deductBalanceSplitIfEnough(Integer userId, Integer shopId, BigDecimal principal, BigDecimal gift) {
        requireWalletDependencies();
        if (userId == null || userId <= 0 || shopId == null || shopId <= 0) {
            return false;
        }
        final BigDecimal reqP = principal != null
                ? principal.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        final BigDecimal reqG = gift != null
                ? gift.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if (reqP.compareTo(BigDecimal.ZERO) < 0 || reqG.compareTo(BigDecimal.ZERO) < 0) {
            return false;
        }
        if (reqP.compareTo(BigDecimal.ZERO) == 0 && reqG.compareTo(BigDecimal.ZERO) == 0) {
            return false;
        }

        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User activeUser = assetCoordinator.lockActiveUserForDebit(userMapper, userId);
            if (activeUser == null) {
                return false;
            }
            ShopMemberWallet wallet = baseMapper.selectByUserAndShopForUpdate(activeUser.getId(), shopId);
            if (wallet == null || !isWalletRowNonNegative(wallet)) {
                return false;
            }
            BigDecimal p = MemberAssetCoordinator.normalizeMoney(wallet.getPrincipal_balance());
            BigDecimal g = MemberAssetCoordinator.normalizeMoney(wallet.getGift_balance());
            if (p.compareTo(reqP) < 0 || g.compareTo(reqG) < 0) {
                return false;
            }
            int updated = baseMapper.subtractWalletSplitIfEnough(wallet.getId(), reqP, reqG, new Date());
            if (updated != 1) {
                throw new ApiException(409, "WALLET_DEDUCT_CONFLICT",
                        "门店会员钱包原子扣减失败: walletId=" + wallet.getId());
            }
            return true;
        });
    }

    @Override
    public boolean deductBalance(Integer userId, Integer shopId, BigDecimal amount) {
        requireWalletDependencies();
        if (userId == null || userId <= 0 || amount == null) {
            return false;
        }
        final BigDecimal amt = amount.setScale(2, RoundingMode.HALF_UP);
        if (amt.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        final int targetShopId = (shopId != null && shopId > 0) ? shopId : 1;

        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User activeUser = assetCoordinator.lockActiveUserForDebit(userMapper, userId);
            if (activeUser == null) {
                return false;
            }
            ShopMemberWallet wallet = baseMapper.selectByUserAndShopForUpdate(activeUser.getId(), targetShopId);
            if (wallet == null || !isWalletRowNonNegative(wallet)) {
                return false;
            }
            BigDecimal p = MemberAssetCoordinator.normalizeMoney(wallet.getPrincipal_balance());
            BigDecimal g = MemberAssetCoordinator.normalizeMoney(wallet.getGift_balance());
            if (p.add(g).compareTo(amt) < 0) {
                return false;
            }
            BigDecimal deductP = p.min(amt);
            BigDecimal deductG = amt.subtract(deductP);
            int updated = baseMapper.subtractWalletSplitIfEnough(wallet.getId(), deductP, deductG, new Date());
            if (updated != 1) {
                throw new ApiException(409, "WALLET_DEDUCT_CONFLICT",
                        "门店会员钱包原子扣减失败: walletId=" + wallet.getId());
            }
            return true;
        });
    }

    @Override
    public boolean deductLocalBalanceSplit(Integer userId, Integer shopId, BigDecimal principal, BigDecimal gift) {
        return deductBalanceSplitIfEnough(userId, shopId, principal, gift);
    }

    @Override
    public boolean deductAndClearBalance(Integer userId, Integer consumeShopId, BigDecimal principal, BigDecimal gift, String orderNo) {
        requireWalletDependencies();
        if (userId == null || userId <= 0 || consumeShopId == null || consumeShopId <= 0) {
            return false;
        }
        final BigDecimal reqP = principal != null
                ? principal.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        final BigDecimal reqG = gift != null
                ? gift.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if (reqP.compareTo(BigDecimal.ZERO) < 0 || reqG.compareTo(BigDecimal.ZERO) < 0) {
            return false;
        }
        if (reqP.compareTo(BigDecimal.ZERO) == 0 && reqG.compareTo(BigDecimal.ZERO) == 0) {
            return assetCoordinator.executeInTransactionWithRetry(attempt ->
                    assetCoordinator.lockActiveUserForDebit(userMapper, userId) != null);
        }

        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User activeUser = assetCoordinator.lockActiveUserForDebit(userMapper, userId);
            if (activeUser == null) {
                return false;
            }

            boolean crossShopEnabled = isCrossShopBalanceEnabled(consumeShopId);
            List<ShopMemberWallet> lockedWallets;
            if (crossShopEnabled) {
                lockedWallets = baseMapper.selectWalletsByUserForUpdate(activeUser.getId());
            } else {
                ShopMemberWallet localOnly = baseMapper.selectByUserAndShopForUpdate(activeUser.getId(), consumeShopId);
                lockedWallets = localOnly != null ? Collections.singletonList(localOnly) : Collections.emptyList();
            }
            if (lockedWallets == null || lockedWallets.isEmpty()) {
                return false;
            }

            List<ShopMemberWallet> orderedCandidates = new ArrayList<>();
            for (ShopMemberWallet w : lockedWallets) {
                if (!isWalletRowNonNegative(w)) {
                    return false;
                }
                if (consumeShopId.equals(w.getShop_id())) {
                    orderedCandidates.add(w);
                }
            }
            if (crossShopEnabled) {
                for (ShopMemberWallet w : lockedWallets) {
                    if (!consumeShopId.equals(w.getShop_id())) {
                        orderedCandidates.add(w);
                    }
                }
            }

            BigDecimal totalAvailP = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            BigDecimal totalAvailG = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            for (ShopMemberWallet w : orderedCandidates) {
                totalAvailP = totalAvailP.add(MemberAssetCoordinator.normalizeMoney(w.getPrincipal_balance()));
                totalAvailG = totalAvailG.add(MemberAssetCoordinator.normalizeMoney(w.getGift_balance()));
            }
            if (totalAvailP.compareTo(reqP) < 0 || totalAvailG.compareTo(reqG) < 0) {
                return false;
            }

            List<com.lanf.service.WalletRefundAuthority.Allocation> allocations = new ArrayList<>();
            BigDecimal remP = reqP;
            BigDecimal remG = reqG;
            Date now = new Date();

            for (ShopMemberWallet w : orderedCandidates) {
                if (remP.compareTo(BigDecimal.ZERO) <= 0 && remG.compareTo(BigDecimal.ZERO) <= 0) {
                    break;
                }
                BigDecimal wP = MemberAssetCoordinator.normalizeMoney(w.getPrincipal_balance());
                BigDecimal wG = MemberAssetCoordinator.normalizeMoney(w.getGift_balance());
                BigDecimal useP = wP.min(remP);
                BigDecimal useG = wG.min(remG);

                if (useP.compareTo(BigDecimal.ZERO) <= 0 && useG.compareTo(BigDecimal.ZERO) <= 0) {
                    continue;
                }

                int updated = baseMapper.subtractWalletSplitIfEnough(w.getId(), useP, useG, now);
                if (updated != 1) {
                    throw new ApiException(409, "WALLET_DEDUCT_CLEAR_FAILED",
                            "门店钱包扣减失败，事务回滚: walletId=" + w.getId());
                }

                remP = remP.subtract(useP);
                remG = remG.subtract(useG);

                Long originalClearingId = null;
                if (!consumeShopId.equals(w.getShop_id())) {
                    if (crossShopClearingMapper == null) {
                        throw new IllegalStateException("MemberCrossShopClearingMapper is required for cross-shop wallet deduction");
                    }
                    BigDecimal crossTotal = useP.add(useG);
                    MemberCrossShopClearing clearing = MemberCrossShopClearing.builder()
                            .order_no(orderNo)
                            .user_id(activeUser.getId())
                            .source_shop_id(w.getShop_id())
                            .consume_shop_id(consumeShopId)
                            .principal_amount(useP)
                            .gift_amount(useG)
                            .total_amount(crossTotal)
                            .clearing_status(MemberCrossShopClearing.STATUS_PENDING)
                            .created_at(now)
                            .build();
                    int inserted = crossShopClearingMapper.insert(clearing);
                    if (inserted != 1) {
                        throw new ApiException(500, "CROSS_SHOP_CLEARING_INSERT_FAILED",
                                "写入跨店储值清算明细失败: orderNo=" + orderNo);
                    }
                    originalClearingId = clearing.getId();
                    log.info("Cross-shop balance clearing recorded: order={}, user={}, sourceShop={}, consumeShop={}, amt={}",
                            orderNo, activeUser.getId(), w.getShop_id(), consumeShopId, crossTotal);
                }
                allocations.add(new com.lanf.service.WalletRefundAuthority.Allocation(w.getShop_id(), useP, useG, originalClearingId));
            }

            if (remP.compareTo(BigDecimal.ZERO) != 0 || remG.compareTo(BigDecimal.ZERO) != 0) {
                throw new ApiException(409, "WALLET_DEDUCT_REMAINDER_NONZERO",
                        "门店钱包扣减未全额完成，触发整体回滚: remP=" + remP + ", remG=" + remG);
            }
            if (walletRefundAuthority == null) throw new IllegalStateException("Wallet refund provenance authority is required");
            walletRefundAuthority.captureDebit(activeUser, consumeShopId, orderNo, reqP, reqG, allocations);
            return true;
        });
    }

    @Override
    public ShopMemberWallet lockLocalWalletForUpdate(Integer userId, Integer shopId) {
        if (userId == null || userId <= 0 || shopId == null || shopId <= 0 || baseMapper == null) {
            return null;
        }
        return baseMapper.selectByUserAndShopForUpdate(userId, shopId);
    }

    @Override
    public boolean deductBalanceForAdmin(Integer userId, Integer shopId, BigDecimal principal, BigDecimal gift, String refNo) {
        requireWalletDependencies();
        if (userId == null || userId <= 0 || shopId == null || shopId <= 0) {
            return false;
        }
        if (!isCrossShopBalanceEnabled(shopId)) {
            return deductBalanceSplitIfEnough(userId, shopId, principal, gift);
        }
        final BigDecimal reqP = principal != null
                ? principal.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        final BigDecimal reqG = gift != null
                ? gift.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if (reqP.compareTo(BigDecimal.ZERO) < 0 || reqG.compareTo(BigDecimal.ZERO) < 0) {
            return false;
        }
        if (reqP.compareTo(BigDecimal.ZERO) == 0 && reqG.compareTo(BigDecimal.ZERO) == 0) {
            return false;
        }
        final String clearingRefNo = (refNo != null && !refNo.trim().isEmpty())
                ? (refNo.trim().length() > 64 ? refNo.trim().substring(0, 64) : refNo.trim())
                : ("ADMDED_" + System.currentTimeMillis() + "_" + userId);

        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User activeUser = assetCoordinator.lockActiveUserForDebit(userMapper, userId);
            if (activeUser == null) {
                return false;
            }
            Date now = new Date();
            // Single deterministic ascending lock order (shop_id ASC, id ASC FOR UPDATE) to prevent AB-BA deadlocks
            List<ShopMemberWallet> lockedWallets = baseMapper.selectWalletsByUserForUpdate(activeUser.getId());
            if (lockedWallets == null || lockedWallets.isEmpty()) {
                return false;
            }

            List<ShopMemberWallet> orderedCandidates = new ArrayList<>();
            for (ShopMemberWallet w : lockedWallets) {
                if (!isWalletRowNonNegative(w)) {
                    return false;
                }
                if (shopId.equals(w.getShop_id())) {
                    orderedCandidates.add(w);
                }
            }
            for (ShopMemberWallet w : lockedWallets) {
                if (!shopId.equals(w.getShop_id())) {
                    orderedCandidates.add(w);
                }
            }

            BigDecimal totalAvailP = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            BigDecimal totalAvailG = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            for (ShopMemberWallet w : orderedCandidates) {
                totalAvailP = totalAvailP.add(MemberAssetCoordinator.normalizeMoney(w.getPrincipal_balance()));
                totalAvailG = totalAvailG.add(MemberAssetCoordinator.normalizeMoney(w.getGift_balance()));
            }
            if (totalAvailP.compareTo(reqP) < 0 || totalAvailG.compareTo(reqG) < 0) {
                return false;
            }

            BigDecimal remP = reqP;
            BigDecimal remG = reqG;
            for (ShopMemberWallet w : orderedCandidates) {
                if (remP.compareTo(BigDecimal.ZERO) <= 0 && remG.compareTo(BigDecimal.ZERO) <= 0) {
                    break;
                }
                BigDecimal wP = MemberAssetCoordinator.normalizeMoney(w.getPrincipal_balance());
                BigDecimal wG = MemberAssetCoordinator.normalizeMoney(w.getGift_balance());
                BigDecimal useP = wP.min(remP);
                BigDecimal useG = wG.min(remG);
                if (useP.compareTo(BigDecimal.ZERO) <= 0 && useG.compareTo(BigDecimal.ZERO) <= 0) {
                    continue;
                }
                int updated = baseMapper.subtractWalletSplitIfEnough(w.getId(), useP, useG, now);
                if (updated != 1) {
                    throw new ApiException(409, "WALLET_DEDUCT_CLEAR_FAILED",
                            "后台人工扣减门店钱包失败，事务回滚: walletId=" + w.getId());
                }
                remP = remP.subtract(useP);
                remG = remG.subtract(useG);

                if (!shopId.equals(w.getShop_id())) {
                    if (crossShopClearingMapper == null) {
                        throw new IllegalStateException("MemberCrossShopClearingMapper is required for cross-shop admin deduction");
                    }
                    BigDecimal crossTotal = useP.add(useG);
                    MemberCrossShopClearing clearing = MemberCrossShopClearing.builder()
                            .order_no(clearingRefNo)
                            .user_id(activeUser.getId())
                            .source_shop_id(w.getShop_id())
                            .consume_shop_id(shopId)
                            .principal_amount(useP)
                            .gift_amount(useG)
                            .total_amount(crossTotal)
                            .clearing_status(MemberCrossShopClearing.STATUS_PENDING)
                            .created_at(now)
                            .build();
                    int inserted = crossShopClearingMapper.insert(clearing);
                    if (inserted != 1) {
                        throw new ApiException(500, "CROSS_SHOP_CLEARING_INSERT_FAILED",
                                "写入跨店储值清算明细失败: refNo=" + clearingRefNo);
                    }
                    log.info("Cross-shop admin deduction clearing recorded: refNo={}, user={}, sourceShop={}, consumeShop={}, amt={}",
                            clearingRefNo, activeUser.getId(), w.getShop_id(), shopId, crossTotal);
                }
            }

            if (remP.compareTo(BigDecimal.ZERO) != 0 || remG.compareTo(BigDecimal.ZERO) != 0) {
                throw new ApiException(409, "WALLET_DEDUCT_REMAINDER_NONZERO",
                        "后台人工扣减未全额完成，触发整体回滚: remP=" + remP + ", remG=" + remG);
            }
            return true;
        });
    }

    private static boolean isWalletRowNonNegative(ShopMemberWallet w) {
        if (w == null || w.getId() == null || w.getUser_id() == null || w.getShop_id() == null) {
            return false;
        }
        BigDecimal p = MemberAssetCoordinator.normalizeMoney(w.getPrincipal_balance());
        BigDecimal g = MemberAssetCoordinator.normalizeMoney(w.getGift_balance());
        BigDecimal tp = MemberAssetCoordinator.normalizeMoney(w.getTotal_recharge_principal());
        BigDecimal tg = MemberAssetCoordinator.normalizeMoney(w.getTotal_recharge_gift());
        return p.compareTo(BigDecimal.ZERO) >= 0
                && g.compareTo(BigDecimal.ZERO) >= 0
                && tp.compareTo(BigDecimal.ZERO) >= 0
                && tg.compareTo(BigDecimal.ZERO) >= 0;
    }

    private static void validateWalletRowOrThrow(ShopMemberWallet w) {
        if (!isWalletRowNonNegative(w)) {
            throw new ApiException(409, "WALLET_NEGATIVE_STATE", "门店会员钱包存在负数余额或累计值异常");
        }
    }

    @Override
    public Map<String, Object> getCrossShopClearingReport(Integer shopId, String startDate, String endDate) {
        List<Map<String, Object>> summaries = crossShopClearingMapper.summarizeCrossShopClearing(shopId, startDate, endDate);

        BigDecimal crossInflowAmount = BigDecimal.ZERO;  // 应收：他店充值，本店消费
        BigDecimal crossOutflowAmount = BigDecimal.ZERO; // 应付：本店充值，他店消费
        int inflowOrders = 0;
        int outflowOrders = 0;

        List<Map<String, Object>> partnerBreakdown = new ArrayList<>();

        if (summaries != null) {
            for (Map<String, Object> row : summaries) {
                Integer src = row.get("source_shop_id") instanceof Number ? ((Number) row.get("source_shop_id")).intValue() : null;
                Integer csm = row.get("consume_shop_id") instanceof Number ? ((Number) row.get("consume_shop_id")).intValue() : null;
                BigDecimal tot = row.get("total_amount") instanceof Number ? BigDecimal.valueOf(((Number) row.get("total_amount")).doubleValue()).setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
                int count = row.get("order_count") instanceof Number ? ((Number) row.get("order_count")).intValue() : 0;

                if (shopId != null && shopId > 0) {
                    if (csm != null && csm.equals(shopId) && !Objects.equals(src, shopId)) {
                        crossInflowAmount = crossInflowAmount.add(tot);
                        inflowOrders += count;
                    } else if (src != null && src.equals(shopId) && !Objects.equals(csm, shopId)) {
                        crossOutflowAmount = crossOutflowAmount.add(tot);
                        outflowOrders += count;
                    }
                } else {
                    crossInflowAmount = crossInflowAmount.add(tot);
                    inflowOrders += count;
                }

                Map<String, Object> item = new HashMap<>(row);
                if (shopId != null && shopId > 0) {
                    if (csm != null && csm.equals(shopId)) {
                        item.put("type", "INFLOW_RECEIVABLE"); // 应收
                    } else if (src != null && src.equals(shopId)) {
                        item.put("type", "OUTFLOW_PAYABLE"); // 应付
                    }
                }
                partnerBreakdown.add(item);
            }
        }

        BigDecimal netSettlement = crossInflowAmount.subtract(crossOutflowAmount);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("shopId", shopId);
        summary.put("startDate", startDate);
        summary.put("endDate", endDate);
        summary.put("crossInflowAmount", crossInflowAmount);
        summary.put("crossOutflowAmount", crossOutflowAmount);
        summary.put("netSettlementAmount", netSettlement);
        summary.put("inflowOrderCount", inflowOrders);
        summary.put("outflowOrderCount", outflowOrders);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("summary", summary);
        result.put("breakdown", partnerBreakdown);
        return result;
    }
}
