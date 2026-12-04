package com.lanf.service.support;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.lanf.entity.Coupon;
import com.lanf.entity.CouponRedeemCode;
import com.lanf.entity.InviteRecord;
import com.lanf.entity.User;
import com.lanf.entity.UserCoupon;
import com.lanf.mapper.CouponMapper;
import com.lanf.mapper.CouponRedeemCodeMapper;
import com.lanf.mapper.InviteRecordMapper;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.mapper.UserMapper;
import com.lanf.notify.service.UnifiedNotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationAdapter;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Existing coupon issuance authority: users first, then event/code, then sorted templates. */
@Service
public class CouponIssuanceService {
    private static final Logger log = LoggerFactory.getLogger(CouponIssuanceService.class);
    @Autowired private com.lanf.security.MemberAssetAccess memberAssets;
    @Autowired private CouponMapper couponMapper;
    @Autowired private UserMapper userMapper;
    @Autowired private UserCouponMapper userCouponMapper;
    @Autowired private CouponRedeemCodeMapper redeemCodeMapper;
    @Autowired private InviteRecordMapper inviteRecordMapper;
    @Autowired private MemberAssetCoordinator assetCoordinator;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired(required = false) private UnifiedNotificationService notificationService;
    @Autowired(required = false) private CouponClaimConditionEvaluator claimConditionEvaluator;

    /** A business rejection, distinct from a failed database write. */
    public static final class Rejected extends RuntimeException {
        public Rejected(String message) { super(message); }
    }

    /** Existing invalid/replayed code response remains a non-success result at the facade. */
    public static final class InvalidRedeemCode extends RuntimeException {
        public InvalidRedeemCode(String message) { super(message); }
    }

