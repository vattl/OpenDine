package com.lanf.security;

import com.lanf.common.ApiException;
import com.lanf.entity.User;
import com.lanf.mapper.UserMapper;
import com.lanf.service.IMemberMergeService;
import com.lanf.service.support.MemberAssetCoordinator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.*;

@Service
public class OfficialMemberVerification {
    private final JdbcTemplate jdbc;
    private final MemberAssetCoordinator transactions;
    private final UserMapper users;
    private final IMemberMergeService merges;

    public OfficialMemberVerification(JdbcTemplate jdbc, MemberAssetCoordinator transactions,
                                      UserMapper users, IMemberMergeService merges) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.users = users;
        this.merges = merges;
    }

    public static final class Snapshot {
        private final String physical;
        private final Map<String, Object> row;
        private Snapshot(String physical, Map<String, Object> row) {
            this.physical = physical;
            this.row = row;
        }
    }

    private Map<String, Object> state(String physical, boolean lock) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT a.anchor_user_id,a.identity_epoch,u.credential_epoch,u.phone,u.merged_into_user_id,"
                + "o.id AS owner_id, o.credential_epoch AS owner_epoch, o.phone AS owner_phone, o.member_access_protected, o.official_verified_phone, o.official_phone_verified_at FROM t_user_identity_anchor a "
                + "JOIN t_user u ON u.id=a.anchor_user_id AND BINARY u.openid=a.physical_openid "
                + "JOIN t_user o ON o.id=COALESCE(u.merged_into_user_id,u.id) AND o.merged_into_user_id IS NULL "
                + "WHERE a.physical_openid=BINARY ? AND a.status='ACTIVE'"
                + (lock ? " FOR UPDATE" : ""), physical);
        if (rows.size() != 1) throw new ApiException(403, "ACCOUNT_QUARANTINED", "请联系门店核对账号");
        return rows.get(0);
    }

    public Snapshot capture(String physical) {
        return new Snapshot(physical, state(physical, false));
    }

    /** Verifies original accounts or a proven alias of an officially verified owner. */
    public Map<String, Object> verifyOwn(Snapshot before, String phone) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Verification requires an owned commit");
        }
        return transactions.executeInTransactionWithRetry(attempt -> {
            String physical = before.physical;
            MemberAssetCoordinator.lockMemberPhoneKeys(users, Arrays.asList((String) before.row.get("phone"),
                    (String) before.row.get("owner_phone"), phone));
            int id = ((Number) before.row.get("anchor_user_id")).intValue();
            int owner = ((Number) before.row.get("owner_id")).intValue();
            TreeSet<Integer> ids = new TreeSet<>(Arrays.asList(id, owner));
            Integer other = null;
            for (User holder : MemberAssetCoordinator.findMemberPhoneHolders(users, phone, false)) {
                if (holder.getId() == id || holder.getId() == owner) continue;
                if (other != null || id != owner)
                    throw new ApiException(409, "PHONE_REVIEW_REQUIRED", "请联系门店核对历史手机号");
                other = holder.getId();
                ids.add(other);
            }
            Map<Integer,User> locked = transactions.lockUsersAscending(users, ids);
            Map<String,Object> now = state(physical, true);
            if (!now.equals(before.row)) throw new ApiException(409, "IDENTITY_STATE_CHANGED", "身份状态已变化，请重新验证");
            String verified = MemberAssetCoordinator.normalizeMemberPhone(phone);
            if (verified == null || verified.isEmpty()) throw new ApiException(409, "PHONE_MISMATCH", "手机号无效");
            Object protection = now.get("member_access_protected");
            boolean protectedOwner = Boolean.TRUE.equals(protection) || protection instanceof Number && ((Number) protection).intValue() != 0;
            if (other != null) {
                User target = locked.get(other);
                if (protectedOwner || target == null || target.getMerged_into_user_id() != null
                        || target.getOpenid() == null || target.getOpenid().isEmpty()
                        || !verified.equals(MemberAssetCoordinator.normalizeMemberPhone(target.getPhone())))
                    throw new ApiException(409, "PHONE_REVIEW_REQUIRED", "请联系门店核对历史手机号");
                List<Integer> verifiedTargets = jdbc.queryForList(
                        "SELECT u.id FROM t_user u JOIN t_user_identity_anchor a ON a.anchor_user_id=u.id "
                        + "AND a.physical_openid=BINARY u.openid WHERE u.id=? AND a.status='ACTIVE' "
                        + "AND u.official_phone_verified_at IS NOT NULL AND BINARY u.official_verified_phone=BINARY ? FOR UPDATE",
                        Integer.class, other, verified);
                if (verifiedTargets.size() != 1)
                    throw new ApiException(409, "PHONE_REVIEW_REQUIRED", "请联系门店核对历史手机号");
                if (locked.get(id).getPhone() != null && !verified.equals(MemberAssetCoordinator.normalizeMemberPhone(locked.get(id).getPhone())))
                    throw new ApiException(409, "PHONE_MISMATCH", "手机号与当前账号信息不一致");
                merges.mergeUsers(other, id, "WECHAT_OFFICIAL", "双端已有确切身份，微信官方核验资产合并");
                owner = other;
            } else if (id != owner || protectedOwner) {
                if (now.get("official_phone_verified_at") == null || !verified.equals(now.get("official_verified_phone"))
                        || !verified.equals(MemberAssetCoordinator.normalizeMemberPhone((String) now.get("owner_phone"))))
                    throw new ApiException(409, "PHONE_REVIEW_REQUIRED", "请联系门店核对受保护会员资产");
                if (id != owner && jdbc.queryForObject("SELECT COUNT(*) FROM t_member_merge_log "
                        + "WHERE secondary_user_id=? AND primary_user_id=? AND BINARY secondary_openid=BINARY ?",
                        Integer.class, id, owner, physical) != 1)
                    throw new ApiException(409, "PHONE_REVIEW_REQUIRED", "合并归属需核对");
            } else {
                User bound = merges.bindOrMergeOfficialPhoneNumber(locked.get(id), phone);
                if (bound == null || !Objects.equals(bound.getId(), id)
                        || !verified.equals(MemberAssetCoordinator.normalizeMemberPhone(bound.getPhone())))
                    throw new ApiException(409, "PHONE_MISMATCH", "绑定手机号不一致");
                jdbc.update("UPDATE t_user SET official_verified_phone=?,official_phone_verified_at=CURRENT_TIMESTAMP(6) WHERE id=?", verified, id);
            }
            long ownerEpoch = jdbc.queryForObject("SELECT credential_epoch FROM t_user WHERE id=?", Long.class, owner);
            String grant = UUID.randomUUID().toString();
            long anchorEpoch = ((Number) now.get("identity_epoch")).longValue();
            jdbc.update("INSERT INTO t_user_identity_grant(grant_id,physical_openid,source_user_id,owner_user_id,"
                    + "identity_epoch,owner_epoch,verified_phone,issued_at,expires_at) "
                    + "VALUES(?,BINARY ?,?,?,?,?,?,CURRENT_TIMESTAMP(6),DATE_ADD(CURRENT_TIMESTAMP(6),INTERVAL 7 DAY))",
                    grant, physical, id, owner, anchorEpoch, ownerEpoch, verified);
            Map<String, Object> claims = new HashMap<>();
            claims.put("gid", grant);
            claims.put("uid", owner);
            claims.put("ep", ownerEpoch);
            claims.put("aep", anchorEpoch);
            return claims;
        });
    }
}
