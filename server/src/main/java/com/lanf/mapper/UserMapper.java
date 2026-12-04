package com.lanf.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lanf.entity.User;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 用户表 Mapper 接口
 * MyBatis-Plus 会自动生成基本CRUD方法
 */
public interface UserMapper extends BaseMapper<User> {

    @org.apache.ibatis.annotations.Select("SELECT status FROM t_customer_identity_bootstrap WHERE id=1")
    String identityBootstrapStatus();

    @org.apache.ibatis.annotations.Select("SELECT CASE WHEN status='ACTIVE' THEN anchor_user_id ELSE -1 END " +
            "FROM t_user_identity_anchor WHERE physical_openid=BINARY #{openid} FOR UPDATE")
    Integer lockLoginOrigin(@Param("openid") String openid);

    @org.apache.ibatis.annotations.Select("SELECT a.identity_epoch FROM t_user_identity_anchor a JOIN t_user u " +
            "ON u.id=a.anchor_user_id AND BINARY u.openid=a.physical_openid " +
            "WHERE a.physical_openid=BINARY #{openid} AND a.status='ACTIVE' AND u.merged_into_user_id IS NOT NULL")
    Long originalIdentityEpoch(@Param("openid") String openid);

    @org.apache.ibatis.annotations.Select("SELECT COUNT(*) FROM t_user_identity_anchor a JOIN t_user u " +
            "ON u.id=a.anchor_user_id AND BINARY u.openid=a.physical_openid " +
            "WHERE a.physical_openid=BINARY #{openid} AND a.status='ACTIVE' AND u.merged_into_user_id IS NULL")
    int validRawLogin(@Param("openid") String openid);

    @org.apache.ibatis.annotations.Select("SELECT identity_epoch FROM t_user_identity_anchor WHERE physical_openid=BINARY #{openid} AND status='ACTIVE'")
    Long activeIdentityEpoch(@Param("openid") String openid);

    @org.apache.ibatis.annotations.Insert("INSERT INTO t_user_identity_anchor(physical_openid,anchor_user_id,status) " +
            "VALUES(BINARY #{openid},#{userId},'ACTIVE')")
    int insertLoginOrigin(@Param("openid") String openid, @Param("userId") Integer userId);

    // 如需扩展自定义SQL，可在此处添加方法声明
    // 例如：List<User> selectByPoints(Integer minPoints);

    /**
     * 根据openid查询用户信息
     * @param openid 微信用户唯一标识
     * @return 用户信息实体，如果没有找到则返回null
     */
    User selectByOpenid(String openid);

    User selectByInvite_code(String invite_code);

    List<User> getAllUsers();

    /** 查询近 7 天内注册的用户（t_user.time >= NOW()-7天） */
    List<User> selectSevenDaysUser();

    /** 查询上月注册的用户（按 t_user.time 所在年月等于上月） */
    List<User> selectLastMonthUser();

    /** 查询本月注册的用户（按 t_user.time 所在年月等于本月） */
    List<User> selectThisMonthUser();

    /** 查询指定时间段内注册的用户（t_user.time 在 [start_time, end_time] 闭区间） */
    List<User> selectScopeUser(@Param("start_time") Date start_time, @Param("end_time") Date end_time);

    List<Map<String, Object>> pageUserListWithStats(@Param("p") Map<String, Object> params);

    Long countUserListWithStats(@Param("p") Map<String, Object> params);

    /** D023：轻量分页（仅 t_user 基础字段，聚合字段置 null）；includeStats=true 时走 pageUserListWithStats */
    List<Map<String, Object>> pageUserListLight(@Param("p") Map<String, Object> params);

    Long countUserListLight(@Param("p") Map<String, Object> params);

    /** 仅对当前分页命中的少量 openid 批量聚合消费金额与末次消费时间（走索引 IN，避免全表扫描） */
    List<Map<String, Object>> batchConsumeStatsByOpenids(
            @Param("openids") List<String> openids,
            @Param("shopId") Integer shopId,
            @Param("allShops") Boolean allShops);

    /** 仅对当前分页命中的少量 openid 批量统计邀请注册人数 */
    List<Map<String, Object>> batchInviteCountsByOpenids(@Param("openids") List<String> openids);

