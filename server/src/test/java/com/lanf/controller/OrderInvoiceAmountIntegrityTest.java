package com.lanf.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.config.ServiceFeeConfig;
import com.lanf.dto.OrderDTO;
import com.lanf.entity.Dish;
import com.lanf.entity.Order;
import com.lanf.entity.OrderDetail;
import com.lanf.entity.R;
import com.lanf.entity.Table;
import com.lanf.interceptor.UserIdentityInterceptor;
import com.lanf.mapper.UserCouponMapper;
import com.lanf.order.OrderRevisionService;
import com.lanf.kds.delivery.CashierKdsProjectionService;
import com.lanf.service.DiningAdmission;
import com.lanf.service.IComboMealService;
import com.lanf.service.IDishService;
import com.lanf.service.IDishShopStockService;
import com.lanf.service.IOrderDetailService;
import com.lanf.service.IOrderLogService;
import com.lanf.service.IOrderService;
import com.lanf.service.ITableService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderInvoiceAmountIntegrityTest {

    private OrderController orderController;
    private IOrderService orderService;
    private DiningAdmission diningAdmission;
    private ITableService tableService;
    private IOrderDetailService orderDetailService;
    private IDishService dishService;
    private IComboMealService comboMealService;
    private IDishShopStockService dishShopStockService;
    private CashierKdsProjectionService cashierKdsProjectionService;
    private ServiceFeeConfig serviceFeeConfig;
    private IOrderLogService orderLogService;
    private com.lanf.service.IShopService shopService;
    private UserCouponMapper userCouponMapper;
    private com.lanf.kds.service.KdsOrderHook kdsOrderHook;
    private com.lanf.mapper.DishShopMapper dishShopMapper;
    private com.lanf.payment.service.WechatJsapiPaymentService wechatJsapiPaymentService;

    @BeforeEach
    void setUp() {
        orderController = new OrderController();
        orderService = mock(IOrderService.class);
        tableService = mock(ITableService.class);
        orderDetailService = mock(IOrderDetailService.class);
        dishService = mock(IDishService.class);
        comboMealService = mock(IComboMealService.class);
        dishShopStockService = mock(IDishShopStockService.class);
        cashierKdsProjectionService = mock(CashierKdsProjectionService.class);
        serviceFeeConfig = mock(ServiceFeeConfig.class);
        orderLogService = mock(IOrderLogService.class);
        shopService = mock(com.lanf.service.IShopService.class);
        userCouponMapper = mock(UserCouponMapper.class);
        kdsOrderHook = mock(com.lanf.kds.service.KdsOrderHook.class);
        dishShopMapper = mock(com.lanf.mapper.DishShopMapper.class);
        wechatJsapiPaymentService = mock(com.lanf.payment.service.WechatJsapiPaymentService.class);
        when(wechatJsapiPaymentService.prepareForAmountMutation(any(Order.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        com.lanf.entity.Shop shop = new com.lanf.entity.Shop();
        shop.setId(1);
        shop.setStatus(1);
        when(shopService.getById(1)).thenReturn(shop);

        com.lanf.entity.DishShop ds = new com.lanf.entity.DishShop();
        ds.setShop_id(1);
        ds.setStock(100);
        ds.setOnsale_override(1);
        ds.setSold_out(0);
        when(dishShopMapper.selectOne(any(QueryWrapper.class))).thenReturn(ds);

        ReflectionTestUtils.setField(orderController, "orderService", orderService);
        ReflectionTestUtils.setField(orderController, "tableService", tableService);
        ReflectionTestUtils.setField(orderController, "orderDetailService", orderDetailService);
        ReflectionTestUtils.setField(orderController, "dishService", dishService);
        ReflectionTestUtils.setField(orderController, "comboMealService", comboMealService);
        ReflectionTestUtils.setField(orderController, "dishShopStockService", dishShopStockService);
        ReflectionTestUtils.setField(orderController, "cashierKdsProjectionService", cashierKdsProjectionService);
        ReflectionTestUtils.setField(orderController, "serviceFeeConfig", serviceFeeConfig);
        ReflectionTestUtils.setField(orderController, "orderLogService", orderLogService);
        ReflectionTestUtils.setField(orderController, "shopService", shopService);
        ReflectionTestUtils.setField(orderController, "UserCouponMapper", userCouponMapper);
        ReflectionTestUtils.setField(orderController, "kdsOrderHook", kdsOrderHook);
        ReflectionTestUtils.setField(orderController, "dishShopMapper", dishShopMapper);
        ReflectionTestUtils.setField(orderController, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(orderController, "wechatJsapiPaymentService", wechatJsapiPaymentService);
        ReflectionTestUtils.setField(orderController, "orderRevisionService", mock(OrderRevisionService.class));
        diningAdmission = mock(DiningAdmission.class);
        when(diningAdmission.admitted(100, "user")).thenReturn(true);
        ReflectionTestUtils.setField(orderController, "diningAdmission", diningAdmission);
    }

    private MockHttpServletRequest authenticatedCustomerRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(UserIdentityInterceptor.ATTR_USER_OPENID, "user");
        return request;
    }

    private Order existing() {
        Order o=new Order(); o.setId(100); o.setOrder_no("WI100"); o.setShop_id(1);
        o.setTable_number("20"); o.setOpenid("user"); o.setTransac_status("unsettled");
        o.setDineInOrTakeOut("堂食"); o.setSett_amount(100d); o.setOrderNumber(1);
        when(orderService.getOne(any(QueryWrapper.class))).thenReturn(o);
        when(orderDetailService.list(any(QueryWrapper.class))).thenReturn(Collections.emptyList());
        when(orderService.updateById(any(Order.class))).thenReturn(true);
        when(orderDetailService.save(any(OrderDetail.class))).thenAnswer(i->{((OrderDetail)i.getArgument(0)).setId(1);return true;});
        Dish dish=new Dish(); dish.setId(301); dish.setName("dish"); dish.setUnit("份"); dish.setTypeId(1); dish.setOnsale(true); dish.setUnitprice(100f);
        when(dishService.getById(301)).thenReturn(dish);
        return o;
    }
    private OrderDTO addition(Double assertion) {
        OrderDTO d=new OrderDTO();d.setOrder_no("WI100");d.setShop_id(1);d.setOpenid("user");d.setTable_number("20");d.setSett_amount(assertion);
        OrderDetail line=new OrderDetail();line.setDish_id(301);line.setName("dish");line.setUnit("份");line.setCid("1");line.setQuantity("1");line.setTotal_price(100d);
        d.setGoods_list(Collections.singletonList(line));return d;
    }
    @Test void rejectsClientUnderclaimBeforeAnyPaymentMutation() {
        Order o=existing();R result=orderController.addDishes(addition(0.01),authenticatedCustomerRequest());
        org.junit.jupiter.api.Assertions.assertNotEquals(0,result.get("code"),"F03 client money must not override canonical dishes");
        org.mockito.Mockito.verify(wechatJsapiPaymentService,org.mockito.Mockito.never()).prepareForAmountMutation(any());
        assertEquals(100d,o.getSett_amount());
    }
    @Test void zeroNetFullyRefundedOrderCannotFallbackToOriginalPrice() {
        Order o=existing();o.setTransac_status("success");o.setPay_time(new Date());o.setRefund_amount(100d);
        com.lanf.service.impl.OrderInvoiceServiceImpl invoices=new com.lanf.service.impl.OrderInvoiceServiceImpl();
        com.lanf.mapper.OrderInvoiceMapper mapper=mock(com.lanf.mapper.OrderInvoiceMapper.class);
        ReflectionTestUtils.setField(invoices,"baseMapper",mapper);ReflectionTestUtils.setField(invoices,"orderService",orderService);
        when(mapper.selectList(any())).thenReturn(Collections.emptyList());when(mapper.insert(any())).thenReturn(1);
        R result=invoices.createInvoiceQrcode(o,null,0.06,9);
        assertEquals(400,result.get("code"),"F18 zero net is zero invoice quota");
        org.mockito.Mockito.verify(mapper,org.mockito.Mockito.never()).insert(any());
    }
    @Test void omittedAssertionUsesCanonicalAmount() {
        Order o=existing();R r=orderController.addDishes(addition(null),authenticatedCustomerRequest());
        assertEquals(0,r.get("code"));assertEquals(200d,o.getSett_amount());
    }
    @Test void invalidAmountAssertionsNeverClosePaymentOrWrite() {
        for(Double amount:Arrays.asList(Double.NaN,Double.POSITIVE_INFINITY,-1d,0d,100.001,99999999999d,101d)) {
            setUp();Order o=existing();R r=orderController.addDishes(addition(amount),authenticatedCustomerRequest());
            org.junit.jupiter.api.Assertions.assertNotEquals(0,r.get("code"),"invalid assertion "+amount);
            org.mockito.Mockito.verify(wechatJsapiPaymentService,org.mockito.Mockito.never()).prepareForAmountMutation(any());
            org.mockito.Mockito.verify(orderService,org.mockito.Mockito.never()).updateById(any());assertEquals(100d,o.getSett_amount());
        }
    }
    @Test void invalidLinesAndQuantitiesCannotReachEffects() {
        for(Double amount:Arrays.asList(Double.NaN,Double.NEGATIVE_INFINITY,-1d,100.001,99999999999d)) {
            setUp();existing();OrderDTO d=addition(null);d.getGoods_list().get(0).setTotal_price(amount);
            org.junit.jupiter.api.Assertions.assertNotEquals(0,orderController.addDishes(d,authenticatedCustomerRequest()).get("code"));
            org.mockito.Mockito.verify(wechatJsapiPaymentService,org.mockito.Mockito.never()).prepareForAmountMutation(any());
        }
        for(String quantity:Arrays.asList("-1","1.5","NaN","Infinity","2147483648","99999999999999999999")) {
            setUp();existing();OrderDTO d=addition(null);d.getGoods_list().get(0).setQuantity(quantity);
            org.junit.jupiter.api.Assertions.assertNotEquals(0,orderController.addDishes(d,authenticatedCustomerRequest()).get("code"));
            org.mockito.Mockito.verify(wechatJsapiPaymentService,org.mockito.Mockito.never()).prepareForAmountMutation(any());
        }
    }
    @Test void oldOrderOverflowIsRejectedBeforePaymentMutation() {
        Order o=existing();o.setSett_amount(99999999.99);
        org.junit.jupiter.api.Assertions.assertNotEquals(0,orderController.addDishes(addition(null),authenticatedCustomerRequest()).get("code"));
        org.mockito.Mockito.verify(wechatJsapiPaymentService,org.mockito.Mockito.never()).prepareForAmountMutation(any());
    }
    @Test void floatMenuPriceIsCanonicalizedWithoutBinaryPrecisionLoss() {
        Order o=existing();Dish dish=dishService.getById(301);dish.setUnitprice(9.9f);
        OrderDTO d=addition(9.9);d.getGoods_list().get(0).setTotal_price(9.9);
        assertEquals(0,orderController.addDishes(d,authenticatedCustomerRequest()).get("code"));assertEquals(109.9,o.getSett_amount());
    }
    @Test void sharedCreatePriceValidationUsesCanonicalFenAndRejectsNonFinite() {
        existing();OrderDTO d=addition(null);OrderDetail line=d.getGoods_list().get(0);line.setTotal_price(100.01);
        ReflectionTestUtils.invokeMethod(orderController,"validateOrderDetailsOnSale",d.getGoods_list(),1);assertEquals(100d,line.getTotal_price());
        line.setTotal_price(Double.NaN);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,()->ReflectionTestUtils.invokeMethod(orderController,"validateOrderDetailsOnSale",d.getGoods_list(),1));
    }
    @Test void realSpringControllerTransactionRollsBackPersistedDetailsWhenOrderWriteFails() {
        org.springframework.jdbc.datasource.DriverManagerDataSource ds=new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:h2:mem:add"+java.util.UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
        org.springframework.jdbc.core.JdbcTemplate db=new org.springframework.jdbc.core.JdbcTemplate(ds);
        db.execute("CREATE TABLE facts(id INT PRIMARY KEY,amount DECIMAL(10,2))");db.execute("CREATE TABLE details(id INT AUTO_INCREMENT PRIMARY KEY,amount DECIMAL(10,2))");db.update("INSERT INTO facts VALUES(100,100)");
        existing();
        when(orderDetailService.save(any(OrderDetail.class))).thenAnswer(i->{OrderDetail line=i.getArgument(0);db.update("INSERT INTO details(amount) VALUES(?)",line.getTotal_price());line.setId(1);return true;});
        when(orderService.updateById(any(Order.class))).thenAnswer(i->{db.update("UPDATE facts SET amount=? WHERE id=100",((Order)i.getArgument(0)).getSett_amount());throw new IllegalStateException("injected order persistence failure");});
        org.springframework.aop.framework.ProxyFactory proxy=new org.springframework.aop.framework.ProxyFactory(orderController);
        proxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds),new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        OrderController transactional=(OrderController)proxy.getProxy();
        org.junit.jupiter.api.Assertions.assertNotEquals(0,transactional.addDishes(addition(null),authenticatedCustomerRequest()).get("code"));
        org.mockito.Mockito.verify(orderService).updateById(any(Order.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM details",Integer.class));assertEquals(new java.math.BigDecimal("100.00"),db.queryForObject("SELECT amount FROM facts",java.math.BigDecimal.class));
    }
    @Test void whitelistCouponAndEnabledServiceFeePreserveWholeOrderConservation() {
        Order o=existing();o.setService_fee(5d);o.setDiscount_amount(20d);
        when(serviceFeeConfig.isServiceFeeCharged()).thenReturn(true);
        com.lanf.entity.UserCoupon used=new com.lanf.entity.UserCoupon();used.setCoupon_id(7L);
        when(userCouponMapper.selectOne(any())).thenReturn(used);
        com.lanf.entity.Coupon coupon=new com.lanf.entity.Coupon();coupon.setCoupon_type("discount");coupon.setDiscount_value(new java.math.BigDecimal("50"));coupon.setApply_dish_ids("[301]");
        com.lanf.service.ICouponService coupons=mock(com.lanf.service.ICouponService.class);when(coupons.selectByCouponById(7L)).thenReturn(coupon);
        ReflectionTestUtils.setField(orderController,"CouponService",coupons);
        Dish excluded=new Dish();excluded.setId(302);excluded.setName("excluded");excluded.setUnit("份");excluded.setTypeId(1);excluded.setOnsale(true);excluded.setUnitprice(20f);when(dishService.getById(302)).thenReturn(excluded);
        OrderDetail oldEligible=new OrderDetail();oldEligible.setDish_id(301);oldEligible.setName("dish");oldEligible.setTotal_price(40d);
        OrderDetail oldExcluded=new OrderDetail();oldExcluded.setDish_id(302);oldExcluded.setName("excluded");oldExcluded.setTotal_price(60d);
        when(orderDetailService.list(any(QueryWrapper.class))).thenReturn(Arrays.asList(oldEligible,oldExcluded));
        OrderDTO d=addition(120d);OrderDetail newExcluded=new OrderDetail();newExcluded.setDish_id(302);newExcluded.setName("excluded");newExcluded.setUnit("份");newExcluded.setCid("1");newExcluded.setQuantity("1");newExcluded.setTotal_price(20d);
        d.setGoods_list(Arrays.asList(d.getGoods_list().get(0),newExcluded));
        R result=orderController.addDishes(d,authenticatedCustomerRequest());assertEquals(0,result.get("code"));
        assertEquals(220d,o.getSett_amount(),"100 old + 100 eligible + 20 excluded");assertEquals(11d,o.getService_fee(),"5 percent of whole220");
        assertEquals(70d,o.getDiscount_amount(),"half of whitelist40old+100new only, not excluded80 or fee");
        assertEquals(161d,o.getSett_amount()+o.getService_fee()-o.getDiscount_amount());
    }
    static class OrderDao extends com.baomidou.mybatisplus.extension.service.impl.ServiceImpl<com.lanf.mapper.OrderMapper,Order> { }
    static class DetailDao extends com.baomidou.mybatisplus.extension.service.impl.ServiceImpl<com.lanf.mapper.OrderDetailMapper,OrderDetail> { }
    private void createEntityTable(org.springframework.jdbc.core.JdbcTemplate db,Class<?> type,String name) {
        List<String> columns=new ArrayList<>();
        for(java.lang.reflect.Field f:type.getDeclaredFields()) {
            com.baomidou.mybatisplus.annotation.TableField a=f.getAnnotation(com.baomidou.mybatisplus.annotation.TableField.class);
            if(java.lang.reflect.Modifier.isStatic(f.getModifiers())||(a!=null&&!a.exist()))continue;
            Class<?> c=f.getType();String sql;
            if(f.getName().equals("id"))sql="BIGINT AUTO_INCREMENT PRIMARY KEY";
            else if(c==String.class)sql="VARCHAR(2048)";else if(c==Date.class)sql="TIMESTAMP";
            else if(c==Double.class||c==Float.class||c==java.math.BigDecimal.class)sql="DECIMAL(14,4)";
            else if(c==Integer.class||c==Long.class||c==Boolean.class)sql="BIGINT";else continue;
            String column=a!=null&&!a.value().isEmpty()?a.value():f.getName();columns.add("`"+column+"` "+sql);
        }
        db.execute("CREATE TABLE "+name+"("+String.join(",",columns)+")");
    }
    @Test void realConcurrentAddLocksVersionAndPersistsAmountDetailsStockExactlyOnce() throws Exception {
        Order seed=existing();seed.setRevision(7);
        org.springframework.jdbc.datasource.DriverManagerDataSource ds=new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:h2:mem:addlock"+java.util.UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000","sa","");
        org.springframework.jdbc.core.JdbcTemplate db=new org.springframework.jdbc.core.JdbcTemplate(ds);
        createEntityTable(db,Order.class,"t_order");createEntityTable(db,OrderDetail.class,"t_order_detail");createEntityTable(db,com.lanf.entity.DishShop.class,"t_dish_shop");
        com.baomidou.mybatisplus.core.MybatisConfiguration cfg=new com.baomidou.mybatisplus.core.MybatisConfiguration();cfg.setMapUnderscoreToCamelCase(false);com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils.getGlobalConfig(cfg).getDbConfig().setIdType(com.baomidou.mybatisplus.annotation.IdType.AUTO);cfg.addMapper(com.lanf.mapper.OrderMapper.class);cfg.addMapper(com.lanf.mapper.OrderDetailMapper.class);cfg.addMapper(com.lanf.mapper.DishShopMapper.class);
        com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean factory=new com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean();factory.setDataSource(ds);factory.setConfiguration(cfg);factory.setGlobalConfig(new com.baomidou.mybatisplus.core.config.GlobalConfig().setDbConfig(new com.baomidou.mybatisplus.core.config.GlobalConfig.DbConfig().setIdType(com.baomidou.mybatisplus.annotation.IdType.AUTO)));
        org.mybatis.spring.SqlSessionTemplate sessions=new org.mybatis.spring.SqlSessionTemplate(factory.getObject());
        com.lanf.mapper.OrderMapper orders=sessions.getMapper(com.lanf.mapper.OrderMapper.class);com.lanf.mapper.OrderDetailMapper details=sessions.getMapper(com.lanf.mapper.OrderDetailMapper.class);com.lanf.mapper.DishShopMapper stocks=sessions.getMapper(com.lanf.mapper.DishShopMapper.class);
        orders.insert(seed);
        when(diningAdmission.admitted(seed.getId(), "user")).thenReturn(true);
        com.lanf.entity.DishShop link=new com.lanf.entity.DishShop();link.setShop_id(1);link.setDish_id(301);link.setStock(100);link.setStock_enabled(1);link.setOnsale_override(1);link.setSold_out(0);stocks.insert(link);
        OrderDao dao=new OrderDao();ReflectionTestUtils.setField(dao,"baseMapper",orders);DetailDao detailDao=new DetailDao();ReflectionTestUtils.setField(detailDao,"baseMapper",details);
        org.mockito.Mockito.doAnswer(i->dao.getOne(i.getArgument(0))).when(orderService).getOne(any());
        when(orderService.updateById(any(Order.class))).thenAnswer(i->dao.updateById(i.getArgument(0)));
        when(orderService.update(org.mockito.ArgumentMatchers.isNull(),any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenAnswer(i->dao.update(null,i.getArgument(1)));
        when(orderService.getById(any())).thenAnswer(i->dao.getById(i.getArgument(0)));
        when(orderDetailService.list(any(QueryWrapper.class))).thenAnswer(i->detailDao.list(i.getArgument(0)));
        when(orderDetailService.save(any(OrderDetail.class))).thenAnswer(i->detailDao.save(i.getArgument(0)));
        OrderRevisionService revision=new OrderRevisionService();ReflectionTestUtils.setField(revision,"orderService",orderService);ReflectionTestUtils.setField(orderController,"orderRevisionService",revision);
        com.lanf.service.impl.DishShopStockServiceImpl inventory=new com.lanf.service.impl.DishShopStockServiceImpl();ReflectionTestUtils.setField(inventory,"dishService",dishService);ReflectionTestUtils.setField(inventory,"dishShopMapper",stocks);ReflectionTestUtils.setField(inventory,"dishMenuPushService",mock(com.lanf.service.DishMenuPushService.class));
        ReflectionTestUtils.setField(orderController,"dishShopMapper",stocks);ReflectionTestUtils.setField(orderController,"dishShopStockService",inventory);
        org.springframework.aop.framework.ProxyFactory proxy=new org.springframework.aop.framework.ProxyFactory(orderController);proxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds),new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));OrderController target=(OrderController)proxy.getProxy();
        java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(2);java.util.concurrent.CountDownLatch start=new java.util.concurrent.CountDownLatch(1);List<java.util.concurrent.Future<Integer>> results=new ArrayList<>();
        for(int n=0;n<2;n++)results.add(pool.submit(()->{OrderDTO request=addition(null);request.setExpectedVersion(7);start.await();try{return (Integer)target.addDishes(request,authenticatedCustomerRequest()).get("code");}catch(com.lanf.common.ApiException e){assertEquals("ORDER_VERSION_CONFLICT",e.getErrorCode());return e.getHttpStatus();}}));
        start.countDown();try {List<Integer> codes=new ArrayList<>();for(java.util.concurrent.Future<Integer> f:results)codes.add(f.get(20,java.util.concurrent.TimeUnit.SECONDS));Collections.sort(codes);assertEquals(Arrays.asList(0,409),codes);}finally{pool.shutdownNow();}
        assertEquals(200d,orders.selectById(seed.getId()).getSett_amount());assertEquals(8,orders.selectById(seed.getId()).getRevision());assertEquals(1,details.selectCount(null));assertEquals(99,stocks.selectOne(new QueryWrapper<com.lanf.entity.DishShop>().eq("shop_id",1).eq("dish_id",301)).getStock());
    }
}
