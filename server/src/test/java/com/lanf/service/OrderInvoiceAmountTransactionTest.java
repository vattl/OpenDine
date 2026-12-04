package com.lanf.service;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.lanf.entity.Order;
import com.lanf.entity.OrderInvoice;
import com.lanf.entity.R;
import com.lanf.mapper.OrderMapper;
import com.lanf.mapper.OrderInvoiceMapper;
import com.lanf.service.impl.OrderInvoiceServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import java.lang.reflect.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real MyBatis mappers and Spring transaction advice; H2 is not MySQL MVCC certification. */
class OrderInvoiceAmountTransactionTest {
    JdbcTemplate jdbc; TransactionTemplate tx; SqlSessionTemplate sessions;
    OrderMapper orders; OrderInvoiceMapper invoices; IOrderService orderService;
    DataSourceTransactionManager manager;
    static class OrderDao extends ServiceImpl<OrderMapper,Order> { }
    @BeforeEach void setup() throws Exception {
        DriverManagerDataSource ds=new DriverManagerDataSource("jdbc:h2:mem:wi100"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000","sa","");
        jdbc=new JdbcTemplate(ds);manager=new DataSourceTransactionManager(ds);tx=new TransactionTemplate(manager);
        table(Order.class,"t_order");table(OrderInvoice.class,"t_order_invoice");
        MybatisConfiguration config=new MybatisConfiguration();config.setMapUnderscoreToCamelCase(false);
        config.addMapper(OrderMapper.class);config.addMapper(OrderInvoiceMapper.class);
        MybatisSqlSessionFactoryBean factory=new MybatisSqlSessionFactoryBean();factory.setDataSource(ds);factory.setConfiguration(config);
        sessions=new SqlSessionTemplate(factory.getObject());orders=sessions.getMapper(OrderMapper.class);invoices=sessions.getMapper(OrderInvoiceMapper.class);
        OrderDao dao=new OrderDao();ReflectionTestUtils.setField(dao,"baseMapper",orders);
        orderService=org.mockito.Mockito.mock(IOrderService.class);
        org.mockito.Mockito.when(orderService.getOne(org.mockito.ArgumentMatchers.any())).thenAnswer(i->dao.getOne(i.getArgument(0)));
        Order o=new Order();o.setId(1);o.setOrder_no("O");o.setShop_id(1);o.setSett_amount(100d);o.setTransac_status("success");o.setPay_time(new Date());orders.insert(o);
    }
    Object fieldValue(Object value,String name) {
        Field field=org.springframework.util.ReflectionUtils.findField(value.getClass(),name);
        assertNotNull(field,"invoice quota metadata must exist: "+name);
        org.springframework.util.ReflectionUtils.makeAccessible(field);
        return org.springframework.util.ReflectionUtils.getField(field,value);
    }
    void table(Class<?> type,String name) {
        List<String> cols=new ArrayList<>();
        for(Field f:type.getDeclaredFields()) {
            TableField annotation=f.getAnnotation(TableField.class);
            if(Modifier.isStatic(f.getModifiers()) || (annotation!=null&&!annotation.exist())) continue;
            Class<?> c=f.getType();String sql;
            if(f.getName().equals("id")) sql="BIGINT AUTO_INCREMENT PRIMARY KEY";
            else if(c==String.class)sql="VARCHAR(2048)";
            else if(c==Date.class)sql="TIMESTAMP";
            else if(c==Double.class||c==Float.class||c==BigDecimal.class)sql="DECIMAL(14,4)";
            else if(c==Integer.class||c==Long.class||c==Boolean.class)sql="BIGINT";
            else continue;
            cols.add("`"+f.getName()+"` "+sql);
        }
        jdbc.execute("CREATE TABLE "+name+"("+String.join(",",cols)+")");
    }
    IOrderInvoiceService service() {
        OrderInvoiceServiceImpl target=new OrderInvoiceServiceImpl();ReflectionTestUtils.setField(target,"baseMapper",invoices);ReflectionTestUtils.setField(target,"orderService",orderService);
        ProxyFactory proxy=new ProxyFactory(target);proxy.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));
        return (IOrderInvoiceService)proxy.getProxy();
    }
    Order order() { return orders.selectById(1); }
    OrderInvoice row(String state,String amount,String token) {
        OrderInvoice i=OrderInvoice.builder().order_no("O").shop_id(1).invoice_status(state).invoice_amount(new BigDecimal(amount)).fapiao_apply_id(UUID.randomUUID().toString()).token_hash(OrderInvoiceServiceImpl.sha256Hex(token)).token_expire_at(new Date(System.currentTimeMillis()+60000)).build();invoices.insert(i);return i;
    }
    R submit(String token) { return service().submitInvoiceTitleFromCustomer("O",null,token,"PERSONAL","buyer",null,"a@example.com",null); }
    @Test void stalePassedOrderCannotIgnoreRefundOrMissingAuthority() {
        Order stale=order();jdbc.update("UPDATE t_order SET refund_amount=100 WHERE id=1");assertEquals(400,service().createInvoiceQrcode(stale,null,0.06,1).get("code"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM t_order_invoice",Integer.class));
        jdbc.update("DELETE FROM t_order");assertEquals(400,service().createInvoiceQrcode(stale,null,0.06,1).get("code"));
    }
    @Test void reservationsAndSelfTransitionUseCurrentQuota() {
        row("TITLE_SUBMITTED","60.00","a");assertEquals(400,service().createInvoiceQrcode(order(),40.01,0.06,1).get("code"));
        assertEquals(200,service().createInvoiceQrcode(order(),40d,0.06,1).get("code"));
        jdbc.update("DELETE FROM t_order_invoice WHERE invoice_status='PENDING_SCAN'");
        assertEquals(200,service().issueInvoice("O","N",null,null,1).get("code"));assertEquals("SUCCESS",jdbc.queryForObject("SELECT invoice_status FROM t_order_invoice",String.class));
        assertEquals(400,service().issueInvoice("O","N2",null,null,1).get("code"));
    }
    @Test void refundBetweenApplicationAndTitleIssueCardFailsClosed() {
        row("PENDING_SCAN","80.00","a");jdbc.update("UPDATE t_order SET refund_amount=30 WHERE id=1");assertEquals(400,submit("a").get("code"));
        jdbc.update("UPDATE t_order_invoice SET invoice_status='TITLE_SUBMITTED'");assertEquals(400,service().issueInvoice("O","N",null,null,1).get("code"));
        jdbc.update("UPDATE t_order_invoice SET invoice_status='SUCCESS',fapiao_number='N'");assertEquals(400,service().insertInvoiceToWechatCard("O",1).get("code"));
        Map<?,?> data=(Map<?,?>)service().getInvoiceStatus(order()).get("data");assertEquals(true,data.get("quotaReviewRequired"));assertEquals("SUCCESS",data.get("invoiceStatus"));
    }
    @Test void writeFailureRollsBackInvoiceAndParticipatingOrderWrite() {
        row("TITLE_SUBMITTED","80.00","a");jdbc.execute("ALTER TABLE t_order_invoice ADD CONSTRAINT reject_success CHECK(invoice_status<>'SUCCESS')");
        assertThrows(RuntimeException.class,()->tx.execute(status->{jdbc.update("UPDATE t_order SET refund_amount=10 WHERE id=1");return service().issueInvoice("O","N",null,null,1);}));
        assertNull(order().getRefund_amount());assertEquals("TITLE_SUBMITTED",jdbc.queryForObject("SELECT invoice_status FROM t_order_invoice",String.class));
    }
    @Test void concurrentSubmissionsAcrossInstancesCannotOverreserve() throws Exception {
        row("PENDING_SCAN","70.00","a");row("PENDING_SCAN","70.00","b");
        // Each token selects its own application; both compete on the same current order lock.
        List<OrderInvoice> rows=invoices.selectList(null);ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);
        List<Future<R>> results=new ArrayList<>();
        for(int n=0;n<2;n++){final int index=n;results.add(pool.submit(()->{start.await();return service().submitInvoiceTitleFromCustomer("O",rows.get(index).getFapiao_apply_id(),index==0?"a":"b","PERSONAL","buyer",null,"a@example.com",null);}));}
        start.countDown();try {int ok=0;for(Future<R> f:results)if(Integer.valueOf(200).equals(f.get(20,TimeUnit.SECONDS).get("code")))ok++;assertEquals(1,ok);}finally{pool.shutdownNow();}
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM t_order_invoice WHERE invoice_status='TITLE_SUBMITTED'",Integer.class));
    }
    @Test void explicitZeroMalformedPrecisionAndUnknownStateReject() {
        assertEquals(400,service().createInvoiceQrcode(order(),0d,0.06,1).get("code"));
        assertThrows(IllegalArgumentException.class,()->service().createInvoiceQrcode(order(),Double.NaN,0.06,1));
        assertThrows(IllegalArgumentException.class,()->service().createInvoiceQrcode(order(),1.001,0.06,1));
        row("BROKEN","1.00","a");assertThrows(IllegalArgumentException.class,()->service().createInvoiceQrcode(order(),1d,0.06,1));
    }
    @Test void rejectedFailedAndReversedReleaseQuotaButReversedCannotResubmit() {
        row("REVERSED","70.00","a");row("FAILED","70.00","b");row("REJECTED","70.00","c");
        assertEquals(200,service().createInvoiceQrcode(order(),100d,0.06,1).get("code"));
        OrderInvoice reversed=invoices.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<OrderInvoice>().eq("invoice_status","REVERSED")).get(0);
        assertEquals(400,service().submitInvoiceTitleFromCustomer("O",reversed.getFapiao_apply_id(),"a","PERSONAL","buyer",null,"a@example.com",null).get("code"));
    }
    @Test void refundHoldsSameOrderLockAndFreshTitleSeesCommittedRefund() throws Exception {
        row("PENDING_SCAN","80.00","a");ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch locked=new CountDownLatch(1),release=new CountDownLatch(1);
        Future<?> refund=pool.submit(()->tx.execute(status->{jdbc.queryForList("SELECT id FROM t_order WHERE order_no='O' FOR UPDATE");locked.countDown();try{if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("release not observed");}catch(InterruptedException e){throw new RuntimeException(e);}jdbc.update("UPDATE t_order SET refund_amount=100 WHERE id=1");return null;}));
        assertTrue(locked.await(10,TimeUnit.SECONDS));Future<R> title=pool.submit(()->submit("a"));
        try {release.countDown();refund.get(20,TimeUnit.SECONDS);assertEquals(400,title.get(20,TimeUnit.SECONDS).get("code"));assertEquals("PENDING_SCAN",jdbc.queryForObject("SELECT invoice_status FROM t_order_invoice",String.class));}finally{release.countDown();pool.shutdownNow();}
    }
    @Test void successfulInvoiceSurvivesLaterRefundAndFreshServiceRecomputesReview() {
        row("TITLE_SUBMITTED","100.00","a");assertEquals(200,service().issueInvoice("O","REAL-REGISTERED",null,null,1).get("code"));
        tx.execute(status->{jdbc.queryForList("SELECT id FROM t_order WHERE order_no='O' FOR UPDATE");jdbc.update("UPDATE t_order SET refund_amount=100 WHERE id=1");return null;});
        assertEquals("SUCCESS",jdbc.queryForObject("SELECT invoice_status FROM t_order_invoice",String.class));
        assertEquals("REAL-REGISTERED",jdbc.queryForObject("SELECT fapiao_number FROM t_order_invoice",String.class));
        Map<?,?> data=(Map<?,?>)service().getInvoiceStatus(order()).get("data");assertEquals(true,data.get("quotaReviewRequired"));assertEquals(new BigDecimal("0.00"),data.get("remainingInvoiceAmount"));
        assertEquals(400,service().createInvoiceQrcode(order(),null,0.06,1).get("code"));
    }
    @Test void rejectCannotLaunderReversedOrUnknownStateIntoResubmission() {
        for(String state:Arrays.asList("REVERSED","BROKEN")) {
            jdbc.update("DELETE FROM t_order_invoice");OrderInvoice i=row(state,"70.00","a");
            assertEquals(400,service().rejectInvoice("O","change title",1).get("code"),"cannot launder "+state);
            assertEquals(state,invoices.selectById(i.getId()).getInvoice_status());
            if("REVERSED".equals(state)) assertEquals(400,submit("a").get("code"));
        }
    }
    @Test void rejectRequiresCurrentOrderAndInvoiceShopIdentity() {
        OrderInvoice i=row("TITLE_SUBMITTED","70.00","a");jdbc.update("UPDATE t_order_invoice SET shop_id=2 WHERE id=?",i.getId());
        assertEquals(403,service().rejectInvoice("O","reason",1).get("code"));assertEquals("TITLE_SUBMITTED",invoices.selectById(i.getId()).getInvoice_status());
    }
    @Test void concurrentManualRegistrationsAcrossRealProxiesSucceedOnlyOnce() throws Exception {
        row("TITLE_SUBMITTED","80.00","a");ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);
        List<Future<R>> outcomes=new ArrayList<>();
        for(int n=0;n<2;n++){final String number="N"+n;outcomes.add(pool.submit(()->{IOrderInvoiceService instance=service();start.await();return instance.issueInvoice("O",number,null,null,1);}));}
        start.countDown();try {int successful=0;for(Future<R> outcome:outcomes)if(Integer.valueOf(200).equals(outcome.get(20,TimeUnit.SECONDS).get("code")))successful++;assertEquals(1,successful);}finally{pool.shutdownNow();}
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM t_order_invoice WHERE invoice_status='SUCCESS'",Integer.class));
        assertEquals(new BigDecimal("80.0000"),jdbc.queryForObject("SELECT SUM(invoice_amount) FROM t_order_invoice WHERE invoice_status='SUCCESS'",BigDecimal.class));
        assertEquals(400,service().createInvoiceQrcode(order(),20.01,0.06,1).get("code"));
    }
    @Test void zeroNetGiftOnlyAndPaidVoidedOrdersCannotCreateApplications() {
        for(String condition:Arrays.asList("ZERO","GIFT","VOID")) {
            jdbc.update("UPDATE t_order SET sett_amount=100,pay_amount_gift=0,transac_status='success' WHERE id=1");
            if("ZERO".equals(condition))jdbc.update("UPDATE t_order SET sett_amount=0 WHERE id=1");
            if("GIFT".equals(condition))jdbc.update("UPDATE t_order SET pay_amount_gift=100 WHERE id=1");
            if("VOID".equals(condition))jdbc.update("UPDATE t_order SET transac_status='cancelled' WHERE id=1");
            assertEquals(400,service().createInvoiceQrcode(order(),null,0.06,1).get("code"),condition);assertEquals(0,invoices.selectCount(null));
        }
    }
    @Test void partialRefundSeventyQuotaRemainsUsableThroughTitleAndManualRegistration() {
        jdbc.update("UPDATE t_order SET refund_amount=30 WHERE id=1");assertEquals(400,service().createInvoiceQrcode(order(),70.01,0.06,1).get("code"));
        R qr=service().createInvoiceQrcode(order(),70d,0.06,1);assertEquals(200,qr.get("code"));
        Map<?,?> data=(Map<?,?>)qr.get("data");String url=(String)data.get("invoiceQrUrl");String token=url.substring(url.indexOf("&token=")+7);
        assertEquals(200,service().submitInvoiceTitleFromCustomer("O",(String)data.get("fapiaoApplyId"),token,"PERSONAL","buyer",null,"a@example.com",null).get("code"));
        R issued=service().issueInvoice("O","ALREADY-ISSUED",null,null,1);assertEquals(200,issued.get("code"));assertEquals("FAILED",issued.get("cardStatus"));assertEquals("SUCCESS",invoices.selectList(null).get(0).getInvoice_status());
    }
    @Test void issuingReservationConsumesBudgetAndVoidedSuccessfulInvoiceKeepsItsFactsInAdminPage() {
        row("ISSUING","60.00","a");assertEquals(400,service().createInvoiceQrcode(order(),40.01,0.06,1).get("code"));assertEquals(200,service().createInvoiceQrcode(order(),40d,0.06,1).get("code"));
        jdbc.update("DELETE FROM t_order_invoice");OrderInvoice issued=row("SUCCESS","100.00","a");jdbc.update("UPDATE t_order_invoice SET fapiao_number='PRESERVED' WHERE id=?",issued.getId());jdbc.update("UPDATE t_order SET transac_status='cancelled' WHERE id=1");
        Map<?,?> state=(Map<?,?>)service().getInvoiceStatus(order()).get("data");assertEquals("SUCCESS",state.get("invoiceStatus"));assertEquals(true,state.get("quotaReviewRequired"));
        Map<?,?> page=(Map<?,?>)service().pageInvoiceForAdmin(1,10,null,null,null,null,1).get("data");OrderInvoice listed=(OrderInvoice)((List<?>)page.get("list")).get(0);
        assertEquals(true,fieldValue(listed,"quota_review_required"));assertEquals(new BigDecimal("0.00"),fieldValue(listed,"remaining_invoice_amount"));assertEquals("PRESERVED",listed.getFapiao_number());assertEquals("SUCCESS",listed.getInvoice_status());
        assertEquals(400,service().createInvoiceQrcode(order(),null,0.06,1).get("code"));assertEquals(400,service().insertInvoiceToWechatCard("O",1).get("code"));assertEquals(1,invoices.selectCount(null));
    }
}