    /** 仅对当前分页命中的少量 openid 批量统计当前可用优惠券数 */
    List<Map<String, Object>> batchAvailableCouponCountsByOpenids(@Param("openids") List<String> openids);

    /** 增加本金（正数）：principal_balance 与 balance（总余额）同额增加 */
    int addBalance(@Param("userId") Integer userId, @Param("amount") BigDecimal amount);

    /** 增加赠送金（正数）：gift_balance 与 balance 同额增加 */
    int addGiftBalance(@Param("userId") Integer userId, @Param("amount") BigDecimal amount);

    /** 同时增加本金与赠送金；balance 增加 principal+gift */
    int addBalanceAndGift(@Param("userId") Integer userId,
                          @Param("principal") BigDecimal principal,
                          @Param("gift") BigDecimal gift);

    /**
     * 仅从本金扣减（正数 amount）；principal_balance 与 balance 同额减少。
     */
    int subtractBalanceIfEnough(@Param("userId") Integer userId, @Param("amount") BigDecimal amount);

    /** 仅从赠送金列扣减（正数 amount） */
    int subtractGiftBalanceIfEnough(@Param("userId") Integer userId, @Param("amount") BigDecimal amount);

    /**
     * 按已算好的本金/赠送金扣减额同时扣两列；各参数为正数，且两列当前值分别充足。
     */
    int subtractBalanceSplitIfEnough(@Param("userId") Integer userId,
                                   @Param("principal") BigDecimal principal,
                                   @Param("gift") BigDecimal gift);

    /**
     * 将 {@code balance} 校对为 {@code principal_balance + gift_balance}（两位小数），用于充值入账后纠偏。
     * @return 影响行数（正常为 1）
     */
    int reconcileUserBalanceTotal(@Param("userId") Integer userId);

    /** 按主键单行加排他锁读取用户 */
    User selectByIdForUpdate(@Param("id") Integer id);

    /** 按主键集合升序加排他锁读取用户列表（调用方传入去重 ID 列表，SQL 强制 ORDER BY id ASC FOR UPDATE） */
    List<User> selectUsersByIdsForUpdate(@Param("ids") List<Integer> ids);

    /** 按手机号升序加排他锁读取匹配用户列表 */
    List<User> selectByPhoneForUpdate(@Param("phone") String phone);

    /** 按 openid 升序加排他锁读取匹配用户列表 */
    List<User> selectByOpenidForUpdate(@Param("openid") String openid);

    /** 原子增加活跃主账号积分（要求 points >= 0 且账号未合并） */
    int addPoints(@Param("userId") Integer userId, @Param("points") Integer points);

    /** 条件原子扣减活跃主账号积分（要求当前积分充足且账号未合并） */
    int subtractPointsIfEnough(@Param("userId") Integer userId, @Param("points") Integer points);

    /**
     * 合并副账号墓碑化与资产清零：必须在主账号继承手机号前执行，
     * 将副账号 phone 置为 SQL NULL、balance/principal_balance/gift_balance/points 置零，
     * 保留历史 openid，并写入 merged_into_user_id 与 merged_at（仅当副账号当前未合并时生效）。
     */
    int tombstoneMergedSecondaryUser(@Param("secondaryId") Integer secondaryId,
                                     @Param("primaryId") Integer primaryId,
                                     @Param("mergedAt") Date mergedAt);

    /**
     * 将被合并副账号的本金、赠送金、积分与缺失身份属性（phone/openid）原子合入活跃主账号：
     * 先计算 balance 再更新 principal_balance 与 gift_balance；若主账号自身已有非空 openid/phone 则保持不变。
     */
    int applyMergedAssetsAndIdentityToPrimary(@Param("primaryId") Integer primaryId,
                                              @Param("addPrincipal") BigDecimal addPrincipal,
                                              @Param("addGift") BigDecimal addGift,
                                              @Param("addPoints") Integer addPoints,
                                              @Param("phone") String phone,
                                              @Param("openid") String openid);
    Long selectMemberPhoneEpoch(@Param("phoneKey") String phoneKey);
    void advanceMemberPhoneEpoch(@Param("phoneKey") String phoneKey);
    long selectMemberPhonePreviousEpochForUpdate(@Param("phoneKey") String phoneKey);
}
