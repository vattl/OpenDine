package com.lanf.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.lanf.entity.MemberRecharge;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 会员充值流水：微信预下单、支付回调、后台充值、C 端分页查询。
 */
public interface IMemberRechargeService extends IService<MemberRecharge> {

    /**
     * 创建微信渠道待支付充值流水。{@code giftAmountYuan} 为活动赠送（用户不付微信），支付成功时与实付一并入账余额。
     */
    Long createAuthorizedPendingWechat(String physicalOpenid, String orderNo, Integer shopId,
                                       BigDecimal amount, BigDecimal gift);

    Long createPendingWechat(Integer userId, String openid, String orderNo, Integer shopId,
                             BigDecimal rechargeAmountYuan, BigDecimal giftAmountYuan);

    void updateOrderNo(String oldOrderNo, String newOrderNo);

    boolean markSuccessWechat(String orderNo, String transactionId, Date payTime);

    void markCancelledById(Long id);

    void markCancelledByOrderNo(String orderNo);

    /**
     * 微信充值回调权威结算命令：在单一事务中完成主账号识别加锁、门店钱包入账、充值流水状态更新与一致性校验。
     * 仅在非事务根边界调用，事务提交后方可向微信发送 SUCCESS ACK。
     */
    void settleWechatRecharge(String rechargeNo, String outTradeNo, Map<String, Object> payment);

    /**
     * 用户取消未支付的微信充值流水（与点餐取消共用参数名 order_no，实为充值商户单号）。
     */
    boolean cancelPendingWechat(String rechargeNo, String openid);

    void recordAdminSuccess(Integer userId, String openid, BigDecimal rechargeAmountYuan, BigDecimal giftAmountYuan, String remark);

    /**
     * 后台人工充值入账流水；{@code shopId} 为操作发生的门店（可为 null，表示历史跨店/总部操作）。
     */
    void recordAdminSuccess(Integer userId, String openid, Integer shopId,
                            BigDecimal rechargeAmountYuan, BigDecimal giftAmountYuan, String remark);

    /** 后台人工充值，并记录由服务端解析的操作员与钱箱班次归属。 */
    void recordAdminSuccess(Integer userId, String openid, Integer shopId, Integer operatorId, Long drawerSessionId,
                            BigDecimal rechargeAmountYuan, BigDecimal giftAmountYuan, String remark);

    /**
     * 后台人工充值或扣减流水（显式记录 biz_type、payment_method、idempotency_key），返回持久化的实体。
     */
    MemberRecharge recordAdminEntry(Integer userId, String openid, Integer shopId, Integer operatorId, Long drawerSessionId,
                                    BigDecimal rechargeAmountYuan, BigDecimal giftAmountYuan,
                                    String bizType, String paymentMethod, String idempotencyKey, String remark);

    /** 按客户端幂等键查询既有流水（可返回 null）。 */
    MemberRecharge findByIdempotencyKey(String idempotencyKey);

    /** 微信支付关单/失败回调时将仍为 pending 的充值单置为 cancelled。 */
    void markClosedByOrderNo(String orderNo);

    /** 按门店营业窗口汇总成功充值，时间范围为左闭右开。 */
    MemberRechargeSummary summarizeSuccessfulByWindow(Integer shopId, Date startInclusive, Date endExclusive);

    /** 按显式钱箱会话归属汇总成功充值。 */
    MemberRechargeSummary summarizeSuccessfulByDrawerSession(Long drawerSessionId);

    IPage<MemberRecharge> pageAuthorizedHistory(String physical, int page, int pageSize, String statusFilter);

    IPage<MemberRecharge> pageByOpenid(String openid, int page, int pageSize, String statusFilter);

    /**
     * 批量补全充值流水关联的会员手机号（基于 user_id / openid 关联 t_user）
     */
    void attachMemberPhones(List<MemberRecharge> records);
}
