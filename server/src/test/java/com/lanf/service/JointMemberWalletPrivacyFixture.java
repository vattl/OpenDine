package com.lanf.service;

import com.alibaba.druid.pool.DruidDataSource;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.lanf.common.LocalDateTimeCompatHandler;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.payment.config.PaymentConfigCache;
import com.lanf.payment.entity.PaymentCapabilityEntity;
import com.lanf.payment.mapper.*;
import com.lanf.payment.service.*;
import com.lanf.payment.success.PaymentSuccessHandler;
import com.lanf.config.InviteFirstOrderRewardSettings;
import com.lanf.controller.admin.AdminCouponController;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.service.payment.BillVoidService;
import com.lanf.service.payment.impl.BillVoidServiceImpl;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;
import com.lanf.service.impl.*;
import com.lanf.service.support.MemberAssetCoordinator;
import com.lanf.util.SystemConfigTableSupport;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Date;

/** R4 real domain fixtures; actual-version authorities, no fabricated financial/event proof. */
class JointMemberWalletPrivacyFixture implements AutoCloseable {
    final DruidDataSource data = new DruidDataSource();
    final IUserService users;
    final IShopMemberWalletService wallets;
    final IMemberMergeService merges;
    final PaymentLedgerService ledgers;
    final CashierCheckoutService cashier;
    final UserMapper userMapper;
    final OrderMapper orders;
    final ShopMemberWalletMapper walletMapper;
    final CouponMapper coupons;
    final InviteRecordMapper inviteRecords;
    final UserCouponMapper userCoupons;
    final InviteService invites;
    final AdminCouponController adminCoupons;
    final BillVoidService billVoids;
    final OrderVoidMapper voidRecords;
    final OrderVoidStepMapper voidSteps;
    final DataSourceTransactionManager transactions;
    final String businessDay = LocalDate.now().toString();
    final String token = java.util.UUID.randomUUID().toString().replace("-", "");
    final JdbcTemplate jdbc;

