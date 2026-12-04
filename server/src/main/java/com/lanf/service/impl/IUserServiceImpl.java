package com.lanf.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.lanf.common.ApiException;
import com.lanf.dto.UserCouponDTO;
import com.lanf.entity.User;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.mapper.UserMapper;
import com.lanf.service.IMemberMergeService;
import com.lanf.service.IUserService;
import com.lanf.service.support.MemberAssetCoordinator;
import com.lanf.util.UserWalletSplitUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collections;
import java.util.Arrays;
import java.util.Objects;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 用户服务实现类
 */
@Service
public class IUserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {
    private static final Logger log = LoggerFactory.getLogger(IUserServiceImpl.class);

    @Autowired
    private UserMapper UserMapper;

    @Autowired
    private UserCouponMapper UserCouponMapper;

    @Autowired
    private MemberAssetCoordinator assetCoordinator;

    @Autowired(required = false)
    private IMemberMergeService memberMergeService;

    private void requireAssetCoordinator() {
        if (assetCoordinator == null) {
            throw new IllegalStateException("MemberAssetCoordinator is required in IUserServiceImpl");
        }
    }

    @Override
    public String buildDefaultNickname(Integer id) {
        return DEFAULT_NICKNAME_PREFIX + (id != null ? id : "");
    }

