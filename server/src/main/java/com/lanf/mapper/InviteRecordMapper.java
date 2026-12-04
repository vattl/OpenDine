package com.lanf.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lanf.entity.InviteRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Update;
import java.util.Date;
import java.util.List;

@Mapper
public interface InviteRecordMapper extends BaseMapper<InviteRecord> {
    @Select("SELECT invite_code FROM t_user WHERE id=#{id} AND BINARY openid=BINARY #{actor} AND merged_into_user_id IS NULL FOR UPDATE")
    String lockCurrentCode(@Param("id") Integer id,@Param("actor") String actor);

    @Select("SELECT COUNT(*) FROM t_customer_invite_code_origin WHERE invite_code=BINARY #{code} AND origin_user_id=#{id} AND physical_openid=BINARY #{actor}")
    int provenCode(@Param("code") String code,@Param("id") Integer id,@Param("actor") String actor);

    @Update("UPDATE t_user SET invite_code=#{fresh} WHERE id=#{id} AND BINARY openid=BINARY #{actor} AND merged_into_user_id IS NULL AND (BINARY invite_code <=> BINARY #{old})")
    int replaceInviteCode(@Param("id") Integer id,@Param("actor") String actor,@Param("old") String old,@Param("fresh") String fresh);

    @Select("SELECT c.origin_user_id FROM t_customer_invite_code_origin c "
            + "JOIN t_user_identity_anchor a ON a.anchor_user_id=c.origin_user_id AND a.physical_openid=c.physical_openid AND a.status='ACTIVE' "
            + "JOIN t_user u ON u.id=c.origin_user_id AND BINARY u.invite_code=c.invite_code AND BINARY u.openid=c.physical_openid "
            + "WHERE c.invite_code=BINARY #{code} AND c.physical_openid!=BINARY #{invitee} AND u.merged_into_user_id IS NULL")
    Integer provenInviter(@Param("code") String code,@Param("invitee") String invitee);

    @org.apache.ibatis.annotations.Insert("INSERT INTO t_invite_record(inviter_openid,invitee_openid,invite_code,create_time,status,"
            + "origin_user_id,physical_openid,provenance,verified_invitee_key,registration_nonce) "
            + "SELECT CONVERT(c.physical_openid USING utf8mb4),#{invitee},#{code},CURRENT_TIMESTAMP,0,c.origin_user_id,c.physical_openid,'PROVEN',BINARY #{invitee},#{nonce} "
            + "FROM t_customer_invite_code_origin c JOIN t_user_identity_anchor a ON a.anchor_user_id=c.origin_user_id "
            + "AND a.physical_openid=c.physical_openid AND a.status='ACTIVE' "
            + "JOIN t_user u ON u.id=c.origin_user_id AND BINARY u.invite_code=c.invite_code AND BINARY u.openid=c.physical_openid AND u.merged_into_user_id IS NULL "
            + "JOIN t_user_identity_anchor b ON b.physical_openid=BINARY #{invitee} AND b.status='ACTIVE' "
            + "WHERE c.invite_code=BINARY #{code} AND c.physical_openid!=b.physical_openid "
            + "AND NOT EXISTS(SELECT 1 FROM t_invite_record prior WHERE BINARY prior.invitee_openid=BINARY #{invitee} AND prior.verified_invitee_key IS NULL) "
            + "ON DUPLICATE KEY UPDATE id=t_invite_record.id")
    int insertProvenRegistration(@Param("code") String code,@Param("invitee") String invitee,@Param("nonce") String nonce);

    @Select("SELECT id FROM t_invite_record WHERE verified_invitee_key=BINARY #{invitee} AND BINARY invite_code=BINARY #{code} AND provenance='PROVEN' AND registration_nonce=#{nonce} FOR UPDATE")
    Long registrationForReward(@Param("code") String code,@Param("invitee") String invitee,@Param("nonce") String nonce);

    @org.apache.ibatis.annotations.Insert("INSERT INTO t_customer_invite_code_origin(invite_code,origin_user_id,physical_openid) "
            + "SELECT #{code},anchor_user_id,physical_openid FROM t_user_identity_anchor "
            + "WHERE physical_openid=BINARY #{actor} AND status='ACTIVE' AND anchor_user_id=#{uid}")
    int recordCodeOrigin(@Param("code") String code, @Param("actor") String actor, @Param("uid") Integer uid);

