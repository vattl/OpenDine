package com.lanf.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.CollectionUtils;
import com.baomidou.mybatisplus.core.toolkit.StringUtils;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.lanf.config.InviteFirstOrderRewardSettings;
import com.lanf.dto.InviteCodeDTO;
import com.lanf.dto.InviteRecordDTO;
import com.lanf.dto.R;
import com.lanf.entity.Coupon;
import com.lanf.entity.InviteRecord;
import com.lanf.entity.Order;
import com.lanf.entity.User;
import com.lanf.mapper.InviteRecordMapper;
import com.lanf.mapper.CouponMapper;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.payment.service.InviteRewardClawbackService;

import com.lanf.service.IOrderService;
import com.lanf.service.InviteService;
import com.lanf.util.OrderNetRevenue;

import com.lanf.service.IUserService;
import cn.hutool.core.util.RandomUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 邀请服务实现类（具体业务逻辑）
 */
@Slf4j
@Service // 标识为Spring管理的Service Bean
@RequiredArgsConstructor // 构造器注入依赖（替代@Autowired）
public class InviteServiceImpl extends ServiceImpl<InviteRecordMapper, InviteRecord> implements InviteService {

    // 注入Mapper层依赖（通过构造器注入，由@RequiredArgsConstructor自动生成构造方法）
    private final InviteRecordMapper inviteRecordMapper;
    private final CouponMapper couponMapper;
    private final UserCouponMapper userCouponMapper;
    private final IUserService UserService;
    private final IOrderService orderService;
    private final InviteFirstOrderRewardSettings inviteFirstOrderRewardSettings;
    private final InviteRewardClawbackService inviteRewardClawbackService;
    @org.springframework.beans.factory.annotation.Autowired
    private com.lanf.service.support.CouponIssuanceService couponIssuanceService;
    @org.springframework.beans.factory.annotation.Autowired
    private com.lanf.security.MemberAssetAccess memberAssetAccess;

    /**
     * 实现：生成/获取用户专属邀请码
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public R<InviteCodeDTO> getInviteCode(String openid) {
        String actor = com.lanf.service.OrderRecordOrigin.actor(com.lanf.service.OrderRecordOrigin.currentRequest());
        if (actor == null || !actor.equals(openid)) return R.fail("原始登录身份无效");
        User user = UserService.getUserByOpenid(openid);
        if (user == null) {
            return R.fail("用户不存在");
        }
        if (user.getMerged_into_user_id() != null) {
            return R.fail("该账号已被合并，无法生成或获取邀请码");
        }
        String previous = inviteRecordMapper.lockCurrentCode(user.getId(),actor);
        if (previous != null && inviteRecordMapper.provenCode(previous,user.getId(),actor)==1) {
            InviteCodeDTO dto = new InviteCodeDTO();
            dto.setInvite_code(previous);
            return R.success(dto);
        }

        // 生成8位字母+数字邀请码（保证唯一）
        String inviteCode;
        int maxRetry = 10; // 最大重试次数（避免死循环）
        int retryCount = 0;

        do {
            // 方案1：纯数字邀请码（用户易记，推荐）
            inviteCode = RandomUtil.randomNumbers(8);

            // 方案2：数字+大小写字母（复杂度高，重复率更低）
            // inviteCode = RandomUtil.randomString(8);

            retryCount++;
            // 双重校验：邀请码非空 + 数据库不存在 + 未超过最大重试次数
            if (retryCount > maxRetry) {
                // 重试次数耗尽，抛出异常或返回默认值（根据业务处理）
                throw new RuntimeException("生成邀请码失败，已超过最大重试次数");
            }
        } while (UserService.selectByInvite_code(inviteCode) != null);

        if (inviteRecordMapper.replaceInviteCode(user.getId(),actor,previous,inviteCode)!=1
                || inviteRecordMapper.recordCodeOrigin(inviteCode,actor,user.getId())!=1) {
            throw new IllegalStateException("邀请码签发失败");
        }
        InviteCodeDTO dto=new InviteCodeDTO();
        dto.setInvite_code(inviteCode);
        return R.success(dto);
    }

    @Override
    @Transactional(rollbackFor=Exception.class)
    public void registerVerifiedInvitation(String code,String invitee) {
        if (!org.springframework.util.StringUtils.hasText(code) || !org.springframework.util.StringUtils.hasText(invitee)) return;
        if (inviteRecordMapper.provenInviter(code,invitee)==null) return;
        String nonce=UUID.randomUUID().toString();
        inviteRecordMapper.insertProvenRegistration(code,invitee,nonce);
        Long event=inviteRecordMapper.registrationForReward(code,invitee,nonce);
        if (event!=null) couponIssuanceService.grantVerifiedInviteReward(event,code,invitee);
    }

    /**
     * 实现：获取用户邀请记录
     */
    @Override
    public R<List<InviteRecordDTO>> getInviteRecords(String openid) {

        if (!openid.equals(com.lanf.service.OrderRecordOrigin.actor(com.lanf.service.OrderRecordOrigin.currentRequest()))) {
            return R.fail("原始登录身份无效");
        }
        List<InviteRecordDTO> dtoList = inviteRecordMapper.listOwnProven(openid,false).stream().map(record -> {
            InviteRecordDTO dto = new InviteRecordDTO();
            dto.setId(record.getId());
            dto.setStatus(record.getStatus());
            dto.setName("受邀好友");
            dto.setCreate_time(record.getCreate_time());
            return dto;
        }).collect(Collectors.toList());
        return R.success(dtoList);
    }

