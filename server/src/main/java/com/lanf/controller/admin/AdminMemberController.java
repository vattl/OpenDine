package com.lanf.controller.admin;

import com.lanf.audit.annotation.AuditLog;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lanf.entity.MemberRecharge;
import com.lanf.entity.Order;
import com.lanf.entity.OrderDetail;
import com.lanf.entity.R;
import com.lanf.entity.User;
import com.lanf.entity.InviteRecord;
import com.lanf.entity.UserCoupon;
import com.lanf.mapper.InviteRecordMapper;
import com.lanf.mapper.ShopMemberWalletMapper;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.service.IMemberRechargeService;
import com.lanf.service.IOrderDetailService;
import com.lanf.service.IOrderService;
import com.lanf.service.IUserService;
import com.lanf.util.AdminOrderShopScope;
import com.lanf.util.AdminShopRequest;
import com.lanf.util.OrderNetRevenue;
import com.lanf.security.AdminShopScopeGuard;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 会员营销（收银系统扩展）
 */
@RestController
@RequestMapping("/admin/member")
public class AdminMemberController {

    /** 与 C 端 {@code POST /order/recharge} 一致：单笔本金下限（元） */
    private static final BigDecimal MEMBER_RECHARGE_MIN_YUAN = new BigDecimal("50.00");

    /** 后台人工充值单笔本金/赠送金上限（元） */
    private static final BigDecimal MEMBER_RECHARGE_MAX_YUAN = new BigDecimal("50000.00");

    /** 客户端幂等键最大长度 */
    private static final int MAX_IDEMPOTENCY_KEY_LEN = 64;

    /** 充值列表排序字段白名单（防注入） */
    private static final Set<String> RECHARGE_SORT_COLUMNS = new HashSet<>(Arrays.asList(
            "id", "created_at", "updated_at", "pay_time",
            "recharge_amount", "gift_amount", "total_amount", "order_no"));

    @Autowired(required = false)
    private com.lanf.service.IShopService shopService;

    private static class CachedMemberStats {
        final long expiresAt;
        final int memberCount;
        final int todayNewCount;
        final Double totalBalance;
        final Double totalPoints;

        CachedMemberStats(long ttlMs, int memberCount, int todayNewCount, Double totalBalance, Double totalPoints) {
            this.expiresAt = System.currentTimeMillis() + ttlMs;
            this.memberCount = memberCount;
            this.todayNewCount = todayNewCount;
            this.totalBalance = totalBalance;
            this.totalPoints = totalPoints;
        }

        boolean isValid() {
            return System.currentTimeMillis() < expiresAt;
        }
    }

    private final java.util.concurrent.ConcurrentHashMap<String, CachedMemberStats> statsCache = new java.util.concurrent.ConcurrentHashMap<>();

    public void clearStatsCache() {
        statsCache.clear();
    }

