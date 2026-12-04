package com.lanf.wi085;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.database.KdsDeliveryLineVersionSchemaMigration;
import com.lanf.kds.delivery.CashierKdsProjectionPublishRetry;
import com.lanf.kds.delivery.CashierKdsProjectionService;
import com.lanf.realtime.CashierEventWebSocketHub;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Wi085DeliveryMigrationTest {
    OwnedMySql db;
    @BeforeEach void setup() throws Exception {
        db = new OwnedMySql();
        try (Connection c = db.dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(c, new FileSystemResource("docs/db_migration_cashier_kds_delivery.sql"));
        }
        insert("retained", 3, 1, "ORDER_UPDATED");
    }
    void apply() throws Exception {
        try (Connection c = db.dataSource.getConnection()) { KdsDeliveryLineVersionSchemaMigration.apply(c); }
    }
    void insert(String id, int order, long version, String type) {
        db.jdbc.update("INSERT INTO t_kds_delivery_event(event_id,shop_id,order_id,projection_version,event_type,origin_channel,payload_json,occurred_at_ms) VALUES (?,1,?,?,?,'SYNTH','{}',1)", id, order, version, type);
    }
    @Test void repeatedAndConcurrentLineZeroRetainsAllRowsAndUniqueness() throws Exception {
        apply();
        insert("line-a", 3, 0, "ORDER_LINE_STATUS_CHANGED");
        assertDoesNotThrow(() -> insert("line-b", 3, 0, "ORDER_LINE_STATUS_CHANGED"), "WI085_LINE_ZERO_REPEAT");
        ExecutorService workers = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i=0;i<12;i++) {
                final int n=i;
                futures.add(workers.submit(() -> { start.await(); insert("parallel-"+n, 3, 0, "ORDER_LINE_STATUS_CHANGED"); return null; }));
            }
            start.countDown();
            for (Future<?> future : futures) assertDoesNotThrow(() -> future.get(15, TimeUnit.SECONDS));
        } finally { workers.shutdownNow(); assertTrue(workers.awaitTermination(5, TimeUnit.SECONDS)); }
        assertEquals(15, db.jdbc.queryForObject("SELECT COUNT(*) FROM t_kds_delivery_event", Integer.class));
        assertEquals("{}", db.jdbc.queryForObject("SELECT payload_json FROM t_kds_delivery_event WHERE event_id='retained'", String.class));
        assertThrows(DuplicateKeyException.class, () -> insert("line-a", 4, 0, "ORDER_LINE_STATUS_CHANGED"));
        assertThrows(DuplicateKeyException.class, () -> insert("positive-collision", 3, 1, "ORDER_LINE_STATUS_CHANGED"));
        insert("unknown-0", 7, 0, "FUTURE_TYPE");
        assertThrows(DuplicateKeyException.class, () -> insert("unknown-0-duplicate", 7, 0, "FUTURE_TYPE"));
        insert("other-order", 8, 1, "ORDER_UPDATED");
        assertThrows(DuplicateKeyException.class, () -> insert("cross-type-positive", 8, 1, "ORDER_CLOSED"));
    }
    @Test void generatedStoredNullableKeyAndExactIndexAreInstalled() throws Exception {
        apply();
        List<Map<String,Object>> columns = db.jdbc.queryForList("SELECT IS_NULLABLE,EXTRA,GENERATION_EXPRESSION FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='t_kds_delivery_event' AND column_name='order_projection_version'");
        assertEquals(1, columns.size(), "WI085_GENERATED_KEY_REQUIRED");
        assertEquals("YES", columns.get(0).get("IS_NULLABLE"));
        assertTrue(columns.get(0).get("EXTRA").toString().contains("STORED GENERATED"));
        assertEquals("order_id,order_projection_version", db.jdbc.queryForObject("SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='t_kds_delivery_event' AND index_name='uk_kds_delivery_order_version' AND non_unique=0", String.class));
        assertEquals("NO", db.jdbc.queryForObject("SELECT IS_NULLABLE FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='t_kds_delivery_event' AND column_name='projection_version'", String.class));
    }
    @Test void reapplyAndPostDdlResumeAreSafeAndChecksumBound() throws Exception {
        // 模拟 DDL 已成功但版本记录尚未提交时进程退出；runner 必须校验并补记。
        try (Connection c = db.dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ClassPathResource(KdsDeliveryLineVersionSchemaMigration.RESOURCE));
        }
        apply(); apply();
        assertDoesNotThrow(() -> {
            insert("resume-a", 3, 0, "ORDER_LINE_STATUS_CHANGED");
            insert("resume-b", 3, 0, "ORDER_LINE_STATUS_CHANGED");
        }, "WI085_POST_DDL_RESUME");
        byte[] raw;
        try (java.io.InputStream input = new ClassPathResource(KdsDeliveryLineVersionSchemaMigration.RESOURCE).getInputStream()) {
            raw = org.springframework.util.StreamUtils.copyToByteArray(input);
        }
        StringBuilder hash = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(new String(raw, StandardCharsets.UTF_8).replace("\r\n","\n").getBytes(StandardCharsets.UTF_8))) hash.append(String.format("%02x", b & 255));
        assertEquals(hash.toString(), KdsDeliveryLineVersionSchemaMigration.checksum());
        assertEquals(hash.toString(), db.jdbc.queryForObject("SELECT checksum FROM t_app_schema_version WHERE version='V061'", String.class));
        assertEquals(3, db.jdbc.queryForObject("SELECT COUNT(*) FROM t_kds_delivery_event", Integer.class));
    }
    @Test void checksumMismatchFailsClosedWithoutChangingRows() throws Exception {
        db.jdbc.execute("CREATE TABLE t_app_schema_version(version VARCHAR(32) PRIMARY KEY,checksum VARCHAR(64) NOT NULL,applied_at DATETIME DEFAULT CURRENT_TIMESTAMP)");
        db.jdbc.update("INSERT INTO t_app_schema_version(version,checksum) VALUES ('V061',?)", String.join("", Collections.nCopies(64,"f")));
        assertThrows(IllegalStateException.class, this::apply, "WI085_CHECKSUM_DRIFT");
        assertEquals(1, db.jdbc.queryForObject("SELECT COUNT(*) FROM t_kds_delivery_event", Integer.class));
    }
    @Test void unexpectedLegacyIndexFailsClosed() {
        db.jdbc.execute("ALTER TABLE t_kds_delivery_event DROP INDEX uk_kds_delivery_order_version, ADD UNIQUE INDEX uk_kds_delivery_order_version(shop_id,order_id,projection_version)");
        assertThrows(IllegalStateException.class, this::apply, "WI085_INDEX_DRIFT");
        assertEquals(1, db.jdbc.queryForObject("SELECT COUNT(*) FROM t_kds_delivery_event", Integer.class));
    }
    @Test void alreadyRecordedSchemaIsStillCheckedForDrift() throws Exception {
        apply();
        db.jdbc.execute("ALTER TABLE t_kds_delivery_event DROP INDEX uk_kds_delivery_order_version, ADD UNIQUE INDEX uk_kds_delivery_order_version(order_id,projection_version)");
        assertThrows(IllegalStateException.class, this::apply, "WI085_REAPPLY_DRIFT");
    }
    @Test void wrongGeneratedExpressionFailsClosed() {
        db.jdbc.execute("ALTER TABLE t_kds_delivery_event ADD COLUMN order_projection_version BIGINT GENERATED ALWAYS AS (projection_version) STORED");
        assertThrows(IllegalStateException.class, this::apply, "WI085_EXPRESSION_DRIFT");
    }
    @Test void realPublisherPersistsRepeatedLineEventsWithUnchangedFields() throws Exception {
        apply();
        db.jdbc.execute("CREATE TABLE t_order(id INT PRIMARY KEY,order_no VARCHAR(64),shop_id INT,table_number VARCHAR(20),number_of_diners INT,remark TEXT,openid VARCHAR(64),merchantId VARCHAR(64),dineInOrTakeOut VARCHAR(20),order_receiving VARCHAR(20),transac_status VARCHAR(20),order_time DATETIME)");
        db.jdbc.execute("INSERT INTO t_order(id,order_no,shop_id,order_time) VALUES (9,'SYNTH-9',1,NOW())");
        CashierKdsProjectionService publisher = new CashierKdsProjectionService(db.jdbc,new ObjectMapper(),mock(CashierEventWebSocketHub.class),new DataSourceTransactionManager(db.dataSource),mock(CashierKdsProjectionPublishRetry.class));
        List<CashierKdsProjectionService.LineStatusDelta> deltas = Collections.singletonList(new CashierKdsProjectionService.LineStatusDelta(91,2,1,1,0,1,0,0,0,1234L));
        publisher.publishLineStatus(1,9,deltas); publisher.publishLineStatus(1,9,deltas);
        List<Map<String,Object>> events = db.jdbc.queryForList("SELECT * FROM t_kds_delivery_event WHERE order_id=9 ORDER BY id");
        assertEquals(2, events.size(), "WI085_REAL_LINE_PUBLISH");
        Set<Object> identities = new HashSet<>();
        for (Map<String,Object> event : events) {
            identities.add(event.get("event_id"));
            assertEquals(0L, ((Number)event.get("projection_version")).longValue());
            assertEquals("ORDER_LINE_STATUS_CHANGED", event.get("event_type"));
            assertEquals("KDS_LINE_STATUS", event.get("origin_channel"));
            assertEquals("[91]", event.get("changed_detail_ids_json"));
            JsonNode payload = new ObjectMapper().readTree(event.get("payload_json").toString());
            assertEquals("SYNTH-9", payload.path("orderNo").asText());
            assertEquals(91,payload.path("lines").get(0).path("detailId").asInt());
            assertEquals(2,payload.path("lines").get(0).path("itemStatus").asInt());
            assertEquals(1234L,payload.path("lines").get(0).path("updatedAtMs").asLong());
        }
        assertEquals(2, identities.size());
    }
}