    JointMemberWalletPrivacyFixture() throws Exception {
        String url = System.getenv("WI124_JDBC_URL");
        String port = System.getenv("WI124_DB_PORT");
        String expectedData = System.getenv("WI124_DB_DATADIR");
        if (port == null || !port.matches("[0-9]{4,5}") || "3306".equals(port)
                || url == null || !url.startsWith("jdbc:mysql://127.0.0.1:" + port + "/wi124_joint?")
                || expectedData == null) throw new IllegalStateException("Missing owned WI124 database guard");
        data.setDriverClassName("com.mysql.cj.jdbc.Driver");
        data.setUrl(url);
        data.setUsername(System.getenv("WI124_DB_USER"));
        data.setPassword(System.getenv("WI124_DB_PASSWORD"));
        data.setMaxActive(8);
        data.init();
        try (Connection c = data.getConnection(); Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT DATABASE(), @@port, @@datadir")) {
            if (!r.next() || !"wi124_joint".equals(r.getString(1))
                    || Integer.parseInt(port) != r.getInt(2)
                    || !Paths.get(expectedData).toRealPath().equals(Paths.get(r.getString(3)).toRealPath()))
                throw new IllegalStateException("Owned datadir/schema/port mismatch");
        }
        jdbc = new JdbcTemplate(data);
        GlobalConfig global = new GlobalConfig();
        global.setBanner(false);
        GlobalConfig.DbConfig db = new GlobalConfig.DbConfig();
        db.setIdType(IdType.AUTO);
        global.setDbConfig(db);
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setGlobalConfig(global);
        configuration.setMapUnderscoreToCamelCase(false);
        configuration.getTypeHandlerRegistry().register(LocalDateTime.class, new LocalDateTimeCompatHandler());
        for (Class<?> mapper : new Class<?>[]{UserMapper.class, OrderMapper.class,
                ShopMemberWalletMapper.class, MemberMergeLogMapper.class, UserCouponMapper.class,
                MemberRechargeMapper.class, PaymentLedgerMapper.class, MemberCrossShopClearingMapper.class,
                SystemConfigMapper.class, PaymentCapabilityMapper.class, PaymentMerchantConfigMapper.class,
                PaymentMerchantPolicyMapper.class, WechatJsapiPaymentAttemptMapper.class,
                WechatNativePaymentAttemptMapper.class, CouponMapper.class, CouponRedeemCodeMapper.class,
                InviteRecordMapper.class, OrderVoidMapper.class, OrderVoidStepMapper.class}) configuration.addMapper(mapper);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(data);
        factory.setGlobalConfig(global);
        factory.setConfiguration(configuration);
        factory.setMapperLocations(new Resource[]{new ClassPathResource("mybatis/mapper/UserMapper.xml"),
                new ClassPathResource("mybatis/mapper/OrderMapper.xml")});
        SqlSessionTemplate sql = new SqlSessionTemplate(factory.getObject());
        DataSourceTransactionManager tx = new DataSourceTransactionManager(data);
        transactions = tx;
        TransactionInterceptor interceptor = new TransactionInterceptor(tx, new AnnotationTransactionAttributeSource());
        MemberAssetCoordinator assets = new MemberAssetCoordinator(tx);
        userMapper = sql.getMapper(UserMapper.class);
        orders = sql.getMapper(OrderMapper.class);
        walletMapper = sql.getMapper(ShopMemberWalletMapper.class);
        coupons = sql.getMapper(CouponMapper.class);
        inviteRecords = sql.getMapper(InviteRecordMapper.class);
        userCoupons = sql.getMapper(UserCouponMapper.class);
        voidRecords = sql.getMapper(OrderVoidMapper.class);
        voidSteps = sql.getMapper(OrderVoidStepMapper.class);
        wireIfDeclared(assets, "jdbcTemplate", jdbc);
        wireIfDeclared(assets, "phoneUserMapper", userMapper);
        MemberMergeServiceImpl rawMerge = new MemberMergeServiceImpl();
        wireIfDeclared(rawMerge, "jdbcTemplate", jdbc);
        wireIfDeclared(rawMerge, "phoneUserMapper", userMapper);
        field(rawMerge, "assetCoordinator", assets);
        field(rawMerge, "userMapper", userMapper);
        field(rawMerge, "orderMapper", orders);
        field(rawMerge, "shopMemberWalletMapper", walletMapper);
        field(rawMerge, "memberMergeLogMapper", sql.getMapper(MemberMergeLogMapper.class));
        field(rawMerge, "userCouponMapper", sql.getMapper(UserCouponMapper.class));
        field(rawMerge, "memberRechargeMapper", sql.getMapper(MemberRechargeMapper.class));
        merges = proxy(rawMerge, IMemberMergeService.class, interceptor);
        IUserServiceImpl rawUsers = new IUserServiceImpl();
        field(rawUsers, "baseMapper", userMapper);
        field(rawUsers, "UserMapper", userMapper);
        field(rawUsers, "UserCouponMapper", sql.getMapper(UserCouponMapper.class));
        field(rawUsers, "assetCoordinator", assets);
        field(rawUsers, "memberMergeService", merges);
        users = proxy(rawUsers, IUserService.class, interceptor);
        ShopMemberWalletServiceImpl rawWallets = new ShopMemberWalletServiceImpl();
        field(rawWallets, "baseMapper", walletMapper);
        field(rawWallets, "userMapper", userMapper);
        field(rawWallets, "userService", users);
        field(rawWallets, "assetCoordinator", assets);
        field(rawWallets, "systemConfigMapper", sql.getMapper(SystemConfigMapper.class));
        field(rawWallets, "crossShopClearingMapper", sql.getMapper(MemberCrossShopClearingMapper.class));
        SystemConfigTableSupport support = new SystemConfigTableSupport();
        field(support, "jdbcTemplate", jdbc);
        support.detectSchema();
        field(rawWallets, "systemConfigTableSupport", support);
        wallets = proxy(rawWallets, IShopMemberWalletService.class, interceptor);
        PaymentLedgerServiceImpl rawLedgers = new PaymentLedgerServiceImpl();
        field(rawLedgers, "baseMapper", sql.getMapper(PaymentLedgerMapper.class));
        PaymentConfigCache configCache = new PaymentConfigCache();
        PaymentMerchantPolicyService merchantPolicy = new PaymentMerchantPolicyService();
        field(merchantPolicy, "mapper", sql.getMapper(PaymentMerchantPolicyMapper.class));
        PaymentMerchantConfigService merchants = new PaymentMerchantConfigService();
        field(merchants, "merchantMapper", sql.getMapper(PaymentMerchantConfigMapper.class));
        field(merchants, "merchantPolicyService", merchantPolicy);
        field(merchants, "configCache", configCache);
        field(rawLedgers, "paymentMerchantConfigService", merchants);
        ledgers = proxy(rawLedgers, PaymentLedgerService.class, interceptor);
        IOrderServiceImpl rawOrders = new IOrderServiceImpl();
        field(rawOrders, "baseMapper", orders);
        field(rawOrders, "orderMapper", orders);
        IOrderService orderService = proxy(rawOrders, IOrderService.class, interceptor);
        PaymentCapabilityMapper capabilityMapper = sql.getMapper(PaymentCapabilityMapper.class);
        PaymentCapabilityEntity capability = capabilityMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PaymentCapabilityEntity>().eq("shop_id", 1));
        if (capability == null) {
            capability = new PaymentCapabilityEntity();
            capability.setShop_id(1);
        }
        capability.setCashier_pay_enabled(1);
        capability.setBalance_enabled(1);
        capability.setCashier_balance_enabled(1);
        if ((capability.getId() == null ? capabilityMapper.insert(capability) : capabilityMapper.updateById(capability)) != 1)
            throw new IllegalStateException("real payment capability fixture write failed");
        PaymentCapabilityService capabilities = new PaymentCapabilityService();
        field(capabilities, "capabilityMapper", capabilityMapper);
        field(capabilities, "configCache", configCache);
        field(capabilities, "merchantConfigService", merchants);
        WechatJsapiPaymentService jsapi = new WechatJsapiPaymentService();
        field(jsapi, "orderService", orderService);
        field(jsapi, "attemptMapper", sql.getMapper(WechatJsapiPaymentAttemptMapper.class));
        field(jsapi, "nativeAttemptMapper", sql.getMapper(WechatNativePaymentAttemptMapper.class));
        ProxyFactory jsapiFactory = new ProxyFactory(jsapi);
        jsapiFactory.setProxyTargetClass(true);
        jsapiFactory.addAdvice(interceptor);
        CashierCheckoutService rawCashier = new CashierCheckoutService();
        field(rawCashier, "orderService", orderService);
        field(rawCashier, "userService", users);
        field(rawCashier, "shopMemberWalletService", wallets);
        field(rawCashier, "paymentLedgerService", ledgers);
        field(rawCashier, "paymentCapabilityService", capabilities);
        field(rawCashier, "wechatJsapiPaymentService", jsapiFactory.getProxy());
        field(rawCashier, "nativeAttemptMapper", sql.getMapper(WechatNativePaymentAttemptMapper.class));
        field(rawCashier, "collectionIntentService", new CashierCollectionIntentService(jdbc));
        field(rawCashier, "userCouponMapper", sql.getMapper(UserCouponMapper.class));
        field(rawCashier, "paymentSuccessHandler", new NoDeviceReceiptCapture());
        attachActualWalletAuthority(rawWallets, rawCashier, assets);
        ProxyFactory cashierFactory = new ProxyFactory(rawCashier);
        cashierFactory.setProxyTargetClass(true);
        cashierFactory.addAdvice(interceptor);
        cashier = (CashierCheckoutService) cashierFactory.getProxy();
        InviteRewardClawbackService clawback = new InviteRewardClawbackService(jdbc, new TransactionTemplate(tx), users);
        InviteServiceImpl rawInvites = new InviteServiceImpl(inviteRecords, coupons, userCoupons, users,
                orderService, new InviteFirstOrderRewardSettings(), clawback);
        field(rawInvites, "baseMapper", inviteRecords);
        attachActualCouponIssuance(rawInvites, sql.getMapper(CouponRedeemCodeMapper.class), assets);
        invites = proxy(rawInvites, InviteService.class, interceptor);
        AdminCouponController rawAdmin = new AdminCouponController();
        field(rawAdmin, "couponMapper", coupons);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 1);
        field(rawAdmin, "httpServletRequest", request);
        ProxyFactory adminFactory = new ProxyFactory(rawAdmin);
        adminFactory.setProxyTargetClass(true);
        adminFactory.addAdvice(interceptor);
        adminCoupons = (AdminCouponController) adminFactory.getProxy();
        BillVoidServiceImpl rawVoids = new BillVoidServiceImpl();
        field(rawVoids, "orderService", orderService);
        field(rawVoids, "userService", users);
        field(rawVoids, "orderVoidMapper", voidRecords);
        field(rawVoids, "orderVoidStepMapper", voidSteps);
        field(rawVoids, "paymentLedgerService", ledgers);
        wireIfDeclared(rawVoids, "paymentRefundLedger", new PaymentRefundLedger(jdbc));
        billVoids = proxy(rawVoids, BillVoidService.class, interceptor);
    }

    private static void field(Object target, String name, Object value) {
        ReflectionTestUtils.setField(target, name, value);
    }

    private static void wireIfDeclared(Object target, String name, Object value) {
        java.lang.reflect.Field declared = org.springframework.util.ReflectionUtils.findField(target.getClass(), name);
        if (declared != null) {
            if (!declared.getType().isInstance(value))
                throw new IllegalStateException("Actual production dependency type changed: " + name);
            field(target, name, value);
        }
    }

    private void attachActualWalletAuthority(Object rawWallets, Object rawCashier,
                                            MemberAssetCoordinator assets) throws Exception {
        Class<?> authorityType;
        try {
            authorityType = Class.forName("com.lanf.service.WalletRefundAuthority");
        } catch (ClassNotFoundException absentOnAcceptedBaseline) {
            if (org.springframework.util.ReflectionUtils.findField(rawWallets.getClass(), "walletRefundAuthority") != null
                    || org.springframework.util.ReflectionUtils.findField(rawCashier.getClass(), "walletRefundAuthority") != null)
                throw new IllegalStateException("Incomplete production source: wallet authority field exists without actual class");
            System.out.println("WI124_WALLET_AUTHORITY=ABSENT_ON_ACCEPTED_BASELINE");
            return;
        }
        // Actual production class only. No injected debit/refund rows or manufactured provenance.
        Object authority = authorityType.getDeclaredConstructor().newInstance();
        field(authority, "jdbcTemplate", jdbc);
        field(authority, "assetCoordinator", assets);
        field(authority, "userMapper", userMapper);
        field(authority, "walletMapper", walletMapper);
        field(authority, "paymentLedgerService", ledgers);
        field(rawWallets, "walletRefundAuthority", authority);
        field(rawCashier, "walletRefundAuthority", authority);
        if (ReflectionTestUtils.getField(rawWallets, "walletRefundAuthority") != authority
                || ReflectionTestUtils.getField(rawCashier, "walletRefundAuthority") != authority)
            throw new IllegalStateException("Checkout and source wallet must share the actual authority instance");
        System.out.println("WI124_WALLET_AUTHORITY=ACTUAL_PRODUCTION_CLASS_SHARED_INSTANCE");
    }

    private void attachActualCouponIssuance(Object rawInvites, CouponRedeemCodeMapper codes,
                                           MemberAssetCoordinator assets) throws Exception {
        Class<?> actual;
        try {
            actual = Class.forName("com.lanf.service.support.CouponIssuanceService");
        } catch (ClassNotFoundException absentOnAcceptedBaseline) {
            if (org.springframework.util.ReflectionUtils.findField(rawInvites.getClass(), "couponIssuanceService") != null)
                throw new IllegalStateException("Incomplete production coupon issuance installation");
            System.out.println("WI124_COUPON_ISSUANCE=ABSENT_ON_ACCEPTED_BASELINE");
            return;
        }
        Object issuance = actual.getDeclaredConstructor().newInstance();
        field(issuance, "couponMapper", coupons);
        field(issuance, "userMapper", userMapper);
        field(issuance, "userCouponMapper", userCoupons);
        field(issuance, "redeemCodeMapper", codes);
        field(issuance, "inviteRecordMapper", inviteRecords);
        field(issuance, "assetCoordinator", assets);
        field(issuance, "transactionManager", transactions);
        field(rawInvites, "couponIssuanceService", issuance);
        System.out.println("WI124_COUPON_ISSUANCE=ACTUAL_PRODUCTION_CLASS_REAL_DEPENDENCIES");
    }

    void rollbackOnly(Runnable action) {
        new TransactionTemplate(transactions).execute(status -> {
            try { action.run(); return null; }
            finally { status.setRollbackOnly(); }
        });
    }

    String phone() {
        return "139" + String.format(java.util.Locale.ROOT, "%08d", Math.abs(token.hashCode() % 100000000));
    }

    void fixturePhone(User user, String phone) {
        // Historical fixture input: two distinct raw strings may be aliases under real normalization.
        if (jdbc.update("UPDATE t_user SET phone=? WHERE id=?", phone, user.getId()) != 1)
            throw new IllegalStateException("phone fixture update failed");
        user.setPhone(phone);
    }

    Coupon inviteeOnlyTemplate() {
        // This runs only inside rollbackOnly: other fixed-name fixtures are restored by real rollback.
        jdbc.update("UPDATE t_coupon SET status=0 WHERE coupon_name IN (?,?)",
                "邀请好友奖励券", "新用户注册券");
        Coupon c = new Coupon();
        c.setCoupon_name("新用户注册券");
        c.setCoupon_type("direct_reduction");
        c.setDiscount_value(BigDecimal.ONE);
        c.setMin_amount(BigDecimal.ZERO);
        c.setStart_time(new Date(System.currentTimeMillis() - 3600000L));
        c.setEnd_time(new Date(System.currentTimeMillis() + 7 * 86400000L));
        c.setStatus(1);
        c.setStock(3);
        c.setValidity_time(24);
        c.setApply_dining_type("all");
        c.setApply_shop_ids("[1]");
        if (coupons.insert(c) != 1) throw new IllegalStateException("coupon template fixture failed");
        return coupons.selectById(c.getId());
    }

    private static <T> T proxy(Object target, Class<T> type, TransactionInterceptor interceptor) {
        ProxyFactory p = new ProxyFactory(target);
        p.addInterface(type);
        p.addAdvice(interceptor);
        return type.cast(p.getProxy());
    }

    User user(String openid, String principal, String gift) {
        User u = new User();
        u.setOpenid(openid + "-" + token);
        u.setName(openid);
        if ("joint-original".equals(openid)) {
            u.setPhone("138" + String.format(java.util.Locale.ROOT, "%08d", Math.abs(token.hashCode() % 100000000)));
        }
        u.setPrincipal_balance(new BigDecimal(principal));
        u.setGift_balance(new BigDecimal(gift));
        u.setBalance(u.getPrincipal_balance().add(u.getGift_balance()));
        u.setPoints(0);
        u.setTime(new Date());
        if (userMapper.insert(u) != 1) throw new IllegalStateException("user fixture insert failed");
        return u;
    }

    void wallet(Integer userId, int shopId, String principal, String gift) {
        ShopMemberWallet w = ShopMemberWallet.builder().user_id(userId).shop_id(shopId)
                .principal_balance(new BigDecimal(principal)).gift_balance(new BigDecimal(gift))
                .total_recharge_principal(new BigDecimal(principal)).total_recharge_gift(new BigDecimal(gift))
                .created_at(new Date()).updated_at(new Date()).build();
        if (walletMapper.insert(w) != 1) throw new IllegalStateException("wallet fixture insert failed");
    }

    Order order(String orderNo, String openid) {
        Order o = new Order();
        o.setOrder_no(orderNo + "-" + token.substring(0, 6));
        o.setShop_id(1);
        o.setOpenid(openid);
        o.setTransac_status("unsettled");
        o.setDineInOrTakeOut("堂食");
        o.setOrder_receiving("rec_order");
        o.setOrderNumber(1);
        o.setSett_amount(20.0);
        o.setRefund_amount(0.0);
        o.setOrder_time(new Date());
        o.setIs_test(0);
        if (orders.insert(o) != 1) throw new IllegalStateException("order fixture insert failed");
        return o;
    }

    BigDecimal walletPrincipal(Integer userId, int shopId) {
        return jdbc.queryForObject("SELECT principal_balance FROM t_shop_member_wallet WHERE user_id=? AND shop_id=?", BigDecimal.class, userId, shopId);
    }

    BigDecimal walletGift(Integer userId, int shopId) {
        return jdbc.queryForObject("SELECT gift_balance FROM t_shop_member_wallet WHERE user_id=? AND shop_id=?", BigDecimal.class, userId, shopId);
    }

    @Override
    public void close() { data.close(); }

    /** Explicit test-only physical device boundary; never replaces financial services or guards. */
    private static class NoDeviceReceiptCapture extends PaymentSuccessHandler {
        @Override
        public void printDineInTicket(Order order) {
            if (order == null || !"success".equals(order.getTransac_status()))
                throw new IllegalStateException("receipt scheduled before actual payment");
        }

        @Override
        public void run(Order order, double paidYuan) {
            throw new UnsupportedOperationException("pack/delivery fulfillment is outside this dine-in fixture");
        }
    }
}