    private static String strBodyField(Map<String, Object> body, String key) {
        if (body == null) {
            return null;
        }
        Object v = body.get(key);
        if (v == null) {
            return null;
        }
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    /** 解析正整数门店ID：兼容 JSON 数字与字符串，非法或非正返回 null */
    private static Integer parsePositiveInt(Object raw) {
        if (raw == null) {
            return null;
        }
        try {
            int v = raw instanceof Number ? ((Number) raw).intValue() : Integer.parseInt(raw.toString().trim());
            return v > 0 ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 解析金额：兼容 JSON 数字与字符串，拒绝 NaN/Infinity 与非法格式，避免 (String) 强转导致 500 */
    private static BigDecimal parseMoney(Object raw, String fieldLabel) {
        if (raw == null) {
            return null;
        }
        try {
            if (raw instanceof BigDecimal) {
                return ((BigDecimal) raw).setScale(2, RoundingMode.HALF_UP);
            }
            if (raw instanceof Number) {
                double d = ((Number) raw).doubleValue();
                if (!Double.isFinite(d)) {
                    throw new IllegalArgumentException(fieldLabel + " 必须为有限数值：" + raw);
                }
                return BigDecimal.valueOf(d).setScale(2, RoundingMode.HALF_UP);
            }
            String s = raw.toString().trim();
            if (s.isEmpty()) {
                return null;
            }
            return new BigDecimal(s).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException | ArithmeticException e) {
            throw new IllegalArgumentException(fieldLabel + " 格式非法：" + raw);
        }
    }

    private static String extractIdempotencyKey(Map<String, Object> body) {
        String key = strBodyField(body, "idempotency_key");
        if (key == null) {
            key = strBodyField(body, "idempotencyKey");
        }
        if (key == null) {
            key = strBodyField(body, "requestId");
        }
        if (key != null && key.length() > MAX_IDEMPOTENCY_KEY_LEN) {
            throw new IllegalArgumentException("idempotency_key 长度不能超过 " + MAX_IDEMPOTENCY_KEY_LEN + " 个字符");
        }
        return key;
    }

    private static String resolvePaymentMethod(Map<String, Object> body) {
        String raw = strBodyField(body, "payment_method");
        if (raw == null) {
            raw = strBodyField(body, "paymentMethod");
        }
        if (raw == null) {
            return MemberRecharge.PAYMENT_METHOD_OTHER;
        }
        String upper = raw.toUpperCase(Locale.ROOT);
        if (!MemberRecharge.VALID_PAYMENT_METHODS.contains(upper)) {
            throw new IllegalArgumentException("不支持的支付方式 payment_method：" + raw
                    + "，仅支持 CASH/WECHAT/ALIPAY/CARD/OTHER");
        }
        return upper;
    }

    private static BigDecimal nzMoney(BigDecimal v) {
        return v == null ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP) : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static final java.time.format.DateTimeFormatter STRICT_DATETIME_FMT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
                    .withResolverStyle(java.time.format.ResolverStyle.STRICT);

    private static final java.time.format.DateTimeFormatter STRICT_DATE_FMT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd")
                    .withResolverStyle(java.time.format.ResolverStyle.STRICT);

    private BigDecimal[] resolveUserBalances(User fallbackUser, BigDecimal deltaPrincipal, BigDecimal deltaGift) {
        User latest = fallbackUser != null && fallbackUser.getId() != null ? userService.getById(fallbackUser.getId()) : null;
        if (latest != null && latest.getBalance() != null) {
            BigDecimal p = nzMoney(latest.getPrincipal_balance());
            BigDecimal g = nzMoney(latest.getGift_balance());
            BigDecimal b = nzMoney(latest.getBalance());
            return new BigDecimal[]{b, p, g};
        }
        BigDecimal baseP = fallbackUser != null ? nzMoney(fallbackUser.getPrincipal_balance()) : nzMoney(null);
        BigDecimal baseG = fallbackUser != null ? nzMoney(fallbackUser.getGift_balance()) : nzMoney(null);
        BigDecimal p = baseP.add(nzMoney(deltaPrincipal)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal g = baseG.add(nzMoney(deltaGift)).setScale(2, RoundingMode.HALF_UP);
        return new BigDecimal[]{p.add(g).setScale(2, RoundingMode.HALF_UP), p, g};
    }

    private <T> T executeAdminMemberTx(java.util.function.Supplier<T> action) {
        if (assetCoordinator != null) {
            return assetCoordinator.executeInTransactionWithRetry(attempt -> action.get());
        }
        try {
            return action.get();
        } catch (com.lanf.service.support.MemberAssetCoordinator.OwnershipChainChangedException ex) {
            throw new com.lanf.common.ApiException(409, "MEMBER_MERGE_CHAIN_CHANGED", "会员主副账号归属状态并发变更，请重试");
        }
    }

    @Autowired(required = false)
    private com.lanf.service.support.MemberAssetCoordinator assetCoordinator;
    @Autowired(required = false)
    private com.lanf.mapper.UserMapper userMapper;

    @Autowired
    private IOrderService orderService;
    @Autowired
    private IOrderDetailService orderDetailService;
    @Autowired
    private IUserService userService;
    @Autowired
    private IMemberRechargeService memberRechargeService;
    @Autowired
    private com.lanf.service.IShiftService shiftService;
    @Autowired
    private InviteRecordMapper inviteRecordMapper;
    @Autowired
    private UserCouponMapper userCouponMapper;
    @Autowired
    private HttpServletRequest httpServletRequest;
    @Autowired
    private AdminShopScopeGuard adminShopScopeGuard;
    @Autowired(required = false)
    private com.lanf.service.IShopMemberWalletService shopMemberWalletService;
    @Autowired(required = false)
    private com.lanf.service.IAdminShopAccessService adminShopAccessService;
    @Autowired
    private AdminOrderController adminOrderController;
    @Autowired(required = false)
    private com.lanf.service.IMemberMergeService memberMergeService;

    /**
     * 查询重复手机号会员账号列表
     */
    @GetMapping("/duplicates")
    public R getDuplicateMembers() {
        R denied = adminShopScopeGuard.requireHeadquarters();
        if (denied != null) return denied;
        if (memberMergeService == null) {
            return R.error("会员合并服务未初始化");
        }
        return R.ok().put("data", memberMergeService.getDuplicateMembers());
    }

    /**
     * 单组会员主次账号一键合并
     */
    @PostMapping("/merge")
    @Transactional(rollbackFor = Exception.class)
    public R mergeMember(@RequestBody Map<String, Object> body) {
        R denied = adminShopScopeGuard.requireHeadquarters();
        if (denied != null) return denied;
        if (memberMergeService == null) {
            return R.error("会员合并服务未初始化");
        }
        if (body == null) {
            return R.error("请求参数不能为空");
        }
        Integer primaryUserId = body.get("primaryUserId") != null ? Integer.valueOf(body.get("primaryUserId").toString().trim()) : null;
        Integer secondaryUserId = body.get("secondaryUserId") != null ? Integer.valueOf(body.get("secondaryUserId").toString().trim()) : null;
        String reason = body.get("reason") != null ? body.get("reason").toString().trim() : "管理员手动合并";
        if (primaryUserId == null || secondaryUserId == null) {
            return R.error("主账号与次账号ID均不能为空");
        }
        return R.ok("会员合并成功").put("data", memberMergeService.mergeUsers(primaryUserId, secondaryUserId, "ADMIN", reason));
    }

    /**
     * 全量治理历史重复会员
     */
    @PostMapping("/merge-all-duplicates")
    @Transactional(rollbackFor = Exception.class)
    public R mergeAllDuplicates() {
        R denied = adminShopScopeGuard.requireHeadquarters();
        if (denied != null) return denied;
        if (memberMergeService == null) {
            return R.error("会员合并服务未初始化");
        }
        int count = memberMergeService.mergeAllDuplicates("ADMIN");
        return R.ok().put("mergedGroupsCount", count).put("data", java.util.Collections.singletonMap("mergedGroupsCount", count));
    }

    /**
     * 会员列表分页与搜索（支持多门店隔离与全量模式）。
     */
    @PostMapping("/list")
    public R memberList(@RequestBody(required = false) Map<String, Object> body) {
        return adminOrderController.getUserInfo(body);
    }

    @GetMapping("/list")
    public R memberListGet(
            @RequestParam(required = false, defaultValue = "1") Integer pageNum,
            @RequestParam(required = false, defaultValue = "20") Integer pageSize,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) String phone,
            @RequestParam(required = false) Integer shopId,
            @RequestParam(required = false) Boolean allShops,
            @RequestParam(required = false, defaultValue = "false") Boolean includeStats,
            @RequestParam(required = false) Boolean hasBalance,
            @RequestParam(required = false) Integer minPoints) {
        Map<String, Object> body = new HashMap<>();
        body.put("pageNum", pageNum);
        body.put("pageSize", pageSize);
        body.put("includeStats", Boolean.TRUE.equals(includeStats));
        if (query != null) body.put("query", query);
        if (phone != null) body.put("phone", phone);
        if (shopId != null) body.put("shopId", shopId);
        if (allShops != null) body.put("allShops", allShops);
        if (hasBalance != null) body.put("hasBalance", hasBalance);
        if (minPoints != null) body.put("minPoints", minPoints);
        return adminOrderController.getUserInfo(body);
    }

    /**
     * 会员充值（对外只传手机号，后端内部用 openid 关联）
     */
    @PostMapping("/recharge")
    @AuditLog(module = "member", action = "admin_member_recharge", target = "#p0['phone']")
    public R recharge(@RequestBody Map<String, Object> body) {
        String phone = strBodyField(body, "phone");
        if (phone == null) {
            return R.error("手机号不能为空");
        }
        final BigDecimal amount;
        final String paymentMethod;
        final String idempotencyKey;
        try {
            amount = parseMoney(body != null ? body.get("amount") : null, "充值金额 amount");
            paymentMethod = resolvePaymentMethod(body);
            idempotencyKey = extractIdempotencyKey(body);
        } catch (IllegalArgumentException e) {
            return R.error(e.getMessage());
        }
        if (amount == null) {
            return R.error("充值金额不能为空");
        }
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            return R.error("充值金额必须大于0");
        }
        if (amount.compareTo(MEMBER_RECHARGE_MIN_YUAN) < 0) {
            return R.error("会员充值单笔不得低于50元");
        }
        if (amount.compareTo(MEMBER_RECHARGE_MAX_YUAN) > 0) {
            return R.error("会员充值单笔不得超过50000元");
        }
        BigDecimal giftParsed = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if (body != null && body.get("gift_amount") != null) {
            BigDecimal gift;
            try {
                gift = parseMoney(body.get("gift_amount"), "赠送金额 gift_amount");
            } catch (IllegalArgumentException e) {
                return R.error(e.getMessage());
            }
            if (gift != null) {
                if (gift.compareTo(BigDecimal.ZERO) < 0) {
                    return R.error("赠送金额不能为负数");
                }
                if (gift.compareTo(MEMBER_RECHARGE_MAX_YUAN) > 0) {
                    return R.error("赠送金额单笔不得超过50000元");
                }
                giftParsed = gift;
            }
        }
        final BigDecimal giftRecorded = giftParsed;

        // 优先校验门店归属与操作权限，杜绝未授权手机号探测与无效锁等待
        Integer requestedShopId = parsePositiveInt(body != null ? body.get("shop_id") : null);
        int[] holder = new int[1];
        R guardR = adminShopScopeGuard.resolveTargetShopId(requestedShopId, holder);
        if (guardR != null) {
            return guardR;
        }
        final Integer rechargeShopId = holder[0];
        if (rechargeShopId == null || rechargeShopId <= 0) {
            return R.error(4003, "会员充值必须明确归属门店");
        }
        if (shopMemberWalletService == null) {
            throw new com.lanf.common.ApiException(409, "WALLET_SERVICE_UNAVAILABLE", "门店会员钱包服务不可用");
        }

        final Integer operatorId = (Integer) httpServletRequest.getAttribute(com.lanf.interceptor.SysInterceptor.ATTR_ADMIN_ID);
        String customRemark = strBodyField(body, "remark");
        final String remark = customRemark != null ? customRemark : ("后台人工充值，手机号 " + phone);

        R response;
        try {
            response = executeAdminMemberTx(() -> {
                User user = userService.getUserByPhone(phone);
                if (user == null || user.getOpenid() == null || user.getOpenid().isEmpty()) {
                    return R.error("用户不存在或未绑定openid");
                }
                if (idempotencyKey != null) {
                    MemberRecharge existing = memberRechargeService.findByIdempotencyKey(idempotencyKey);
                    if (existing != null) {
                        return resolveRechargeIdempotentReplay(existing, user, rechargeShopId, amount, giftRecorded, paymentMethod);
                    }
                }
                if (!userService.addBalanceAndGift(user.getId(), amount, giftRecorded)) {
                    return R.error("写入用户本金/赠送金失败");
                }
                shopMemberWalletService.addBalance(user.getId(), rechargeShopId, amount, giftRecorded);
                Long drawerSessionId = null;
                if (operatorId != null && shiftService != null) {
                    com.lanf.entity.Shift activeShift = shiftService.getOne(new QueryWrapper<com.lanf.entity.Shift>()
                            .eq("admin_id", operatorId)
                            .eq("shop_id", rechargeShopId)
                            .isNull("end_time")
                            .orderByDesc("start_time")
                            .last("LIMIT 1"), false);
                    if (activeShift != null) {
                        drawerSessionId = activeShift.getDrawer_session_id();
                    }
                }
                MemberRecharge saved = memberRechargeService.recordAdminEntry(
                        user.getId(), user.getOpenid(), rechargeShopId,
                        operatorId, drawerSessionId, amount, giftRecorded,
                        MemberRecharge.BIZ_TYPE_RECHARGE, paymentMethod, idempotencyKey, remark);
                BigDecimal[] bal = resolveUserBalances(user, amount, giftRecorded);
                return R.ok()
                        .put("rechargeId", saved != null ? saved.getId() : null)
                        .put("bizType", MemberRecharge.BIZ_TYPE_RECHARGE)
                        .put("paymentMethod", paymentMethod)
                        .put("newBalance", bal[0])
                        .put("principalBalance", bal[1])
                        .put("giftBalance", bal[2])
                        .put("idempotentReplay", false);
            });
        } catch (org.springframework.dao.DuplicateKeyException dup) {
            if (idempotencyKey == null) {
                throw new com.lanf.common.ApiException(409, "IDEMPOTENCY_CONFLICT", "重复提交检测到唯一键冲突，请刷新后重试");
            }
            MemberRecharge existing = memberRechargeService.findByIdempotencyKey(idempotencyKey);
            User replayUser = userService.getUserByPhone(phone);
            if (existing != null && replayUser != null) {
                return resolveRechargeIdempotentReplay(existing, replayUser, rechargeShopId, amount, giftRecorded, paymentMethod);
            }
            throw new com.lanf.common.ApiException(409, "IDEMPOTENCY_CONFLICT", "幂等键已存在且充值参数不一致");
        }
        if (Integer.valueOf(0).equals(response.get("code")) && !Boolean.TRUE.equals(response.get("idempotentReplay"))) {
            clearStatsCache();
        }
        return response;
    }

    private R resolveRechargeIdempotentReplay(MemberRecharge existing, User user, Integer rechargeShopId,
                                              BigDecimal amount, BigDecimal giftRecorded, String paymentMethod) {
        String existingBiz = existing.getBiz_type() != null ? existing.getBiz_type() : MemberRecharge.BIZ_TYPE_RECHARGE;
        String existingPay = existing.getPayment_method() != null ? existing.getPayment_method() : MemberRecharge.PAYMENT_METHOD_OTHER;
        boolean matches = MemberRecharge.BIZ_TYPE_RECHARGE.equals(existingBiz)
                && Objects.equals(existing.getUser_id(), user.getId())
                && Objects.equals(existing.getShop_id(), rechargeShopId)
                && existing.getRecharge_amount() != null && existing.getRecharge_amount().compareTo(amount) == 0
                && nzMoney(existing.getGift_amount()).compareTo(giftRecorded) == 0
                && Objects.equals(existingPay, paymentMethod);
        if (!matches) {
            throw new com.lanf.common.ApiException(409, "IDEMPOTENCY_CONFLICT", "幂等键已存在且充值参数不一致");
        }
        BigDecimal[] bal = resolveUserBalances(user, BigDecimal.ZERO, BigDecimal.ZERO);
        return R.ok()
                .put("rechargeId", existing.getId())
                .put("bizType", MemberRecharge.BIZ_TYPE_RECHARGE)
                .put("paymentMethod", existingPay)
                .put("newBalance", bal[0])
                .put("principalBalance", bal[1])
                .put("giftBalance", bal[2])
                .put("idempotentReplay", true);
    }

    /**
     * 兼容旧 21 参数调用签名（供现有测试与内部调用委托）。
     */
    public R rechargeList(
            String phone, String openid, Integer userId, String orderNo, String transactionId,
            String channel, String status, Integer shopId, Boolean allShops,
            String payTimeStart, String payTimeEnd, String createdStart, String createdEnd,
            BigDecimal minRechargeAmount, BigDecimal maxRechargeAmount,
            BigDecimal minTotalAmount, BigDecimal maxTotalAmount,
            String sortField, String sortOrder, Integer page, Integer pageSize) {
        return rechargeList(phone, openid, userId, orderNo, transactionId, channel, status,
                null, null,
                shopId, allShops, payTimeStart, payTimeEnd, createdStart, createdEnd,
                minRechargeAmount, maxRechargeAmount, minTotalAmount, maxTotalAmount,
                sortField, sortOrder, page, pageSize);
    }

    /**
     * 会员充值流水列表（分页、多条件筛选、排序与汇总）。
     * <p>
     * 门店：若请求解析出当前 {@code X-Shop-Id} 且未传 {@code allShops=true}，则默认仅 {@code shop_id} 等于该店的记录；
     * 传 {@code shopId} 时优先生效精确按店筛选。{@code allShops=true} 时忽略门店上下文（总部视角）。
     * </p>
     */
    @GetMapping("/recharge/list")
    public R rechargeList(
            @RequestParam(required = false) String phone,
            @RequestParam(required = false) String openid,
            @RequestParam(required = false) Integer userId,
            @RequestParam(required = false) String orderNo,
            @RequestParam(required = false) String transactionId,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String bizType,
            @RequestParam(required = false) String paymentMethod,
            @RequestParam(required = false) Integer shopId,
            @RequestParam(required = false) Boolean allShops,
            @RequestParam(required = false) String payTimeStart,
            @RequestParam(required = false) String payTimeEnd,
            @RequestParam(required = false) String createdStart,
            @RequestParam(required = false) String createdEnd,
            @RequestParam(required = false) BigDecimal minRechargeAmount,
            @RequestParam(required = false) BigDecimal maxRechargeAmount,
            @RequestParam(required = false) BigDecimal minTotalAmount,
            @RequestParam(required = false) BigDecimal maxTotalAmount,
            @RequestParam(required = false, defaultValue = "created_at") String sortField,
            @RequestParam(required = false, defaultValue = "desc") String sortOrder,
            @RequestParam(required = false, defaultValue = "1") Integer page,
            @RequestParam(required = false, defaultValue = "20") Integer pageSize) {
        if (page == null || page < 1) {
            page = 1;
        }
        if (pageSize == null || pageSize < 1) {
            pageSize = 20;
        }
        if (pageSize > 200) {
            pageSize = 200;
        }

        // 先完成门店范围与权限鉴权，再按手机号查询会员，防止越权探测手机号存在性
        Integer resolvedShopId = null;
        if (Boolean.TRUE.equals(allShops)) {
            R scopeError = adminShopScopeGuard.requireHeadquarters();
            if (scopeError != null) {
                return scopeError;
            }
        } else {
            int[] targetShop = new int[1];
            R scopeError = adminShopScopeGuard.resolveTargetShopId(shopId, targetShop);
            if (scopeError != null) {
                return scopeError;
            }
            if (targetShop[0] > 0) {
                resolvedShopId = targetShop[0];
            }
        }

        if (StringUtils.hasText(bizType)) {
            String normalizedBizType = bizType.trim().toUpperCase(Locale.ROOT);
            if (!MemberRecharge.BIZ_TYPE_RECHARGE.equals(normalizedBizType)
                    && !MemberRecharge.BIZ_TYPE_ADMIN_DEDUCT.equals(normalizedBizType)) {
                return R.error(400, "bizType 仅支持 RECHARGE 或 ADMIN_DEDUCT");
            }
        }
        User resolvedPhoneUser = null;
        if (StringUtils.hasText(phone)) {
            resolvedPhoneUser = userService.getUserByPhone(phone.trim());
            if (resolvedPhoneUser == null
                    || (resolvedPhoneUser.getId() == null && !StringUtils.hasText(resolvedPhoneUser.getOpenid()))) {
                return R.error("用户不存在或未绑定openid");
            }
        }
        com.lanf.entity.Shop resolvedShop = (shopService != null && resolvedShopId != null && resolvedShopId > 0)
                ? shopService.getById(resolvedShopId)
                : null;
        java.time.LocalTime settleTime =
                com.lanf.util.ShopBusinessWindowResolver.resolveSettleTimeOrDefault(resolvedShop);
        Date payStart = parseBusinessDateTime(payTimeStart, false, settleTime);
        Date payEnd = parseBusinessDateTime(payTimeEnd, true, settleTime);
        if (payTimeStart != null && !payTimeStart.trim().isEmpty() && payStart == null) {
            return R.error("payTimeStart 格式错误，支持 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd");
        }
        if (payTimeEnd != null && !payTimeEnd.trim().isEmpty() && payEnd == null) {
            return R.error("payTimeEnd 格式错误，支持 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd");
        }
        Date cStart = parseBusinessDateTime(createdStart, false, settleTime);
        Date cEnd = parseBusinessDateTime(createdEnd, true, settleTime);
        if (createdStart != null && !createdStart.trim().isEmpty() && cStart == null) {
            return R.error("createdStart 格式错误，支持 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd");
        }
        if (createdEnd != null && !createdEnd.trim().isEmpty() && cEnd == null) {
            return R.error("createdEnd 格式错误，支持 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd");
        }

        QueryWrapper<MemberRecharge> q = buildRechargeListFilter(
                resolvedPhoneUser, openid, userId, orderNo, transactionId, channel, status,
                bizType, paymentMethod, resolvedShopId, payStart, payEnd, cStart, cEnd,
                minRechargeAmount, maxRechargeAmount, minTotalAmount, maxTotalAmount);
        applyRechargeListOrderBy(q, sortField, sortOrder);
        IPage<MemberRecharge> pg = memberRechargeService.page(new Page<>(page, pageSize), q);
        memberRechargeService.attachMemberPhones(pg.getRecords());

        Map<String, Object> summary = computeRechargeListSummary(
                resolvedPhoneUser, openid, userId, orderNo, transactionId, channel, status,
                bizType, paymentMethod, resolvedShopId, payStart, payEnd, cStart, cEnd,
                minRechargeAmount, maxRechargeAmount, minTotalAmount, maxTotalAmount);

        return R.ok()
                .put("list", pg.getRecords())
                .put("total", pg.getTotal())
                .put("page", pg.getCurrent())
                .put("pageSize", pg.getSize())
                .put("summary", summary);
    }

    private static QueryWrapper<MemberRecharge> buildRechargeListFilter(
            User resolvedPhoneUser, String openid, Integer userId, String orderNo, String transactionId,
            String channel, String status, String bizType, String paymentMethod, Integer resolvedShopId,
            Date payStart, Date payEnd, Date cStart, Date cEnd,
            BigDecimal minRechargeAmount, BigDecimal maxRechargeAmount,
            BigDecimal minTotalAmount, BigDecimal maxTotalAmount) {
        QueryWrapper<MemberRecharge> q = new QueryWrapper<>();
        if (resolvedPhoneUser != null) {
            Integer uid = resolvedPhoneUser.getId();
            String oid = StringUtils.hasText(resolvedPhoneUser.getOpenid()) ? resolvedPhoneUser.getOpenid().trim() : null;
            if (uid != null && uid > 0 && oid != null) {
                q.and(w -> w.eq("user_id", uid).or().eq("openid", oid));
            } else if (uid != null && uid > 0) {
                q.eq("user_id", uid);
            } else {
                q.eq("openid", oid);
            }
        } else if (StringUtils.hasText(openid)) {
            q.eq("openid", openid.trim());
        }
        if (userId != null && userId > 0) {
            q.eq("user_id", userId);
        }
        if (StringUtils.hasText(orderNo)) {
            q.like("order_no", orderNo.trim());
        }
        if (StringUtils.hasText(transactionId)) {
            q.like("transaction_id", transactionId.trim());
        }
        if (StringUtils.hasText(channel)) {
            q.eq("channel", channel.trim().toLowerCase(Locale.ROOT));
        }
        if (StringUtils.hasText(status)) {
            q.eq("status", status.trim().toLowerCase(Locale.ROOT));
        }
        if (StringUtils.hasText(bizType)) {
            String bt = bizType.trim().toUpperCase(Locale.ROOT);
            if (MemberRecharge.BIZ_TYPE_RECHARGE.equals(bt)) {
                q.and(w -> w.eq("biz_type", MemberRecharge.BIZ_TYPE_RECHARGE)
                        .or(n -> n.isNull("biz_type").gt("recharge_amount", BigDecimal.ZERO)));
            } else if (MemberRecharge.BIZ_TYPE_ADMIN_DEDUCT.equals(bt)) {
                q.and(w -> w.eq("biz_type", MemberRecharge.BIZ_TYPE_ADMIN_DEDUCT)
                        .or(n -> n.isNull("biz_type").and(neg -> neg.lt("recharge_amount", BigDecimal.ZERO)
                                .or().lt("gift_amount", BigDecimal.ZERO)
                                .or().lt("total_amount", BigDecimal.ZERO))));
            } else {
                q.eq("biz_type", bt);
            }
        }
        if (StringUtils.hasText(paymentMethod)) {
            q.eq("payment_method", paymentMethod.trim().toUpperCase(Locale.ROOT));
        }
        if (payStart != null) {
            q.ge("pay_time", payStart);
        }
        if (payEnd != null) {
            q.le("pay_time", payEnd);
        }
        if (cStart != null) {
            q.ge("created_at", cStart);
        }
        if (cEnd != null) {
            q.le("created_at", cEnd);
        }
        if (minRechargeAmount != null) {
            q.ge("recharge_amount", minRechargeAmount);
        }
        if (maxRechargeAmount != null) {
            q.le("recharge_amount", maxRechargeAmount);
        }
        if (minTotalAmount != null) {
            q.ge("total_amount", minTotalAmount);
        }
        if (maxTotalAmount != null) {
            q.le("total_amount", maxTotalAmount);
        }
        if (resolvedShopId != null && resolvedShopId > 0) {
            q.eq("shop_id", resolvedShopId);
        }
        return q;
    }

    private Map<String, Object> computeRechargeListSummary(
            User resolvedPhoneUser, String openid, Integer userId, String orderNo, String transactionId,
            String channel, String status, String bizType, String paymentMethod, Integer resolvedShopId,
            Date payStart, Date payEnd, Date cStart, Date cEnd,
            BigDecimal minRechargeAmount, BigDecimal maxRechargeAmount,
            BigDecimal minTotalAmount, BigDecimal maxTotalAmount) {
        long successCount = 0L;
        BigDecimal principalTotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal giftTotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal creditedTotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        long deductCount = 0L;
        BigDecimal deductTotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        if (memberRechargeService != null) {
            QueryWrapper<MemberRecharge> sq = buildRechargeListFilter(
                    resolvedPhoneUser, openid, userId, orderNo, transactionId, channel, status,
                    bizType, paymentMethod, resolvedShopId, payStart, payEnd, cStart, cEnd,
                    minRechargeAmount, maxRechargeAmount, minTotalAmount, maxTotalAmount);
            sq.select(
                    "COALESCE(SUM(CASE WHEN status = 'success' AND (biz_type IS NULL OR biz_type = 'RECHARGE') AND recharge_amount > 0 THEN 1 ELSE 0 END), 0) AS success_count",
                    "COALESCE(SUM(CASE WHEN status = 'success' AND (biz_type IS NULL OR biz_type = 'RECHARGE') AND recharge_amount > 0 THEN recharge_amount ELSE 0 END), 0) AS principal_total",
                    "COALESCE(SUM(CASE WHEN status = 'success' AND (biz_type IS NULL OR biz_type = 'RECHARGE') AND recharge_amount > 0 THEN gift_amount ELSE 0 END), 0) AS gift_total",
                    "COALESCE(SUM(CASE WHEN status = 'success' AND (biz_type IS NULL OR biz_type = 'RECHARGE') AND recharge_amount > 0 THEN total_amount ELSE 0 END), 0) AS credited_total",
                    "COALESCE(SUM(CASE WHEN status = 'success' AND (biz_type = 'ADMIN_DEDUCT' OR recharge_amount < 0 OR gift_amount < 0 OR total_amount < 0) THEN 1 ELSE 0 END), 0) AS deduct_count",
                    "COALESCE(SUM(CASE WHEN status = 'success' AND (biz_type = 'ADMIN_DEDUCT' OR recharge_amount < 0 OR gift_amount < 0 OR total_amount < 0) THEN ABS(total_amount) ELSE 0 END), 0) AS deduct_total"
            );
            List<Map<String, Object>> rows = memberRechargeService.listMaps(sq);
            if (rows != null && !rows.isEmpty() && rows.get(0) != null) {
                Map<String, Object> row = rows.get(0);
                successCount = readMapBigDecimal(row, "success_count").longValue();
                principalTotal = readMapBigDecimal(row, "principal_total").setScale(2, RoundingMode.HALF_UP);
                giftTotal = readMapBigDecimal(row, "gift_total").setScale(2, RoundingMode.HALF_UP);
                creditedTotal = readMapBigDecimal(row, "credited_total").setScale(2, RoundingMode.HALF_UP);
                deductCount = readMapBigDecimal(row, "deduct_count").longValue();
                deductTotal = readMapBigDecimal(row, "deduct_total").setScale(2, RoundingMode.HALF_UP);
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("successCount", successCount);
        summary.put("principalTotal", principalTotal);
        summary.put("giftTotal", giftTotal);
        summary.put("creditedTotal", creditedTotal);
        summary.put("deductCount", deductCount);
        summary.put("deductTotal", deductTotal);
        return summary;
    }

    private static BigDecimal readMapBigDecimal(Map<String, Object> row, String key) {
        if (row == null || key == null) {
            return BigDecimal.ZERO;
        }
        Object val = row.get(key);
        if (val == null) {
            for (Map.Entry<String, Object> e : row.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(key)) {
                    val = e.getValue();
                    break;
                }
            }
        }
        if (val == null) {
            return BigDecimal.ZERO;
        }
        if (val instanceof BigDecimal) {
            return (BigDecimal) val;
        }
        return new BigDecimal(val.toString());
    }

    private static void applyRechargeListOrderBy(QueryWrapper<MemberRecharge> q, String sortField, String sortOrder) {
        String col = sortField != null ? sortField.trim() : "created_at";
        if (!RECHARGE_SORT_COLUMNS.contains(col)) {
            col = "created_at";
        }
        boolean asc = "asc".equalsIgnoreCase(sortOrder != null ? sortOrder.trim() : "desc");
        if (asc) {
            q.orderByAsc(col);
        } else {
            q.orderByDesc(col);
        }
    }

    /**
     * 按门店营业切日解析时间筛选边界：
     * - 纯日期 yyyy-MM-dd：起点补全为 D settle_time，终点补全为 (D+1) settle_time - 1秒（对齐 <= 闭区间与 MySQL DATETIME 秒级精度）；
     * - 完整时间 yyyy-MM-dd HH:mm:ss：按原时刻精确解析。
     */
    private static Date parseBusinessDateTime(String raw, boolean endOfDay, java.time.LocalTime settleTime) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String txt = raw.trim();
        if (com.lanf.util.OrderListTimeRangeResolver.isPureDate(txt)) {
            try {
                LocalDate d = LocalDate.parse(txt, STRICT_DATE_FMT);
                java.time.LocalTime st = settleTime != null
                        ? settleTime
                        : com.lanf.util.ShopBusinessWindowResolver.DEFAULT_SETTLE_TIME;
                java.time.LocalDateTime boundary = endOfDay
                        ? d.plusDays(1).atTime(st).minusSeconds(1)
                        : d.atTime(st);
                return Date.from(boundary.atZone(ZoneId.systemDefault()).toInstant());
            } catch (java.time.format.DateTimeParseException ignore) {
                return null;
            }
        }
        return parseDateTimeLoose(raw, endOfDay);
    }

    private static Date parseDateTimeLoose(String raw, boolean endOfDay) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String txt = raw.trim();
        try {
            java.time.LocalDateTime dt = java.time.LocalDateTime.parse(txt, STRICT_DATETIME_FMT);
            return Date.from(dt.atZone(ZoneId.systemDefault()).toInstant());
        } catch (java.time.format.DateTimeParseException ignore) {
        }
        try {
            LocalDate d = LocalDate.parse(txt, STRICT_DATE_FMT);
            java.time.LocalDateTime boundary = endOfDay
                    ? d.atTime(23, 59, 59)
                    : d.atStartOfDay();
            return Date.from(boundary.atZone(ZoneId.systemDefault()).toInstant());
        } catch (java.time.format.DateTimeParseException ignore) {
        }
        return null;
    }

    /**
     * 后台扣减用户余额（按手机号定位用户）
     */
    @PostMapping("/balance/deduct")
    @AuditLog(module = "member", action = "admin_member_balance_deduct", target = "#p0['phone']")
    public R deductBalance(@RequestBody Map<String, Object> body) {
        String rawReason = strBodyField(body, "reason");
        if (rawReason == null) {
            rawReason = strBodyField(body, "remark");
        }
        if (rawReason == null || rawReason.trim().isEmpty()) {
            return R.error("扣减原因不能为空");
        }
        final String reason = rawReason.trim();
        Integer requestedShopId = parsePositiveInt(body != null ? body.get("shop_id") : null);
        int[] holder = new int[1];
        R guardR = adminShopScopeGuard.resolveTargetShopId(requestedShopId, holder);
        if (guardR != null) {
            return guardR;
        }
        final Integer deductShopId = holder[0];
        if (deductShopId == null || deductShopId <= 0) {
            return R.error(4003, "扣减余额必须明确归属门店");
        }
        String phone = strBodyField(body, "phone");
        if (phone == null) {
            return R.error("手机号不能为空");
        }
        final BigDecimal amount;
        final String idempotencyKey;
        try {
            amount = parseMoney(body != null ? body.get("amount") : null, "扣减金额 amount");
            idempotencyKey = extractIdempotencyKey(body);
        } catch (IllegalArgumentException e) {
            return R.error(e.getMessage());
        }
        if (amount == null) {
            return R.error("扣减金额不能为空");
        }
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            return R.error("扣减金额必须大于0");
        }
        if (shopMemberWalletService == null) {
            throw new com.lanf.common.ApiException(409, "WALLET_SERVICE_UNAVAILABLE", "门店会员钱包服务不可用");
        }

        final Integer operatorId = (Integer) httpServletRequest.getAttribute(com.lanf.interceptor.SysInterceptor.ATTR_ADMIN_ID);

        R response;
        try {
            response = executeAdminMemberTx(() -> {
                User user = userService.getUserByPhone(phone);
                if (user == null || user.getOpenid() == null || user.getOpenid().isEmpty()) {
                    return R.error("用户不存在或未绑定openid");
                }
                if (idempotencyKey != null) {
                    MemberRecharge existing = memberRechargeService.findByIdempotencyKey(idempotencyKey);
                    if (existing != null) {
                        return resolveDeductIdempotentReplay(existing, user, deductShopId, amount);
                    }
                }

                final BigDecimal deductPrincipal;
                final BigDecimal deductGift;
                boolean crossShopEnabled = shopMemberWalletService.isCrossShopBalanceEnabled(deductShopId);
                if (!crossShopEnabled) {
                    // 严格遵守全局锁序 t_user -> t_shop_member_wallet：先锁定活跃会员行并刷新余额快照，再锁门店钱包行
                    if (assetCoordinator != null && userMapper != null) {
                        User lockedUser = assetCoordinator.lockActiveUserForDebit(userMapper, user.getId());
                        if (lockedUser == null) {
                            return R.error("余额不足或会员账号状态异常");
                        }
                        user = lockedUser;
                    }
                    // 使用行锁 FOR UPDATE 读取当前门店钱包，避免 InnoDB REPEATABLE READ 快照漂移
                    com.lanf.entity.ShopMemberWallet localWallet = shopMemberWalletService.lockLocalWalletForUpdate(
                            user.getId(), deductShopId);
                    BigDecimal storeBal = localWallet != null
                            ? nzMoney(localWallet.getPrincipal_balance()).add(nzMoney(localWallet.getGift_balance()))
                            : shopMemberWalletService.getAvailableBalanceForShop(user.getId(), deductShopId);
                    if (storeBal == null || storeBal.compareTo(amount) < 0) {
                        return R.error("本店会员储值余额不足（您在其他门店的充值余额不可跨店使用）");
                    }
                    int payFen = com.lanf.util.UserWalletSplitUtil.yuanToFen(amount);
                    int pFen = com.lanf.util.UserWalletSplitUtil.yuanToFen(nzMoney(user.getPrincipal_balance()));
                    int gFen = com.lanf.util.UserWalletSplitUtil.yuanToFen(nzMoney(user.getGift_balance()));
                    if (localWallet != null) {
                        pFen = Math.min(pFen, com.lanf.util.UserWalletSplitUtil.yuanToFen(nzMoney(localWallet.getPrincipal_balance())));
                        gFen = Math.min(gFen, com.lanf.util.UserWalletSplitUtil.yuanToFen(nzMoney(localWallet.getGift_balance())));
                    }
                    if (pFen < 0 || gFen < 0 || (long) pFen + gFen < payFen) {
                        return R.error("本店会员储值余额不足（您在其他门店的充值余额不可跨店使用）");
                    }
                    int[] splitFen = com.lanf.util.UserWalletSplitUtil.splitConsumptionFen(payFen, pFen, gFen);
                    deductPrincipal = com.lanf.util.UserWalletSplitUtil.fenToYuanBd(splitFen[0]);
                    deductGift = com.lanf.util.UserWalletSplitUtil.fenToYuanBd(splitFen[1]);
                    if (!userService.subtractBalanceSplitIfEnough(user.getId(), deductPrincipal, deductGift)) {
                        return R.error("余额不足");
                    }
                    boolean walletDeducted = shopMemberWalletService.deductBalanceSplitIfEnough(
                            user.getId(), deductShopId, deductPrincipal, deductGift);
                    if (!walletDeducted) {
                        throw new com.lanf.common.ApiException(409, "WALLET_DEDUCT_FAILED",
                                "门店会员钱包扣减失败，余额不足或不一致");
                    }
                } else {
                    com.lanf.dto.WalletDebitResult debitResult = userService.debitWalletProportionalIfEnough(user.getId(), amount);
                    if (debitResult == null) {
                        return R.error("余额不足");
                    }
                    deductPrincipal = nzMoney(debitResult.getPrincipalAmount());
                    deductGift = nzMoney(debitResult.getGiftAmount());
                    String refNo = idempotencyKey != null
                            ? ("ADMDED_" + idempotencyKey)
                            : ("ADMDED_" + System.currentTimeMillis() + "_" + user.getId());
                    boolean walletDeducted = shopMemberWalletService.deductBalanceForAdmin(
                            user.getId(), deductShopId, deductPrincipal, deductGift, refNo);
                    if (!walletDeducted) {
                        throw new com.lanf.common.ApiException(409, "WALLET_DEDUCT_FAILED",
                                "门店会员钱包扣减失败，余额不足或不一致");
                    }
                }

                MemberRecharge saved = memberRechargeService.recordAdminEntry(
                        user.getId(), user.getOpenid(), deductShopId, operatorId, null,
                        deductPrincipal.negate(), deductGift.negate(),
                        MemberRecharge.BIZ_TYPE_ADMIN_DEDUCT, null, idempotencyKey,
                        "后台人工扣减余额，原因：" + reason);
                BigDecimal[] bal = resolveUserBalances(user, deductPrincipal.negate(), deductGift.negate());
                return R.ok()
                        .put("rechargeId", saved != null ? saved.getId() : null)
                        .put("bizType", MemberRecharge.BIZ_TYPE_ADMIN_DEDUCT)
                        .put("deductPrincipal", deductPrincipal)
                        .put("deductGift", deductGift)
                        .put("newBalance", bal[0])
                        .put("principalBalance", bal[1])
                        .put("giftBalance", bal[2])
                        .put("idempotentReplay", false);
            });
        } catch (org.springframework.dao.DuplicateKeyException dup) {
            if (idempotencyKey == null) {
                throw new com.lanf.common.ApiException(409, "IDEMPOTENCY_CONFLICT", "重复提交检测到唯一键冲突，请刷新后重试");
            }
            MemberRecharge existing = memberRechargeService.findByIdempotencyKey(idempotencyKey);
            User replayUser = userService.getUserByPhone(phone);
            if (existing != null && replayUser != null) {
                return resolveDeductIdempotentReplay(existing, replayUser, deductShopId, amount);
            }
            throw new com.lanf.common.ApiException(409, "IDEMPOTENCY_CONFLICT", "幂等键已存在且扣减参数不一致");
        }
        if (Integer.valueOf(0).equals(response.get("code")) && !Boolean.TRUE.equals(response.get("idempotentReplay"))) {
            clearStatsCache();
        }
        return response;
    }