    public UserCoupon receiveSelf(String openid, Long couponId) {
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User original = lockSelf(openid);
            Coupon coupon = lockTemplate(couponId);
            assertCenterSelfClaimAllowed(original, coupon);
            return issue(original, original, coupon);
        });
    }

    public UserCoupon receiveAuthorized(String physical, Long templateId) {
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            Recipient recipient = authorizedRecipient(physical);
            Coupon coupon = lockTemplate(templateId);
            assertCenterSelfClaimAllowed(recipient.owner, coupon);
            return issue(recipient.original, recipient.owner, coupon);
        });
    }

    /** 领券中心自助领取强校验：仅 center_visible=1 允许公开自领，且严格限制每人限领次数。 */
    private void assertCenterSelfClaimAllowed(User owner, Coupon coupon) {
        if (coupon == null || !Integer.valueOf(1).equals(coupon.getCenter_visible())) {
            throw new Rejected("该优惠券不支持在领券中心自行领取");
        }
        int limit = coupon.getPer_user_limit() != null && coupon.getPer_user_limit() > 0
                ? coupon.getPer_user_limit()
                : 1;
        Integer received = userCouponMapper.selectCount(new LambdaQueryWrapper<UserCoupon>()
                .apply("BINARY user_openid=BINARY {0}", owner.getOpenid())
                .eq(UserCoupon::getCoupon_id, coupon.getId()));
        if (received != null && received >= limit) {
            throw new Rejected("您已达到该优惠券每人限领上限（限领" + limit + "张）");
        }
        if (claimConditionEvaluator != null) {
            CouponClaimConditionEvaluator.UserContext ctx =
                    claimConditionEvaluator.buildContext(owner.getOpenid(), owner);
            CouponClaimConditionEvaluator.EvaluationResult eval =
                    claimConditionEvaluator.evaluate(coupon, ctx);
            if (!eval.isEligible()) {
                String msg = StringUtils.hasText(eval.getIneligibleReason())
                        ? eval.getIneligibleReason()
                        : "暂不满足该优惠券的领取条件";
                throw new Rejected(msg);
            }
        }
    }

    private Recipient authorizedRecipient(String physical) {
        Recipient recipient = lockTrustedRecipients(java.util.Collections.singletonList(physical)).get(physical);
        if (recipient == null || memberAssets.requireOwner(physical) != recipient.owner.getId().intValue())
            throw new Rejected("会员资产归属已变更");
        return recipient;
    }

    public String authorizedOwner(String physical) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Coupon mutation requires a transaction");
        return authorizedRecipient(physical).owner.getOpenid();
    }

    /** Server/admin callers only. There is deliberately no customer-controlled trusted flag. */
    public List<UserCoupon> grantTrusted(List<String> openids, Long couponId) {
        if (openids == null || openids.isEmpty()) throw new Rejected("发券目标不能为空");
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            Map<String, Recipient> recipients = lockTrustedRecipients(openids);
            Coupon coupon = lockTemplate(couponId);
            List<UserCoupon> issued = new ArrayList<>();
            // Do not deduplicate legitimate copies, including distinct originals with one canonical owner.
            for (String openid : openids) {
                Recipient recipient = recipients.get(normalizeOpenid(openid));
                issued.add(issue(recipient.original, recipient.owner, coupon));
            }
            return issued;
        });
    }

    public Coupon redeemSelf(String openid, String redeemCode) {
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            User original = lockSelf(openid); // Before code consumption or template/coupon mutation.
            return redeem(original, original, redeemCode);
        });
    }

    public Coupon redeemAuthorized(String physical, String redeemCode) {
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            Recipient recipient = authorizedRecipient(physical);
            return redeem(recipient.original, recipient.owner, redeemCode);
        });
    }

    private Coupon redeem(User original, User owner, String redeemCode) {
        if (!StringUtils.hasText(redeemCode)) throw new Rejected("redeem_code不能为空");
        String code = redeemCode.trim();
        CouponRedeemCode redeem = redeemCodeMapper.selectOne(new LambdaQueryWrapper<CouponRedeemCode>()
                .eq(CouponRedeemCode::getRedeem_code, code)
                .eq(CouponRedeemCode::getStatus, 0));
        if (redeem == null || redeem.getCoupon_id() == null) throw new InvalidRedeemCode("兑换码无效");
        int consumed = redeemCodeMapper.update(null, new LambdaUpdateWrapper<CouponRedeemCode>()
                .eq(CouponRedeemCode::getId, redeem.getId())
                .eq(CouponRedeemCode::getRedeem_code, code)
                .eq(CouponRedeemCode::getStatus, 0)
                .set(CouponRedeemCode::getStatus, 1)
                .set(CouponRedeemCode::getUsed_openid, original.getOpenid())
                .set(CouponRedeemCode::getUsed_time, new Date()));
        if (consumed != 1) throw new InvalidRedeemCode("兑换码已失效");
        Coupon coupon = lockTemplate(redeem.getCoupon_id());
        issue(original, owner, coupon);
        return coupon;
    }

    public void grantInviteReward(String inviteCode, String inviteeOpenid) {
        grantInviteEvent(null, inviteCode, inviteeOpenid);
    }

    public void grantVerifiedInviteReward(Long eventId, String inviteCode, String inviteeOpenid) {
        Objects.requireNonNull(eventId, "verified invitation event");
        grantInviteEvent(eventId, inviteCode, inviteeOpenid);
    }

    private void grantInviteEvent(Long eventId, String inviteCode, String inviteeOpenid) {
        assetCoordinator.executeInTransactionWithRetry(attempt -> {
            InviteRecord snapshot = eventId == null ? inviteRecordMapper.selectOne(new LambdaQueryWrapper<InviteRecord>()
                    .eq(InviteRecord::getInvite_code, inviteCode)
                    .eq(InviteRecord::getInvitee_openid, inviteeOpenid)
                    .eq(InviteRecord::getStatus, 0)) : inviteRecordMapper.selectById(eventId);
            if (snapshot == null) return null;
            if (!Objects.equals(inviteCode,snapshot.getInvite_code()) || !Objects.equals(inviteeOpenid,snapshot.getInvitee_openid()))
                throw new IllegalStateException("Invitation event identity mismatch");
            Map<String, Recipient> recipients = lockTrustedRecipients(
                    Arrays.asList(snapshot.getInviter_openid(), snapshot.getInvitee_openid()));
            InviteRecord record = inviteRecordMapper.selectCouponEventForUpdate(snapshot.getId());
            if (record == null || !Integer.valueOf(0).equals(record.getStatus())) return null;
            if (!Objects.equals(snapshot.getInviter_openid(), record.getInviter_openid())
                    || !Objects.equals(snapshot.getInvitee_openid(), record.getInvitee_openid())
                    || !Objects.equals(inviteCode, record.getInvite_code())) {
                throw new MemberAssetCoordinator.OwnershipChainChangedException("Invite recipients changed before locks");
            }
            Long inviterIssued = record.getInviter_user_coupon_id();
            Long inviteeIssued = record.getInvitee_user_coupon_id();
            if (inviterIssued == null || inviteeIssued == null) {
                throw new Rejected("历史邀请券发放状态未知，拒绝自动重发，请核实原始事件");
            }
            if (inviterIssued < 0 || inviteeIssued < 0 || inviterIssued > 0) {
                throw new Rejected("邀请券事件状态冲突，拒绝自动发放");
            }
            // Existing independent optional-template semantics, with persistent per-event-role replay authority.
            Coupon inviterTemplate = findInviteTemplate("邀请好友奖励券");
            Coupon inviteeTemplate = inviteeIssued == 0 ? findInviteTemplate("新用户注册券") : null;
            TreeMap<Long, Coupon> templates = new TreeMap<>();
            if (inviterTemplate != null) templates.put(inviterTemplate.getId(), inviterTemplate);
            if (inviteeTemplate != null) templates.put(inviteeTemplate.getId(), inviteeTemplate);
            if (templates.isEmpty()) return null;
            for (Long id : templates.keySet()) templates.put(id, lockTemplate(id));
            UserCoupon inviterGrant = null;
            UserCoupon inviteeGrant = null;
            if (inviterTemplate != null) {
                Recipient recipient = recipients.get(normalizeOpenid(record.getInviter_openid()));
                inviterGrant = issue(recipient.original, recipient.owner, templates.get(inviterTemplate.getId()));
            }
            if (inviteeTemplate != null) {
                Recipient recipient = recipients.get(normalizeOpenid(record.getInvitee_openid()));
                inviteeGrant = issue(recipient.original, recipient.owner, templates.get(inviteeTemplate.getId()));
            }
            if (inviteeGrant != null
                    && inviteRecordMapper.markInviteeCouponIssued(record.getId(), inviteeGrant.getId()) != 1) {
                throw new IllegalStateException("被邀请人券事件标记写入失败");
            }
            // Invitee-only leaves original inviter status/reward metadata untouched. A later real inviter
            // grant can complete status0; status1 events were excluded at entry and never get new catchup.
            if (inviterGrant != null && inviteRecordMapper.markInviterCouponIssued(record.getId(),
                    inviterGrant.getId(), inviterTemplate.getId(), new Date()) != 1) {
                throw new IllegalStateException("邀请人券事件标记及奖励信息写入失败");
            }
            return null;
        });
    }

    private Coupon findInviteTemplate(String name) {
        // Keep the existing named reward eligibility: enabled and end_time >= now; future start is allowed.
        return couponMapper.selectOne(new LambdaQueryWrapper<Coupon>()
                .eq(Coupon::getCoupon_name, name).eq(Coupon::getStatus, 1)
                .ge(Coupon::getEnd_time, new Date()).orderByAsc(Coupon::getId).last("LIMIT 1"));
    }

    private User lockSelf(String openid) {
        User snapshot = findOriginal(openid);
        User original = assetCoordinator.lockActiveUserForDebit(userMapper, snapshot.getId());
        if (original == null || !Objects.equals(snapshot.getOpenid(), original.getOpenid())) {
            throw new Rejected("该账号已被合并或资产状态异常，无法领取优惠券");
        }
        return original;
    }

    private Map<String, Recipient> lockTrustedRecipients(List<String> openids) {
        Map<String, User> originals = new LinkedHashMap<>();
        TreeSet<Integer> allIds = new TreeSet<>();
        for (String supplied : openids) {
            String openid = normalizeOpenid(supplied);
            User original = findOriginal(openid);
            originals.put(openid, original);
            Set<Integer> visited = new HashSet<>();
            User current = original;
            while (current != null) {
                if (!visited.add(current.getId()) || visited.size() > MemberAssetCoordinator.MAX_ALIAS_CHAIN_DEPTH) {
                    throw new Rejected("会员合并归属链异常");
                }
                allIds.add(current.getId());
                Integer next = current.getMerged_into_user_id();
                if (next == null) break;
                if (next <= 0) throw new Rejected("会员合并归属链异常");
                current = userMapper.selectById(next);
                if (current == null) throw new Rejected("会员合并目标不存在");
            }
        }
        // One union before any lock: no lower user ID is acquired after a higher recipient's ID.
        Map<Integer, User> locked = assetCoordinator.lockUsersAscending(userMapper, allIds);
        Map<String, Recipient> result = new LinkedHashMap<>();
        for (Map.Entry<String, User> entry : originals.entrySet()) {
            User original = locked.get(entry.getValue().getId());
            if (original == null || !Objects.equals(entry.getKey(), original.getOpenid())) {
                throw new MemberAssetCoordinator.OwnershipChainChangedException("Original coupon identity changed");
            }
            User owner = original;
            Set<Integer> visited = new HashSet<>();
            while (owner.getMerged_into_user_id() != null) {
                if (!visited.add(owner.getId()) || visited.size() >= MemberAssetCoordinator.MAX_ALIAS_CHAIN_DEPTH) {
                    throw new Rejected("会员合并归属链异常");
                }
                User next = locked.get(owner.getMerged_into_user_id());
                if (next == null) {
                    throw new MemberAssetCoordinator.OwnershipChainChangedException("Coupon owner changed to unlocked user");
                }
                owner = next;
            }
            MemberAssetCoordinator.validateUserAssetConsistency(owner, "优惠券入账会员");
            if (!StringUtils.hasText(owner.getOpenid())) throw new Rejected("入账会员未绑定openid");
            result.put(entry.getKey(), new Recipient(original, owner));
        }
        return result;
    }

    private User findOriginal(String openid) {
        String normalized = normalizeOpenid(openid);
        User user = userMapper.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<User>()
                .apply("BINARY openid = BINARY {0}", normalized)
                .last("ORDER BY CASE WHEN merged_into_user_id IS NULL THEN 0 ELSE 1 END ASC, id ASC LIMIT 1"));
        if (user == null || user.getId() == null || user.getId() <= 0) throw new Rejected("用户不存在");
        return user;
    }

    private String normalizeOpenid(String openid) {
        if (!StringUtils.hasText(openid)) throw new Rejected("openid不能为空");
        return openid.trim();
    }

    private Coupon lockTemplate(Long id) {
        if (id == null || id <= 0) throw new Rejected("优惠券不存在或已失效");
        Coupon coupon = couponMapper.selectByIdForIssuance(id);
        if (coupon == null || !Integer.valueOf(1).equals(coupon.getStatus())) throw new Rejected("优惠券不存在或已失效");
        if (coupon.getEnd_time() != null && !new Date().before(coupon.getEnd_time())) throw new Rejected("优惠券已过期");
        // start_time is use eligibility; retain existing support for receiving future-start coupons.
        if (coupon.getStock() == null || coupon.getStock() < -1 || coupon.getStock() == 0) throw new Rejected("优惠券已抢完或库存异常");
        if (coupon.getGranted_count() != null && coupon.getGranted_count() < 0) throw new Rejected("优惠券发放计数异常");
        return coupon;
    }

    private UserCoupon issue(User original, User owner, Coupon coupon) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Coupon issuance requires an active synchronized transaction");
        }
        if (couponMapper.reserveIssuance(coupon.getId()) != 1) throw new Rejected("优惠券库存不足或发放计数超限");
        Date now = new Date();
        UserCoupon row = new UserCoupon();
        row.setUser_openid(owner.getOpenid());
        row.setSource_user_id(original.getId());
        row.setSource_user_openid(original.getOpenid());
        row.setCoupon_id(coupon.getId());
        row.setGet_time(now);
        row.setStatus(0);
        row.setExpire_time(expiry(now, coupon));
        if (userCouponMapper.insert(row) != 1 || row.getId() == null || row.getId() <= 0) {
            throw new IllegalStateException("优惠券记录写入失败");
        }
        UserCoupon persisted = userCouponMapper.selectById(row.getId());
        if (persisted == null || !Objects.equals(row.getCoupon_id(), persisted.getCoupon_id())
                || !Objects.equals(row.getUser_openid(), persisted.getUser_openid())
                || !Objects.equals(row.getSource_user_id(), persisted.getSource_user_id())
                || !Objects.equals(row.getSource_user_openid(), persisted.getSource_user_openid())) {
            throw new IllegalStateException("优惠券记录持久化校验失败");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronizationAdapter() {
            @Override public void afterCommit() {
                if (notificationService == null) return;
                try {
                    // Asset commit already succeeded. Suspend its completing resources so the unchanged
                    // notifier can persist and run its own afterCommit dispatch exactly once.
                    TransactionTemplate notificationTransaction = new TransactionTemplate(transactionManager);
                    notificationTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                    notificationTransaction.execute(status -> {
                        notificationService.publishCouponGranted(row, coupon);
                        return null;
                    });
                } catch (Exception ex) {
                    // The asset commit is successful. This best-effort failure must not invite duplicate retries.
                    log.warn("Coupon grant committed; notification attempt failed couponRecordId={}", row.getId(), ex);
                }
            }
        });
        return row;
    }

    private Date expiry(Date now, Coupon coupon) {
        if (coupon.getValidity_time() != null
                && coupon.getValidity_time() > 0
                && coupon.getValidity_time() <= 87600) {
            Calendar calendar = Calendar.getInstance();
            calendar.setTime(now);
            calendar.add(Calendar.HOUR_OF_DAY, coupon.getValidity_time());
            return calendar.getTime();
        }
        return coupon.getEnd_time();
    }

    private static final class Recipient {
        private final User original;
        private final User owner;
        private Recipient(User original, User owner) { this.original = original; this.owner = owner; }
    }
}