    /**
     * 获取用户奖励记录：邀请人为 openid，且已发过注册奖（{@code reward_time}）或首单余额返现（{@code first_order_reward_time}）。
     * 若同一条邀请记录两种奖励都有，拆成两行（注册礼 + 首单返现），返现行 {@code reward_type=first_order_balance}，
     * 列表唯一键见 {@link InviteRecordDTO#getReward_row_uid()}。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public R<List<InviteRecordDTO>> getRewardRecords(String openid) {
        if (openid == null || openid.trim().isEmpty()) {
            return R.success(Collections.emptyList());
        }
        if (!openid.equals(com.lanf.service.OrderRecordOrigin.actor(com.lanf.service.OrderRecordOrigin.currentRequest()))) {
            return R.fail("原始登录身份无效");
        }
        memberAssetAccess.requireOwner(openid);
        List<InviteRecord> records = inviteRecordMapper.listOwnProven(openid,true);
        if (CollectionUtils.isEmpty(records)) {
            return R.success(Collections.emptyList());
        }
        List<InviteRecordDTO> dtoList = records.stream().map(record -> {
            InviteRecordDTO dto = new InviteRecordDTO();
            dto.setId(record.getId());
            dto.setStatus(record.getStatus());
            dto.setCreate_time(record.getCreate_time());
            dto.setReward_time(record.getReward_time());
            dto.setReward_id(record.getReward_id());
            dto.setReward_type(record.getReward_type());

            dto.setFirst_order_reward_amount(record.getFirst_order_reward_amount());
            dto.setFirst_order_reward_time(record.getFirst_order_reward_time());

            // reward_type=coupon 时根据 reward_id 查 t_coupon，返回优惠券名称与折扣
            if ("coupon".equals(record.getReward_type()) && record.getReward_id() != null) {
                Coupon coupon = couponMapper.selectById(record.getReward_id());
                if (coupon != null) {
                    dto.setCoupon_name(coupon.getCoupon_name());
                    dto.setCoupon_type(coupon.getCoupon_type());
                    dto.setDiscount_value(coupon.getDiscount_value());
                    dto.setMin_amount(coupon.getMin_amount());
                }
            }
            dto.setName("受邀好友");
            return dto;
        }).collect(Collectors.toList());
        return R.success(expandInviteRewardRows(dtoList));
    }

    /**
     * 统一用户券失效时间：优先按 validity_time（小时）计算；为空或<=0时回退主券 end_time。
     */
    /**
     * 实现：被邀请者注册成功后，发放奖励
     */
    @Override
    public void giveReward(String invite_code, String invitee_openid) {
        couponIssuanceService.grantInviteReward(invite_code, invitee_openid);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void tryGrantInviterBalanceForInviteeFirstPaidOrder(Order paidOrder, double paidYuan) {
        if (paidOrder == null || paidYuan <= 0d || Double.isNaN(paidYuan) || !inviteFirstOrderRewardSettings.isEnabled()) {
            return;
        }
        if (paidOrder.getId() == null) {
            return;
        }
        String consumerOpenid = resolveConsumerOpenid(paidOrder);
        if (StringUtils.isBlank(consumerOpenid)) {
            return;
        }
        Order earliest = orderService.getOne(
                new LambdaQueryWrapper<Order>()
                        .eq(Order::getTransac_status, "success")
                        .and(w -> w.eq(Order::getOpenid, consumerOpenid).or().eq(Order::getPay_openid, consumerOpenid))
                        .orderByAsc(Order::getPay_time)
                        .orderByAsc(Order::getId)
                        .last("LIMIT 1"));
        if (earliest == null || !paidOrder.getId().equals(earliest.getId())) {
            return;
        }
        InviteRecord record = getOne(
                new LambdaQueryWrapper<InviteRecord>()
                        .eq(InviteRecord::getInvitee_openid, consumerOpenid)
                        .eq(InviteRecord::getStatus, 1)
                        .isNull(InviteRecord::getFirst_order_reward_time)
                        .orderByAsc(InviteRecord::getCreate_time)
                        .last("LIMIT 1"));
        if (record == null) {
            return;
        }
        User inviter = UserService.getUserByOpenid(record.getInviter_openid());
        if (inviter == null || inviter.getId() == null) {
            log.warn("邀请首单余额返利：邀请人不存在 inviterOpenid={}", record.getInviter_openid());
            return;
        }
        double pct = inviteFirstOrderRewardSettings.getRewardPercent();
        BigDecimal rewardBd = computeInviteRewardIntegerYuan(paidYuan, pct);
        Date now = new Date();
        LambdaUpdateWrapper<InviteRecord> uw = new LambdaUpdateWrapper<InviteRecord>()
                .eq(InviteRecord::getId, record.getId())
                .isNull(InviteRecord::getFirst_order_reward_time)
                .set(InviteRecord::getFirst_order_reward_amount, rewardBd.doubleValue())
                .set(InviteRecord::getFirst_order_reward_time, now)
                .set(InviteRecord::getFirst_order_no, paidOrder.getOrder_no());
        int rows = inviteRecordMapper.update(null, uw);
        if (rows != 1) {
            return;
        }
        if (rewardBd.compareTo(BigDecimal.ZERO) <= 0) {
            log.info("邀请首单余额返利：折算金额为0，仅标记记录 inviteRecordId={} orderNo={}", record.getId(), paidOrder.getOrder_no());
            return;
        }
        boolean ok = UserService.addGiftBalance(inviter.getId(), rewardBd);
        if (!ok) {
            throw new IllegalStateException("邀请首单余额返利加赠送金失败 userId=" + inviter.getId());
        }
        log.info("邀请首单余额返利成功 inviterOpenid={} inviteeOpenid={} orderNo={} paidYuan={} rewardYuan={}",
                record.getInviter_openid(), consumerOpenid, paidOrder.getOrder_no(), paidYuan, rewardBd);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reconcileFirstOrderInviteRewardOnRefund(Order orderAfterRefundUpdate) {
        if (orderAfterRefundUpdate == null || StringUtils.isBlank(orderAfterRefundUpdate.getOrder_no())) {
            return;
        }
        String orderNo = orderAfterRefundUpdate.getOrder_no().trim();
        InviteRecord record =
                inviteRecordMapper.selectByFirstOrderNoForUpdate(orderNo);
        if (record == null) {
            return;
        }

        double totalPaidYuan = orderPayableYuan(orderAfterRefundUpdate);
        if (totalPaidYuan <= 0d) {
            return;
        }
        int totalPaidFen = (int) Math.round(totalPaidYuan * 100d);
        double refundedYuan = orderAfterRefundUpdate.getRefund_amount() != null ? orderAfterRefundUpdate.getRefund_amount() : 0d;
        int refundedFen = (int) Math.round(refundedYuan * 100d);
        int remainingFen = Math.max(0, totalPaidFen - refundedFen);
        double remainingYuan = remainingFen / 100.0;

        boolean effectivelyFullRefund = remainingFen <= 0;
        double pct = inviteFirstOrderRewardSettings.isEnabled() ? inviteFirstOrderRewardSettings.getRewardPercent() : 0d;
        BigDecimal newRewardBd = computeInviteRewardIntegerYuan(remainingYuan, pct);

        BigDecimal oldRewardBd = BigDecimal.valueOf(record.getFirst_order_reward_amount() != null ? record.getFirst_order_reward_amount() : 0d)
                .setScale(0, RoundingMode.HALF_UP);
        BigDecimal deltaBd = newRewardBd.subtract(oldRewardBd);

        User inviter = UserService.getUserByOpenid(record.getInviter_openid());
        if (inviter == null || inviter.getId() == null) {
            throw new IllegalStateException(
                    "邀请首单返现退款冲正失败：邀请人不存在 " + record.getInviter_openid());
        }

        if (deltaBd.compareTo(BigDecimal.ZERO) < 0) {
            BigDecimal claw = deltaBd.negate();
            if (claw.compareTo(BigDecimal.ZERO) > 0) {
                if (!UserService.subtractGiftBalanceIfEnough(inviter.getId(), claw.setScale(2, RoundingMode.HALF_UP))) {
                    inviteRewardClawbackService.recordDebt(
                            record.getId(),
                            inviter.getId(),
                            orderNo,
                            claw);
                    log.warn(
                            "邀请首单返现退款冲正转入持久化待收回队列 "
                                    + "inviteRecordId={} userId={} amountYuan={}",
                            record.getId(), inviter.getId(), claw);
                }
            }
        } else if (deltaBd.compareTo(BigDecimal.ZERO) > 0) {
            if (!UserService.addGiftBalance(inviter.getId(), deltaBd.setScale(2, RoundingMode.HALF_UP))) {
                throw new IllegalStateException(
                        "邀请首单返现退款冲正失败：赠送金增加失败 userId="
                                + inviter.getId() + " amountYuan=" + deltaBd);
            }
        }

        if (effectivelyFullRefund) {
            LambdaUpdateWrapper<InviteRecord> uw = new LambdaUpdateWrapper<InviteRecord>()
                    .eq(InviteRecord::getId, record.getId())
                    .set(InviteRecord::getFirst_order_reward_amount, null)
                    .set(InviteRecord::getFirst_order_no, null);
            if (inviteRecordMapper.update(null, uw) != 1) {
                throw new IllegalStateException("邀请首单返现退款冲正记录更新失败");
            }
            log.info("邀请首单返现退款冲正：全单退款，已收回返现并取消首单资格 inviteRecordId={} orderNo={} revokeYuan={}",
                    record.getId(), orderNo, oldRewardBd);
        } else {
            record.setFirst_order_reward_amount(newRewardBd.doubleValue());
            if (inviteRecordMapper.updateById(record) != 1) {
                throw new IllegalStateException("邀请首单返现退款冲正记录更新失败");
            }
            log.info("邀请首单返现退款冲正：部分退款 inviteRecordId={} orderNo={} remainingYuan={} newRewardYuan={} deltaYuan={}",
                    record.getId(), orderNo, remainingYuan, newRewardBd, deltaBd);
        }
    }

    /** 与营业额一致（不含已退）：sett - discount + service - pay_amount_gift；退款在冲正逻辑中另减 */
    private static double orderPayableYuan(Order o) {
        return OrderNetRevenue.storeLineBeforeRefundYuan(o);
    }

    /** 返现整数元，四舍五入 */
    private static BigDecimal computeInviteRewardIntegerYuan(double paidYuan, double pct) {
        if (paidYuan <= 0d || Double.isNaN(paidYuan) || pct <= 0d || Double.isNaN(pct)) {
            return BigDecimal.ZERO;
        }
        return BigDecimal.valueOf(paidYuan)
                .multiply(BigDecimal.valueOf(pct))
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP);
    }

    private static String resolveConsumerOpenid(Order paidOrder) {
        if (paidOrder.getOpenid() != null && !paidOrder.getOpenid().trim().isEmpty()) {
            return paidOrder.getOpenid().trim();
        }
        if (paidOrder.getPay_openid() != null && !paidOrder.getPay_openid().trim().isEmpty()) {
            return paidOrder.getPay_openid().trim();
        }
        return null;
    }

    /**
     * 将「一条邀请记录」展开为奖励列表行：同时有注册礼与首单返现时拆两行，并为返现行标注 {@code reward_type=first_order_balance}。
     */
    private static List<InviteRecordDTO> expandInviteRewardRows(List<InviteRecordDTO> rows) {
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        List<InviteRecordDTO> out = new ArrayList<>(rows.size() * 2);
        for (InviteRecordDTO dto : rows) {
            String base = dto.getId() != null ? String.valueOf(dto.getId()) : "noid";
            boolean hasReg = dto.getReward_time() != null;
            boolean hasCash = dto.getFirst_order_reward_time() != null;
            if (hasReg && hasCash) {
                InviteRecordDTO reg = cloneInviteRecordDto(dto);
                stripFirstOrderCashbackFields(reg);
                reg.setReward_row_uid(base + "-reg");
                out.add(reg);
                InviteRecordDTO cash = cloneInviteRecordDto(dto);
                stripRegisterRewardFields(cash);
                cash.setReward_type("first_order_balance");
                cash.setReward_row_uid(base + "-cash");
                out.add(cash);
            } else {
                dto.setReward_row_uid(base + "-full");
                if (hasCash && !hasReg) {
                    dto.setReward_type("first_order_balance");
                }
                out.add(dto);
            }
        }
        out.sort(Comparator.comparing(InviteServiceImpl::rewardRowSortTime).reversed());
        return out;
    }

    private static Date rewardRowSortTime(InviteRecordDTO d) {
        Date fb = d.getCreate_time() != null ? d.getCreate_time() : new Date(0L);
        String uid = d.getReward_row_uid();
        if (uid != null && uid.endsWith("-reg")) {
            return d.getReward_time() != null ? d.getReward_time() : fb;
        }
        if (uid != null && uid.endsWith("-cash")) {
            return d.getFirst_order_reward_time() != null ? d.getFirst_order_reward_time() : fb;
        }
        Date m = laterOfNullable(d.getReward_time(), d.getFirst_order_reward_time());
        return m != null ? m : fb;
    }

    private static Date laterOfNullable(Date a, Date b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.after(b) ? a : b;
    }

    private static InviteRecordDTO cloneInviteRecordDto(InviteRecordDTO src) {
        InviteRecordDTO d = new InviteRecordDTO();
        BeanUtils.copyProperties(src, d);
        return d;
    }

    private static void stripFirstOrderCashbackFields(InviteRecordDTO d) {
        d.setFirst_order_reward_amount(null);
        d.setFirst_order_reward_time(null);
        d.setFirst_order_no(null);
    }

    private static void stripRegisterRewardFields(InviteRecordDTO d) {
        d.setReward_time(null);
        d.setReward_id(null);
        d.setReward_type(null);
        d.setCoupon_name(null);
        d.setCoupon_type(null);
        d.setDiscount_value(null);
        d.setMin_amount(null);
    }

}
