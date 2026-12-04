package com.lanf.service;

import com.lanf.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StreamUtils;
import static org.junit.jupiter.api.Assertions.*;

class DiningAdmissionMySqlTest {
    @Test void scopedExpiringConcurrentMembershipEndsAtCheckout() throws Exception {
        String url=System.getenv("WI128_JDBC_URL");
        assertNotNull(url,"Requires the isolated MySQL harness");
        assertTrue(url.startsWith("jdbc:mysql://127.0.0.1:"+System.getenv("WI128_DB_PORT")+"/wi128_synthetic?"));
        String user=System.getenv("WI128_DB_USER"), password=System.getenv("WI128_DB_PASSWORD");
        JdbcTemplate admin=new JdbcTemplate(new DriverManagerDataSource(url,user,password));
        assertEquals(System.getenv("WI128_DB_DATADIR"),admin.queryForObject("SELECT @@datadir",String.class).replace('\\','/').replaceAll("/+$",""));
        String db="wi131_dining_"+UUID.randomUUID().toString().replace("-","");
        admin.execute("CREATE DATABASE "+db);
        DriverManagerDataSource source=new DriverManagerDataSource(url.replace("/wi128_synthetic?","/"+db+"?"),user,password);
        JdbcTemplate jdbc=new JdbcTemplate(source);
        TransactionTemplate tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        DiningAdmission service=new DiningAdmission(jdbc);
        jdbc.execute("CREATE TABLE t_order(id INT PRIMARY KEY, order_no VARCHAR(40), shop_id INT, table_number VARCHAR(40), transac_status VARCHAR(30), dineInOrTakeOut VARCHAR(10), physical_openid VARBINARY(256), origin_user_id INT, provenance VARCHAR(16)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE t_user_identity_anchor(physical_openid VARBINARY(256) PRIMARY KEY, anchor_user_id INT,status VARCHAR(20)) ENGINE=InnoDB");
        String sql=StreamUtils.copyToString(new ClassPathResource("db/migration/V088__current_dining_admission.sql").getInputStream(),StandardCharsets.UTF_8);
        String[] parts=sql.split("DELIMITER",3);
        for(String ddl:parts[0].split(";")) if(!ddl.trim().isEmpty()) jdbc.execute(ddl);
        String trigger=parts[1].trim();
        jdbc.execute(trigger.substring(2,trigger.length()-2));
        jdbc.update("INSERT INTO t_order VALUES(1,'order1',1,'A1','unsettled','堂食','owner',1,'PROVEN')");
        jdbc.update("INSERT INTO t_user_identity_anchor VALUES('owner',1,'ACTIVE')");
        for(int i=0;i<8;i++) jdbc.update("INSERT INTO t_user_identity_anchor VALUES(?,?,'ACTIVE')","guest"+i,2+i);
        assertFalse(service.admitted(1,"guest0"));
        assertThrows(ApiException.class,()->tx.execute(s->service.issue("order1",1,"guest0",false)));
        String first=tx.execute(s->service.issue("order1",1,"owner",false));
        String code=tx.execute(s->service.issue("order1",1,null,true));
        assertThrows(ApiException.class,()->tx.execute(s->service.join(first,1,"guest0")));
        assertThrows(ApiException.class,()->tx.execute(s->service.join(code,2,"guest0")));
        assertThrows(ApiException.class,()->tx.execute(s->service.join(code,1,"unknown")));
        tx.execute(s->service.join(code,1,"guest0"));
        tx.execute(s->service.join(code,1,"guest0"));
        assertEquals(3,jdbc.queryForObject("SELECT remaining_uses FROM t_dining_invitation",Integer.class).intValue());
        ExecutorService pool=Executors.newFixedThreadPool(7);
        try {
            List<Future<Boolean>> attempts=new ArrayList<>();
            for(int i=1;i<8;i++){
                final String guest="guest"+i;
                attempts.add(pool.submit(()->{
                    try { tx.execute(s->service.join(code,1,guest)); return true; }
                    catch(ApiException unavailable){return false;}
                }));
            }
            int count=0;
            for(Future<Boolean> attempt:attempts) if(attempt.get(15,TimeUnit.SECONDS)) count++;
            assertEquals(3,count);
        } finally { pool.shutdownNow(); }
        assertThrows(ApiException.class,()->tx.execute(s->service.issue("order1",1,"guest0",false)));
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM t_dining_participant",Integer.class).intValue());
        String expired=tx.execute(s->service.issue("order1",1,"owner",false));
        jdbc.update("UPDATE t_dining_invitation SET expires_at=NOW()-INTERVAL 1 SECOND");
        assertThrows(ApiException.class,()->tx.execute(s->service.join(expired,1,"guest0")));
        jdbc.update("UPDATE t_order SET transac_status='success' WHERE id=1");
        jdbc.update("UPDATE t_order SET transac_status='unsettled' WHERE id=1");
        assertFalse(service.admitted(1,"guest0"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM t_dining_invitation",Integer.class).intValue());
    }
}
