package com.lanf.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.lanf.common.ApiException;
import com.lanf.entity.MemberRecharge;
import com.lanf.entity.ShopMemberWallet;
import com.lanf.entity.User;
import com.lanf.mapper.MemberRechargeMapper;
import com.lanf.mapper.ShopMemberWalletMapper;
import com.lanf.mapper.UserMapper;
import com.lanf.payment.channel.wechat.WechatMerchantKeyStore;
import com.lanf.payment.support.PaymentMerchantNoUtil;
import com.lanf.service.IMemberRechargeService;
import com.lanf.service.IShopMemberWalletService;
import com.lanf.service.IUserService;
import com.lanf.service.MemberRechargeSummary;
import com.lanf.service.support.MemberAssetCoordinator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

@Service
public class MemberRechargeServiceImpl extends ServiceImpl<MemberRechargeMapper, MemberRecharge> implements IMemberRechargeService {

    @Autowired
    private MemberAssetCoordinator assetCoordinator;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private IUserService userService;

    @Autowired
    private IShopMemberWalletService shopMemberWalletService;

    @Autowired
    private ShopMemberWalletMapper shopMemberWalletMapper;

    @Autowired
    private WechatMerchantKeyStore merchantKeyStore;

    private void requireDependencies() {
        if (assetCoordinator == null || userMapper == null || userService == null
                || shopMemberWalletService == null || shopMemberWalletMapper == null
                || merchantKeyStore == null || baseMapper == null) {
            throw new IllegalStateException("MemberRechargeServiceImpl mandatory settlement dependencies are not fully initialized");
        }
    }

