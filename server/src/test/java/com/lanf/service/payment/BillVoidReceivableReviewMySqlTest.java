package com.lanf.service.payment;

import com.lanf.common.ApiException;
import com.lanf.entity.Shop;
import com.lanf.receivable.entity.*;
import com.lanf.receivable.mapper.*;
import com.lanf.receivable.service.ReceivableService;
import com.lanf.service.IShopService;
import com.lanf.service.payment.model.BillVoidPreviewResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Original V028 receivable DDL; actual bill-void and receivable authority, test-only JDBC mapper adapters. */
@EnabledIfEnvironmentVariable(named="WI123_MYSQL_URL", matches=".+")
class BillVoidReceivableReviewMySqlTest extends BillVoidFinancialMySqlTest {
    @BeforeEach void receivableSchema() throws Exception {
        for(String table:Arrays.asList("t_receivable_ledger","t_receivable_claim","t_receivable_account"))db.execute("DROP TABLE IF EXISTS "+table);
        String ddl=new String(Files.readAllBytes(Paths.get("src/main/resources/db/migration/V028__receivables_system.sql")),StandardCharsets.UTF_8);
        try(java.sql.Connection c=db.getDataSource().getConnection()){ScriptUtils.executeSqlScript(c,new ByteArrayResource(ddl.substring(0,ddl.indexOf("SET @dbname")).getBytes(StandardCharsets.UTF_8)));}
        db.execute("ALTER TABLE wi123_order ADD COLUMN payment_method VARCHAR(32),ADD COLUMN merchant_id VARCHAR(64) DEFAULT 'WI123-MERCHANT'");
        when(f.orders.getOne(any())).thenAnswer(i->db.queryForObject("SELECT * FROM wi123_order WHERE id=123 FOR UPDATE",(r,n)->{com.lanf.entity.Order o=new com.lanf.entity.Order();o.setId(123);o.setOrder_no(r.getString("order_no"));o.setShop_id(r.getInt("shop_id"));o.setTransac_status(r.getString("status"));o.setRevision(r.getInt("revision"));o.setPayment_method(r.getString("payment_method"));o.setMerchantId(r.getString("merchant_id"));o.setPay_time(new Date(1700000000000L));return o;}));
        when(f.claims.selectOne(any())).thenAnswer(i->{List<ReceivableClaim> rows=db.query("SELECT * FROM t_receivable_claim WHERE shop_id=1 AND order_no='WI123_SYNTHETIC' LIMIT 1 FOR UPDATE",(r,n)->{ReceivableClaim c=new ReceivableClaim();c.setId(r.getLong("id"));c.setClaimNo(r.getString("claim_no"));c.setMerchantId(r.getString("merchant_id"));c.setShopId(r.getInt("shop_id"));c.setAccountId(r.getLong("account_id"));c.setOrderId((Long)r.getObject("order_id"));c.setOrderNo(r.getString("order_no"));c.setOriginalAmountFen(r.getLong("original_amount_fen"));c.setOutstandingFen(r.getLong("outstanding_fen"));c.setStatus(r.getString("status"));c.setVersion(r.getInt("version"));c.setActiveKey(r.getString("active_key"));return c;});return rows.isEmpty()?null:rows.get(0);});
    }
    void seedClaim(long original,long outstanding){
        db.update("UPDATE wi123_order SET payment_method='receivable'");
        db.update("INSERT INTO t_receivable_account(id,account_no,merchant_id,shop_id,customer_name,credit_limit_fen,outstanding_fen) VALUES(11,'SYNTHETIC-ACCOUNT','WI123-MERCHANT',1,'synthetic account',10000,1000)");
        db.update("INSERT INTO t_receivable_claim(id,claim_no,request_id,active_key,merchant_id,shop_id,account_id,order_id,order_no,original_amount_fen,outstanding_fen,due_date,status,charged_at) VALUES(7,'SYNTHETIC-CLAIM','SYNTHETIC-CHARGE','WI123-MERCHANT:WI123_SYNTHETIC','WI123-MERCHANT',1,11,123,'WI123_SYNTHETIC',?,?,NOW(),'OPEN',NOW())",original,outstanding);
    }
    void blockedClaim(){
        List<Map<String,Object>> before=db.queryForList("SELECT * FROM t_receivable_claim ORDER BY id");List<Map<String,Object>> accountBefore=db.queryForList("SELECT * FROM t_receivable_account ORDER BY id");int ledgerBefore=count("wi123_ledger");
        assertAll("persisted malformed claim must never release credit or close",
            ()->{BillVoidPreviewResponse p=assertDoesNotThrow(()->f.service.preview(1,10,"WI123_SYNTHETIC"));assertFalse(p.getCanVoid());assertFalse(p.getBlockers().isEmpty());},
            ()->{ApiException e=assertThrows(ApiException.class,this::submit);assertEquals("VOID_RECEIVABLE_REQUIRES_REVIEW",e.getErrorCode());});
        assertEquals(before,db.queryForList("SELECT * FROM t_receivable_claim ORDER BY id"));assertEquals(accountBefore,db.queryForList("SELECT * FROM t_receivable_account ORDER BY id"));
        assertEquals(0,count("t_receivable_ledger"));assertEquals(0,count("wi123_void"));assertEquals(0,count("wi123_step"));assertEquals(0,count("wi123_movement"));assertEquals(ledgerBefore,count("wi123_ledger"));assertEquals("success",db.queryForObject("SELECT status FROM wi123_order",String.class));
        verify(f.receivables,never()).reverse(any(),any(),any(),any(),any(),any());verify(f.wechat,never()).domesticRefund(any(),anyInt(),anyInt(),any(),any());
    }
    @Test void persistedZeroOriginalWithOutstandingCannotComplete(){seedClaim(0,1000);blockedClaim();}
    @Test void persistedNegativeOriginalCannotComplete(){seedClaim(-1,1000);blockedClaim();}
    @Test void persistedNegativeBothAmountsCannotComplete(){seedClaim(-1,-1);blockedClaim();}
    @Test void persistedZeroBothAmountsCannotComplete(){seedClaim(0,0);blockedClaim();}
    @Test void persistedNegativeOutstandingCannotComplete(){seedClaim(1000,-1);blockedClaim();}
    @Test void persistedOutstandingAboveOriginalCannotComplete(){seedClaim(1000,1001);blockedClaim();}
    @Test void persistedForeignMerchantCannotReleaseCredit(){seedClaim(1000,1000);db.update("UPDATE t_receivable_claim SET merchant_id='FOREIGN'");blockedClaim();}
    @Test void persistedForeignOrderIdCannotReleaseCredit(){seedClaim(1000,1000);db.update("UPDATE t_receivable_claim SET order_id=124");blockedClaim();}
    @Test void persistedMissingOrderIdCannotCertifyOwnership(){seedClaim(1000,1000);db.update("UPDATE t_receivable_claim SET order_id=NULL");blockedClaim();}
    @Test void persistedInvalidAccountCannotReleaseCredit(){seedClaim(1000,1000);db.update("UPDATE t_receivable_claim SET account_id=0");blockedClaim();}
    @Test void persistedUnknownStatusCannotComplete(){seedClaim(1000,1000);db.update("UPDATE t_receivable_claim SET status='UNKNOWN'");blockedClaim();}
    @Test void mixedPaymentsStillBlockedBeforeAnyMonetaryEffect(){seedClaim(0,1000);pay("CASH",200);pay("WECHAT",800);blockedClaim();}
    @Test void actualAuthorityReversesValidClaimAndReleasesAccountOnce(){
        seedClaim(1000,1000);ReceivableService authority=new ReceivableService();ReceivableAccountMapper accounts=mock(ReceivableAccountMapper.class);ReceivableLedgerMapper ledgers=mock(ReceivableLedgerMapper.class);
        ReflectionTestUtils.setField(authority,"claimMapper",f.claims);ReflectionTestUtils.setField(authority,"accountMapper",accounts);ReflectionTestUtils.setField(authority,"ledgerMapper",ledgers);ReflectionTestUtils.setField(authority,"orderService",f.orders);
        IShopService shops=mock(IShopService.class);Shop shop=new Shop();shop.setId(1);shop.setSettle_time("05:00");when(shops.getById(1)).thenReturn(shop);ReflectionTestUtils.setField(authority,"shopService",shops);ReflectionTestUtils.setField(authority,"clock",Clock.fixed(Instant.parse("2026-11-15T20:00:00Z"),ZoneId.of("Asia/Shanghai")));
        when(accounts.selectOne(any())).thenAnswer(i->db.queryForObject("SELECT * FROM t_receivable_account WHERE id=11 FOR UPDATE",(r,n)->{ReceivableAccount a=new ReceivableAccount();a.setId(11L);a.setMerchantId(r.getString("merchant_id"));a.setShopId(1);a.setScopeType("SHOP");a.setOutstandingFen(r.getLong("outstanding_fen"));a.setVersion(r.getInt("version"));return a;}));
        when(accounts.updateById(any())).thenAnswer(i->{ReceivableAccount a=i.getArgument(0);return db.update("UPDATE t_receivable_account SET outstanding_fen=?,version=? WHERE id=?",a.getOutstandingFen(),a.getVersion(),a.getId());});
        when(f.claims.updateById(any())).thenAnswer(i->{ReceivableClaim c=i.getArgument(0);return db.update("UPDATE t_receivable_claim SET outstanding_fen=?,status=?,active_key=?,version=?,settled_at=?,updated_at=? WHERE id=?",c.getOutstandingFen(),c.getStatus(),c.getActiveKey(),c.getVersion(),c.getSettledAt(),c.getUpdatedAt(),c.getId());});
        when(ledgers.selectCount(any())).thenAnswer(i->db.queryForObject("SELECT COUNT(*) FROM t_receivable_ledger WHERE claim_id=7 AND entry_type='COLLECTION'",Integer.class));
        when(ledgers.insert(any())).thenAnswer(i->{ReceivableLedger l=i.getArgument(0);int changed=db.update("INSERT INTO t_receivable_ledger(ledger_no,request_id,merchant_id,shop_id,account_id,claim_id,order_id,order_no,entry_type,amount_fen,business_day,note,operator_id,occurred_at,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",l.getLedgerNo(),l.getRequestId(),l.getMerchantId(),l.getShopId(),l.getAccountId(),l.getClaimId(),l.getOrderId(),l.getOrderNo(),l.getEntryType(),l.getAmountFen(),l.getBusinessDay(),l.getNote(),l.getOperatorId(),l.getOccurredAt(),l.getCreatedAt());l.setId(last());return changed;});
        f.inject("receivableService",authority);assertTrue(f.service.preview(1,10,"WI123_SYNTHETIC").getCanVoid());assertEquals("COMPLETED",submit().getStatus());
        assertEquals(1000L,db.queryForObject("SELECT original_amount_fen FROM t_receivable_claim",Long.class));assertEquals(0L,db.queryForObject("SELECT outstanding_fen FROM t_receivable_claim",Long.class));assertEquals("REVERSED",db.queryForObject("SELECT status FROM t_receivable_claim",String.class));assertEquals(0L,db.queryForObject("SELECT outstanding_fen FROM t_receivable_account",Long.class));assertEquals(-1000L,db.queryForObject("SELECT amount_fen FROM t_receivable_ledger WHERE entry_type='REVERSAL'",Long.class));
        f.request.setOrderVersion(2);assertEquals("COMPLETED",submit().getStatus());assertEquals(1,count("t_receivable_ledger"));assertEquals(1,count("wi123_void"));
    }
}
