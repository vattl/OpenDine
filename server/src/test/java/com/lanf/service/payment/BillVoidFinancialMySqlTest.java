package com.lanf.service.payment;

import com.lanf.common.ApiException;
import com.lanf.entity.*;
import com.lanf.service.payment.model.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Private synthetic SQL adapters exercise orchestration transaction boundaries, not provider certification. */
@EnabledIfEnvironmentVariable(named="WI123_MYSQL_URL", matches=".+")
class BillVoidFinancialMySqlTest {
    JdbcTemplate db; BillVoidFinancialTruthTest f; BillVoidService service;
    @BeforeEach void setup(){
        DriverManagerDataSource ds=new DriverManagerDataSource(System.getenv("WI123_MYSQL_URL"),System.getenv("WI123_MYSQL_USER"),System.getenv("WI123_MYSQL_PASSWORD"));
        db=new JdbcTemplate(ds);
        for(String table:Arrays.asList("wi123_daily","wi123_adjustment","wi123_movement","wi123_ledger","wi123_step","wi123_void","wi123_order"))db.execute("DROP TABLE IF EXISTS "+table);
        db.execute("CREATE TABLE wi123_order(id INT PRIMARY KEY,order_no VARCHAR(128),shop_id INT,status VARCHAR(32),revision INT) ENGINE=InnoDB");
        db.execute("CREATE TABLE wi123_void(id BIGINT AUTO_INCREMENT PRIMARY KEY,void_no VARCHAR(255),order_no VARCHAR(128),shop_id INT,status VARCHAR(32),amount BIGINT,reason VARCHAR(255),snapshot LONGTEXT) ENGINE=InnoDB");
        db.execute("CREATE TABLE wi123_step(id BIGINT AUTO_INCREMENT PRIMARY KEY,void_id BIGINT,type VARCHAR(64),channel VARCHAR(32),amount BIGINT,status VARCHAR(32),origin_key VARCHAR(64),refund_no VARCHAR(64)) ENGINE=InnoDB");
        db.execute("CREATE TABLE wi123_ledger(id BIGINT AUTO_INCREMENT PRIMARY KEY,channel VARCHAR(32),type VARCHAR(32),amount INT,status VARCHAR(32),original_id BIGINT) ENGINE=InnoDB");
        db.execute("CREATE TABLE wi123_movement(id BIGINT AUTO_INCREMENT PRIMARY KEY,ledger_id BIGINT,amount INT) ENGINE=InnoDB");
        db.execute("CREATE TABLE wi123_adjustment(id BIGINT AUTO_INCREMENT PRIMARY KEY,amount BIGINT) ENGINE=InnoDB");
        db.execute("CREATE TABLE wi123_daily(id BIGINT AUTO_INCREMENT PRIMARY KEY,amount BIGINT) ENGINE=InnoDB");
        db.update("INSERT INTO wi123_order VALUES(123,'WI123_SYNTHETIC',1,'success',1)");
        f=new BillVoidFinancialTruthTest();f.setup();
        when(f.orders.getOne(any())).thenAnswer(i->db.queryForObject("SELECT * FROM wi123_order WHERE id=123 FOR UPDATE",(r,n)->{com.lanf.entity.Order o=new com.lanf.entity.Order();o.setId(r.getInt("id"));o.setOrder_no(r.getString("order_no"));o.setShop_id(r.getInt("shop_id"));o.setTransac_status(r.getString("status"));o.setRevision(r.getInt("revision"));o.setPay_time(new Date(1700000000000L));return o;}));
        when(f.orders.updateById(any())).thenAnswer(i->{com.lanf.entity.Order o=i.getArgument(0);return db.update("UPDATE wi123_order SET status=?,revision=? WHERE id=?",o.getTransac_status(),o.getRevision(),o.getId())==1;});
        when(f.ledger.list(any())).thenAnswer(i->db.query("SELECT * FROM wi123_ledger ORDER BY id",(r,n)->PaymentLedger.builder().id(r.getLong("id")).shop_id(1).order_id(123L).order_no("WI123_SYNTHETIC").channel(r.getString("channel")).entry_type(r.getString("type")).status(r.getString("status")).source(PaymentLedger.SOURCE_NATIVE).trust_level(PaymentLedger.TRUST_HIGH).amount_fen(r.getInt("amount")).provider_transaction_id("WECHAT".equals(r.getString("channel"))?(r.getInt("amount")<0?db.queryForObject("SELECT refund_no FROM wi123_step WHERE type='WECHAT_REFUND' LIMIT 1",String.class):"UNIT-WX-ORIGINAL"):null).original_ledger_id(r.getObject("original_id")!=null?r.getLong("original_id"):(r.getInt("amount")<0?db.queryForObject("SELECT id FROM wi123_ledger WHERE type='PAYMENT' AND channel=? LIMIT 1",Long.class,r.getString("channel")):null)).build()));
        when(f.ledger.recordRefund(any(),anyString(),anyInt(),any(),anyString(),anyString(),any(),any())).thenAnswer(i->{String ch=i.getArgument(1);int amount=i.getArgument(2);db.update("INSERT INTO wi123_ledger(channel,type,amount,status,original_id) VALUES(?,'REFUND',?,'SUCCEEDED',?)",ch,-amount,i.getArgument(6));return PaymentLedger.builder().id(last()).shop_id(1).order_id(123L).order_no("WI123_SYNTHETIC").channel(ch).entry_type("REFUND").status("SUCCEEDED").amount_fen(-amount).build();});
        doAnswer(i->{OrderVoid v=i.getArgument(0);db.update("INSERT INTO wi123_void(void_no,order_no,shop_id,status,amount,reason,snapshot) VALUES(?,?,?,?,?,?,?)",v.getVoid_no(),v.getOrder_no(),v.getShop_id(),v.getStatus(),v.getRefund_amount_fen(),v.getReason(),v.getSnapshot_json());v.setId(last());return 1;}).when(f.voids).insert(any());
        when(f.voids.selectOne(any())).thenAnswer(i->{com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<?> q=i.getArgument(0);q.getSqlSegment();boolean processing=q.getParamNameValuePairs().containsValue("PROCESSING");List<OrderVoid> vs=db.query("SELECT * FROM wi123_void WHERE "+(processing?"status='PROCESSING'":"status<>'CANCELLED'")+" ORDER BY id DESC LIMIT 1 FOR UPDATE",(r,n)->OrderVoid.builder().id(r.getLong("id")).void_no(r.getString("void_no")).order_id(123).order_no(r.getString("order_no")).shop_id(r.getInt("shop_id")).status(r.getString("status")).refund_amount_fen(r.getLong("amount")).reason(r.getString("reason")).snapshot_json(r.getString("snapshot")).build());return vs.isEmpty()?null:vs.get(0);});
        when(f.voids.updateById(any())).thenAnswer(i->{OrderVoid v=i.getArgument(0);return db.update("UPDATE wi123_void SET status=? WHERE id=?",v.getStatus(),v.getId());});
        doAnswer(i->{OrderVoidStep s=i.getArgument(0);db.update("INSERT INTO wi123_step(void_id,type,channel,amount,status,origin_key,refund_no) VALUES(?,?,?,?,?,?,?)",s.getVoid_id(),s.getStep_type(),s.getTarget_channel(),s.getAmount_fen(),s.getStatus(),s.getIdempotency_key(),s.getOut_refund_no());s.setId(last());return 1;}).when(f.steps).insert(any());
        when(f.steps.updateById(any())).thenAnswer(i->{OrderVoidStep s=i.getArgument(0);return db.update("UPDATE wi123_step SET status=? WHERE id=?",s.getStatus(),s.getId());});
        when(f.steps.selectList(any())).thenAnswer(i->db.query("SELECT * FROM wi123_step WHERE status='PROCESSING' AND type='WECHAT_REFUND'",(r,n)->OrderVoidStep.builder().id(r.getLong("id")).void_id(r.getLong("void_id")).step_type(r.getString("type")).target_channel(r.getString("channel")).amount_fen(r.getLong("amount")).status(r.getString("status")).idempotency_key(r.getString("origin_key")).out_refund_no(r.getString("refund_no")).build()));
        when(f.steps.selectCount(any())).thenAnswer(i->{com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<?> q=i.getArgument(0);q.getSqlSegment();return db.queryForObject("SELECT COUNT(*) FROM wi123_step WHERE "+(q.getParamNameValuePairs().containsValue("FAILED")?"status='FAILED'":"status IN ('PENDING','PROCESSING')"),Integer.class);});
        doAnswer(i->{PaymentLedger row=i.getArgument(4);int amount=i.getArgument(5);db.update("INSERT INTO wi123_movement(ledger_id,amount) VALUES(?,?)",row.getId(),-amount);return CashMovement.builder().id(last()).build();}).when(f.drawer).recordCashRefund(any(),any(),any(),any(),any(),anyInt(),any(),anyString());
        when(f.adjustments.insert(any())).thenAnswer(i->{FinancialAdjustment a=i.getArgument(0);return db.update("INSERT INTO wi123_adjustment(amount) VALUES(?)",a.getAmount_fen());});
        when(f.daily.insert(any())).thenAnswer(i->{DailyAdjustment a=i.getArgument(0);return db.update("INSERT INTO wi123_daily(amount) VALUES(?)",a.getAmount_fen());});
        when(f.drawer.listOrderRefundProof(any(),anyList())).thenAnswer(i->db.query("SELECT m.id,m.ledger_id,m.amount FROM wi123_movement m JOIN wi123_ledger l ON l.id=m.ledger_id WHERE l.type='REFUND'",(r,n)->CashMovement.builder().id(r.getLong("id")).payment_ledger_id(r.getLong("ledger_id")).amount_fen(r.getInt("amount")).shop_id(1).order_id(123L).order_no("WI123_SYNTHETIC").drawer_session_id(99L).movement_type(CashMovement.TYPE_CASH_REFUND).build()));
        com.lanf.payment.service.PaymentRefundLedger authority=mock(com.lanf.payment.service.PaymentRefundLedger.class);
        when(authority.verifiedRemainingForUncheckout(anyInt(),anyString(),anyString())).thenAnswer(i->db.queryForObject("SELECT COALESCE(SUM(amount),0) FROM wi123_ledger WHERE channel='WECHAT'",Integer.class));
        when(authority.findByOutRefundNo(anyString())).thenAnswer(i->{String out=i.getArgument(0);List<Map<String,Object>> origins=db.queryForList("SELECT * FROM wi123_step WHERE refund_no=? AND type='WECHAT_REFUND'",out);if(origins.size()!=1)return null;Map<String,Object> v=origins.get(0);return com.lanf.payment.service.ProviderVoidHookProofs.successful("WI123_SYNTHETIC",1,(String)v.get("origin_key"),out,((Number)v.get("amount")).intValue(),db.queryForObject("SELECT id FROM wi123_ledger WHERE type='PAYMENT' AND channel='WECHAT' LIMIT 1",Long.class));});f.inject("paymentRefundLedger",authority);
        ProxyFactory proxy=new ProxyFactory(f.service);proxy.setProxyTargetClass(true);proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(ds),new AnnotationTransactionAttributeSource()));service=(BillVoidService)proxy.getProxy();
    }
    long last(){return db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);}
    int count(String table){return db.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class);}
    void pay(String channel,int amount){db.update("INSERT INTO wi123_ledger(channel,type,amount,status) VALUES(?,'PAYMENT',?,'SUCCEEDED')",channel,amount);}
    BillVoidSubmitResponse submit(){return service.submitVoid(1,10,f.request);}
    @Test void cashSuccessAndReplayPreservePaymentAndRefundOnce(){pay("CASH",1000);assertEquals("COMPLETED",submit().getStatus());assertEquals(2,count("wi123_ledger"));assertEquals(1,count("wi123_movement"));assertEquals(1000,db.queryForObject("SELECT amount FROM wi123_ledger WHERE type='PAYMENT'",Integer.class));assertEquals(0,db.queryForObject("SELECT SUM(amount) FROM wi123_ledger",Integer.class));f.request.setOrderVersion(2);assertEquals("COMPLETED",submit().getStatus());assertEquals(2,count("wi123_ledger"));assertEquals(1,count("wi123_movement"));}
    @Test void cashPersistenceFailureRollsBackAllFinancialRows(){pay("CASH",1000);doReturn(0).when(f.steps).updateById(any());assertThrows(ApiException.class,this::submit);assertEquals(1,count("wi123_ledger"));assertEquals(0,count("wi123_movement"));assertEquals(0,count("wi123_void"));assertEquals(0,count("wi123_step"));assertEquals("success",db.queryForObject("SELECT status FROM wi123_order",String.class));}
    @Test void mixedMissingProviderFailsBeforeAnyRefundOrVoidInsert(){pay("CASH",200);pay("WECHAT",800);f.inject("wechatJsapiChannel",null);assertThrows(ApiException.class,this::submit);assertEquals(2,count("wi123_ledger"));assertEquals(0,count("wi123_movement"));assertEquals(0,count("wi123_void"));verify(f.wechat,never()).domesticRefund(any(),anyInt(),anyInt(),any(),any());}
    @Test void partialAndRepeatedCallbacksOnlyCloseAgainstFullSqlLedger(){pay("WECHAT",1000);assertEquals("PROCESSING",submit().getStatus());db.update("INSERT INTO wi123_ledger(channel,type,amount,status) VALUES('WECHAT','REFUND',-200,'SUCCEEDED')");service.onPaymentRefundSettled("WI123_SYNTHETIC","WECHAT",200);assertEquals("PROCESSING",db.queryForObject("SELECT status FROM wi123_void",String.class));db.update("INSERT INTO wi123_ledger(channel,type,amount,status) VALUES('WECHAT','REFUND',-800,'SUCCEEDED')");service.onPaymentRefundSettled("WI123_SYNTHETIC","WECHAT",800);assertEquals("COMPLETED",db.queryForObject("SELECT status FROM wi123_void",String.class));assertEquals("cancelled",db.queryForObject("SELECT status FROM wi123_order",String.class));service.onPaymentRefundSettled("WI123_SYNTHETIC","WECHAT",800);assertEquals(3,count("wi123_ledger"));assertEquals(2,db.queryForObject("SELECT revision FROM wi123_order",Integer.class));}
    @Test
    void verifiedRefundCanRetryLocalCompletionAfterCloudFailure() {
        pay("WECHAT", 1000);
        com.lanf.kds.service.KdsOrderHook kitchen = mock(com.lanf.kds.service.KdsOrderHook.class);
        f.inject("kdsOrderHook", kitchen);
        assertEquals("PROCESSING", submit().getStatus());
        verifyNoInteractions(kitchen);

        db.update("INSERT INTO wi123_ledger(channel,type,amount,status) VALUES('WECHAT','REFUND',-1000,'SUCCEEDED')");
        doThrow(new IllegalStateException("synthetic cloud database fault")).doNothing()
                .when(kitchen).cancelForBillVoid(any());
        assertThrows(IllegalStateException.class,
                () -> service.onPaymentRefundSettled("WI123_SYNTHETIC", "WECHAT", 1000));
        assertEquals("PROCESSING", db.queryForObject("SELECT status FROM wi123_void", String.class));
        assertEquals("PROCESSING", db.queryForObject("SELECT status FROM wi123_step WHERE type='WECHAT_REFUND'", String.class));
        assertEquals("success", db.queryForObject("SELECT status FROM wi123_order", String.class));
        assertEquals(2, count("wi123_ledger"));

        service.onPaymentRefundSettled("WI123_SYNTHETIC", "WECHAT", 1000);
        service.onPaymentRefundSettled("WI123_SYNTHETIC", "WECHAT", 1000);
        assertEquals("COMPLETED", db.queryForObject("SELECT status FROM wi123_void", String.class));
        assertEquals("cancelled", db.queryForObject("SELECT status FROM wi123_order", String.class));
        assertEquals(2, count("wi123_ledger"));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM wi123_step WHERE type='KDS_CANCEL' AND status='SUCCESS'", Integer.class));
        verify(f.wechat, times(1)).domesticRefund(any(), anyInt(), anyInt(), any(), any());
    }

    @Test void closedDaySecondAdjustmentFailureRollsBackFirstAndCash(){pay("CASH",1000);when(f.closes.selectOne(any())).thenReturn(DailyCloseSnapshot.builder().id(90L).build());doReturn(0).when(f.daily).insert(any());assertThrows(ApiException.class,this::submit);assertEquals(0,count("wi123_adjustment"));assertEquals(0,count("wi123_daily"));assertEquals(1,count("wi123_ledger"));assertEquals(0,count("wi123_movement"));}
}