    @Update("UPDATE t_invite_record r JOIN t_customer_invite_code_origin c ON c.invite_code=BINARY r.invite_code "
            + "JOIN t_user_identity_anchor a ON a.physical_openid=c.physical_openid AND a.anchor_user_id=c.origin_user_id "
            + "SET r.provenance='PROVEN',r.physical_openid=c.physical_openid,r.origin_user_id=c.origin_user_id "
            + "WHERE r.id=#{id} AND BINARY r.inviter_openid=c.physical_openid AND a.status='ACTIVE' AND r.provenance='LEGACY_UNPROVEN'")
    int stampNewInvitation(@Param("id") Long id);

    @Select("SELECT r.id,r.status,r.create_time,r.reward_time,r.reward_type,r.reward_id,"
            + "r.first_order_reward_time,r.first_order_reward_amount FROM t_invite_record r JOIN t_user_identity_anchor a "
            + "ON a.anchor_user_id=r.origin_user_id AND a.physical_openid=BINARY r.physical_openid "
            + "WHERE a.physical_openid=BINARY #{actor} AND a.status='ACTIVE' AND r.provenance='PROVEN' "
            + "AND (#{rewards}=FALSE OR r.reward_time IS NOT NULL OR r.first_order_reward_time IS NOT NULL) "
            + "ORDER BY COALESCE(r.reward_time,r.first_order_reward_time,r.create_time) DESC,r.id DESC")
    List<InviteRecord> listOwnProven(@Param("actor") String actor, @Param("rewards") boolean rewards);

    // 根据邀请者openid查询邀请记录
    List<InviteRecord> selectByInviterOpenid(String inviter_openid);

    // 根据邀请码查询
    InviteRecord selectByInviteCode(String invite_code,String invitee_openid);

    @Select("SELECT * FROM t_invite_record "
            + "WHERE first_order_no = #{orderNo} LIMIT 1 FOR UPDATE")
    InviteRecord selectByFirstOrderNoForUpdate(@Param("orderNo") String orderNo);


    /** Explicit private-marker mapping; generic entity SQL intentionally cannot read/write these markers. */
    @Select("SELECT id, invite_code, inviter_openid, invitee_openid, status, reward_type, reward_id, reward_time, "
            + "inviter_user_coupon_id, invitee_user_coupon_id FROM t_invite_record WHERE id = #{id} FOR UPDATE")
    @Results(id = "couponEventAuthority", value = {
            @Result(column = "id", property = "id", id = true),
            @Result(column = "invite_code", property = "invite_code"),
            @Result(column = "inviter_openid", property = "inviter_openid"),
            @Result(column = "invitee_openid", property = "invitee_openid"),
            @Result(column = "status", property = "status"),
            @Result(column = "reward_type", property = "reward_type"),
            @Result(column = "reward_id", property = "reward_id"),
            @Result(column = "reward_time", property = "reward_time"),
            @Result(column = "inviter_user_coupon_id", property = "inviter_user_coupon_id", javaType = Long.class),
            @Result(column = "invitee_user_coupon_id", property = "invitee_user_coupon_id", javaType = Long.class)
    })
    InviteRecord selectCouponEventForUpdate(@Param("id") Long id);

    @Update("UPDATE t_invite_record SET invitee_user_coupon_id = #{userCouponId} "
            + "WHERE id = #{id} AND status = 0 AND invitee_user_coupon_id = 0 "
            + "AND inviter_user_coupon_id IS NOT NULL AND #{userCouponId} > 0")
    int markInviteeCouponIssued(@Param("id") Long id, @Param("userCouponId") Long userCouponId);

    /** Only real inviter issuance can advance legacy reward metadata / FIRST-paid eligibility. */
    @Update("UPDATE t_invite_record SET inviter_user_coupon_id = #{userCouponId}, "
            + "reward_time = #{rewardTime}, reward_type = 'coupon', reward_id = #{templateId}, status = 1 "
            + "WHERE id = #{id} AND status = 0 AND inviter_user_coupon_id = 0 "
            + "AND invitee_user_coupon_id IS NOT NULL AND #{userCouponId} > 0 AND #{templateId} > 0")
    int markInviterCouponIssued(@Param("id") Long id, @Param("userCouponId") Long userCouponId,
                               @Param("templateId") Long templateId, @Param("rewardTime") Date rewardTime);
}
