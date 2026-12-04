package com.lanf.service;

import com.lanf.common.ApiException;
import com.lanf.entity.R;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class OrderCreationRollbackMySqlTest {
    @Test void originFailureRollsBackAndOnlyWinningRequestReleasesTableAfterCommit() throws Exception {
        String url = System.getenv("WI128_JDBC_URL");
        assertNotNull(url);
        assertTrue(url.startsWith("jdbc:mysql://127.0.0.1:" + System.getenv("WI128_DB_PORT") + "/wi128_synthetic?"));
        String user = System.getenv("WI128_DB_USER"), password = System.getenv("WI128_DB_PASSWORD");
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(url,user,password));
        assertEquals(System.getenv("WI128_DB_DATADIR"),admin.queryForObject("SELECT @@datadir",String.class).replace('\\','/').replaceAll("/+$",""));
        String db = "wi131_create_" + UUID.randomUUID().toString().replace("-","");
        admin.execute("CREATE DATABASE " + db);
        DriverManagerDataSource source = new DriverManagerDataSource(url.replace("/wi128_synthetic?", "/" + db + "?"),user,password);
        JdbcTemplate jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE t_order(id INT PRIMARY KEY,openid VARCHAR(64),origin_user_id INT,physical_openid VARCHAR(64),provenance VARCHAR(30)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE t_user_identity_anchor(physical_openid VARCHAR(64) PRIMARY KEY,anchor_user_id INT,status VARCHAR(30)) ENGINE=InnoDB");
        DataSourceTransactionManager manager = new DataSourceTransactionManager(source);
        OrderCreationTransaction create = new OrderCreationTransaction(manager);
        OrderRecordOrigin origins = new OrderRecordOrigin(jdbc);
        for (String key : new String[]{"shop1:A", null}) {
            assertThrows(ApiException.class,()->create.execute(key,()->{
                jdbc.update("INSERT INTO t_order(id,openid,provenance) VALUES(1,'owner','LEGACY_UNPROVEN')");
                origins.record(1,"owner");
                return R.ok();
            }));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM t_order",Integer.class).intValue());
        }
        jdbc.update("INSERT INTO t_user_identity_anchor VALUES('owner',4,'ACTIVE')");
        CountDownLatch created = new CountDownLatch(1), finish = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> winning = executor.submit(()->new TransactionTemplate(manager).execute(status->{
                R response = create.execute("shop1:A",()->{
                    jdbc.update("INSERT INTO t_order(id,openid,provenance) VALUES(2,'owner','LEGACY_UNPROVEN')");
                    origins.record(2,"owner");
                    return R.ok().put("id",2);
                });
                assertEquals(2,response.get("id"));
                created.countDown();
                try { assertTrue(finish.await(12,TimeUnit.SECONDS)); }
                catch (InterruptedException ex) { throw new IllegalStateException(ex); }
                return null;
            }));
            assertTrue(created.await(12,TimeUnit.SECONDS));
            for(int attempt=0;attempt<2;attempt++) {
                R busy = create.execute("shop1:A",()->{ throw new AssertionError("duplicate writer"); });
                assertNotEquals(0,busy.get("code"));
                assertFalse(busy.containsKey("id"));
            }
            finish.countDown();
            winning.get(12,TimeUnit.SECONDS);
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM t_order WHERE provenance='PROVEN' AND origin_user_id=4",Integer.class).intValue());
            assertEquals(0,create.execute("shop1:A",R::ok).get("code"));
        } finally {
            finish.countDown();
            executor.shutdownNow();
        }
    }
}
