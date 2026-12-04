package com.lanf.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import com.lanf.entity.Table;
import com.lanf.entity.User;
import com.lanf.entity.UserCoupon;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.payment.service.PaymentCapabilityService;
import com.lanf.payment.service.PaymentRefundLedger;
import com.lanf.payment.service.CashierCollectionIntentService;
import com.lanf.payment.service.WechatJsapiPaymentService;
import com.lanf.payment.success.PaymentSuccessHandler;
import com.lanf.payment.support.PaymentChannelCatalog;
import com.lanf.payment.support.PaymentDiningTypeUtil;
import com.lanf.util.OrderCheckoutChangeHelper;
import com.lanf.util.OrderNetRevenue;
import com.lanf.util.OrderPayChannelAmounts;
import com.lanf.util.UserWalletSplitUtil;
import com.lanf.util.AfterCommitExecutor;
import com.lanf.entity.PaymentLedger;
import com.lanf.entity.DrawerSession;
import com.lanf.entity.Shop;
import com.lanf.util.ShopBusinessWindowResolver;
import com.lanf.access.model.AccessContext;
import com.lanf.access.service.ApprovalService;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.security.SecurityAuditService;
import com.lanf.security.SensitiveOperationAuthorizationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import javax.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.Collections;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Owns cashier settlement as one database transaction. The order row lock is the
 * idempotency/concurrency boundary; wallet and order mutations commit or roll back together.
 */
@Service
public class CashierCheckoutService {

    private static final Logger log = LoggerFactory.getLogger(CashierCheckoutService.class);

    private static final String CASHIER_OPENID = "cashier_system";
    private static final String DINE_IN = "堂食";
    private static final String TAKE_OUT = "打包";
    private static final String LEGACY_DINE_IN = "\u936B\u509E\uE5E4";
    private static final String LEGACY_TAKE_OUT = "\u93B5\u64B3\u5BD8";
    private static final String LEGACY_TAKE_AWAY = "\u6FB6\u6827\u752B";

    @Autowired
    private IOrderService orderService;
    @Autowired
    private ITableService tableService;
    @Autowired
    private IUserService userService;
    @Autowired
    private UserCouponMapper userCouponMapper;
    @Autowired
    private PaymentCapabilityService paymentCapabilityService;
    @Autowired
    private PaymentRefundLedger paymentRefundLedger;
    @Autowired
    private CashierCollectionIntentService collectionIntentService;
    @Autowired
    private WechatJsapiPaymentService wechatJsapiPaymentService;
    @Autowired
    private PaymentSuccessHandler paymentSuccessHandler;
    @Autowired
    private PaymentLedgerService paymentLedgerService;
    @Autowired(required = false)
    private DrawerSessionService drawerSessionService;
    @Autowired(required = false)
    private IShopService shopService;
    @Autowired(required = false)
    private IAdminPermissionService adminPermissionService;
    @Autowired(required = false)
    private IAdminShopAccessService adminShopAccessService;
    @Autowired(required = false)
    private SensitiveOperationAuthorizationService sensitiveOperationAuthorizationService;
    @Autowired(required = false)
    private ApprovalService approvalService;
    @Autowired(required = false)
    private SecurityAuditService securityAuditService;
    @Autowired(required = false)
    private HttpServletRequest httpServletRequest;
    @Autowired(required = false)
    private com.lanf.service.IShopMemberWalletService shopMemberWalletService;

    @Autowired
    private WalletRefundAuthority walletRefundAuthority;
    @Autowired(required = false)
    private com.lanf.payment.mapper.WechatNativePaymentAttemptMapper nativeAttemptMapper;
    @Autowired(required = false)
    private com.lanf.mapper.DailyCloseSnapshotMapper dailyCloseSnapshotMapper;
    @Autowired(required = false)
    private IDailyStatService dailyStatService;
    @Autowired(required = false)
    private com.lanf.payment.channel.wechat.WechatJsapiChannel wechatJsapiChannel;

    public static final String PERMISSION_ADMIN_MANAGE = "admin:manage";

    public boolean isForceCheckout(Map<String, Object> body) {
        if (body == null) return false;
        Object val = body.get("force");
        if (val == null) val = body.get("force_checkout");
        if (val == null) val = body.get("forceCheckout");
        if (val instanceof Boolean) return (Boolean) val;
        if (val instanceof Number) return ((Number) val).intValue() == 1;
        if (val != null) {
            String s = val.toString().trim().toLowerCase();
            return "true".equals(s) || "1".equals(s);
        }
        return false;
    }

    private static final ThreadLocal<Integer> PRE_AUTHORIZED_FORCE_ADMIN_ID = new ThreadLocal<>();

    /**
     * 供同服务链路（如并桌合单结账）在已完成一次强制结账授权校验后，安全传递预授权管理员 ID，
     * 禁止从不可信的客户端 JSON 请求体读取 _forcePreAuthorized / _authorizedAdminId。
     */
    public R checkoutWithPreAuthorizedForce(Integer shopId, Map<String, Object> body, Integer preAuthorizedAdminId) {
        if (preAuthorizedAdminId == null) {
            return checkout(shopId, body);
        }
        PRE_AUTHORIZED_FORCE_ADMIN_ID.set(preAuthorizedAdminId);
        try {
            return checkout(shopId, body);
        } finally {
            PRE_AUTHORIZED_FORCE_ADMIN_ID.remove();
        }
    }