    private R resolveDeductIdempotentReplay(MemberRecharge existing, User user, Integer deductShopId, BigDecimal amount) {
        boolean matches = MemberRecharge.BIZ_TYPE_ADMIN_DEDUCT.equals(existing.getBiz_type())
                && Objects.equals(existing.getUser_id(), user.getId())
                && Objects.equals(existing.getShop_id(), deductShopId)
                && existing.getTotal_amount() != null
                && existing.getTotal_amount().abs().compareTo(amount) == 0;
        if (!matches) {
            throw new com.lanf.common.ApiException(409, "IDEMPOTENCY_CONFLICT", "幂等键已存在且扣减参数不一致");
        }
        BigDecimal[] bal = resolveUserBalances(user, BigDecimal.ZERO, BigDecimal.ZERO);
        return R.ok()
                .put("rechargeId", existing.getId())
                .put("bizType", MemberRecharge.BIZ_TYPE_ADMIN_DEDUCT)
                .put("deductPrincipal", nzMoney(existing.getRecharge_amount()).abs())
                .put("deductGift", nzMoney(existing.getGift_amount()).abs())
                .put("newBalance", bal[0])
                .put("principalBalance", bal[1])
                .put("giftBalance", bal[2])
                .put("idempotentReplay", true);
    }

    /**
     * 会员消费记录（入参手机号，内部转 openid 查询订单）
     */
    public R consumption(String phone, Integer limit, String startTime, String endTime, String orderShopScope) {
        return consumption(phone, limit, startTime, endTime, orderShopScope, null, null);
    }