    @Override
    public void settleWechatRecharge(String rechargeNo, String outTradeNo, Map<String, Object> payment) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("settleWechatRecharge must be the transaction root and cannot be invoked within an outer transaction");
        }
        requireDependencies();
        assetCoordinator.executeInTransactionWithRetry(attempt -> {
            applyWechatRecharge(rechargeNo, outTradeNo, payment);
            return null;
        });
    }

    private void applyWechatRecharge(String rechargeNo, String outTradeNo, Map<String, Object> payment) {
        require(StringUtils.hasText(rechargeNo) && StringUtils.hasText(outTradeNo) && payment != null);
        require(outTradeNo.equals(payment.get("out_trade_no"))
                && rechargeNo.equals(PaymentMerchantNoUtil.parseOrderNoFromOutTradeNo(outTradeNo)));
        require("SUCCESS".equals(payment.get("trade_state")));

        // 1. Unlocked discovery to identify recharge owner without taking row lock first
        MemberRecharge discovered = baseMapper.selectOne(new QueryWrapper<MemberRecharge>()
                .eq("order_no", rechargeNo));
        require(discovered != null);
        require("wechat".equals(discovered.getChannel()));
        require(discovered.getUser_id() != null && discovered.getUser_id() > 0
                && StringUtils.hasText(discovered.getOpenid())
                && discovered.getShop_id() != null && discovered.getShop_id() > 0);

        // 2. Discover and lock canonical active primary user first (ordered ascending ID locks)
        User canonicalUser = assetCoordinator.lockCanonicalUserForCredit(userMapper, discovered.getUser_id());
        require(canonicalUser != null && canonicalUser.getId() != null);
        Integer canonicalUserId = canonicalUser.getId();

        // 3. Lock shop member wallet next under canonical user ID
        ShopMemberWallet wallet = shopMemberWalletMapper.selectByUserAndShopForUpdate(canonicalUserId, discovered.getShop_id());

        // 4. Lock recharge row FOR UPDATE last
        MemberRecharge row = baseMapper.selectByOrderNoForUpdate(rechargeNo);
        require(row != null);
        require("wechat".equals(row.getChannel()));

        // 5. Re-read under lock: detect if owner was redirected to unacquired user
        if (!row.getUser_id().equals(discovered.getUser_id()) && !row.getUser_id().equals(canonicalUserId)) {
            throw new MemberAssetCoordinator.OwnershipChainChangedException(
                    "Recharge user_id changed to unacquired owner: discovered=" + discovered.getUser_id()
                            + ", locked=" + row.getUser_id() + ", canonical=" + canonicalUserId);
        }
        require(discovered.getShop_id().equals(row.getShop_id()));
        require(discovered.getOpenid().equals(row.getOpenid()));
        require(same(discovered.getRecharge_amount(), row.getRecharge_amount())
                && same(discovered.getGift_amount(), row.getGift_amount())
                && same(discovered.getTotal_amount(), row.getTotal_amount()));

        BigDecimal principal = exactMoney(row.getRecharge_amount());
        BigDecimal gift = exactMoney(row.getGift_amount());
        require(principal.signum() > 0 && gift.signum() >= 0
                && exactMoney(row.getTotal_amount()).compareTo(principal.add(gift)) == 0);

        Object amountObject = payment.get("amount");
        require(amountObject instanceof Map);
        Map<?, ?> amount = (Map<?, ?>) amountObject;
        Object total = amount.get("total");
        require(total instanceof Number && new BigDecimal(total.toString()).compareTo(principal.movePointRight(2)) == 0);
        require(!amount.containsKey("currency") || "CNY".equals(amount.get("currency")));

        validateRechargeMerchant(row.getShop_id(), payment);

        // Validate callback payer against original immutable payment identity
        Object payer = payment.get("payer");
        if (payer != null) {
            require(payer instanceof Map && row.getOpenid().equals(((Map<?, ?>) payer).get("openid")));
        }

        String transaction = requiredText(payment.get("transaction_id"));
        Date paidAt = strictPayTime(requiredText(payment.get("success_time")));

        // Duplicate replay idempotency check
        if ("success".equals(row.getStatus())) {
            require(transaction.equals(row.getTransaction_id())
                    && row.getPay_time() != null
                    && row.getPay_time().equals(paidAt));
            return;
        }
        require("pending".equals(row.getStatus()) && !StringUtils.hasText(row.getTransaction_id()));

        BigDecimal bp = exactMoney(canonicalUser.getPrincipal_balance());
        BigDecimal bg = exactMoney(canonicalUser.getGift_balance());
        require(bp.signum() >= 0 && bg.signum() >= 0 && exactMoney(canonicalUser.getBalance()).compareTo(bp.add(bg)) == 0);

        BigDecimal wp = wallet == null ? BigDecimal.ZERO : nonnegative(wallet.getPrincipal_balance());
        BigDecimal wg = wallet == null ? BigDecimal.ZERO : nonnegative(wallet.getGift_balance());
        BigDecimal cp = wallet == null ? BigDecimal.ZERO : nonnegative(wallet.getTotal_recharge_principal());
        BigDecimal cg = wallet == null ? BigDecimal.ZERO : nonnegative(wallet.getTotal_recharge_gift());

        require(userService.addBalanceAndGift(canonicalUserId, principal, gift));
        User after = userMapper.selectById(canonicalUserId);
        require(after != null
                && same(after.getPrincipal_balance(), bp.add(principal))
                && same(after.getGift_balance(), bg.add(gift))
                && same(after.getBalance(), bp.add(bg).add(principal).add(gift)));

        shopMemberWalletService.addBalance(canonicalUserId, row.getShop_id(), principal, gift);
        ShopMemberWallet afterWallet = shopMemberWalletMapper.selectByUserAndShopForUpdate(canonicalUserId, row.getShop_id());
        require(afterWallet != null
                && canonicalUserId.equals(afterWallet.getUser_id())
                && row.getShop_id().equals(afterWallet.getShop_id())
                && same(afterWallet.getPrincipal_balance(), wp.add(principal))
                && same(afterWallet.getGift_balance(), wg.add(gift))
                && same(afterWallet.getTotal_recharge_principal(), cp.add(principal))
                && same(afterWallet.getTotal_recharge_gift(), cg.add(gift)));

        int changed = baseMapper.update(
                null,
                new UpdateWrapper<MemberRecharge>()
                        .eq("id", row.getId())
                        .eq("status", "pending")
                        .set("status", "success")
                        .set("transaction_id", transaction)
                        .set("pay_time", paidAt)
                        .set("user_id", canonicalUserId)
        );
        require(changed == 1);

        MemberRecharge settled = baseMapper.selectById(row.getId());
        require(settled != null
                && "success".equals(settled.getStatus())
                && transaction.equals(settled.getTransaction_id())
                && paidAt.equals(settled.getPay_time())
                && canonicalUserId.equals(settled.getUser_id())
                && row.getOpenid().equals(settled.getOpenid())
                && same(settled.getRecharge_amount(), principal)
                && same(settled.getGift_amount(), gift)
                && same(settled.getTotal_amount(), principal.add(gift)));
    }

    private void validateRechargeMerchant(Integer shopId, Map<String, Object> payment) {
        WechatMerchantKeyStore.ResolvedMerchant merchant = merchantKeyStore.resolveForPay(shopId, "1", null);
        require(merchant != null && merchant.dbShopId != null
                && (merchant.dbShopId == com.lanf.payment.config.PaymentConfigCache.GLOBAL_SHOP_ID
                    || merchant.dbShopId.equals(shopId))
                && requiredText(payment.get("mchid")).equals(merchant.mchId)
                && requiredText(payment.get("appid")).equals(merchant.appId));
    }

    private static void require(boolean condition) {
        if (!condition) throw new IllegalStateException("Wechat recharge settlement rejected");
    }

    private static String requiredText(Object value) {
        require(value instanceof String && StringUtils.hasText((String) value) && value.equals(((String) value).trim()));
        return (String) value;
    }

    private static BigDecimal exactMoney(BigDecimal value) {
        require(value != null);
        try {
            return value.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new IllegalStateException("Wechat recharge settlement rejected: money scale mismatch");
        }
    }

    private static BigDecimal nonnegative(BigDecimal value) {
        BigDecimal n = exactMoney(value);
        require(n.signum() >= 0);
        return n;
    }

    private static boolean same(BigDecimal actual, BigDecimal expected) {
        return exactMoney(actual).compareTo(exactMoney(expected)) == 0;
    }

    private static Date strictPayTime(String value) {
        try {
            return Date.from(java.time.OffsetDateTime.parse(value).toInstant());
        } catch (java.time.DateTimeException invalidIso) {
            try {
                java.time.format.DateTimeFormatter format = java.time.format.DateTimeFormatter.ofPattern("uuuuMMddHHmmss")
                        .withResolverStyle(java.time.format.ResolverStyle.STRICT);
                return Date.from(java.time.LocalDateTime.parse(value, format).atZone(java.time.ZoneId.systemDefault()).toInstant());
            } catch (java.time.DateTimeException invalidLegacy) {
                throw new IllegalStateException("Wechat recharge settlement rejected: invalid pay_time format");
            }
        }
    }

    private static BigDecimal nz(BigDecimal v) {
        if (v == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    @Autowired private com.lanf.security.MemberAssetAccess memberAssets;

    @Override
    public Long createAuthorizedPendingWechat(String physical, String orderNo, Integer shopId,
                                             BigDecimal amount, BigDecimal gift) {
        return assetCoordinator.executeInTransactionWithRetry(attempt -> {
            int ownerId = memberAssets.requireOwner(physical);
            return createPending(ownerId, physical, orderNo, shopId, amount, gift, true);
        });
    }

    @Override
    public Long createPendingWechat(Integer userId, String openid, String orderNo, Integer shopId,
                                    BigDecimal rechargeAmountYuan, BigDecimal giftAmountYuan) {
        return createPending(userId, openid, orderNo, shopId, rechargeAmountYuan, giftAmountYuan, false);
    }

    private Long createPending(Integer userId, String openid, String orderNo, Integer shopId,
                               BigDecimal rechargeAmountYuan, BigDecimal giftAmountYuan, boolean authorizedOwner) {
        if(assetCoordinator==null||userMapper==null||baseMapper==null)throw new IllegalStateException("充值发起依赖未初始化");
        if(userId==null||userId<=0||!StringUtils.hasText(openid)||!StringUtils.hasText(orderNo)||shopId==null||shopId<=0)
            throw new ApiException(400,"INVALID_RECHARGE_IDENTITY","充值发起身份及门店无效");
        final BigDecimal r,g;
        try {
            r=rechargeAmountYuan.setScale(2,RoundingMode.UNNECESSARY);
            g=(giftAmountYuan==null?BigDecimal.ZERO:giftAmountYuan).setScale(2,RoundingMode.UNNECESSARY);
            if(r.signum()<=0||g.signum()<0)throw new ArithmeticException();
            r.movePointRight(2).intValueExact();g.movePointRight(2).intValueExact();r.add(g).movePointRight(2).intValueExact();
        } catch(RuntimeException invalid) {throw new ApiException(400,"INVALID_RECHARGE_AMOUNTS","充值金额必须为正数精确分金额且不得溢出");}
        return assetCoordinator.executeInTransactionWithRetry(attempt->{
            User active=assetCoordinator.lockActiveUserForDebit(userMapper,userId);
            MemberRecharge existing=baseMapper.selectOne(new QueryWrapper<MemberRecharge>().eq("order_no",orderNo.trim()).last("LIMIT 1 FOR UPDATE"));
            if(existing!=null) {
                if(!userId.equals(existing.getUser_id())||!openid.trim().equals(existing.getOpenid())||!shopId.equals(existing.getShop_id())
                        ||!"wechat".equals(existing.getChannel())||!"pending".equals(existing.getStatus())
                        ||r.compareTo(existing.getRecharge_amount())!=0||g.compareTo(existing.getGift_amount())!=0)
                    throw new ApiException(409,"RECHARGE_REQUEST_CONFLICT","既有充值申请身份或金额冲突");
                return existing.getId(); // Verified pre-merge pending request replay remains valid.
            }
            if(active==null||(!authorizedOwner && !openid.trim().equals(active.getOpenid())))
                throw new ApiException(409,"MEMBER_RECHARGE_INITIATION_FORBIDDEN","原账号已合并或充值身份不一致，禁止新建充值申请");
            MemberRecharge m=new MemberRecharge();m.setUser_id(userId);m.setOpenid(openid.trim());m.setOrder_no(orderNo.trim());m.setShop_id(shopId);
            m.setChannel("wechat");m.setBiz_type(MemberRecharge.BIZ_TYPE_RECHARGE);m.setPayment_method(MemberRecharge.PAYMENT_METHOD_WECHAT);
            m.setStatus("pending");m.setRecharge_amount(r);m.setGift_amount(g);m.setTotal_amount(r.add(g));
            if(!save(m)||m.getId()==null)throw new IllegalStateException("充值申请写入失败");
            return m.getId();
        });
    }

    @Override
    public void updateOrderNo(String oldOrderNo, String newOrderNo) {
        if (!StringUtils.hasText(oldOrderNo) || !StringUtils.hasText(newOrderNo) || oldOrderNo.equals(newOrderNo)) {
            return;
        }
        update(new UpdateWrapper<MemberRecharge>().set("order_no", newOrderNo).eq("order_no", oldOrderNo));
    }

    @Override
    public boolean markSuccessWechat(String orderNo, String transactionId, Date payTime) {
        if (!StringUtils.hasText(orderNo)) {
            return false;
        }
        return update(new UpdateWrapper<MemberRecharge>()
                .set("status", "success")
                .set("transaction_id", transactionId)
                .set("pay_time", payTime)
                .eq("order_no", orderNo)
                .eq("status", "pending"));
    }

    @Override
    public void markCancelledById(Long id) {
        if (id == null) {
            return;
        }
        update(new UpdateWrapper<MemberRecharge>().set("status", "cancelled").eq("id", id).eq("status", "pending"));
    }

    @Override
    public void markCancelledByOrderNo(String orderNo) {
        if (!StringUtils.hasText(orderNo)) {
            return;
        }
        update(new UpdateWrapper<MemberRecharge>()
                .set("status", "cancelled")
                .eq("order_no", orderNo.trim())
                .eq("channel", "wechat")
                .eq("status", "pending"));
    }

    @Override
    public void markClosedByOrderNo(String orderNo) {
        markCancelledByOrderNo(orderNo);
    }

    @Override
    public MemberRecharge findByIdempotencyKey(String idempotencyKey) {
        if (!StringUtils.hasText(idempotencyKey) || baseMapper == null) {
            return null;
        }
        return baseMapper.selectOne(new QueryWrapper<MemberRecharge>()
                .eq("idempotency_key", idempotencyKey.trim())
                .last("LIMIT 1 FOR UPDATE"));
    }

    @Override
    public boolean cancelPendingWechat(String rechargeNo, String openid) {
        if (!StringUtils.hasText(rechargeNo) || !StringUtils.hasText(openid)) {
            return false;
        }
        return update(new UpdateWrapper<MemberRecharge>()
                .set("status", "cancelled")
                .eq("order_no", rechargeNo.trim())
                .eq("openid", openid.trim())
                .eq("channel", "wechat")
                .eq("status", "pending"));
    }

    @Override
    public void recordAdminSuccess(Integer userId, String openid, BigDecimal rechargeAmountYuan, BigDecimal giftAmountYuan, String remark) {
        recordAdminSuccess(userId, openid, null, rechargeAmountYuan, giftAmountYuan, remark);
    }

    @Override
    public void recordAdminSuccess(Integer userId, String openid, Integer shopId,
                                   BigDecimal rechargeAmountYuan, BigDecimal giftAmountYuan, String remark) {
        recordAdminSuccess(userId, openid, shopId, null, null, rechargeAmountYuan, giftAmountYuan, remark);
    }

    @Override
    public void recordAdminSuccess(Integer userId, String openid, Integer shopId, Integer operatorId, Long drawerSessionId,
                                   BigDecimal rechargeAmountYuan, BigDecimal giftAmountYuan, String remark) {
        BigDecimal r = nz(rechargeAmountYuan);
        BigDecimal g = nz(giftAmountYuan);
        boolean isDeduct = r.compareTo(BigDecimal.ZERO) < 0 || g.compareTo(BigDecimal.ZERO) < 0;
        String inferredBizType = isDeduct ? MemberRecharge.BIZ_TYPE_ADMIN_DEDUCT : MemberRecharge.BIZ_TYPE_RECHARGE;
        String defaultPayMethod = isDeduct ? null : MemberRecharge.PAYMENT_METHOD_OTHER;
        recordAdminEntry(userId, openid, shopId, operatorId, drawerSessionId,
                rechargeAmountYuan, giftAmountYuan, inferredBizType, defaultPayMethod, null, remark);
    }

    @Override
    public MemberRecharge recordAdminEntry(Integer userId, String openid, Integer shopId, Integer operatorId, Long drawerSessionId,
                                           BigDecimal rechargeAmountYuan, BigDecimal giftAmountYuan,
                                           String bizType, String paymentMethod, String idempotencyKey, String remark) {
        BigDecimal r = nz(rechargeAmountYuan);
        BigDecimal g = nz(giftAmountYuan);
        if (r.compareTo(BigDecimal.ZERO) < 0 && g.compareTo(BigDecimal.ZERO) > 0) {
            throw new ApiException(400, "INVALID_RECHARGE_AMOUNTS", "后台扣减不可同时为负本金与正赠送金");
        }
        if (r.compareTo(BigDecimal.ZERO) > 0 && g.compareTo(BigDecimal.ZERO) < 0) {
            g = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal total = r.add(g).setScale(2, RoundingMode.HALF_UP);
        boolean negativeEntry = r.compareTo(BigDecimal.ZERO) < 0 || g.compareTo(BigDecimal.ZERO) < 0 || total.compareTo(BigDecimal.ZERO) < 0;
        String resolvedBizType = StringUtils.hasText(bizType)
                ? bizType.trim().toUpperCase(Locale.ROOT)
                : (negativeEntry ? MemberRecharge.BIZ_TYPE_ADMIN_DEDUCT : MemberRecharge.BIZ_TYPE_RECHARGE);
        String resolvedPaymentMethod = StringUtils.hasText(paymentMethod)
                ? paymentMethod.trim().toUpperCase(Locale.ROOT)
                : (MemberRecharge.BIZ_TYPE_RECHARGE.equals(resolvedBizType) ? MemberRecharge.PAYMENT_METHOD_OTHER : null);
        String resolvedKey = StringUtils.hasText(idempotencyKey) ? idempotencyKey.trim() : null;

        MemberRecharge m = new MemberRecharge();
        m.setUser_id(userId);
        m.setOpenid(openid);
        m.setOrder_no(null);
        m.setShop_id(shopId);
        m.setOperator_id(operatorId);
        m.setDrawer_session_id(drawerSessionId);
        m.setChannel("admin");
        m.setBiz_type(resolvedBizType);
        m.setPayment_method(resolvedPaymentMethod);
        m.setIdempotency_key(resolvedKey);
        m.setStatus("success");
        m.setRecharge_amount(r);
        m.setGift_amount(g);
        m.setTotal_amount(total);
        m.setTransaction_id(null);
        m.setPay_time(new Date());
        m.setRemark(remark);
        if (!save(m)) {
            throw new ApiException(500, "RECHARGE_RECORD_SAVE_FAILED", "保存储值记录失败");
        }
        return m;
    }

    @Override
    public MemberRechargeSummary summarizeSuccessfulByWindow(Integer shopId, Date startInclusive, Date endExclusive) {
        if (shopId == null || startInclusive == null || endExclusive == null) {
            return MemberRechargeSummary.empty();
        }
        return fromAggregate(baseMapper.summarizeSuccessfulByWindow(shopId, startInclusive, endExclusive));
    }

    @Override
    public MemberRechargeSummary summarizeSuccessfulByDrawerSession(Long drawerSessionId) {
        if (drawerSessionId == null) {
            return MemberRechargeSummary.empty();
        }
        return fromAggregate(baseMapper.summarizeSuccessfulByDrawerSession(drawerSessionId));
    }

    private static MemberRechargeSummary fromAggregate(Map<String, Object> aggregate) {
        if (aggregate == null || aggregate.isEmpty()) {
            return MemberRechargeSummary.empty();
        }
        return new MemberRechargeSummary(
                number(aggregate.get("success_count")).longValue(),
                toFen(decimal(aggregate.get("principal_amount"))),
                toFen(decimal(aggregate.get("gift_amount"))));
    }

    private static long toFen(BigDecimal yuan) {
        return nz(yuan).movePointRight(2).longValueExact();
    }

    private static Number number(Object value) {
        return value instanceof Number ? (Number) value : 0L;
    }

    private static BigDecimal decimal(Object value) {
        if (value instanceof BigDecimal) return (BigDecimal) value;
        if (value instanceof Number) return new BigDecimal(value.toString());
        return BigDecimal.ZERO;
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public IPage<MemberRecharge> pageAuthorizedHistory(String physical, int pageNo, int pageSize, String status) {
        int owner = memberAssets.requireOwner(physical);
        QueryWrapper<MemberRecharge> query = new QueryWrapper<MemberRecharge>()
                .select("id", "channel", "biz_type", "payment_method", "status", "shop_id",
                        "recharge_amount", "gift_amount", "total_amount", "pay_time", "remark", "created_at", "updated_at")
                .eq("user_id", owner).orderByDesc("created_at", "id");
        if (StringUtils.hasText(status) && !"all".equalsIgnoreCase(status)) query.eq("status", status);
        return page(new Page<>(pageNo, pageSize), query);
    }

    @Override
    public IPage<MemberRecharge> pageByOpenid(String openid, int page, int pageSize, String statusFilter) {
        if (!StringUtils.hasText(openid)) {
            throw new com.lanf.common.ApiException(400, "OPENID_REQUIRED", "openid不能为空");
        }
        String oid = openid.trim();
        QueryWrapper<MemberRecharge> q = new QueryWrapper<MemberRecharge>()
                .orderByDesc("created_at");
        User u = userMapper != null ? userMapper.selectByOpenid(oid) : null;
        if (u != null && u.getMerged_into_user_id() == null) {
            // Actual direct active user: show records by current canonical user_id (or own openid)
            q.and(w -> w.eq("user_id", u.getId()).or().eq("openid", oid));
        } else if (u != null && u.getMerged_into_user_id() != null) {
            // Historical alias session: only show its own historical records, do not grant primary history
            q.eq("openid", oid).eq("user_id", u.getId());
        } else {
            // Unknown openid: fail closed with 0 matching records via unmatched openid predicate
            q.eq("openid", oid);
        }
        if (StringUtils.hasText(statusFilter) && !"all".equalsIgnoreCase(statusFilter.trim())) {
            q.eq("status", statusFilter.trim().toLowerCase());
        }
        IPage<MemberRecharge> pg = page(new Page<>(page, pageSize), q);
        attachMemberPhones(pg.getRecords());
        return pg;
    }

    @Override
    public void attachMemberPhones(List<MemberRecharge> records) {
        if (records == null || records.isEmpty() || userMapper == null) {
            return;
        }
        Set<Integer> userIds = new HashSet<>();
        Set<String> openids = new HashSet<>();
        for (MemberRecharge r : records) {
            if (r == null) continue;
            if (r.getUser_id() != null && r.getUser_id() > 0) {
                userIds.add(r.getUser_id());
            } else if (StringUtils.hasText(r.getOpenid())) {
                openids.add(r.getOpenid().trim());
            }
        }
        Map<Integer, String> phoneByUserId = new HashMap<>();
        Map<String, String> phoneByOpenid = new HashMap<>();
        Map<Integer, String> nameByUserId = new HashMap<>();
        Map<String, String> nameByOpenid = new HashMap<>();

        if (!userIds.isEmpty()) {
            List<User> users = userMapper.selectBatchIds(userIds);
            if (users != null) {
                for (User u : users) {
                    if (u == null) continue;
                    if (StringUtils.hasText(u.getPhone())) {
                        String p = u.getPhone().trim();
                        if (u.getId() != null) phoneByUserId.put(u.getId(), p);
                        if (StringUtils.hasText(u.getOpenid())) phoneByOpenid.put(u.getOpenid().trim(), p);
                    }
                    if (StringUtils.hasText(u.getName())) {
                        String n = u.getName().trim();
                        if (u.getId() != null) nameByUserId.put(u.getId(), n);
                        if (StringUtils.hasText(u.getOpenid())) nameByOpenid.put(u.getOpenid().trim(), n);
                    }
                }
            }
        }

        Set<String> remainingOpenids = new HashSet<>();
        for (MemberRecharge r : records) {
            if (r == null) continue;
            boolean hasPhone = (r.getUser_id() != null && phoneByUserId.containsKey(r.getUser_id()));
            boolean hasName = (r.getUser_id() != null && nameByUserId.containsKey(r.getUser_id()));
            if ((!hasPhone || !hasName) && StringUtils.hasText(r.getOpenid())) {
                String oid = r.getOpenid().trim();
                if (!phoneByOpenid.containsKey(oid) || !nameByOpenid.containsKey(oid)) {
                    remainingOpenids.add(oid);
                }
            }
        }

        if (!remainingOpenids.isEmpty()) {
            List<User> users = userMapper.selectList(new QueryWrapper<User>().in("openid", remainingOpenids));
            if (users != null) {
                for (User u : users) {
                    if (u == null) continue;
                    if (StringUtils.hasText(u.getPhone())) {
                        String p = u.getPhone().trim();
                        if (StringUtils.hasText(u.getOpenid())) phoneByOpenid.put(u.getOpenid().trim(), p);
                        if (u.getId() != null) phoneByUserId.put(u.getId(), p);
                    }
                    if (StringUtils.hasText(u.getName())) {
                        String n = u.getName().trim();
                        if (StringUtils.hasText(u.getOpenid())) nameByOpenid.put(u.getOpenid().trim(), n);
                        if (u.getId() != null) nameByUserId.put(u.getId(), n);
                    }
                }
            }
        }

        for (MemberRecharge r : records) {
            if (r == null) continue;
            String phone = null;
            String name = null;
            if (r.getUser_id() != null) {
                phone = phoneByUserId.get(r.getUser_id());
                name = nameByUserId.get(r.getUser_id());
            }
            if (!StringUtils.hasText(phone) && StringUtils.hasText(r.getOpenid())) {
                phone = phoneByOpenid.get(r.getOpenid().trim());
            }
            if (!StringUtils.hasText(name) && StringUtils.hasText(r.getOpenid())) {
                name = nameByOpenid.get(r.getOpenid().trim());
            }
            r.setPhone(phone);
            r.setName(name);
        }
    }
}