    @Override
    public boolean save(User entity) {
        if (entity == null) {
            return false;
        }
        requireAssetCoordinator();
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            if (MemberAssetCoordinator.normalizeMemberPhone(entity.getPhone()) != null) {
                MemberAssetCoordinator.lockMemberPhoneKeys(baseMapper, Collections.singletonList(entity.getPhone()));
                rejectOtherPhoneHolders(entity.getPhone(), null);
            }
            ensureUserDefaults(entity);
            boolean success = super.save(entity);
            if (success && entity.getId() != null) {
                // 只有注册的时候首次填入默认昵称：老肥吃货 + id（仅更新 name 列，避免整行写回）
                if (!StringUtils.hasText(entity.getName())) {
                    String defaultNickname = buildDefaultNickname(entity.getId());
                    entity.setName(defaultNickname);
                    baseMapper.update(
                            null,
                            new UpdateWrapper<User>()
                                    .eq("id", entity.getId())
                                    .isNull("merged_into_user_id")
                                    .set("name", defaultNickname)
                    );
                }
            }
            return success;
        });
    }

    @Override
    public User selectByInvite_code(String invite_code) {
        return UserMapper.selectByInvite_code(invite_code);
    }

    @Override
    public UserCouponDTO selectByCouponById(Long couponId, String openid) {
        return UserCouponMapper.selectValidCouponById(couponId, openid);
    }

    @Override
    public void persistOfficialWechatLogin(String openid, String sessionKey) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Login requires an independent commit");
        }
        requireAssetCoordinator();
        assetCoordinator.executeInTransactionWithRetry(attempt -> {
            if (!"COMPLETE".equals(baseMapper.identityBootstrapStatus())) {
                throw new IllegalStateException("Customer identity bootstrap incomplete");
            }
            List<User> candidates = baseMapper.selectList(new QueryWrapper<User>()
                    .eq("openid", openid).orderByAsc("id").last("LIMIT 2 FOR UPDATE"));
            Integer origin = baseMapper.lockLoginOrigin(openid);
            if (origin == null && candidates.isEmpty()) {
                User created = new User();
                created.setOpenid(openid);
                created.setSession_key(sessionKey);
                created.setUser_type(0);
                created.setTime(new Date());
                if (!save(created) || created.getId() == null ||
                        baseMapper.insertLoginOrigin(openid, created.getId()) != 1) {
                    throw new IllegalStateException("Could not persist WeChat login");
                }
                return null;
            }
            if (candidates.size() != 1 || origin == null || origin <= 0) {
                throw new com.lanf.service.WechatMiniProgramAuthService.RestrictedLogin(openid, false);
            }
            User user = candidates.get(0);
            if (!origin.equals(user.getId()) || !openid.equals(user.getOpenid())) {
                throw new com.lanf.service.WechatMiniProgramAuthService.RestrictedLogin(openid, false);
            }
            if (user.getMerged_into_user_id() != null) {
                throw new com.lanf.service.WechatMiniProgramAuthService.RestrictedLogin(openid, true);
            }
            if (!updateMiniProgramLoginMetadata(origin, sessionKey)) {
                throw new IllegalStateException("Login metadata update failed");
            }
            return null;
        });
    }

    @Override
    public User getUserByOpenid(String openid) {
        if (openid == null || openid.trim().isEmpty()) {
            return null;
        }
        return baseMapper.selectByOpenid(openid.trim());
    }

    @Override
    public User getUserByPhone(String phone) {
        String normalized = normalizePhoneForLookup(phone);
        if (normalized == null) return null;
        requireAssetCoordinator();
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            List<User> initial = MemberAssetCoordinator.findMemberPhoneHolders(baseMapper, phone, true);
            if (initial.isEmpty()) return null;
            if (initial.size() > 1) throw phoneReviewRequired();
            MemberAssetCoordinator.LockedMemberPhones guard = MemberAssetCoordinator.lockMemberPhoneKeys(
                    baseMapper, Collections.singletonList(phone));
            List<User> holders = MemberAssetCoordinator.findMemberPhoneHolders(baseMapper, phone, true);
            if (holders.size() > 1) throw phoneReviewRequired();
            if (holders.isEmpty()) return null;
            User locked = assetCoordinator.lockUsersAscending(baseMapper,
                    new java.util.TreeSet<>(Collections.singleton(holders.get(0).getId()))).get(holders.get(0).getId());
            if (locked == null) throw new MemberAssetCoordinator.OwnershipChainChangedException("Phone lookup holder disappeared");
            guard.requireCovers(locked.getPhone());
            if (locked.getMerged_into_user_id() != null || !Objects.equals(normalized, normalizePhoneForLookup(locked.getPhone())))
                throw new MemberAssetCoordinator.OwnershipChainChangedException("Phone lookup holder changed");
            return locked;
        });
    }

    private ApiException phoneReviewRequired() {
        return new ApiException(409, "PHONE_REVIEW_REQUIRED", "手机号关联其他历史账号，需人工核验，未合并或转移任何资产");
    }

    private void rejectOtherPhoneHolders(String phone, Integer ownId) {
        for (User holder : MemberAssetCoordinator.findMemberPhoneHolders(baseMapper, phone, false))
            if (!Objects.equals(holder.getId(), ownId)) throw phoneReviewRequired();
    }

    @Override
    public User bindPhoneToOpenid(String openid, String phone, String sessionKey) {
        if (!StringUtils.hasText(openid)) throw new IllegalArgumentException("openid不能为空");
        if (!StringUtils.hasText(phone)) throw new IllegalArgumentException("手机号不能为空");
        requireAssetCoordinator();
        if (memberMergeService == null) {
            throw new IllegalStateException("IMemberMergeService is required for bindPhoneToOpenid");
        }
        final String oid = openid.trim();
        final String normalizedPhone = normalizePhoneForLookup(phone);
        if (!StringUtils.hasText(normalizedPhone)) {
            throw new IllegalArgumentException("手机号格式无效");
        }
        final String trimmedSessionKey = StringUtils.hasText(sessionKey) ? sessionKey.trim() : null;

        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            // Look up the original identity, including a merged tombstone. An asset
            // alias must never create a duplicate OpenID row or become another login.
            User current = getUserByOpenid(oid);
            if (current != null && current.getMerged_into_user_id() != null) {
                throw new ApiException(409, "CURRENT_USER_ALREADY_MERGED", "当前账号已合并，需人工核验手机号绑定");
            }
            if (current == null) {
                User created = new User();
                created.setOpenid(oid);
                created.setPhone(normalizedPhone);
                if (trimmedSessionKey != null) {
                    created.setSession_key(trimmedSessionKey);
                }
                ensureUserDefaults(created);
                if (!save(created) || created.getId() == null) {
                    throw new ApiException(500, "USER_CREATE_FAILED", "创建微信绑定账号失败");
                }
                return baseMapper.selectById(created.getId());
            }

            User boundUser = memberMergeService.bindOrMergeOfficialPhoneNumber(current, normalizedPhone);
            if (boundUser != null && boundUser.getId() != null && trimmedSessionKey != null) {
                baseMapper.update(
                        null,
                        new UpdateWrapper<User>()
                                .eq("id", boundUser.getId())
                                .isNull("merged_into_user_id")
                                .set("session_key", trimmedSessionKey)
                );
                boundUser = baseMapper.selectById(boundUser.getId());
            }
            return boundUser;
        });
    }

    private void ensureUserDefaults(User user) {
        if (user.getTime() == null) user.setTime(new Date());
        if (user.getUser_type() == null) user.setUser_type(0);
    }

    private static String normalizePhoneForLookup(String phone) {
        return MemberAssetCoordinator.normalizeMemberPhone(phone);
    }

    @Override
    public boolean addPoints(Integer userId, Integer points) {
        if (userId == null || userId <= 0 || points == null || points <= 0) {
            return false;
        }
        requireAssetCoordinator();
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User canonical;
            try {
                canonical = assetCoordinator.lockCanonicalUserForCredit(baseMapper, userId);
            } catch (ApiException ex) {
                if ("USER_NOT_FOUND".equals(ex.getErrorCode())) {
                    return false;
                }
                throw ex;
            }
            int currentPts = canonical.getPoints() != null ? canonical.getPoints() : 0;
            if ((long) currentPts + (long) points > Integer.MAX_VALUE) {
                throw new ApiException(409, "POINTS_OVERFLOW", "会员积分累加超出上限");
            }
            int updated = baseMapper.addPoints(canonical.getId(), points);
            if (updated != 1) {
                throw new ApiException(409, "USER_POINTS_CREDIT_FAILED", "会员积分原子入账失败: userId=" + canonical.getId());
            }
            return true;
        });
    }

    @Override
    public boolean updateSessionKey(String openid, String sessionKey) {
        if (!StringUtils.hasText(openid)) {
            return false;
        }
        String oid = openid.trim();
        User user = getUserByOpenid(oid);
        if (user == null || user.getId() == null || user.getMerged_into_user_id() != null) {
            return false;
        }
        return baseMapper.update(
                null,
                new UpdateWrapper<User>()
                        .eq("id", user.getId())
                        .eq("openid", oid)
                        .isNull("merged_into_user_id")
                        .set("session_key", sessionKey)
        ) == 1;
    }

    @Override
    public boolean updateProfileMetadata(Integer userId, String name, String avatar, String birthday, String phone) {
        if (userId == null || userId <= 0) {
            return false;
        }
        requireAssetCoordinator();
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            MemberAssetCoordinator.LockedMemberPhones phoneGuard = null;
            if (StringUtils.hasText(phone)) {
                User snapshot = baseMapper.selectById(userId);
                if (snapshot == null || snapshot.getMerged_into_user_id() != null) return false;
                phoneGuard = MemberAssetCoordinator.lockMemberPhoneKeys(baseMapper,
                        Arrays.asList(snapshot.getPhone(), phone));
                rejectOtherPhoneHolders(phone, userId);
            }
            User activeUser = assetCoordinator.lockActiveUserForDebit(baseMapper, userId);
            if (activeUser == null) {
                return false;
            }
            if (phoneGuard != null) phoneGuard.requireCovers(activeUser.getPhone());
            UpdateWrapper<User> uw = new UpdateWrapper<User>()
                    .eq("id", activeUser.getId())
                    .isNull("merged_into_user_id");
            boolean hasField = false;
            if (StringUtils.hasText(name)) {
                uw.set("name", name.trim());
                hasField = true;
            }
            if (StringUtils.hasText(avatar)) {
                uw.set("avatar", avatar.trim());
                hasField = true;
            }
            if (StringUtils.hasText(birthday)) {
                if (!StringUtils.hasText(activeUser.getBirthday())) {
                    uw.set("birthday", birthday.trim());
                    hasField = true;
                }
            }
            if (StringUtils.hasText(phone) && !Objects.equals(normalizePhoneForLookup(phone), normalizePhoneForLookup(activeUser.getPhone()))) {
                uw.eq("member_access_protected", 0);
                uw.set("phone", phone.trim());
                hasField = true;
            }
            if (!hasField) {
                return true;
            }
            return baseMapper.update(null, uw) == 1;
        });
    }

    @Override
    public boolean updateAvatarAndNickname(Integer userId, String avatar, String nickname) {
        if (userId == null || userId <= 0) {
            return false;
        }
        boolean hasAvatar = StringUtils.hasText(avatar);
        boolean hasNickname = StringUtils.hasText(nickname);
        if (!hasAvatar && !hasNickname) {
            return false;
        }
        return updateProfileMetadata(
                userId,
                hasNickname ? nickname.trim() : null,
                hasAvatar ? avatar.trim() : null,
                null,
                null
        );
    }

    @Override
    public boolean updateMiniProgramLoginMetadata(Integer userId, String sessionKey) {
        if (userId == null || userId <= 0) {
            return false;
        }
        requireAssetCoordinator();
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User activeUser = assetCoordinator.lockActiveUserForDebit(baseMapper, userId);
            if (activeUser == null) {
                return false;
            }
            UpdateWrapper<User> uw = new UpdateWrapper<User>()
                    .eq("id", activeUser.getId())
                    .isNull("merged_into_user_id");
            if (sessionKey != null) {
                uw.set("session_key", sessionKey.trim());
            }
            Date regTime = activeUser.getTime();
            if (regTime == null) {
                regTime = new Date();
                uw.set("time", regTime);
            }
            long sevenDaysMillis = 7L * 24 * 60 * 60 * 1000;
            int userType = (System.currentTimeMillis() - regTime.getTime()) > sevenDaysMillis ? 1 : 0;
            uw.set("user_type", userType);
            return baseMapper.update(null, uw) == 1;
        });
    }

    @Override
    public boolean bindInviteCodeIfBlank(Integer userId, String inviteCode) {
        if (userId == null || userId <= 0 || !StringUtils.hasText(inviteCode)) {
            return false;
        }
        return baseMapper.update(
                null,
                new UpdateWrapper<User>()
                        .eq("id", userId)
                        .isNull("merged_into_user_id")
                        .and(w -> w.isNull("invite_code").or().eq("TRIM(invite_code)", ""))
                        .set("invite_code", inviteCode.trim())
        ) == 1;
    }

    @Override
    public List<User> getUsersWithPointsGreaterThanEqual(Integer minPoints) {
        QueryWrapper<User> queryWrapper = new QueryWrapper<>();
        queryWrapper.ge("points", minPoints);
        queryWrapper.orderByDesc("points");
        return baseMapper.selectList(queryWrapper);
    }
    /**
     * 查询所有用户（未分页）
     * @return 所有用户的列表
     */
    @Override
    public List<User> getAllUsers() {
        return baseMapper.selectList(new QueryWrapper<User>().isNotNull("phone").ne("TRIM(phone)", ""));
    }

    @Override
    public List<User> getSevenDaysUser() {
        return getSevenDaysUser(null);
    }

    @Override
    public List<User> getSevenDaysUser(Integer shopId) {
        if (shopId == null || shopId <= 0) {
            return baseMapper.selectSevenDaysUser();
        }
        QueryWrapper<User> w = new QueryWrapper<User>()
                .isNotNull("phone").ne("TRIM(phone)", "")
                .apply("time >= DATE_SUB(NOW(), INTERVAL 7 DAY) AND time <= NOW()");
        applyShopMemberFilter(w, shopId);
        w.orderByDesc("time");
        return baseMapper.selectList(w);
    }

    @Override
    public List<User> getLastMonthUser() {
        return getLastMonthUser(null);
    }

    @Override
    public List<User> getLastMonthUser(Integer shopId) {
        if (shopId == null || shopId <= 0) {
            return baseMapper.selectLastMonthUser();
        }
        QueryWrapper<User> w = new QueryWrapper<User>()
                .isNotNull("phone").ne("TRIM(phone)", "")
                .apply("DATE_FORMAT(time, '%Y-%m') = DATE_FORMAT(DATE_SUB(NOW(), INTERVAL 1 MONTH), '%Y-%m')");
        applyShopMemberFilter(w, shopId);
        w.orderByDesc("time");
        return baseMapper.selectList(w);
    }

    @Override
    public List<User> getThisMonthUser() {
        return getThisMonthUser(null);
    }

    @Override
    public List<User> getThisMonthUser(Integer shopId) {
        if (shopId == null || shopId <= 0) {
            return baseMapper.selectThisMonthUser();
        }
        QueryWrapper<User> w = new QueryWrapper<User>()
                .isNotNull("phone").ne("TRIM(phone)", "")
                .apply("DATE_FORMAT(time, '%Y-%m') = DATE_FORMAT(NOW(), '%Y-%m')");
        applyShopMemberFilter(w, shopId);
        w.orderByDesc("time");
        return baseMapper.selectList(w);
    }

    @Override
    public List<User> getScopeUser(Date startTime, Date endTime) {
        return getScopeUser(startTime, endTime, null);
    }

    @Override
    public List<User> getScopeUser(Date startTime, Date endTime, Integer shopId) {
        if (startTime == null || endTime == null) {
            return Collections.emptyList();
        }
        if (shopId == null || shopId <= 0) {
            return baseMapper.selectScopeUser(startTime, endTime);
        }
        QueryWrapper<User> w = new QueryWrapper<User>()
                .isNotNull("phone").ne("TRIM(phone)", "")
                .between("time", startTime, endTime);
        applyShopMemberFilter(w, shopId);
        w.orderByDesc("time");
        return baseMapper.selectList(w);
    }

    @Override
    public IPage<User> pageUserList(int pageNum, int pageSize, String query) {
        return pageUserList(pageNum, pageSize, query, null);
    }

    @Override
    public IPage<User> pageUserList(int pageNum, int pageSize, String query, Integer shopId) {
        Page<User> page = new Page<>(pageNum, pageSize);
        QueryWrapper<User> wrapper = new QueryWrapper<>();
        wrapper.isNotNull("phone").ne("TRIM(phone)", "");
        if (query != null && !query.trim().isEmpty()) {
            String q = query.trim();
            wrapper.and(w -> w.like("name", q).or().like("phone", q).or().like("openid", q));
        }
        applyShopMemberFilter(wrapper, shopId);
        wrapper.orderByDesc("id");
        return baseMapper.selectPage(page, wrapper);
    }

    private void applyShopMemberFilter(QueryWrapper<User> wrapper, Integer shopId) {
        // 总店（shopId = 1）天然包含全平台会员（全量拥有总店钱包），直接短路放行；仅分店（shopId > 1）才需限定门店边界
        if (shopId != null && shopId > 1) {
            String shopOrderCond = "shop_id = " + shopId;
            String shopRechargeCond = "shop_id = " + shopId;
            String subQuery = "SELECT openid FROM ("
                    + "SELECT openid FROM t_order WHERE " + shopOrderCond + " AND openid IS NOT NULL AND TRIM(openid) <> '' "
                    + "UNION "
                    + "SELECT pay_openid AS openid FROM t_order WHERE " + shopOrderCond + " AND pay_openid IS NOT NULL AND TRIM(pay_openid) <> '' "
                    + "UNION "
                    + "SELECT openid FROM t_member_recharge WHERE " + shopRechargeCond + " AND openid IS NOT NULL AND TRIM(openid) <> '' "
                    + "UNION "
                    + "SELECT u_mr.openid FROM t_member_recharge mr JOIN t_user u_mr ON mr.user_id = u_mr.id WHERE " + shopRechargeCond.replace("shop_id", "mr.shop_id") + " AND u_mr.openid IS NOT NULL AND TRIM(u_mr.openid) <> '' "
                    + "UNION "
                    + "SELECT u_mw.openid FROM t_shop_member_wallet mw JOIN t_user u_mw ON mw.user_id = u_mw.id WHERE mw.shop_id = " + shopId + " AND u_mw.openid IS NOT NULL AND TRIM(u_mw.openid) <> ''"
                    + ") _shop_members";
            wrapper.inSql("openid", subQuery);
        }
    }

    @Override
    public Map<String, Object> pageUserListWithStats(Map<String, Object> params) {
        Map<String, Object> result = new HashMap<>();
        boolean includeStats = Boolean.TRUE.equals(params.get("includeStats"));
        boolean requiresGlobalStatsJoin = params.get("minAmount") != null
                || params.get("maxAmount") != null
                || params.get("amountSort") != null
                || Boolean.TRUE.equals(params.get("storeOnly"));

        List<Map<String, Object>> records;
        Long total;
        if (includeStats && requiresGlobalStatsJoin) {
            records = baseMapper.pageUserListWithStats(params);
            total = baseMapper.countUserListWithStats(params);
        } else {
            // 先按 t_user 主键/条件极速分页（仅取当页 12~20 条），杜绝全表三表聚合慢查询
            records = baseMapper.pageUserListLight(params);
            total = baseMapper.countUserListLight(params);
            if (includeStats && records != null && !records.isEmpty()) {
                enrichPageUserStats(records, params);
            }
        }
        result.put("records", records);
        result.put("total", total != null ? total : 0L);
        return result;
    }

    /** 仅对当前分页命中的少量用户（<= pageSize）做索引 IN 批量补全消费/邀请/可用券统计 */
    private void enrichPageUserStats(List<Map<String, Object>> records, Map<String, Object> params) {
        List<String> openids = new java.util.ArrayList<>(records.size());
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Map<String, Object> row : records) {
            Object rawOid = row.get("openid");
            if (rawOid != null) {
                String oid = rawOid.toString().trim();
                if (!oid.isEmpty() && seen.add(oid)) {
                    openids.add(oid);
                }
            }
        }
        if (openids.isEmpty()) {
            return;
        }
        Integer shopId = params.get("shopId") instanceof Number
                ? ((Number) params.get("shopId")).intValue()
                : null;
        Boolean allShops = Boolean.TRUE.equals(params.get("allShops"));

        Map<String, Map<String, Object>> consumeByOid = new HashMap<>();
        List<Map<String, Object>> consumeRows = baseMapper.batchConsumeStatsByOpenids(openids, shopId, allShops);
        if (consumeRows != null) {
            for (Map<String, Object> r : consumeRows) {
                Object oid = r.get("user_openid");
                if (oid != null) consumeByOid.put(oid.toString().trim(), r);
            }
        }
        Map<String, Object> inviteByOid = new HashMap<>();
        List<Map<String, Object>> inviteRows = baseMapper.batchInviteCountsByOpenids(openids);
        if (inviteRows != null) {
            for (Map<String, Object> r : inviteRows) {
                Object oid = r.get("user_openid");
                if (oid != null) inviteByOid.put(oid.toString().trim(), r.get("invite_count"));
            }
        }
        Map<String, Object> couponByOid = new HashMap<>();
        List<Map<String, Object>> couponRows = baseMapper.batchAvailableCouponCountsByOpenids(openids);
        if (couponRows != null) {
            for (Map<String, Object> r : couponRows) {
                Object oid = r.get("user_openid");
                if (oid != null) couponByOid.put(oid.toString().trim(), r.get("coupon_count"));
            }
        }

        for (Map<String, Object> row : records) {
            Object rawOid = row.get("openid");
            String oid = rawOid != null ? rawOid.toString().trim() : "";
            Map<String, Object> c = consumeByOid.get(oid);
            row.put("consume_amount", c != null && c.get("consume_amount") != null ? c.get("consume_amount") : BigDecimal.ZERO);
            row.put("last_consume_time", c != null ? c.get("last_consume_time") : null);
            row.put("invite_registered_count", inviteByOid.getOrDefault(oid, 0));
            row.put("available_coupon_count", couponByOid.getOrDefault(oid, 0));
        }
    }

    private static BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    @Override
    public boolean addBalance(Integer userId, BigDecimal amountYuan) {
        if (userId == null || userId <= 0 || amountYuan == null) {
            return false;
        }
        final BigDecimal amt = amountYuan.setScale(2, RoundingMode.HALF_UP);
        if (amt.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        requireAssetCoordinator();
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User canonical;
            try {
                canonical = assetCoordinator.lockCanonicalUserForCredit(baseMapper, userId);
            } catch (ApiException ex) {
                if ("USER_NOT_FOUND".equals(ex.getErrorCode())) {
                    return false;
                }
                throw ex;
            }
            int updated = baseMapper.addBalance(canonical.getId(), amt);
            if (updated != 1) {
                throw new ApiException(409, "USER_BALANCE_CREDIT_FAILED", "会员本金入账失败: userId=" + canonical.getId());
            }
            return true;
        });
    }

    @Override
    public boolean subtractBalanceIfEnough(Integer userId, BigDecimal amountYuan) {
        if (userId == null || userId <= 0 || amountYuan == null) {
            return false;
        }
        final BigDecimal amt = amountYuan.setScale(2, RoundingMode.HALF_UP);
        if (amt.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        requireAssetCoordinator();
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User activeUser = assetCoordinator.lockActiveUserForDebit(baseMapper, userId);
            if (activeUser == null) {
                return false;
            }
            if (MemberAssetCoordinator.normalizeMoney(activeUser.getPrincipal_balance()).compareTo(amt) < 0) {
                return false;
            }
            return baseMapper.subtractBalanceIfEnough(activeUser.getId(), amt) == 1;
        });
    }

    @Override
    public boolean addGiftBalance(Integer userId, BigDecimal amountYuan) {
        if (userId == null || userId <= 0 || amountYuan == null) {
            return false;
        }
        final BigDecimal amt = amountYuan.setScale(2, RoundingMode.HALF_UP);
        if (amt.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        requireAssetCoordinator();
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User canonical;
            try {
                canonical = assetCoordinator.lockCanonicalUserForCredit(baseMapper, userId);
            } catch (ApiException ex) {
                if ("USER_NOT_FOUND".equals(ex.getErrorCode())) {
                    return false;
                }
                throw ex;
            }
            int updated = baseMapper.addGiftBalance(canonical.getId(), amt);
            if (updated != 1) {
                throw new ApiException(409, "USER_GIFT_CREDIT_FAILED", "会员赠送金入账失败: userId=" + canonical.getId());
            }
            return true;
        });
    }

    @Override
    public boolean addBalanceAndGift(Integer userId, BigDecimal principalYuan, BigDecimal giftYuan) {
        if (userId == null || userId <= 0) {
            return false;
        }
        final BigDecimal p = principalYuan != null
                ? principalYuan.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        final BigDecimal g = giftYuan != null
                ? giftYuan.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if (p.compareTo(BigDecimal.ZERO) < 0 || g.compareTo(BigDecimal.ZERO) < 0) {
            return false;
        }
        if (p.compareTo(BigDecimal.ZERO) == 0 && g.compareTo(BigDecimal.ZERO) == 0) {
            return false;
        }
        requireAssetCoordinator();
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User canonical;
            try {
                canonical = assetCoordinator.lockCanonicalUserForCredit(baseMapper, userId);
            } catch (ApiException ex) {
                if ("USER_NOT_FOUND".equals(ex.getErrorCode())) {
                    return false;
                }
                throw ex;
            }
            int updated = baseMapper.addBalanceAndGift(canonical.getId(), p, g);
            if (updated != 1) {
                throw new ApiException(409, "USER_BALANCE_GIFT_CREDIT_FAILED", "会员本金及赠送金入账失败: userId=" + canonical.getId());
            }
            return true;
        });
    }

    @Override
    public boolean subtractGiftBalanceIfEnough(Integer userId, BigDecimal amountYuan) {
        if (userId == null || userId <= 0 || amountYuan == null) {
            return false;
        }
        final BigDecimal amt = amountYuan.setScale(2, RoundingMode.HALF_UP);
        if (amt.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        requireAssetCoordinator();
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User activeUser = assetCoordinator.lockActiveUserForDebit(baseMapper, userId);
            if (activeUser == null) {
                return false;
            }
            if (MemberAssetCoordinator.normalizeMoney(activeUser.getGift_balance()).compareTo(amt) < 0) {
                return false;
            }
            return baseMapper.subtractGiftBalanceIfEnough(activeUser.getId(), amt) == 1;
        });
    }

    @Override
    public boolean subtractBalanceSplitIfEnough(Integer userId, BigDecimal principalYuan, BigDecimal giftYuan) {
        if (userId == null || userId <= 0 || principalYuan == null || giftYuan == null) {
            return false;
        }
        final BigDecimal p = principalYuan.setScale(2, RoundingMode.HALF_UP);
        final BigDecimal g = giftYuan.setScale(2, RoundingMode.HALF_UP);
        if (p.compareTo(BigDecimal.ZERO) < 0 || g.compareTo(BigDecimal.ZERO) < 0) {
            return false;
        }
        if (p.compareTo(BigDecimal.ZERO) == 0 && g.compareTo(BigDecimal.ZERO) == 0) {
            return false;
        }
        requireAssetCoordinator();
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User activeUser = assetCoordinator.lockActiveUserForDebit(baseMapper, userId);
            if (activeUser == null) {
                return false;
            }
            if (MemberAssetCoordinator.normalizeMoney(activeUser.getPrincipal_balance()).compareTo(p) < 0
                    || MemberAssetCoordinator.normalizeMoney(activeUser.getGift_balance()).compareTo(g) < 0) {
                return false;
            }
            return baseMapper.subtractBalanceSplitIfEnough(activeUser.getId(), p, g) == 1;
        });
    }

    @Override
    public com.lanf.dto.WalletDebitResult debitWalletProportionalIfEnough(Integer userId, BigDecimal totalYuan) {
        if (userId == null || userId <= 0 || totalYuan == null) {
            return null;
        }
        final BigDecimal payAmt = totalYuan.setScale(2, RoundingMode.HALF_UP);
        if (payAmt.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        requireAssetCoordinator();
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User u = assetCoordinator.lockActiveUserForDebit(baseMapper, userId);
            if (u == null) {
                return null;
            }
            BigDecimal sum = nz(u.getPrincipal_balance()).add(nz(u.getGift_balance())).setScale(2, RoundingMode.HALF_UP);
            if (sum.compareTo(payAmt) < 0) {
                return null;
            }
            int payFen = UserWalletSplitUtil.yuanToFen(payAmt);
            int pFen = UserWalletSplitUtil.yuanToFen(u.getPrincipal_balance());
            int gFen = UserWalletSplitUtil.yuanToFen(u.getGift_balance());
            if (payFen <= 0 || pFen + gFen < payFen) {
                return null;
            }
            int[] split = UserWalletSplitUtil.splitConsumptionFen(payFen, pFen, gFen);
            BigDecimal splitPrin = UserWalletSplitUtil.fenToYuanBd(split[0]);
            BigDecimal splitGift = UserWalletSplitUtil.fenToYuanBd(split[1]);
            int updated = baseMapper.subtractBalanceSplitIfEnough(u.getId(), splitPrin, splitGift);
            if (updated != 1) {
                return null;
            }
            return new com.lanf.dto.WalletDebitResult(u.getId(), splitPrin, splitGift);
        });
    }

    @Override
    public boolean subtractWalletProportionalIfEnough(Integer userId, BigDecimal totalYuan) {
        return debitWalletProportionalIfEnough(userId, totalYuan) != null;
    }
}