    /**
     * 校验强制结账所需的 admin:manage 权限。
     * 返回 null 表示校验通过（返回已授权管理员 ID）；返回非空 R 表示权限不足被拦截。
     */
    public R checkForceCheckoutPermission(Integer shopId, Map<String, Object> body, Integer[] authorizedAdminIdOut) {
        Integer preAuthorized = PRE_AUTHORIZED_FORCE_ADMIN_ID.get();
        if (preAuthorized != null) {
            if (authorizedAdminIdOut != null && authorizedAdminIdOut.length > 0) {
                authorizedAdminIdOut[0] = preAuthorized;
            }
            return null;
        }

        Integer operatorId = null;
        if (httpServletRequest != null) {
            Object attr = httpServletRequest.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
            if (attr instanceof Integer) {
                operatorId = (Integer) attr;
            }
        } else {
            operatorId = intVal(body, "operator_id", "operatorId", "admin_id", "adminId");
        }

        // 1. 操作人自身具备超管身份或拥有 admin:manage 权限
        if (operatorId != null) {
            if (adminShopAccessService != null && adminShopAccessService.isSuperAdmin(operatorId)) {
                if (authorizedAdminIdOut != null && authorizedAdminIdOut.length > 0) {
                    authorizedAdminIdOut[0] = operatorId;
                }
                return null;
            }
            if (adminPermissionService != null) {
                Set<String> codes = adminPermissionService.getPermissionCodesByAdminId(operatorId);
                if (codes != null && codes.contains(PERMISSION_ADMIN_MANAGE)) {
                    if (authorizedAdminIdOut != null && authorizedAdminIdOut.length > 0) {
                        authorizedAdminIdOut[0] = operatorId;
                    }
                    return null;
                }
            }
        }

        // 2. 尝试审批令牌授权
        String approvalToken = text(body, "approvalToken", "approval_token");
        if (StringUtils.hasText(approvalToken) && approvalService != null && operatorId != null) {
            String orderNo = text(body, "order_no", "orderNo");
            AccessContext ctx = AccessContext.builder()
                    .adminId(operatorId)
                    .shopId(shopId)
                    .permissionCode(PERMISSION_ADMIN_MANAGE)
                    .resourceType("ORDER")
                    .resourceId(orderNo != null ? orderNo : "N/A")
                    .terminalId(text(body, "terminalId", "terminal_id"))
                    .build();
            if (approvalService.validateAndConsume(approvalToken, ctx)) {
                if (authorizedAdminIdOut != null && authorizedAdminIdOut.length > 0) {
                    authorizedAdminIdOut[0] = operatorId;
                }
                return null;
            }
            return R.error(40321, "授权令牌无效、已过期或不匹配当前业务");
        }

        // 3. 尝试主管现场密码授权
        if (sensitiveOperationAuthorizationService != null) {
            SensitiveOperationAuthorizationService.Decision decision =
                    sensitiveOperationAuthorizationService.authorize(
                            body, PERMISSION_ADMIN_MANAGE, shopId, false);
            if (decision.isAllowed()) {
                if (authorizedAdminIdOut != null && authorizedAdminIdOut.length > 0) {
                    authorizedAdminIdOut[0] = decision.getAdmin().getId();
                }
                return null;
            }
        }

        return R.error(403, "强制结账需要具备 " + PERMISSION_ADMIN_MANAGE + " 权限");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public R checkout(Integer shopId, Map<String, Object> body) {
        return checkoutInternal(shopId, body, true);
    }

    /**
     * 结账但保留订单原有 merchantId（个人收款回调专用）。
     * 正常收银结账请使用 {@link #checkout(Integer, Map)}，本方法不会把 merchantId 覆盖为 1。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public R checkoutKeepMerchantId(Integer shopId, Map<String, Object> body) {
        return checkoutInternal(shopId, body, false);
    }

    private R checkoutInternal(Integer shopId, Map<String, Object> body, boolean writeMerchantId) {
        if (shopId == null || shopId <= 0) {
            return R.error(4001, "缺少门店上下文");
        }
        String orderNo = text(body, "order_no", "orderNo");
        if (!StringUtils.hasText(orderNo)) {
            return R.error("订单号不能为空");
        }
        Order order = lockOrder(orderNo, shopId);
        if (order == null) {
            return R.error("订单不存在或不属于当前门店");
        }
        normalizeLegacyDiningType(order);

        String requestedMethod = PaymentChannelCatalog.normalizePaymentMethod(
                defaultText(text(body, "payment_method", "paymentMethod"), "cash"));
        String requestedCode = PaymentChannelCatalog.codeFromPaymentMethod(requestedMethod);
        if (requestedCode == null) {
            return R.error("不支持的支付渠道：" + requestedMethod);
        }
        if ("success".equalsIgnoreCase(order.getTransac_status())) {
            if (!Objects.equals(requestedMethod,
                    PaymentChannelCatalog.normalizePaymentMethod(order.getPayment_method()))) {
                return R.error("订单已使用其他支付方式结账");
            }
            return success(order, true, findPayer(order));
        }
        if (!"unsettled".equalsIgnoreCase(order.getTransac_status())) {
            return R.error("订单状态不允许结账");
        }
        if (StringUtils.hasText(order.getMaster_order_no())) {
            boolean allowSlave = Boolean.TRUE.equals(body.get("allowSlaveOrderCheckout"))
                    || Boolean.TRUE.equals(body.get("table_checkout"));
            if (!allowSlave) {
                return R.error("该订单为并台从单，不支持单独结账，请通过主桌统一结账");
            }
        }
        if (!Boolean.TRUE.equals(body.get("allowSlaveOrderCheckout"))
                && !Boolean.TRUE.equals(body.get("table_checkout"))) {
            long slaveCount = orderService.count(new QueryWrapper<Order>()
                    .eq("shop_id", shopId)
                    .eq("master_order_no", order.getOrder_no())
                    .eq("transac_status", "unsettled"));
            if (slaveCount > 0) {
                return R.error("该桌台存在并台从单，不支持单笔结账，请通过主桌统一结账");
            }
        }
        if (!paymentCapabilityService.isCashierPaymentMethodEnabled(
                shopId, requestedCode)) {
            return R.error("当前门店未启用支付渠道：" + requestedMethod);
        }

        boolean force = isForceCheckout(body);

        // 手工结账属于另一种资金事实。必须先收敛可能已拉起的 JSAPI 支付：
        // 已成功则阻止手工结账，未支付则关单，未知状态则 fail closed（force 模式放行并清理）。
        try {
            wechatJsapiPaymentService.prepareForAmountMutation(order);
        } catch (IllegalStateException ex) {
            if (ex.getMessage() != null && ex.getMessage().contains("已被微信支付")) {
                R syncResult = wechatJsapiPaymentService.syncPaymentStatus(order);
                if (syncResult != null && Integer.valueOf(0).equals(syncResult.get("code"))) {
                    Order reloaded = orderService.getById(order.getId());
                    if (reloaded == null) { reloaded = order; }
                    if (reloaded != null && "success".equalsIgnoreCase(reloaded.getTransac_status())) {
                        log.info("收银结账识别到订单已微信支付成功，自动补全入账并返回成功: orderNo={}", orderNo);
                        return success(reloaded, true, findPayer(reloaded));
                    }
                }
            }
            if (force) {
                log.warn("强制结账放行未收敛的微信支付单: orderNo={}, reason={}", orderNo, ex.getMessage());
            } else {
                throw ex;
            }
        } catch (Exception ex) {
            if (force) {
                log.warn("强制结账放行微信支付收敛异常: orderNo={}, reason={}", orderNo, ex.getMessage());
            } else {
                throw new IllegalStateException("微信支付状态核验失败：" + ex.getMessage(), ex);
            }
        }

        double payable = OrderNetRevenue.netRevenueYuan(order);
        if (!Double.isFinite(payable) || payable < 0d) {
            return R.error("订单应付金额无效");
        }
        Order request = paymentRequest(body);
        order.setPayment_method(requestedMethod);

        int requestedBalanceFen;
        try {
            if (PaymentChannelCatalog.NAME_COMBINED_PAY.equals(requestedMethod)) {
                validateCombinedCapabilities(shopId, request);
                OrderPayChannelAmounts.applyOnlineCombined(order, request, payable);
                requestedBalanceFen = fen(order.getPay_amount_balance());
            } else {
                Double cashAmount = number(body, "cash_amount", "cashAmount",
                        "checkout_cash_amount", "checkoutCashAmount",
                        "pay_cash_amount", "payCashAmount");
                if (cashAmount == null) {
                    cashAmount = request.getPay_amount_cash();
                }
                if (cashAmount != null && cashAmount > 0d) {
                    OrderPayChannelAmounts.applyFromPaymentMethodLabelWithOptionalCash(
                            order, requestedMethod, payable, cashAmount);
                } else {
                    OrderPayChannelAmounts.applyFromPaymentMethodLabel(order, requestedMethod, payable);
                }
                requestedBalanceFen = PaymentChannelCatalog.NAME_BALANCE_PAY.equals(requestedMethod)
                        ? (int) Math.round(payable * 100d) : 0;
            }
        } catch (IllegalArgumentException ex) {
            return R.error(ex.getMessage());
        }

        OrderCheckoutChangeHelper.fillFromMap(order, body);
        OrderCheckoutChangeHelper.ResolvedChange change =
                new OrderCheckoutChangeHelper.ResolvedChange();
        String changeError = OrderCheckoutChangeHelper.validateAndResolve(
                order, nz(order.getPay_amount_cash()), change);
        if (changeError != null) {
            return R.error(changeError);
        }

        Integer[] authorizedAdminIdOut = new Integer[1];
        if (force) {
            R permError = checkForceCheckoutPermission(shopId, body, authorizedAdminIdOut);
            if (permError != null) {
                return permError;
            }
        }

        if (nativeAttemptMapper != null) {
            com.lanf.payment.entity.WechatNativePaymentAttemptEntity activeAttempt = nativeAttemptMapper.selectOne(
                    new QueryWrapper<com.lanf.payment.entity.WechatNativePaymentAttemptEntity>()
                            .eq("shop_id", shopId)
                            .eq("order_no", orderNo)
                            .eq("status", "ACTIVE")
                            .gt("expires_at", new Date())
                            .last("LIMIT 1"));
            if (activeAttempt != null && !force) {
                return R.error(40935, "该订单正在进行微信扫码支付中，请先在收银端关闭支付二维码或确认顾客未付款");
            }
        }

        int cashFen = fen(order.getPay_amount_cash());
        if (cashFen > 0) {
            Shop shop = shopService != null ? shopService.getById(shopId) : null;
            if (shop != null && Integer.valueOf(1).equals(shop.getShift_required())) {
                String terminalId = text(body, "terminal_id", "terminalId");
                Long drawerSessionId = longVal(body, "drawer_session_id", "drawerSessionId");
                DrawerSession activeSession = null;
                if (drawerSessionId != null && drawerSessionService != null) {
                    activeSession = drawerSessionService.getById(drawerSessionId);
                    if (activeSession != null && !DrawerSession.STATE_OPEN.equals(activeSession.getState())
                            && !DrawerSession.STATE_CLOSING.equals(activeSession.getState())) {
                        activeSession = null;
                    }
                }
                if (activeSession == null && drawerSessionService != null) {
                    try {
                        activeSession = drawerSessionService.getActiveSession(shopId, terminalId, null);
                    } catch (Exception ignored) {}
                }
                if (activeSession == null && !force) {
                    return R.error(4002, "当前钱箱未开班，请先完成开班后再进行现金收银");
                }
            }
        }

        String collectionSessionId = text(
                body, "collection_session_id", "collectionSessionId", "session_id");
        try {
            collectionIntentService.validateCheckout(
                    shopId,
                    orderNo,
                    collectionSessionId,
                    fen(order.getPay_amount_wechat()),
                    fen(order.getPay_amount_alipay()),
                    force);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.error(ex.getMessage());
        }

        User payer = null;
        int principalFen = 0;
        int giftFen = 0;
        if (requestedBalanceFen > 0) {
            int payableFen = (int) Math.round(payable * 100d);
            if (requestedBalanceFen == payableFen && hasDiscountOrCoupon(order)) {
                return R.error("当前订单已使用优惠或优惠券，不能使用全额余额支付");
            }
            R identityError = resolveAndValidatePayer(order, body);
            if (!Integer.valueOf(0).equals(identityError.get("code"))) {
                return identityError;
            }
            payer = (User) identityError.get("payer");
            BigDecimal requestedBalanceBd = UserWalletSplitUtil.fenToYuanBd(requestedBalanceFen);
            if (shopMemberWalletService != null && !shopMemberWalletService.isCrossShopBalanceEnabled(shopId)) {
                BigDecimal storeBal = shopMemberWalletService.getAvailableBalanceForShop(payer.getId(), shopId);
                if (storeBal.compareTo(requestedBalanceBd) < 0) {
                    return R.error("本店会员储值余额不足（您在其他门店的充值余额不可跨店使用）");
                }
            }
            int availablePrincipalFen = UserWalletSplitUtil.yuanToFen(nz(payer.getPrincipal_balance()));
            int availableGiftFen = UserWalletSplitUtil.yuanToFen(nz(payer.getGift_balance()));
            int[] split;
            try {
                split = UserWalletSplitUtil.splitConsumptionFen(
                        requestedBalanceFen, availablePrincipalFen, availableGiftFen);
            } catch (IllegalArgumentException | IllegalStateException ex) {
                return R.error("余额不足");
            }
            principalFen = split[0];
            giftFen = split[1];
            if (!userService.subtractBalanceSplitIfEnough(
                    payer.getId(), UserWalletSplitUtil.fenToYuanBd(principalFen),
                    UserWalletSplitUtil.fenToYuanBd(giftFen))) {
                return R.error("余额不足");
            }
            if (shopMemberWalletService == null || !shopMemberWalletService.deductAndClearBalance(
                    payer.getId(), shopId, UserWalletSplitUtil.fenToYuanBd(principalFen),
                    UserWalletSplitUtil.fenToYuanBd(giftFen), orderNo)) {
                throw new com.lanf.common.ApiException(409, "WALLET_DEDUCT_FAILED", "门店会员钱包余额不足或扣减失败");
            }
            order.setPay_openid(payer.getOpenid());
            order.setBalance_pay_principal(yuan(principalFen));
            order.setBalance_pay_gift_wallet(yuan(giftFen));
            order.setPay_amount_balance(yuan(principalFen));
            order.setPay_amount_gift(yuan(giftFen));
            order.setTransaction_id((PaymentChannelCatalog.NAME_COMBINED_PAY.equals(requestedMethod)
                    ? "CASHIER_COMBINED_" : "BAL_CASHIER_") + orderNo);
        }

        OrderCheckoutChangeHelper.applyToOrder(order, change);

        order.setTransac_status("success");
        order.setPay_time(new Date());
        order.setHang_status(0);
        order.setHang_time(null);
        order.setHang_reason(null);
        order.setHang_admin_id(null);
        Integer checkoutCashierId = intVal(body, "cashier_id", "cashierId", "operator_id", "operatorId", "admin_id", "adminId");
        if (checkoutCashierId == null && httpServletRequest != null) {
            Object attr = httpServletRequest.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
            if (attr instanceof Integer) {
                checkoutCashierId = (Integer) attr;
            } else if (attr instanceof Number) {
                checkoutCashierId = ((Number) attr).intValue();
            } else if (attr != null) {
                try {
                    checkoutCashierId = Integer.parseInt(attr.toString().trim());
                } catch (NumberFormatException ignored) {}
            }
        }
        if (checkoutCashierId != null) {
            order.setCashier_id(checkoutCashierId);
        }
        if (writeMerchantId && !StringUtils.hasText(order.getMerchantId())) {
            order.setMerchantId("1");
        }
        // 不可变资金流水是结算权威：先落流水，再更新订单成功状态；同一事务内任一步失败全部回滚。
        recordPaymentLedger(order, shopId, body, requestedMethod);
        if (!orderService.updateById(order)) {
            throw new IllegalStateException("订单结账状态更新失败");
        }
        markCouponUsed(order);
        updateTableAfterCheckout(order, shopId);
        if (force) {
            collectionIntentService.completeAllForOrder(shopId, orderNo);
            if (securityAuditService != null) {
                Integer adminId = authorizedAdminIdOut[0];
                Map<String, Object> auditDetails = new LinkedHashMap<>();
                auditDetails.put("orderNo", orderNo);
                auditDetails.put("shopId", shopId);
                auditDetails.put("paymentMethod", requestedMethod);
                auditDetails.put("payableYuan", payable);
                auditDetails.put("action", "FORCE_CHECKOUT");
                securityAuditService.recordPrivilegedAction(
                        httpServletRequest,
                        shopId,
                        "cashier",
                        "FORCE_CHECKOUT",
                        orderNo,
                        adminId,
                        auditDetails,
                        "强制结账放行意向并完成入账");
            }
        } else {
            collectionIntentService.complete(shopId, orderNo, collectionSessionId);
        }
        if (PaymentDiningTypeUtil.isPackOrDeliveryType(order.getDineInOrTakeOut())) {
            double paidYuan = payable;
            AfterCommitExecutor.execute("cashier_checkout_fulfillment:" + orderNo,
                    () -> paymentSuccessHandler.run(order, paidYuan));
        } else if ("堂食".equals(order.getDineInOrTakeOut())) {
            // 堂食收银/个人收款结账：补打结账单（核销/清台已在上方完成；下单时已打前台小票，此为结账凭证）
            AfterCommitExecutor.execute("cashier_checkout_print:" + orderNo,
                    () -> paymentSuccessHandler.printDineInTicket(order));
        }
        R res = success(order, false, payer);
        if (force) {
            res.put("forced", true);
        }
        return res;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public R unCheckout(Integer shopId, String orderNo) {
        return unCheckout(shopId, orderNo, null, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public R unCheckout(Integer shopId, String orderNo, Boolean offlineRefundConfirmed, String reason) {
        if (shopId == null || shopId <= 0) {
            return R.error(4001, "缺少门店上下文");
        }
        if (!StringUtils.hasText(orderNo)) {
            return R.error("订单号不能为空");
        }
        Order order = lockOrder(orderNo.trim(), shopId);
        if (order == null) {
            return R.error("订单不存在或不属于当前门店");
        }
        normalizeLegacyDiningType(order);
        if (!"success".equalsIgnoreCase(order.getTransac_status())) {
            if(paymentLedgerService==null)throw new IllegalStateException("原支付流水权威未注入");
            List<PaymentLedger> history=paymentLedgerService.listByOrder(shopId,order.getOrder_no());
            if(history==null)throw new IllegalStateException("原支付流水查询未返回结果");
            com.lanf.service.payment.support.FinancialCompletionProof.terminalFacts(order,history);
            com.lanf.service.payment.support.FinancialCompletionProof.walletRemaining(order,history,0,0,walletRefundAuthority);
            com.lanf.service.payment.support.FinancialCompletionProof.onlineRemaining(order,history,0,paymentRefundLedger);
            com.lanf.service.payment.support.FinancialCompletionProof.cashReturned(order,history,drawerSessionService);
            return R.ok().put("alreadyUnChecked", true);
        }

        // 已日结营业日不可变：禁止反结账
        Shop shop = shopService != null ? shopService.getById(shopId) : null;
        Date refDate = order.getPay_time() != null ? order.getPay_time() : order.getOrder_time();
        if (refDate != null && shop != null) {
            LocalDate bizDay;
            try {
                LocalDateTime ldt = refDate.toInstant().atZone(ZoneId.of("Asia/Shanghai")).toLocalDateTime();
                bizDay = ShopBusinessWindowResolver.operationalBusinessDay(shop, ldt);
            } catch (Exception ignored) {
                java.time.LocalTime settle = ShopBusinessWindowResolver.resolveSettleTimeOrDefault(shop);
                LocalDateTime ldt = refDate.toInstant().atZone(ZoneId.of("Asia/Shanghai")).toLocalDateTime();
                bizDay = ldt.toLocalTime().isBefore(settle) ? ldt.toLocalDate().minusDays(1) : ldt.toLocalDate();
            }            String orderMerchantKey = StringUtils.hasText(order.getMerchant_key()) ? order.getMerchant_key().trim() : "default";
            boolean isDaySettled = (dailyCloseSnapshotMapper != null && dailyCloseSnapshotMapper.selectCount(
                    new QueryWrapper<com.lanf.entity.DailyCloseSnapshot>()
                            .eq("shop_id", shopId)
                            .eq("business_day", bizDay)
                            .and(w -> w.eq("merchant_key", orderMerchantKey).or().eq("merchant_key", "ALL"))
                            .eq("state", com.lanf.entity.DailyCloseSnapshot.STATE_CLOSED)) > 0)
                    || (dailyStatService != null && dailyStatService.count(
                    new QueryWrapper<com.lanf.entity.DailyStat>()
                            .eq("stat_date", bizDay)
                            .and(w -> w.eq("shop_id", shopId).or().isNull("shop_id"))) > 0);

            if (isDaySettled) {
                return R.error(40936, "该订单所属营业日已完成日结封账，禁止反结账");
            }

            // 跨营业日护栏：禁止对非当前营业日的历史订单执行反结账，避免新支付台账落入次日日结形成孤立流水
            LocalDate currentBizDay;
            LocalDateTime nowShanghai = LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
            try {
                currentBizDay = ShopBusinessWindowResolver.operationalBusinessDay(shop, nowShanghai);
            } catch (Exception ignored) {
                java.time.LocalTime settle = ShopBusinessWindowResolver.resolveSettleTimeOrDefault(shop);
                currentBizDay = nowShanghai.toLocalTime().isBefore(settle)
                        ? nowShanghai.toLocalDate().minusDays(1)
                        : nowShanghai.toLocalDate();
            }
            if (bizDay.isBefore(currentBizDay)) {
                return R.error(40937, "禁止对历史营业日订单执行反结账（该单归属营业日 "
                        + bizDay + "，当前营业日 " + currentBizDay + "），请改走退款/冲正流程");
            }
        }

        if(paymentLedgerService==null||userCouponMapper==null)
            return R.error("反结账资金或优惠券持久化服务不可用，尚未执行资金动作");
        int principalFen = fen(order.getBalance_pay_principal());
        int giftFen = fen(order.getBalance_pay_gift_wallet());
        int cashFen = fen(order.getPay_amount_cash());
        int wechatFen = fen(order.getPay_amount_wechat());
        int alipayFen = fen(order.getPay_amount_alipay());

        List<PaymentLedger> refundFacts=paymentLedgerService.listByOrder(shopId,order.getOrder_no());
        if(refundFacts==null) throw new IllegalStateException("原支付流水读取未返回结果");
        long actualManualRemaining=com.lanf.service.payment.support.FinancialCompletionProof.manualRemaining(order,refundFacts);
        if(actualManualRemaining>0 && !Boolean.TRUE.equals(offlineRefundConfirmed))
            throw new com.lanf.common.ApiException(409,"OFFLINE_REFUND_CONFIRMATION_REQUIRED","订单存在真实线下扫码实收，反结账前须确认已线下退还顾客款项");
        // Mutable order projections cannot erase actual cash or relabel original online money as offline.
        long actualCashRemaining=com.lanf.service.payment.support.FinancialCompletionProof.cashRemaining(order,refundFacts,drawerSessionService);
        long actualOnlineRemaining=0;
        boolean hasOnlineOriginal=false;
        for(PaymentLedger fact:refundFacts) {
            if(!PaymentLedger.STATUS_SUCCEEDED.equals(fact.getStatus())) continue;
            if(PaymentLedger.CHANNEL_WECHAT.equals(fact.getChannel()) && PaymentLedger.ENTRY_TYPE_PAYMENT.equals(fact.getEntry_type())) {
                if(paymentRefundLedger==null) throw new IllegalStateException("原支付退款权威服务未注入");
                hasOnlineOriginal=true;
                try {
                    if(!PaymentLedger.SOURCE_NATIVE.equals(fact.getSource())
                            || !PaymentLedger.TRUST_HIGH.equals(fact.getTrust_level()) || fact.getAmount_fen()==null || fact.getAmount_fen()<=0)
                        throw new IllegalStateException("原微信支付凭据不完整");
                    int remaining=paymentRefundLedger.verifiedRemainingForUncheckout(shopId,order.getOrder_no(),fact.getProvider_transaction_id());
                    actualOnlineRemaining=Math.addExact(actualOnlineRemaining,remaining);
                    if(remaining>0 && !Objects.equals(fact.getProvider_transaction_id(),order.getTransaction_id()))
                        throw new IllegalStateException("原微信支付剩余款与订单投影或交易身份冲突");
                } catch (IllegalStateException invalidProof) {
                    throw new com.lanf.common.ApiException(409,"UNCHECKOUT_FUNDS_REQUIRES_REVIEW","原支付/退款凭证与订单投影不一致，须人工核实: "+invalidProof.getMessage());
                }
            }
        }
        if(hasOnlineOriginal && actualOnlineRemaining!=wechatFen)
            throw new com.lanf.common.ApiException(409,"UNCHECKOUT_FUNDS_REQUIRES_REVIEW","原微信支付剩余款与订单投影不一致，须人工核实");
        if(actualCashRemaining<0) throw new com.lanf.common.ApiException(409,"UNCHECKOUT_FUNDS_REQUIRES_REVIEW","现金原支付与退款流水矛盾，须人工核实");
        if(actualCashRemaining>0 && !Boolean.TRUE.equals(offlineRefundConfirmed))
            throw new com.lanf.common.ApiException(409,"OFFLINE_REFUND_CONFIRMATION_REQUIRED","订单存在真实现金实收，反结账前须确认已线下退还顾客款项");

        boolean isWechatOnline = wechatFen > 0 && StringUtils.hasText(order.getTransaction_id())
                && !order.getTransaction_id().startsWith("BAL_")
                && !order.getTransaction_id().startsWith("OFFLINE_")
                && !order.getTransaction_id().startsWith("CASHIER_");

        boolean hasOfflineWechat = (wechatFen > 0 && !isWechatOnline);
        boolean hasOfflineAlipay = alipayFen > 0;
        boolean hasOfflineCash = cashFen > 0;
        boolean hasOfflineFunds = hasOfflineWechat || hasOfflineAlipay || hasOfflineCash;

        if (hasOfflineFunds && !Boolean.TRUE.equals(offlineRefundConfirmed)) {
            StringBuilder msg = new StringBuilder("订单包含线下实收（");
            if (hasOfflineCash) msg.append("现金/");
            if (hasOfflineWechat) msg.append("微信收款码/");
            if (hasOfflineAlipay) msg.append("支付宝收款码/");
            if (msg.charAt(msg.length() - 1) == '/') {
                msg.deleteCharAt(msg.length() - 1);
            }
            msg.append("），反结账前须确认已退还顾客款项，请确认后重试");
            return R.error(msg.toString());
        }

        // Reuse only the existing default drawer contract; never adopt the service's latest-shop fallback.
        com.lanf.entity.DrawerSession refundDrawer=null;
        long ledgerCashRemaining=0;
        if(refundFacts!=null)for(PaymentLedger fact:refundFacts) {
            if(!PaymentLedger.CHANNEL_CASH.equals(fact.getChannel())||!PaymentLedger.STATUS_SUCCEEDED.equals(fact.getStatus()))continue;
            if(fact.getAmount_fen()==null)throw new IllegalStateException("现金流水金额缺失，反结账须核实");
            if(PaymentLedger.ENTRY_TYPE_PAYMENT.equals(fact.getEntry_type()))ledgerCashRemaining=Math.addExact(ledgerCashRemaining,fact.getAmount_fen());
            else if(PaymentLedger.ENTRY_TYPE_REFUND.equals(fact.getEntry_type())||PaymentLedger.ENTRY_TYPE_REVERSAL.equals(fact.getEntry_type()))ledgerCashRemaining=Math.addExact(ledgerCashRemaining,fact.getAmount_fen());
        }
        if(ledgerCashRemaining<0)throw new IllegalStateException("现金流水累计退款冲突，反结账须核实");
        if(cashFen>0||ledgerCashRemaining>0) {
            if(drawerSessionService==null)return R.error("现金退款钱箱服务不可用，尚未执行资金动作");
            com.lanf.entity.DrawerSession discovered=drawerSessionService.getActiveSession(shopId,null,null);
            if(discovered==null||discovered.getId()==null||!Objects.equals(shopId,discovered.getShop_id())
                    ||!StringUtils.hasText(discovered.getTerminal_id())||!StringUtils.hasText(discovered.getDrawer_code()))
                return R.error("现有默认钱箱会话无法核实，禁止猜测其他钱箱完成退款");
            List<com.lanf.entity.DrawerSession> sessions=drawerSessionService.list(new QueryWrapper<com.lanf.entity.DrawerSession>()
                    .eq("shop_id",shopId).eq("terminal_id",discovered.getTerminal_id()).eq("drawer_code",discovered.getDrawer_code())
                    .in("state",com.lanf.entity.DrawerSession.STATE_OPEN,com.lanf.entity.DrawerSession.STATE_CLOSING).last("FOR UPDATE"));
            if(sessions==null||sessions.size()!=1||!Objects.equals(discovered.getId(),sessions.get(0).getId()))
                return R.error("退款钱箱会话并发变化或不唯一，请核实后重试");
            refundDrawer=sessions.get(0);
        }

        boolean walletPaymentExists = false;
        for (PaymentLedger fact : refundFacts) {
            if (PaymentLedger.ENTRY_TYPE_PAYMENT.equals(fact.getEntry_type())
                    && (PaymentLedger.CHANNEL_BALANCE_PRINCIPAL.equals(fact.getChannel()) || PaymentLedger.CHANNEL_GIFT.equals(fact.getChannel()))) {
                walletPaymentExists = true;
            }
        }
        if (principalFen + giftFen > 0 || walletPaymentExists) {
            if (walletRefundAuthority == null) throw new IllegalStateException("余额原支付来源核实服务不可用");
            int[] verified = walletRefundAuthority.remaining(order);
            if (verified[0] != principalFen || verified[1] != giftFen) {
                throw new com.lanf.common.ApiException(409, "WALLET_REFUND_PROVENANCE_REQUIRES_REVIEW", "订单余额剩余分账与原支付来源凭证不一致，须人工核实");
            }
        }

        if (isWechatOnline) {
            if (wechatJsapiChannel != null) {
                String refundReason = StringUtils.hasText(reason) ? reason.trim() : "收银反结账自动原路退款";
                String idempotencyKey = com.lanf.payment.support.PaymentOrderNoUtil.buildOutRefundNo(orderNo,"UNCHECKOUT_"+order.getTransaction_id());
                R refundResult = wechatJsapiChannel.domesticRefund(order, wechatFen, wechatFen, refundReason, idempotencyKey);
                if(refundResult==null||!Integer.valueOf(0).equals(refundResult.get("code")))return refundResult!=null?refundResult:R.error("微信退款凭证无法核实，反结账尚未完成");
                // Existing POS treats any code 0 as final uncheckout. Pending must remain a business error.
                return R.error(40913,"微信退款尚待确认，反结账尚未完成；请等待自动查单入账后重试")
                        .put("pending",true).put("out_refund_no",refundResult.get("out_refund_no"));
            } else {
                return R.error("微信退款通道未配置，反结账尚未完成");
            }
        }

        if (principalFen + giftFen > 0) {
            walletRefundAuthority.refund(order, principalFen, giftFen,
                    walletRefundAuthority.requestKey(order, "WUN_", 0), resolveBusinessDay(shopId));
        }

        // Persist current explicit manual confirmation as an original-payment-bound REFUND.
        // A historical generic REVERSAL never retroactively establishes this fact.
        if(actualManualRemaining>0) {
            for(PaymentLedger original:refundFacts) {
                if(!PaymentLedger.ENTRY_TYPE_PAYMENT.equals(original.getEntry_type())
                        ||!com.lanf.service.payment.support.FinancialCompletionProof.manualChannel(original.getChannel()))continue;
                long remaining=original.getAmount_fen();
                for(PaymentLedger returned:refundFacts)if(Objects.equals(original.getId(),returned.getOriginal_ledger_id()))remaining+=returned.getAmount_fen();
                if(remaining>0)paymentLedgerService.recordRefund(order,original.getChannel(),Math.toIntExact(remaining),null,
                        com.lanf.service.payment.support.FinancialCompletionProof.manualRefundKey(original.getId()),resolveBusinessDay(shopId),original.getId(),null);
            }
        }

        String revReason = StringUtils.hasText(reason) ? "反结账全额冲正: " + reason.trim() : "反结账全额冲正";
        List<PaymentLedger> reversals=paymentLedgerService.recordReversal(order,null,
                "REV_"+orderNo+"_"+System.currentTimeMillis(),resolveBusinessDay(shopId),revReason);
        if(reversals==null)throw new IllegalStateException("反结账冲正服务未返回持久化结果");
        long cashReversed=0;
        for(PaymentLedger reversal:reversals)if(PaymentLedger.CHANNEL_CASH.equals(reversal.getChannel())) {
            if(reversal.getId()==null||reversal.getAmount_fen()==null||reversal.getAmount_fen()>=0
                    ||!Objects.equals(shopId,reversal.getShop_id())||!Objects.equals(orderNo,reversal.getOrder_no())
                    ||!Objects.equals(order.getId().longValue(),reversal.getOrder_id()))throw new IllegalStateException("现金冲正凭证不一致");
            cashReversed=Math.addExact(cashReversed,-reversal.getAmount_fen().longValue());
        }
        if((cashFen>0||ledgerCashRemaining>0)&&cashReversed!=ledgerCashRemaining)
            throw new IllegalStateException("现金剩余额度与持久化冲正凭证不一致");


        order.setTransac_status("unsettled");
        order.setPay_time(null);
        order.setPayment_method(null);
        order.setPay_openid(null);
        order.setTransaction_id(null);
        order.setRefund_amount(0d);
        order.setDiscount_amount(0d);
        OrderPayChannelAmounts.clear(order);
        OrderCheckoutChangeHelper.clear(order);
        if (!orderService.updateById(order)) {
            throw new IllegalStateException("订单反结账状态更新失败");
        }
        if (userCouponMapper != null) {
            List<UserCoupon> usedCoupons = userCouponMapper.selectList(
                    new QueryWrapper<UserCoupon>().eq("order_no", order.getOrder_no()));
            if (usedCoupons != null && !usedCoupons.isEmpty()) {
                for (UserCoupon uc : usedCoupons) {
                    // Explicit NULL assignments are required: updateById ignores null entity fields.
                    if(userCouponMapper.update(null,new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<UserCoupon>()
                            .eq("id",uc.getId()).eq("order_no",order.getOrder_no())
                            .set("order_no",null).set("use_time",null).set("status",0))!=1)
                        throw new IllegalStateException("反结账优惠券释放未持久化");
                    UserCoupon released=userCouponMapper.selectById(uc.getId());
                    if(released==null||released.getOrder_no()!=null||released.getUse_time()!=null
                            ||!Integer.valueOf(0).equals(released.getStatus())||!Objects.equals(uc.getUser_openid(),released.getUser_openid()))
                        throw new IllegalStateException("反结账优惠券释放状态不一致");
                    log.info("反结账释放优惠券: order_no={}, user_coupon_id={}", order.getOrder_no(), uc.getId());
                }
            }
        }
        if (drawerSessionService != null && reversals != null) {
            for (PaymentLedger rev : reversals) {
                if (PaymentLedger.CHANNEL_CASH.equals(rev.getChannel())) {
                    if(refundDrawer==null)throw new IllegalStateException("现金冲正缺少已核实钱箱上下文");
                    int cashRefundFen=Math.toIntExact(-rev.getAmount_fen().longValue());
                    com.lanf.entity.CashMovement movement=drawerSessionService.recordCashRefund(shopId,
                            refundDrawer.getTerminal_id(),refundDrawer.getDrawer_code(),order,rev,cashRefundFen,null,"反结账现金冲正");
                    if(movement==null||movement.getId()==null)throw new IllegalStateException("现金退款流水未持久化");
                    com.lanf.entity.CashMovement persisted=null;
                    List<com.lanf.entity.CashMovement> movements=drawerSessionService.listMovements(refundDrawer.getId());
                    if(movements!=null)for(com.lanf.entity.CashMovement fact:movements)if(movement.getId().equals(fact.getId()))persisted=fact;
                    if(persisted==null||!Objects.equals(shopId,persisted.getShop_id())||!Objects.equals(refundDrawer.getId(),persisted.getDrawer_session_id())
                            ||!Objects.equals(order.getId().longValue(),persisted.getOrder_id())||!Objects.equals(orderNo,persisted.getOrder_no())
                            ||!Objects.equals(rev.getId(),persisted.getPayment_ledger_id())||!Integer.valueOf(-cashRefundFen).equals(persisted.getAmount_fen())
                            ||!com.lanf.entity.CashMovement.TYPE_CASH_REFUND.equals(persisted.getMovement_type()))
                        throw new IllegalStateException("现金退款持久化凭证与原订单/钱箱/冲正金额不一致");

                }
            }
        }
        restoreTable(order, shopId);
        return R.ok()
                .put("order_no", orderNo)
                .put("restored_balance", yuan(principalFen + giftFen))
                .put("refunded_wechat_online", isWechatOnline ? yuan(wechatFen) : 0d)
                .put("reversals_count", reversals != null ? reversals.size() : 0);
    }

    /**
     * Restores the still-unrefunded wallet component of a balance/combined cashier payment.
     * The order lock makes duplicate and concurrent refund attempts credit at most once.
     */
    @Transactional(rollbackFor = Exception.class)
    public R refundWalletComponent(String orderNo, Map<String, Object> params) {
        return refundWalletComponent(orderNo, params, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public R refundWalletComponent(
            String orderNo, Map<String, Object> params, Integer requiredShopId) {
        if (!StringUtils.hasText(orderNo)) {
            return R.error("订单号不能为空");
        }
        QueryWrapper<Order> query = new QueryWrapper<Order>().eq("order_no", orderNo.trim());
        if (requiredShopId != null) {
            query.eq("shop_id", requiredShopId);
        }
        Order order = orderService.getOne(query.last("LIMIT 1 FOR UPDATE"));
        if (order == null || !"success".equalsIgnoreCase(order.getTransac_status())) {
            return R.error("仅已支付订单可退款");
        }
        String suppliedRequestId;
        Integer suppliedAmountFen;
        try {
            suppliedAmountFen = walletRefundAmountFen(params);
            suppliedRequestId = walletRefundRequestId(params);
        } catch (IllegalArgumentException ex) {
            return R.error(ex.getMessage());
        }
        if (StringUtils.hasText(suppliedRequestId)) {
            if (walletRefundAuthority == null) throw new IllegalStateException("余额原支付来源核实服务不可用");
            if (walletRefundAuthority.replay(order, suppliedRequestId, suppliedAmountFen)) {
                return R.ok().put("alreadyRefunded", true).put("refund_amount", 0d);
            }
        }
        int principalRemainingFen = fen(order.getBalance_pay_principal());
        int giftRemainingFen = fen(order.getBalance_pay_gift_wallet());
        int walletRemainingFen = principalRemainingFen + giftRemainingFen;
        if (walletRefundAuthority == null) throw new IllegalStateException("余额原支付来源核实服务不可用");
        int[] verified = walletRefundAuthority.remaining(order);
        if (verified[0] != principalRemainingFen || verified[1] != giftRemainingFen) {
            throw new com.lanf.common.ApiException(409, "WALLET_REFUND_PROVENANCE_REQUIRES_REVIEW", "订单余额剩余分账与原支付来源凭证不一致，须人工核实");
        }
        if (walletRemainingFen <= 0) {
            return R.ok().put("alreadyRefunded", true).put("refund_amount", 0d);
        }
        int requestedFen = suppliedAmountFen != null ? suppliedAmountFen : walletRemainingFen;
        if (requestedFen > walletRemainingFen) {
            return R.error("退款金额超过剩余余额支付部分");
        }
        int[] restore = UserWalletSplitUtil.splitRefundFen(
                requestedFen, principalRemainingFen, giftRemainingFen);
        int previousRefundedFen = fen(order.getRefund_amount());
        String requestId = suppliedRequestId;
        if (!StringUtils.hasText(requestId)) {
            requestId = walletRefundAuthority.requestKey(order, "WREF_", previousRefundedFen + requestedFen);
        }
        String businessDay = resolveBusinessDay(order.getShop_id());
        if (!walletRefundAuthority.refund(order, restore[0], restore[1], requestId, businessDay)) {
            return R.ok().put("alreadyRefunded", true).put("refund_amount", 0d);
        }
        order.setRefund_amount(yuan(previousRefundedFen + requestedFen));
        OrderPayChannelAmounts.applyBalanceRefundFromSplitFen(order, restore);
        if (!orderService.updateById(order)) {
            throw new IllegalStateException("余额退款订单更新失败");
        }
        return R.ok().put("order_no", orderNo)
                .put("refund_amount", yuan(requestedFen))
                .put("refund_balance_principal", yuan(restore[0]))
                .put("refund_balance_gift", yuan(restore[1]))
                .put("remaining_balance", walletRefundAuthority.balance(order));
    }

    /**
     * Persists WeChat refund notification idempotency on the locked order row.
     * The marker survives restarts and works across application instances.
     */
    @Transactional(rollbackFor = Exception.class)
    public R applyWechatRefundNotification(
            String orderNo, String refundKey, int refundFen) {
        if (!StringUtils.hasText(orderNo)
                || !StringUtils.hasText(refundKey)
                || refundFen <= 0) {
            return R.error("退款通知参数无效");
        }
        Order order = orderService.getOne(new QueryWrapper<Order>()
                .eq("order_no", orderNo.trim()).last("LIMIT 1 FOR UPDATE"));
        if (order == null) {
            return R.error("订单不存在");
        }
        if (!paymentRefundLedger.beginCallback(
                order.getShop_id(), order.getOrder_no(), refundKey.trim(), refundFen)) {
            return R.ok().put("idempotent", true).put("order", order).put("applied_fen", 0);
        }

        double paidYuan = nz(order.getSett_amount())
                + nz(order.getService_fee())
                - nz(order.getDiscount_amount());
        int totalPaidFen = (int) Math.round(paidYuan * 100d);
        int previousRefundedFen = fen(order.getRefund_amount());
        int remainingFen = Math.max(0, totalPaidFen - previousRefundedFen);
        int channelFen = OrderPayChannelAmounts.totalPayChannelAmountFen(order);
        int applyFen = Math.min(refundFen, remainingFen);
        if (channelFen > 0) {
            applyFen = Math.min(applyFen, channelFen);
        }

        if (applyFen > 0) {
            paymentLedgerService.recordRefund(
                    order, PaymentLedger.CHANNEL_WECHAT, applyFen, null,
                    "REF_" + refundKey.trim(), resolveBusinessDay(order.getShop_id()),
                    findOriginalPaymentId(order, PaymentLedger.CHANNEL_WECHAT), refundKey.trim());
            order.setRefund_amount(yuan(previousRefundedFen + applyFen));
            OrderPayChannelAmounts.applyRefundDeltaProportional(order, yuan(applyFen));
        }
        if (!orderService.updateById(order)) {
            throw new IllegalStateException("退款通知订单更新失败");
        }
        paymentRefundLedger.markSuccess(refundKey.trim(), applyFen);
        return R.ok()
                .put("idempotent", false)
                .put("order", order)
                .put("applied_fen", applyFen)
                .put("full_refund", previousRefundedFen + applyFen >= totalPaidFen);
    }

    @Transactional(rollbackFor = Exception.class)
    public R refundCashComponent(Integer shopId, Map<String, Object> body) {
        return refundCashComponentInternal(shopId, body,
                intVal(body, "operator_id", "operatorId", "admin_id", "adminId"), null);
    }

    /** Trusted controller principals are distinct from client request data. */
    @Transactional(rollbackFor = Exception.class)
    public R refundCashComponent(Integer shopId, Map<String, Object> body,
                                 Integer operatorId, Integer approverId) {
        validateCashRefundActors(operatorId, approverId);
        return refundCashComponentInternal(shopId, body, operatorId, approverId);
    }

    private static void validateCashRefundActors(Integer operatorId, Integer approverId) {
        if (operatorId == null || operatorId <= 0
                || (approverId != null && (approverId <= 0 || approverId.equals(operatorId)))) {
            throw new com.lanf.common.ApiException(403, "CASH_REFUND_ACTOR_INVALID", "现金退款经办或审批主体无效");
        }
    }

    private R refundCashComponentInternal(Integer shopId, Map<String, Object> body,
                                         Integer operatorId, Integer approverId) {
        if (shopId == null || shopId <= 0) {
            return R.error(4001, "缺少门店上下文");
        }
        String orderNo = text(body, "order_no", "orderNo");
        if (!StringUtils.hasText(orderNo)) {
            return R.error("订单号不能为空");
        }
        Order order = lockOrder(orderNo, shopId);
        if (order == null) {
            return R.error("订单不存在或不属于当前门店");
        }
        if(paymentLedgerService==null||drawerSessionService==null)
            throw new com.lanf.common.ApiException(409,"CASH_REFUND_CAPABILITY_UNAVAILABLE","现金退款账本或钱箱服务不可用，尚未执行退款");
        final Integer requested;
        try { requested=walletRefundAmountFen(body); }
        catch(IllegalArgumentException invalid) { return R.error(invalid.getMessage()); }
        String requestId=text(body,"request_id","requestId","client_request_id","clientRequestId");
        List<PaymentLedger> facts=paymentLedgerService.listByOrder(shopId,order.getOrder_no());
        if(facts==null)throw new IllegalStateException("现金原支付流水读取未返回结果");
        com.lanf.service.payment.support.FinancialCompletionProof.validateFacts(order,facts);
        PaymentLedger prior=null;
        if(StringUtils.hasText(requestId))for(PaymentLedger fact:facts)if(requestId.trim().equals(fact.getRequest_id())
                && PaymentLedger.CHANNEL_CASH.equals(fact.getChannel())&&PaymentLedger.ENTRY_TYPE_REFUND.equals(fact.getEntry_type())) {
            if(prior!=null)throw new com.lanf.common.ApiException(409,"CASH_REFUND_REQUEST_CONFLICT","现金退款请求对应多个凭证，须核实");prior=fact;
        }
        if(prior!=null&&requested!=null&&prior.getAmount_fen()!=-requested)
            throw new com.lanf.common.ApiException(409,"CASH_REFUND_REQUEST_CONFLICT","相同现金退款请求不能改变金额");
        long actualRemaining=com.lanf.service.payment.support.FinancialCompletionProof.cashRemaining(order,facts,drawerSessionService);
        int cashRemainingFen=fen(order.getPay_amount_cash());
        if(actualRemaining!=cashRemainingFen)
            throw new com.lanf.common.ApiException(409,"UNCHECKOUT_FUNDS_REQUIRES_REVIEW","现金原支付、实际退款和订单剩余金额不一致，须人工核实");
        if(prior!=null)return R.ok().put("idempotent",true).put("order_no",orderNo)
                .put("refund_amount",yuan(-prior.getAmount_fen())).put("refund_total",order.getRefund_amount())
                .put("cash_remaining",order.getPay_amount_cash()).put("message","原现金退款已入账");
        if(!"success".equalsIgnoreCase(order.getTransac_status()))return R.error("仅已支付订单可人工退款");
        int totalFen=fen(nz(order.getSett_amount())+nz(order.getService_fee())-nz(order.getDiscount_amount()));
        int alreadyRefundedFen=fen(order.getRefund_amount());
        int remainingFen=Math.max(0,totalFen-alreadyRefundedFen);
        int refundFen=requested!=null?requested:Math.min(remainingFen,cashRemainingFen);
        if(refundFen<=0||refundFen>remainingFen||refundFen>cashRemainingFen)return R.error("退款金额不合法或超过现金渠道剩余金额");
        if(!StringUtils.hasText(requestId))requestId="CASH_REF_"+orderNo+"_"+(alreadyRefundedFen+refundFen);
        Long originalId=com.lanf.service.payment.support.FinancialCompletionProof.cashOriginal(order,facts,actualRemaining);
        com.lanf.entity.DrawerSession refundDrawer=lockDefaultCashRefundDrawer(shopId);
        PaymentLedger receipt=paymentLedgerService.recordRefund(order,PaymentLedger.CHANNEL_CASH,refundFen,operatorId,
                requestId,resolveBusinessDay(shopId),originalId,null);
        if(receipt==null||receipt.getId()==null||!Objects.equals(originalId,receipt.getOriginal_ledger_id())
                ||!Integer.valueOf(-refundFen).equals(receipt.getAmount_fen()))throw new IllegalStateException("现金退款账本未返回原支付绑定凭证");
        com.lanf.entity.CashMovement movement=approverId == null
                ? drawerSessionService.recordCashRefund(shopId,refundDrawer.getTerminal_id(),refundDrawer.getDrawer_code(),
                    order,receipt,refundFen,operatorId,"人工现金退款")
                : drawerSessionService.recordCashRefund(shopId,refundDrawer.getTerminal_id(),refundDrawer.getDrawer_code(),
                    order,receipt,refundFen,operatorId,approverId,"人工现金退款");
        if(movement==null||movement.getId()==null||!Objects.equals(refundDrawer.getId(),movement.getDrawer_session_id())
                ||!Objects.equals(receipt.getId(),movement.getPayment_ledger_id())||!Objects.equals(shopId,movement.getShop_id())
                ||!Objects.equals(order.getId().longValue(),movement.getOrder_id())||!Objects.equals(orderNo,movement.getOrder_no())
                ||!Integer.valueOf(-refundFen).equals(movement.getAmount_fen())
                ||!com.lanf.entity.CashMovement.TYPE_CASH_REFUND.equals(movement.getMovement_type()))throw new IllegalStateException("现金退款未返回匹配真实钱箱流水");

        order.setRefund_amount(yuan(alreadyRefundedFen + refundFen));
        order.setPay_amount_cash(yuan(cashRemainingFen - refundFen));
        String reason = text(body, "reason", "remark");
        String oldRemark = order.getRemark() != null ? order.getRemark() : "";
        String refundTag = "【人工退款·现金】" + yuan(refundFen) + "元"
                + (StringUtils.hasText(reason) ? "（" + reason.trim() + "）" : "")
                + "，累计退款" + order.getRefund_amount() + "元";
        if (!oldRemark.contains(refundTag)) {
            order.setRemark(oldRemark + (oldRemark.isEmpty() ? "" : "；") + refundTag);
        }
        if (!orderService.updateById(order)) {
            throw new IllegalStateException("人工退款订单更新失败");
        }
        return R.ok().put("order_no", orderNo)
                .put("refund_amount", yuan(refundFen))
                .put("refund_total", order.getRefund_amount())
                .put("cash_remaining", order.getPay_amount_cash())
                .put("message", "人工退款已入账");
    }

    private com.lanf.entity.DrawerSession lockDefaultCashRefundDrawer(Integer shopId) {
        com.lanf.entity.DrawerSession discovered=drawerSessionService.getActiveSession(shopId,null,null);
        if(discovered==null||discovered.getId()==null||!Objects.equals(shopId,discovered.getShop_id())
                ||!"POS-01".equals(discovered.getTerminal_id())||!"DEFAULT".equals(discovered.getDrawer_code()))
            throw new com.lanf.common.ApiException(409,"CASH_REFUND_DRAWER_UNAVAILABLE","默认钱箱会话无法核实，禁止猜测其他钱箱退款");
        List<com.lanf.entity.DrawerSession> sessions=drawerSessionService.list(new QueryWrapper<com.lanf.entity.DrawerSession>()
                .eq("shop_id",shopId).eq("terminal_id",discovered.getTerminal_id()).eq("drawer_code",discovered.getDrawer_code())
                .in("state",com.lanf.entity.DrawerSession.STATE_OPEN,com.lanf.entity.DrawerSession.STATE_CLOSING).last("FOR UPDATE"));
        if(sessions==null||sessions.size()!=1||!Objects.equals(discovered.getId(),sessions.get(0).getId()))
            throw new com.lanf.common.ApiException(409,"CASH_REFUND_DRAWER_UNAVAILABLE","默认退款钱箱并发变化或不唯一，须核实");
        return sessions.get(0);
    }

    private Order lockOrder(String orderNo, Integer shopId) {
        return orderService.getOne(new QueryWrapper<Order>()
                .eq("order_no", orderNo.trim())
                .eq("shop_id", shopId)
                .last("LIMIT 1 FOR UPDATE"));
    }

    private Long findOriginalPaymentId(Order order, String channel) {
        List<PaymentLedger> ledgers = paymentLedgerService.listByOrder(order.getShop_id(), order.getOrder_no());
        PaymentLedger latest = null;
        if (ledgers != null) {
            for (PaymentLedger ledger : ledgers) {
                if (!PaymentLedger.ENTRY_TYPE_PAYMENT.equals(ledger.getEntry_type())
                        || !PaymentLedger.STATUS_SUCCEEDED.equals(ledger.getStatus())
                        || !Objects.equals(channel, ledger.getChannel())) {
                    continue;
                }
                if (StringUtils.hasText(order.getTransaction_id())
                        && order.getTransaction_id().equals(ledger.getProvider_transaction_id())) {
                    return ledger.getId();
                }
                if (latest == null || (ledger.getId() != null
                        && (latest.getId() == null || ledger.getId() > latest.getId()))) {
                    latest = ledger;
                }
            }
        }
        return latest != null ? latest.getId() : null;
    }

    private String resolveBusinessDay(Integer shopId) {
        try {
            Shop shop = shopService != null && shopId != null ? shopService.getById(shopId) : null;
            if (shop != null) {
                return ShopBusinessWindowResolver.operationalBusinessDay(shop).toString();
            }
        } catch (Exception ignored) {
        }
        return java.time.LocalDate.now().toString();
    }

    private R resolveAndValidatePayer(Order order, Map<String, Object> body) {
        String submittedOpenid = text(
                body, "openid", "pay_openid", "payOpenid", "member_openid", "memberOpenid");
        String phone = text(body, "member_phone", "memberPhone", "phone");
        String orderOpenid = memberOpenid(order.getOpenid());
        String payOpenid = memberOpenid(order.getPay_openid());
        if (StringUtils.hasText(orderOpenid) && StringUtils.hasText(payOpenid)
                && !Objects.equals(orderOpenid, payOpenid)) {
            return R.error("订单会员与付款会员不匹配");
        }
        String lockedOpenid = StringUtils.hasText(payOpenid) ? payOpenid : orderOpenid;
        if (StringUtils.hasText(submittedOpenid) && StringUtils.hasText(lockedOpenid)
                && !Objects.equals(submittedOpenid.trim(), lockedOpenid)) {
            return R.error("提交的会员 openid 与订单不匹配");
        }
        String resolvedOpenid = StringUtils.hasText(submittedOpenid)
                ? submittedOpenid.trim() : lockedOpenid;
        if (!StringUtils.hasText(resolvedOpenid)) {
            return R.error("余额支付缺少可识别的会员 openid");
        }
        User payer = userService.getUserByOpenid(resolvedOpenid);
        if (payer == null || payer.getId() == null) {
            return R.error("会员不存在");
        }
        if (!StringUtils.hasText(payer.getOpenid())
                || !Objects.equals(resolvedOpenid, payer.getOpenid().trim())) {
            return R.error("会员 openid 绑定异常");
        }
        if (!StringUtils.hasText(payer.getPhone())) {
            return R.error("会员账户未绑定手机号，无法使用余额支付");
        }
        if (StringUtils.hasText(phone) && !Objects.equals(phone.trim(), trim(payer.getPhone()))) {
            return R.error("会员手机号与 openid 不匹配");
        }
        if (StringUtils.hasText(order.getMember_phone())
                && !Objects.equals(trim(order.getMember_phone()), trim(payer.getPhone()))) {
            return R.error("订单会员手机号与付款会员不匹配");
        }
        return R.ok().put("payer", payer);
    }

    private static String memberOpenid(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String normalized = value.trim();
        return CASHIER_OPENID.equals(normalized) ? null : normalized;
    }

    private void validateCombinedCapabilities(Integer shopId, Order request) {
        if (fen(request.getPay_amount_cash()) > 0
                && !paymentCapabilityService.isCashierPaymentMethodEnabled(
                shopId, PaymentChannelCatalog.CASH)) {
            throw new IllegalArgumentException("当前门店未启用组合支付中的现金支付");
        }
        if (fen(request.getPay_amount_wechat()) > 0
                && !paymentCapabilityService.isCashierPaymentMethodEnabled(
                shopId, PaymentChannelCatalog.ONLINE_WECHAT)) {
            throw new IllegalArgumentException("当前门店未启用组合支付中的微信支付");
        }
        if (fen(request.getPay_amount_alipay()) > 0
                && !paymentCapabilityService.isCashierPaymentMethodEnabled(
                shopId, PaymentChannelCatalog.ONLINE_ALIPAY)) {
            throw new IllegalArgumentException("当前门店未启用组合支付中的支付宝支付");
        }
        if (fen(request.getPay_amount_balance()) > 0
                && !paymentCapabilityService.isCashierPaymentMethodEnabled(
                shopId, PaymentChannelCatalog.ONLINE_BALANCE)) {
            throw new IllegalArgumentException("当前门店未启用组合支付中的余额支付");
        }
    }

    private boolean hasDiscountOrCoupon(Order order) {
        if (nz(order.getDiscount_amount()) > 0d) {
            return true;
        }
        return userCouponMapper != null && userCouponMapper.selectCount(new QueryWrapper<UserCoupon>()
                .eq("order_no", order.getOrder_no())) > 0;
    }

    private void markCouponUsed(Order order) {
        UserCoupon coupon = userCouponMapper.selectOne(new QueryWrapper<UserCoupon>()
                .eq("order_no", order.getOrder_no()).last("LIMIT 1"));
        if (coupon != null && !Integer.valueOf(1).equals(coupon.getStatus())) {
            coupon.setStatus(1);
            coupon.setUse_time(new Date());
            if (userCouponMapper.updateById(coupon) != 1) {
                throw new IllegalStateException("优惠券核销失败");
            }
        }
    }

    private void updateTableAfterCheckout(Order order, Integer shopId) {
        if (!Objects.equals(order.getDineInOrTakeOut(), DINE_IN)) {
            return;
        }
        if (!StringUtils.hasText(order.getTable_number())) {
            return;
        }
        Table table = tableService.getOne(new QueryWrapper<Table>()
                .eq("number", order.getTable_number().trim()).eq("shop_id", shopId).last("LIMIT 1 FOR UPDATE"));
        if (table == null) {
            log.warn("堂食订单桌台不存在，跳过桌台状态更新: orderNo={}, tableNumber={}, shopId={}",
                    order.getOrder_no(), order.getTable_number(), shopId);
            return;
        }
        List<Order> remaining = orderService.list(new QueryWrapper<Order>()
                .eq("shop_id", shopId).eq("table_number", order.getTable_number().trim())
                .eq("transac_status", "unsettled").orderByAsc("id"));
        if (remaining.isEmpty()) {
            table.setStatus(2);
            table.setOut_time(new Date());
            table.setOrder_no(order.getOrder_no());
            table.setAmount(OrderNetRevenue.netRevenueYuan(order));
        } else {
            table.setStatus(1);
            table.setOut_time(null);
            table.setOrder_no(remaining.get(0).getOrder_no());
            table.setAmount(outstanding(remaining));
        }
        if (!tableService.updateById(table)) {
            throw new IllegalStateException("桌台结账状态更新失败");
        }
    }

    private void restoreTable(Order order, Integer shopId) {
        if (!Objects.equals(order.getDineInOrTakeOut(), DINE_IN)) {
            return;
        }
        if (!StringUtils.hasText(order.getTable_number())) {
            return;
        }
        Table table = tableService.getOne(new QueryWrapper<Table>()
                .eq("number", order.getTable_number().trim()).eq("shop_id", shopId).last("LIMIT 1 FOR UPDATE"));
        if (table == null) {
            log.warn("堂食订单桌台不存在，跳过桌台状态恢复: orderNo={}, tableNumber={}, shopId={}",
                    order.getOrder_no(), order.getTable_number(), shopId);
            return;
        }
        List<Order> unsettled = orderService.list(new QueryWrapper<Order>()
                .eq("shop_id", shopId).eq("table_number", order.getTable_number().trim())
                .eq("transac_status", "unsettled").orderByAsc("id"));
        table.setStatus(1);
        table.setOut_time(null);
        table.setOrder_no(unsettled.isEmpty() ? order.getOrder_no() : unsettled.get(0).getOrder_no());
        table.setAmount(outstanding(unsettled));
        if (!tableService.updateById(table)) {
            throw new IllegalStateException("桌台反结账状态更新失败");
        }
    }

    private static void normalizeLegacyDiningType(Order order) {
        String diningType = order.getDineInOrTakeOut();
        if (diningType == null) {
            return;
        }
        String normalized = diningType.trim();
        if (DINE_IN.equals(normalized) || LEGACY_DINE_IN.equals(normalized)) {
            order.setDineInOrTakeOut(DINE_IN);
        } else if (TAKE_OUT.equals(normalized)
                || LEGACY_TAKE_OUT.equals(normalized)
                || LEGACY_TAKE_AWAY.equals(normalized)
                || "自提".equals(normalized)
                || "打包自提".equals(normalized)
                || "pickup".equalsIgnoreCase(normalized)
                || "pack".equalsIgnoreCase(normalized)) {
            order.setDineInOrTakeOut(TAKE_OUT);
        }
    }

    private R success(Order order, boolean idempotent, User payer) {
        Map<String, Object> split = new LinkedHashMap<>();
        split.put("wechat", nz(order.getPay_amount_wechat()));
        split.put("alipay", nz(order.getPay_amount_alipay()));
        split.put("cash", nz(order.getPay_amount_cash()));
        split.put("balance", yuan(fen(order.getPay_amount_balance()) + fen(order.getPay_amount_gift())));
        split.put("balance_principal", nz(order.getBalance_pay_principal()));
        split.put("balance_gift", nz(order.getBalance_pay_gift_wallet()));
        R result = R.ok().put("order_no", order.getOrder_no())
                .put("idempotent", idempotent)
                .put("payment_method", order.getPayment_method())
                .put("payment_channel_code", PaymentChannelCatalog.codeFromPaymentMethod(order.getPayment_method()))
                .put("payableYuan", OrderNetRevenue.netRevenueYuan(order))
                .put("split", split);
        User fresh = payer != null ? userService.getById(payer.getId()) : findPayer(order);
        if (fresh != null) {
            result.put("remaining_balance", nz(fresh.getBalance()))
                    .put("remaining_principal_balance", nz(fresh.getPrincipal_balance()))
                    .put("remaining_gift_balance", nz(fresh.getGift_balance()));
        }
        return result;
    }

    private User findPayer(Order order) {
        String openid = StringUtils.hasText(order.getPay_openid())
                ? order.getPay_openid().trim() : null;
        return openid == null ? null : userService.getUserByOpenid(openid);
    }

    private static Order paymentRequest(Map<String, Object> body) {
        Order request = new Order();
        request.setPay_amount_wechat(number(body, "pay_amount_wechat", "payAmountWechat"));
        request.setPay_amount_alipay(number(body, "pay_amount_alipay", "payAmountAlipay"));
        request.setPay_amount_balance(number(body, "pay_amount_balance", "payAmountBalance"));
        request.setPay_amount_cash(number(body, "pay_amount_cash", "payAmountCash"));
        return request;
    }

    private static double outstanding(List<Order> orders) {
        double total = 0d;
        for (Order order : orders) {
            total += OrderNetRevenue.netRevenueYuan(order);
        }
        return Math.round(total * 100d) / 100d;
    }

    private static String text(Map<String, Object> body, String... keys) {
        if (body == null) return null;
        for (String key : keys) {
            Object value = body.get(key);
            if (value != null && StringUtils.hasText(value.toString())) return value.toString().trim();
        }
        return null;
    }

    private static Double number(Map<String, Object> body, String... keys) {
        String value = text(body, keys);
        if (value == null) return null;
        try {
            double parsed = Double.parseDouble(value);
            return Double.isFinite(parsed) ? parsed : Double.NaN;
        } catch (NumberFormatException ex) {
            return Double.NaN;
        }
    }

    private static int fen(Double value) {
        if (value == null || !Double.isFinite(value)) return 0;
        return (int) Math.round(value * 100d);
    }

    private static double yuan(int fen) {
        return BigDecimal.valueOf(fen, 2).doubleValue();
    }

    private static double nz(Double value) {
        return value == null ? 0d : value;
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO.setScale(2) : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String defaultText(String value, String fallback) {
        return StringUtils.hasText(value) ? value : fallback;
    }

    private void recordPaymentLedger(Order order, Integer shopId, Map<String, Object> body, String requestedMethod) {
        int cashFen = fen(order.getPay_amount_cash());
        int wechatFen = fen(order.getPay_amount_wechat());
        int alipayFen = fen(order.getPay_amount_alipay());
        int balanceFen = fen(order.getPay_amount_balance());
        int giftFen = fen(order.getPay_amount_gift());

        Map<String, Integer> channelAmountsFen = new LinkedHashMap<>();
        if (cashFen > 0) channelAmountsFen.put(PaymentLedger.CHANNEL_CASH, cashFen);
        if (wechatFen > 0) {
            channelAmountsFen.put(
                    PaymentChannelCatalog.ledgerChannel(requestedMethod, PaymentLedger.CHANNEL_WECHAT),
                    wechatFen);
        }
        if (alipayFen > 0) {
            channelAmountsFen.put(
                    PaymentChannelCatalog.ledgerChannel(requestedMethod, PaymentLedger.CHANNEL_ALIPAY),
                    alipayFen);
        }
        if (balanceFen > 0) channelAmountsFen.put(PaymentLedger.CHANNEL_BALANCE_PRINCIPAL, balanceFen);
        if (giftFen > 0) channelAmountsFen.put(PaymentLedger.CHANNEL_GIFT, giftFen);

        int payableFen = OrderNetRevenue.netRevenueFen(order);
        if (channelAmountsFen.isEmpty() && payableFen == 0) {
            channelAmountsFen.put(PaymentLedger.CHANNEL_OTHER, 0);
        } else if (channelAmountsFen.isEmpty() && payableFen > 0) {
            String ch = mapMethodToChannel(requestedMethod);
            channelAmountsFen.put(ch, payableFen);
        }

        String requestId = text(body, "request_id", "requestId");
        if (!StringUtils.hasText(requestId)) {
            if (httpServletRequest != null && StringUtils.hasText(httpServletRequest.getHeader("X-Client-Request-Id"))) {
                requestId = httpServletRequest.getHeader("X-Client-Request-Id").trim();
            } else {
                requestId = balanceFen + giftFen > 0 ? "WSET_" + java.util.UUID.randomUUID() : "REQ_" + order.getOrder_no();
            }
        }
        Integer operatorId = intVal(body, "operator_id", "operatorId", "admin_id", "adminId");
        String terminalId = text(body, "terminal_id", "terminalId");
        Long drawerSessionId = longVal(body, "drawer_session_id", "drawerSessionId");
        Long employeeShiftId = longVal(body, "employee_shift_id", "employeeShiftId");

        if (drawerSessionId == null && drawerSessionService != null) {
            try {
                DrawerSession activeSession = drawerSessionService.getActiveSession(shopId, terminalId, null);
                if (activeSession != null) {
                    drawerSessionId = activeSession.getId();
                }
            } catch (Exception ignored) {
            }
        }

        String businessDay = text(body, "business_day", "businessDay", "stat_date", "statDate");
        if (!StringUtils.hasText(businessDay)) {
            try {
                Shop shop = shopService != null ? shopService.getById(shopId) : null;
                if (shop != null) {
                    businessDay = ShopBusinessWindowResolver.operationalBusinessDay(shop).toString();
                }
            } catch (Exception ignored) {
            }
        }
        if (!StringUtils.hasText(businessDay)) {
            businessDay = java.time.LocalDate.now().toString();
        }

        List<PaymentLedger> ledgers = paymentLedgerService.recordSettlement(
                order,
                operatorId,
                requestId,
                terminalId,
                drawerSessionId,
                employeeShiftId,
                businessDay,
                channelAmountsFen,
                order.getTransaction_id()
        );

        if (balanceFen + giftFen > 0) {
            if (walletRefundAuthority == null) throw new IllegalStateException("余额原支付来源核实服务不可用");
            walletRefundAuthority.sealPayments(order, ledgers);
        }

        if (drawerSessionService != null && channelAmountsFen.containsKey(PaymentLedger.CHANNEL_CASH)) {
            int cashAmtFen = channelAmountsFen.get(PaymentLedger.CHANNEL_CASH);
            if (cashAmtFen > 0) {
                PaymentLedger cashLedger = null;
                if (ledgers != null) {
                    for (PaymentLedger pl : ledgers) {
                        if (PaymentLedger.CHANNEL_CASH.equals(pl.getChannel())) {
                            cashLedger = pl;
                            break;
                        }
                    }
                }
                drawerSessionService.recordCashSale(shopId, terminalId, null, order, cashLedger, cashAmtFen, operatorId);
            }
        }
    }

    private static String mapMethodToChannel(String method) {
        if (method == null) return PaymentLedger.CHANNEL_OTHER;
        String explicitQrChannel = PaymentChannelCatalog.ledgerChannel(method, null);
        if (explicitQrChannel != null) return explicitQrChannel;
        String m = method.trim().toLowerCase();
        if (m.contains("cash") || m.contains("现金")) return PaymentLedger.CHANNEL_CASH;
        if (m.contains("wechat") || m.contains("wx") || m.contains("微信")) return PaymentLedger.CHANNEL_WECHAT;
        if (m.contains("alipay") || m.contains("ali") || m.contains("支付宝")) return PaymentLedger.CHANNEL_ALIPAY;
        if (m.contains("balance") || m.contains("余额")) return PaymentLedger.CHANNEL_BALANCE_PRINCIPAL;
        if (m.contains("gift") || m.contains("赠送")) return PaymentLedger.CHANNEL_GIFT;
        return PaymentLedger.CHANNEL_OTHER;
    }

    private static Integer intVal(Map<String, Object> body, String... keys) {
        String value = text(body, keys);
        if (value == null) return null;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Long longVal(Map<String, Object> body, String... keys) {
        String value = text(body, keys);
        if (value == null) return null;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
    private static Integer walletRefundAmountFen(Map<String, Object> body) {
        if (body == null || (!body.containsKey("refundAmount") && !body.containsKey("refund_amount"))) {
            return null;
        }
        Integer amount = null;
        for (String key : new String[]{"refundAmount", "refund_amount"}) {
            if (!body.containsKey(key)) continue;
            Object value = body.get(key);
            if (!(value instanceof Number) && !(value instanceof String)) {
                throw new IllegalArgumentException("退款金额必须为正数或有效数值文本且精确到分，不能传入空值");
            }
            String decimalText = value.toString().trim();
            if (decimalText.isEmpty()) {
                throw new IllegalArgumentException("退款金额不能是空文本");
            }
            final int parsed;
            try {
                BigDecimal yuanAmount = new BigDecimal(decimalText);
                if (yuanAmount.signum() <= 0 || yuanAmount.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE, 2)) > 0) {
                    throw new ArithmeticException("amount outside supported range");
                }
                parsed = yuanAmount.setScale(2, java.math.RoundingMode.UNNECESSARY)
                        .movePointRight(2).intValueExact();
            } catch (NumberFormatException | ArithmeticException ex) {
                throw new IllegalArgumentException("退款金额必须为正数、精确到分且在有效金额范围内");
            }
            if (amount != null && amount != parsed) {
                throw new IllegalArgumentException("refundAmount 与 refund_amount 退款金额不一致");
            }
            amount = parsed;
        }
        return amount;
    }
    private static String walletRefundRequestId(Map<String, Object> body) {
        if (body == null) return null;
        String requestId = null;
        for (String alias : new String[]{"request_id", "requestId", "client_request_id", "clientRequestId", "idempotency_key", "idempotencyKey"}) {
            Object raw = body.get(alias);
            if (raw == null) continue;
            String value = raw.toString().trim();
            if (value.isEmpty()) continue;
            if (value.length() > 64) {
                throw new IllegalArgumentException("退款请求标识超过有效长度");
            }
            if (requestId != null && !requestId.equals(value)) {
                throw new IllegalArgumentException("退款请求标识别名不一致");
            }
            requestId = value;
        }
        return requestId;
    }
}