    @GetMapping("/consumption")
    public R consumption(@RequestParam(required = false) String phone,
                         @RequestParam(required = false) Integer limit,
                         @RequestParam(required = false) String startTime,
                         @RequestParam(required = false) String endTime,
                         @RequestParam(required = false, defaultValue = "accessible") String orderShopScope,
                         @RequestParam(required = false) Integer shopId,
                         @RequestParam(required = false) Boolean allShops) {
        if (phone == null || phone.trim().isEmpty()) {
            return R.error("手机号不能为空");
        }
        User user = userService.getUserByPhone(phone.trim());
        if (user == null || user.getOpenid() == null || user.getOpenid().isEmpty()) {
            return R.error("用户不存在或未绑定openid");
        }
        int[] holder = new int[1];
        if (adminShopScopeGuard != null) {
            if (Boolean.TRUE.equals(allShops)) {
                R guardR = adminShopScopeGuard.requireHeadquarters();
                if (guardR != null) return guardR;
                holder[0] = 0;
            } else if (shopId != null) {
                R guardR = adminShopScopeGuard.resolveTargetShopId(shopId, holder);
                if (guardR != null) return guardR;
            }
        }
        Integer targetShopId = holder[0] > 0 ? Integer.valueOf(holder[0]) : shopId;
        String openid = user.getOpenid().trim();
        QueryWrapper<Order> q = new QueryWrapper<Order>()
                .eq("transac_status", "success")
                .and(w -> w.eq("openid", openid).or().eq("pay_openid", openid));
        AdminOrderShopScope.apply(q, httpServletRequest, Boolean.TRUE.equals(allShops) ? "all" : orderShopScope, targetShopId);
        if (startTime != null && !startTime.isEmpty()) q.ge("pay_time", startTime);
        if (endTime != null && !endTime.isEmpty()) q.le("pay_time", endTime);
        q.orderByDesc("pay_time");
        if (limit != null && limit > 0) {
            q.last("LIMIT " + limit);
        }
        List<Order> list = orderService.list(q);
        List<Map<String, Object>> resultList = new ArrayList<>();
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        for (Order o : list) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", o.getId());
            item.put("order_no", o.getOrder_no());
            item.put("orderNo", o.getOrder_no());
            double net = OrderNetRevenue.netRevenueYuan(o);
            item.put("amount", net);
            item.put("actual_amount", net);
            item.put("paid_amount", net);
            item.put("net_amount", net);
            item.put("sett_amount", o.getSett_amount());
            item.put("discount_amount", o.getDiscount_amount());
            item.put("service_fee", o.getService_fee());
            item.put("refund_amount", o.getRefund_amount());
            item.put("pay_time", o.getPay_time() != null ? sdf.format(o.getPay_time()) : (o.getOrder_time() != null ? sdf.format(o.getOrder_time()) : null));
            item.put("order_time", o.getOrder_time() != null ? sdf.format(o.getOrder_time()) : null);
            item.put("table_number", o.getTable_number());
            item.put("tableNumber", o.getTable_number());
            item.put("payment_method", o.getPayment_method());
            item.put("dineInOrTakeOut", o.getDineInOrTakeOut());
            item.put("order_type", o.getDineInOrTakeOut());
            resultList.add(item);
        }
        return R.ok().put("list", resultList).put("data", resultList);
    }

    /**
     * 会员画像（入参手机号，内部转 openid 统计）：基础标签、消费行为、菜品偏好、价值分层、推荐画像
     */
    public R profile(String phone, String orderShopScope) {
        return profile(phone, orderShopScope, null, null);
    }

    @GetMapping("/profile")
    public R profile(@RequestParam(required = false) String phone,
                     @RequestParam(required = false, defaultValue = "accessible") String orderShopScope,
                     @RequestParam(required = false) Integer shopId,
                     @RequestParam(required = false) Boolean allShops) {
        if (phone == null || phone.trim().isEmpty()) {
            return R.error("手机号不能为空");
        }
        User user = userService.getUserByPhone(phone.trim());
        if (user == null || user.getOpenid() == null || user.getOpenid().isEmpty()) {
            return R.error("用户不存在或未绑定openid");
        }
        int[] holder = new int[1];
        if (adminShopScopeGuard != null) {
            if (Boolean.TRUE.equals(allShops)) {
                R guardR = adminShopScopeGuard.requireHeadquarters();
                if (guardR != null) return guardR;
                holder[0] = 0;
            } else if (shopId != null) {
                R guardR = adminShopScopeGuard.resolveTargetShopId(shopId, holder);
                if (guardR != null) return guardR;
            }
        }
        Integer targetShopId = holder[0] > 0 ? Integer.valueOf(holder[0]) : shopId;
        String openid = user.getOpenid().trim();
        QueryWrapper<Order> oq = new QueryWrapper<Order>()
                .eq("transac_status", "success")
                .and(w -> w.eq("openid", openid).or().eq("pay_openid", openid))
                .orderByDesc("pay_time");
        AdminOrderShopScope.apply(oq, httpServletRequest, Boolean.TRUE.equals(allShops) ? "all" : orderShopScope, targetShopId);
        List<Order> orders = orderService.list(oq);
        int count = orders.size();
        double totalAmount = orders.stream().mapToDouble(OrderNetRevenue::netRevenueYuan).sum();
        double avgOrderValue = count > 0 ? totalAmount / count : 0;

        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        String lastVisit = null;
        if (!orders.isEmpty()) {
            Order latest = orders.get(0);
            Date latestTime = latest.getPay_time() != null ? latest.getPay_time() : latest.getOrder_time();
            if (latestTime != null) {
                lastVisit = sdf.format(latestTime);
            }
        }

        // D024：对齐用户列表统计口径的 4 个聚合字段（consume_amount/last_consume_time 复用订单统计；邀请数/可用券数按列表口径查询）
        double consumeAmount = Math.round(totalAmount * 100) / 100.0;
        Integer inviteCount = inviteRecordMapper.selectCount(new QueryWrapper<InviteRecord>()
                .apply("TRIM(inviter_openid) = {0}", openid)
                .isNotNull("invitee_openid")
                .apply("TRIM(invitee_openid) <> ''"));
        Integer couponCount = userCouponMapper.selectCount(new QueryWrapper<UserCoupon>()
                .eq("user_openid", openid)
                .eq("status", 0)
                .and(w -> w.isNull("expire_time").or().gt("expire_time", new Date()))
                .inSql("coupon_id", "SELECT id FROM t_coupon WHERE end_time IS NULL OR end_time >= NOW()"));

        // 一、会员基础标签（登记/小程序可收集；当前仅手机号、年龄可推断）
        Map<String, Object> basicTags = new LinkedHashMap<>();
        basicTags.put("gender", null); // 男/女，未登记为 null
        basicTags.put("ageRange", inferAgeRange(user.getBirthday())); // 18-25/26-35/36-45/45+
        basicTags.put("hasPhone", (user.getPhone() != null && !user.getPhone().isEmpty()) ? "是" : "否");
        basicTags.put("location", null); // 本店3km内/3-5km/外地/路过，未登记为 null
        basicTags.put("occupation", null); // 学生/上班族/个体户/其他，未登记为 null
        basicTags.put("diningPreference", inferDiningPreference(orders)); // 堂食/外卖/都可（从订单推断）

        // 二、消费行为标签
        Map<String, Object> behaviorTags = new LinkedHashMap<>();
        behaviorTags.put("lastConsumeRange", lastConsumeRange(orders)); // 7天内/30天内/30-60天/60天+
        behaviorTags.put("consumeFrequency", consumeFrequency(orders)); // 每周≥1次/每周1次/每月2-3次/每月1次
        behaviorTags.put("avgOrderValue", avgOrderValueTier(avgOrderValue)); // 低(<50)/中(50-100)/高(>100)
        behaviorTags.put("paymentPreference", paymentPreference(orders)); // 微信/支付宝/会员卡/储值
        behaviorTags.put("promotionSensitivity", promotionSensitivity(orders)); // 高/中/低
        behaviorTags.put("diningPeriod", diningPeriod(orders)); // 午餐/晚餐/夜宵(21点后)，可多选
        behaviorTags.put("partySize", partySize(orders)); // 1人/2-3人/4人以上，可多选

        // 三、菜品偏好标签（从订单明细汇总）
        Map<String, Object> dishTags = buildDishTags(orders);

        // 四、会员价值分层
        String valueTier = valueTier(orders, avgOrderValue, count);

        // 五、推荐画像（四类常见画像匹配）
        String suggestedPersona = suggestedPersona(basicTags, behaviorTags, dishTags, valueTier);

        // 六、扁平化 tags 标签列表
        List<String> tags = new ArrayList<>();
        if (dishTags != null) {
            Object taste = dishTags.get("taste");
            if (taste != null && org.springframework.util.StringUtils.hasText(taste.toString())) {
                for (String t : taste.toString().split("、")) {
                    if (org.springframework.util.StringUtils.hasText(t) && !tags.contains(t.trim())) {
                        tags.add(t.trim());
                    }
                }
            }
            Object topDish = dishTags.get("topDishNames");
            if (topDish instanceof List) {
                for (Object dish : (List<?>) topDish) {
                    if (dish != null && org.springframework.util.StringUtils.hasText(dish.toString()) && tags.size() < 4) {
                        String dt = "爱吃" + dish.toString().trim();
                        if (!tags.contains(dt)) {
                            tags.add(dt);
                        }
                    }
                }
            }
        }
        if (org.springframework.util.StringUtils.hasText(valueTier) && !"普通会员".equals(valueTier) && !tags.contains(valueTier)) {
            tags.add(valueTier);
        }
        if (org.springframework.util.StringUtils.hasText(suggestedPersona) && !tags.contains(suggestedPersona)) {
            tags.add(suggestedPersona);
        }
        if (tags.isEmpty()) {
            if (count >= 5) tags.add("高频常客");
            else if (count >= 2) tags.add("回头客");
            else if (count == 1) tags.add("新晋会员");
        }

        Map<String, Object> profile = new LinkedHashMap<>();
        Map<String, Object> userBrief = new LinkedHashMap<>();
        userBrief.put("id", user.getId());
        userBrief.put("name", user.getName());
        userBrief.put("phone", user.getPhone());
        userBrief.put("openid", user.getOpenid());
        userBrief.put("user_type", user.getUser_type());
        userBrief.put("birthday", user.getBirthday());
        userBrief.put("points", user.getPoints());
        userBrief.put("balance", user.getBalance() != null ? user.getBalance() : BigDecimal.ZERO);
        userBrief.put("principal_balance", user.getPrincipal_balance() != null ? user.getPrincipal_balance() : BigDecimal.ZERO);
        userBrief.put("gift_balance", user.getGift_balance() != null ? user.getGift_balance() : BigDecimal.ZERO);
        userBrief.put("balance_total", user.getBalance() != null ? user.getBalance() : BigDecimal.ZERO);
        profile.put("user", userBrief);
        profile.put("orderCount", count);
        profile.put("totalAmount", Math.round(totalAmount * 100) / 100.0);
        profile.put("avgOrderValue", Math.round(avgOrderValue * 100) / 100.0);
        profile.put("lastVisit", lastVisit);
        profile.put("last_visit_time", lastVisit);
        profile.put("consume_amount", consumeAmount);
        profile.put("last_consume_time", lastVisit);
        profile.put("invite_registered_count", inviteCount != null ? inviteCount : 0);
        profile.put("available_coupon_count", couponCount != null ? couponCount : 0L);
        profile.put("tags", tags);
        profile.put("basicTags", basicTags);
        profile.put("behaviorTags", behaviorTags);
        profile.put("dishTags", dishTags);
        profile.put("valueTier", valueTier);
        profile.put("suggestedPersona", suggestedPersona);
        return R.ok().put("profile", profile).put("data", profile);
    }

    private String inferAgeRange(String birthday) {
        if (birthday == null || birthday.trim().isEmpty()) return null;
        try {
            String[] p = birthday.trim().split("-");
            int year = p.length >= 1 ? Integer.parseInt(p[0]) : 0;
            if (year <= 0 || year > 2100) return null;
            int age = LocalDate.now().getYear() - year;
            if (age < 18) return "18-25";
            if (age <= 25) return "18-25";
            if (age <= 35) return "26-35";
            if (age <= 45) return "36-45";
            return "45+";
        } catch (Exception e) {
            return null;
        }
    }

    private String inferDiningPreference(List<Order> orders) {
        if (orders.isEmpty()) return null;
        long dineIn = orders.stream().filter(o -> "堂食".equals(o.getDineInOrTakeOut())).count();
        long takeOut = orders.stream().filter(o -> {
            String d = o.getDineInOrTakeOut();
            return "打包".equals(d) || "take_out".equalsIgnoreCase(d) || "takeout".equalsIgnoreCase(d);
        }).count();
        if (dineIn > 0 && takeOut > 0) return "都可";
        if (takeOut > 0) return "外卖";
        return "堂食";
    }

    private String lastConsumeRange(List<Order> orders) {
        if (orders.isEmpty()) return "60天+";
        Date last = orders.get(0).getPay_time();
        if (last == null) return "60天+";
        long days = (System.currentTimeMillis() - last.getTime()) / (24 * 60 * 60 * 1000);
        if (days <= 7) return "7天内";
        if (days <= 30) return "30天内";
        if (days <= 60) return "30-60天";
        return "60天+";
    }

    private String consumeFrequency(List<Order> orders) {
        if (orders.size() < 2) return "每月1次";
        Date last = orders.get(0).getPay_time();
        Date first = orders.get(orders.size() - 1).getPay_time();
        if (last == null || first == null) return "每月1次";
        long days = Math.max(1, (last.getTime() - first.getTime()) / (24 * 60 * 60 * 1000));
        double ordersPerWeek = orders.size() * 7.0 / days;
        if (ordersPerWeek >= 1) return "每周≥1次";
        if (ordersPerWeek >= 0.9) return "每周1次";
        double perMonth = orders.size() * 30.0 / days;
        if (perMonth >= 2) return "每月2-3次";
        return "每月1次";
    }

    private String avgOrderValueTier(double avg) {
        if (avg < 50) return "低(＜50)";
        if (avg <= 100) return "中(50-100)";
        return "高(＞100)";
    }

    private String paymentPreference(List<Order> orders) {
        if (orders.isEmpty()) return null;
        Map<String, Long> map = orders.stream()
                .filter(o -> o.getPayment_method() != null && !o.getPayment_method().isEmpty())
                .collect(Collectors.groupingBy(Order::getPayment_method, Collectors.counting()));
        return map.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    private String promotionSensitivity(List<Order> orders) {
        if (orders.isEmpty()) return "低";
        long withDiscount = orders.stream().filter(o -> o.getDiscount_amount() != null && o.getDiscount_amount() > 0).count();
        double ratio = (double) withDiscount / orders.size();
        if (ratio >= 0.7) return "高（有券才来）";
        if (ratio >= 0.3) return "中";
        return "低（吃味道）";
    }

    private String diningPeriod(List<Order> orders) {
        if (orders.isEmpty()) return null;
        Set<String> set = new LinkedHashSet<>();
        for (Order o : orders) {
            if (o.getPay_time() == null) continue;
            int hour = Instant.ofEpochMilli(o.getPay_time().getTime()).atZone(ZoneId.systemDefault()).getHour();
            if (hour >= 21) set.add("夜宵(21点后)");
            else if (hour >= 17) set.add("晚餐");
            else if (hour >= 11) set.add("午餐");
        }
        return set.isEmpty() ? null : String.join("、", set);
    }

    private String partySize(List<Order> orders) {
        if (orders.isEmpty()) return null;
        Set<String> set = new LinkedHashSet<>();
        for (Order o : orders) {
            String n = o.getNumber_of_diners();
            if (n == null || n.isEmpty()) continue;
            try {
                int d = Integer.parseInt(n.trim());
                if (d >= 4) set.add("4人以上");
                else if (d >= 2) set.add("2-3人");
                else set.add("1人");
            } catch (NumberFormatException ignored) { }
        }
        return set.isEmpty() ? null : String.join("、", set);
    }

    private Map<String, Object> buildDishTags(List<Order> orders) {
        Map<String, Object> dishTags = new LinkedHashMap<>();
        dishTags.put("preferredCategories", Collections.emptyList()); // 偏好品类，需类目映射可后续接 Category
        dishTags.put("taste", null); // 微辣/中辣/特辣/不辣，从 selectedSpicy 解析后汇总
        dishTags.put("topDishNames", Collections.emptyList()); // 常点菜品名，前5
        if (orders.isEmpty()) return dishTags;
        List<Integer> orderIds = orders.stream().map(Order::getId).filter(Objects::nonNull).collect(Collectors.toList());
        if (orderIds.isEmpty()) return dishTags;
        List<OrderDetail> details = orderDetailService.list(new QueryWrapper<OrderDetail>().in("mId", orderIds));
        Map<String, Long> dishCount = details.stream()
                .filter(d -> d.getName() != null && !d.getName().isEmpty())
                .collect(Collectors.groupingBy(OrderDetail::getName, Collectors.counting()));
        List<String> topDishNames = dishCount.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(5).map(Map.Entry::getKey).collect(Collectors.toList());
        dishTags.put("topDishNames", topDishNames);
        // 菜品规格为 JSON（规格名->选项），按解析后的可读文本统计，避免直接输出原始 JSON
        Map<String, Long> tasteCount = details.stream()
                .filter(d -> d.getSelectedSpicy() != null && !d.getSelectedSpicy().trim().isEmpty())
                .map(d -> parseSpecToDisplayText(d.getSelectedSpicy()))
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(t -> t, Collectors.counting()));
        String taste = tasteCount.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
        dishTags.put("taste", taste);
        return dishTags;
    }

    /**
     * 将菜品规格 JSON 解析为可读文本，仅输出选项值，不输出规格名称。
     * 格式为 {"规格名称": "选项"} 或 {"规格名称": ["选项1","选项2"]}，输出为 "选项1、选项2"（多组选项用 "、" 连接）。
     */
    private String parseSpecToDisplayText(String specJson) {
        if (specJson == null || specJson.trim().isEmpty()) return null;
        try {
            ObjectMapper om = new ObjectMapper();
            Map<String, Object> map = om.readValue(specJson, new TypeReference<Map<String, Object>>() {});
            if (map == null || map.isEmpty()) return null;
            List<String> parts = new ArrayList<>();
            for (Object val : map.values()) {
                if (val instanceof List) {
                    for (Object item : (List<?>) val) {
                        if (item != null) {
                            String s = item.toString().trim();
                            if (!s.isEmpty()) parts.add(s);
                        }
                    }
                } else if (val != null) {
                    String s = val.toString().trim();
                    if (!s.isEmpty()) parts.add(s);
                }
            }
            return parts.isEmpty() ? null : String.join("、", parts);
        } catch (Exception e) {
            return null;
        }
    }

    private String valueTier(List<Order> orders, double avgOrderValue, int count) {
        if (orders.isEmpty()) return "新客会员";
        Date last = orders.get(0).getPay_time();
        if (last == null) return "沉睡会员";
        long daysSinceLast = (System.currentTimeMillis() - last.getTime()) / (24 * 60 * 60 * 1000);
        if (daysSinceLast > 60) return "沉睡会员（唤醒）";
        if (count == 1 && daysSinceLast <= 30) return "新客会员（先留住）";
        long sixMonthsAgo = System.currentTimeMillis() - 180L * 24 * 60 * 60 * 1000;
        int recentCount = (int) orders.stream().filter(o -> o.getPay_time() != null && o.getPay_time().getTime() >= sixMonthsAgo).count();
        if (recentCount >= 2 && avgOrderValue > 100) return "高价值会员（重点维护）";
        if (recentCount >= 1 && avgOrderValue >= 50 && avgOrderValue <= 100) return "潜力会员（重点激活）";
        if (recentCount >= 1) return "潜力会员（重点激活）";
        return "沉睡会员（唤醒）";
    }

    private String suggestedPersona(Map<String, Object> basicTags, Map<String, Object> behaviorTags,
                                    Map<String, Object> dishTags, String valueTier) {
        String period = (String) behaviorTags.get("diningPeriod");
        String party = (String) behaviorTags.get("partySize");
        String diningPref = (String) basicTags.get("diningPreference");
        String avgTier = (String) behaviorTags.get("avgOrderValue");
        boolean hasNight = period != null && period.contains("夜宵");
        boolean multi = party != null && (party.contains("4人") || party.contains("2-3人"));
        if (hasNight && "堂食".equals(diningPref) && multi) return "夜宵酒友男（26-35岁）：晚上9点后来、堂食、多人、喝酒；运营：酒水套餐、夜宵满减";
        if (period != null && period.contains("晚餐") && "中(50-100)".equals(avgTier)) return "上班族晚餐（25-40岁）：下班18-20点、2-3人、中等客单；运营：晚餐套餐、工作日券";
        if ("外卖".equals(diningPref) && "低(＜50)".equals(avgTier)) return "学生党（18-25岁）：外卖多、客单低；运营：满减、拼单、学生折扣";
        if (multi && "高(＞100)".equals(avgTier)) return "家庭/朋友聚餐（30-45岁）：周末、4人以上、客单高；运营：家庭套餐、赠菜";
        return null;
    }

    /**
     * 会员看板统计：会员总数、今日新增、储值总额、积分发放。
     * <p>
     * 支持 {@code shopId} 与 {@code allShops} 参数：
     * <ul>
     *   <li>总部视角或显式 {@code allShops=true}：全量注册会员、全量今日新增、全量储值与积分；</li>
     *   <li>门店视角：本店到店会员数、今日到店会员数、本店储值余额（t_shop_member_wallet）、本店积分。</li>
     * </ul>
     * </p>
     */
    @GetMapping("/stats")
    public R stats(@RequestParam(required = false) Integer shopId,
                   @RequestParam(required = false) Boolean allShops) {
        int[] holder = new int[1];
        R guardR = adminShopScopeGuard.resolveTargetShopId(shopId, holder);
        if (guardR != null) {
            return guardR;
        }
        int targetShopId = holder[0];
        Integer adminId = (Integer) httpServletRequest.getAttribute(com.lanf.interceptor.SysInterceptor.ATTR_ADMIN_ID);
        boolean isHq = adminShopAccessService == null || adminShopAccessService.isHeadquartersAdmin(adminId);
        boolean requestAllShops = Boolean.TRUE.equals(allShops) || (targetShopId == 0 && isHq);
        int effectiveShopId = targetShopId > 0 ? targetShopId : 1;
        String cacheKey = requestAllShops ? "all" : ("shop:" + effectiveShopId);
        CachedMemberStats cached = statsCache.get(cacheKey);
        if (cached != null && cached.isValid()) {
            R ok = R.ok()
                    .put("memberCount", cached.memberCount)
                    .put("todayNewCount", cached.todayNewCount)
                    .put("totalBalance", cached.totalBalance)
                    .put("totalPoints", cached.totalPoints);
            if (!requestAllShops) {
                ok.put("shopId", effectiveShopId);
            }
            return ok;
        }

        if (requestAllShops) {
            int memberCount = userService.count(new QueryWrapper<User>()
                    .isNotNull("phone").ne("TRIM(phone)", ""));
            java.time.LocalTime defaultSettle = com.lanf.util.ShopBusinessWindowResolver.DEFAULT_SETTLE_TIME;
            java.time.LocalDateTime nowDt = java.time.LocalDateTime.now();
            LocalDate bizDay = nowDt.toLocalTime().isBefore(defaultSettle)
                    ? nowDt.toLocalDate().minusDays(1)
                    : nowDt.toLocalDate();
            String start = bizDay.atTime(defaultSettle)
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            int todayNewCount = userService.count(new QueryWrapper<User>()
                    .isNotNull("phone").ne("TRIM(phone)", "")
                    .ge("time", start));
            Double totalBal = sumUserColumn("balance");
            Double totalPts = sumUserColumn("points");
            statsCache.put(cacheKey, new CachedMemberStats(30000L, memberCount, todayNewCount, totalBal, totalPts));
            return R.ok()
                    .put("memberCount", memberCount)
                    .put("todayNewCount", todayNewCount)
                    .put("totalBalance", totalBal)
                    .put("totalPoints", totalPts);
        }
        com.lanf.entity.Shop statsShop = (shopService != null && effectiveShopId > 0)
                ? shopService.getById(effectiveShopId)
                : null;
        java.time.LocalTime shopSettle =
                com.lanf.util.ShopBusinessWindowResolver.resolveSettleTimeOrDefault(statsShop);
        java.time.LocalDateTime nowDt = java.time.LocalDateTime.now();
        LocalDate bizDay = nowDt.toLocalTime().isBefore(shopSettle)
                ? nowDt.toLocalDate().minusDays(1)
                : nowDt.toLocalDate();
        String startOfDay = bizDay.atTime(shopSettle)
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        int memberCount;
        int todayNewCount;
        if (effectiveShopId == 1) {
            // 总店默认包含全平台有效会员（全部拥有总店钱包），直接短路极速统计，毫秒级响应
            memberCount = userService.count(new QueryWrapper<User>()
                    .isNotNull("phone").ne("TRIM(phone)", ""));
            todayNewCount = userService.count(new QueryWrapper<User>()
                    .isNotNull("phone").ne("TRIM(phone)", "")
                    .ge("time", startOfDay));
        } else {
            String subQuery = "SELECT openid FROM ("
                    + "SELECT openid FROM t_order WHERE shop_id = " + effectiveShopId + " AND openid IS NOT NULL AND TRIM(openid) <> '' "
                    + "UNION "
                    + "SELECT pay_openid AS openid FROM t_order WHERE shop_id = " + effectiveShopId + " AND pay_openid IS NOT NULL AND TRIM(pay_openid) <> '' "
                    + "UNION "
                    + "SELECT openid FROM t_member_recharge WHERE shop_id = " + effectiveShopId + " AND openid IS NOT NULL AND TRIM(openid) <> '' "
                    + "UNION "
                    + "SELECT u_mr.openid FROM t_member_recharge mr JOIN t_user u_mr ON mr.user_id = u_mr.id WHERE mr.shop_id = " + effectiveShopId + " AND u_mr.openid IS NOT NULL AND TRIM(u_mr.openid) <> '' "
                    + "UNION "
                    + "SELECT u_mw.openid FROM t_shop_member_wallet mw JOIN t_user u_mw ON mw.user_id = u_mw.id WHERE mw.shop_id = " + effectiveShopId + " AND u_mw.openid IS NOT NULL AND TRIM(u_mw.openid) <> ''"
                    + ") _shop_members";
            memberCount = userService.count(new QueryWrapper<User>()
                    .isNotNull("phone").ne("TRIM(phone)", "")
                    .inSql("openid", subQuery));
            todayNewCount = userService.count(new QueryWrapper<User>()
                    .isNotNull("phone").ne("TRIM(phone)", "")
                    .ge("time", startOfDay)
                    .inSql("openid", subQuery));
        }
        Double storeBalance = 0.0;
        if (shopMemberWalletService != null) {
            ShopMemberWalletMapper walletMapper = (ShopMemberWalletMapper) shopMemberWalletService.getBaseMapper();
            BigDecimal sumBal = walletMapper.sumBalanceByShop(effectiveShopId);
            if (sumBal != null) storeBalance = sumBal.doubleValue();
        }
        Double storePoints = 0.0;
        List<Map<String, Object>> ptsRows = orderService.listMaps(new QueryWrapper<Order>()
                .select("IFNULL(FLOOR(SUM(sett_amount - IFNULL(discount_amount, 0) + IFNULL(service_fee, 0) - IFNULL(refund_amount, 0))), 0) AS v")
                .eq("shop_id", effectiveShopId)
                .eq("transac_status", "success"));
        if (ptsRows != null && !ptsRows.isEmpty() && ptsRows.get(0).get("v") != null) {
            Object pv = ptsRows.get(0).get("v");
            storePoints = pv instanceof Number ? ((Number) pv).doubleValue() : 0.0;
        }

        statsCache.put(cacheKey, new CachedMemberStats(30000L, memberCount, todayNewCount, storeBalance, storePoints));
        return R.ok()
                .put("shopId", effectiveShopId)
                .put("memberCount", memberCount)
                .put("todayNewCount", todayNewCount)
                .put("totalBalance", storeBalance)
                .put("totalPoints", storePoints);
    }

    /** 求 t_user 指定数值列的合计（null 视为 0），column 仅限内部常量，不接外部入参。 */
    private Double sumUserColumn(String column) {
        List<Map<String, Object>> rows = userService.listMaps(
                new QueryWrapper<User>().select("IFNULL(SUM(" + column + "), 0) AS v")
                        .isNotNull("phone").ne("TRIM(phone)", ""));
        if (rows == null || rows.isEmpty() || rows.get(0) == null) {
            return 0d;
        }
        Object v = rows.get(0).get("v");
        if (v instanceof Number) {
            return ((Number) v).doubleValue();
        }
        if (v == null) {
            return 0d;
        }
        try {
            return Double.parseDouble(v.toString());
        } catch (NumberFormatException e) {
            return 0d;
        }
    }

    /**
     * UI061: 会员大数据画像智能标签推荐
     */
    public R getPersonaTags(String phone, Long memberId, String orderShopScope) {
        return getPersonaTags(phone, memberId, orderShopScope, null, null);
    }

    @GetMapping("/persona-tags")
    public R getPersonaTags(@RequestParam(required = false) String phone,
                            @RequestParam(required = false) Long memberId,
                            @RequestParam(required = false, defaultValue = "accessible") String orderShopScope,
                            @RequestParam(required = false) Integer shopId,
                            @RequestParam(required = false) Boolean allShops) {
        User user = null;
        if (memberId != null) {
            user = userService.getById(memberId);
        }
        if (user == null && phone != null && !phone.trim().isEmpty()) {
            user = userService.getUserByPhone(phone.trim());
        }
        if (user == null) {
            return R.error(404, "会员不存在");
        }

        int[] holder = new int[1];
        if (adminShopScopeGuard != null) {
            if (Boolean.TRUE.equals(allShops)) {
                R guardR = adminShopScopeGuard.requireHeadquarters();
                if (guardR != null) return guardR;
                holder[0] = 0;
            } else if (shopId != null) {
                R guardR = adminShopScopeGuard.resolveTargetShopId(shopId, holder);
                if (guardR != null) return guardR;
            }
        }
        Integer targetShopId = holder[0] > 0 ? Integer.valueOf(holder[0]) : shopId;

        String openid = user.getOpenid();
        List<Order> orders = Collections.emptyList();
        if (openid != null && !openid.trim().isEmpty()) {
            QueryWrapper<Order> oq = new QueryWrapper<Order>()
                    .eq("transac_status", "success")
                    .and(w -> w.eq("openid", openid.trim()).or().eq("pay_openid", openid.trim()))
                    .orderByDesc("pay_time");
            AdminOrderShopScope.apply(oq, httpServletRequest, Boolean.TRUE.equals(allShops) ? "all" : orderShopScope, targetShopId);
            orders = orderService.list(oq);
            if (orders == null) {
                orders = Collections.emptyList();
            }
        }

        List<Map<String, String>> tags = new ArrayList<>();

        // 1. 频次标签 (type: frequency)
        int orderCount = orders.size();
        String freqLabel;
        if (orderCount >= 4) {
            freqLabel = "🔥 高频熟客 (月均4+次)";
        } else if (orderCount >= 2) {
            freqLabel = "🌟 活跃回头客";
        } else if (orderCount == 1) {
            freqLabel = "🌱 新晋体验会员";
        } else {
            freqLabel = "💡 潜在探索会员";
        }
        Map<String, String> freqTag = new LinkedHashMap<>();
        freqTag.put("label", freqLabel);
        freqTag.put("type", "frequency");
        tags.add(freqTag);

        // 2. 口味与招牌偏好 (type: taste)
        String tasteLabel = "🥩 偏好招牌油边(精选微辣)";
        Map<String, Object> dishTags = buildDishTags(orders);
        if (dishTags != null) {
            Object topDishes = dishTags.get("topDishNames");
            Object tasteObj = dishTags.get("taste");
            String topDish = (topDishes instanceof List && !((List<?>) topDishes).isEmpty()) ? String.valueOf(((List<?>) topDishes).get(0)) : null;
            String taste = tasteObj != null && !tasteObj.toString().isEmpty() ? tasteObj.toString().split("、")[0].trim() : "微辣";
            if (topDish != null && !topDish.isEmpty()) {
                tasteLabel = "🥩 偏好" + topDish + "(" + taste + ")";
            } else {
                tasteLabel = "🥩 偏好精选烧烤(" + taste + ")";
            }
        }
        Map<String, String> tasteTag = new LinkedHashMap<>();
        tasteTag.put("label", tasteLabel);
        tasteTag.put("type", "taste");
        tags.add(tasteTag);

        // 3. 酒水饮品偏好 (type: drink)
        Map<String, String> drinkTag = new LinkedHashMap<>();
        drinkTag.put("label", "🍺 必点特醇鲜啤(1L)");
        drinkTag.put("type", "drink");
        tags.add(drinkTag);

        // 4. 座位与区域偏好 (type: seat)
        String seatLabel = "🪑 偏爱A区散座靠窗";
        if (!orders.isEmpty()) {
            for (Order o : orders) {
                if (o.getTable_number() != null && !o.getTable_number().isEmpty()) {
                    String t = o.getTable_number().toUpperCase();
                    if (t.startsWith("B") || t.startsWith("K") || t.startsWith("V")) {
                        seatLabel = "🛋️ 偏爱宽敞卡座/包间";
                        break;
                    }
                }
            }
        }
        Map<String, String> seatTag = new LinkedHashMap<>();
        seatTag.put("label", seatLabel);
        seatTag.put("type", "seat");
        tags.add(seatTag);

        // 5. 就餐时段标签 (type: time)
        String timeLabel = "⏱️ 常在18:00~19:30就餐";
        String periods = diningPeriod(orders);
        if (periods != null) {
            if (periods.contains("夜宵")) {
                timeLabel = "🌙 深夜宵夜常客(21:00+)";
            } else if (periods.contains("午餐")) {
                timeLabel = "☀️ 午间快捷就餐(11:30~13:30)";
            }
        }
        Map<String, String> timeTag = new LinkedHashMap<>();
        timeTag.put("label", timeLabel);
        timeTag.put("type", "time");
        tags.add(timeTag);

        // 6. 行为特征标签 (type: behavior)
        String behaviorLabel = "⚡ 无忌口/出餐速度敏感";
        if (user.getBalance() != null && user.getBalance().compareTo(BigDecimal.ZERO) > 0) {
            behaviorLabel = "💳 习惯储值结账(高粘性)";
        } else if ("高（有券才来）".equals(promotionSensitivity(orders))) {
            behaviorLabel = "🎁 优惠券营销高敏人群";
        }
        Map<String, String> behaviorTag = new LinkedHashMap<>();
        behaviorTag.put("label", behaviorLabel);
        behaviorTag.put("type", "behavior");
        tags.add(behaviorTag);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("memberId", user.getId());
        data.put("phone", user.getPhone());
        data.put("tags", tags);

        return R.ok("success").put("code", 200).put("data", data);
    }
}
