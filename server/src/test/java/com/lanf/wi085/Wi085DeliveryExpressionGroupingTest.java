package com.lanf.wi085;

import com.lanf.database.KdsDeliveryLineVersionSchemaMigration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 独立补充真实MySQL反例；不修改原冻结测试、夹具或桥。 */
class Wi085DeliveryExpressionGroupingTest {
    private static final String WRONG_GROUPING =
            "CASE WHEN (event_type='ORDER_LINE_STATUS_CHANGED' AND projection_version)=0 "
                    + "THEN NULL ELSE projection_version END";
    private OwnedMySql db;

    @BeforeEach void setup() throws Exception {
        db = new OwnedMySql();
        try (Connection connection = db.dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection,
                    new FileSystemResource("docs/db_migration_cashier_kds_delivery.sql"));
        }
        db.jdbc.execute("CREATE TABLE t_app_schema_version (version VARCHAR(32) PRIMARY KEY,"
                + "checksum VARCHAR(64) NOT NULL,applied_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP)");
    }

    private void install(String expression) {
        // 只在本测试独立schema构造审查者给出的语义漂移，生产迁移脚本保持原样。
        db.jdbc.execute("ALTER TABLE t_kds_delivery_event "
                + "ADD COLUMN order_projection_version BIGINT GENERATED ALWAYS AS (" + expression + ") STORED,"
                + "DROP INDEX uk_kds_delivery_order_version,"
                + "ADD UNIQUE INDEX uk_kds_delivery_order_version(order_id,order_projection_version)");
        Map<String, Object> metadata = db.jdbc.queryForMap("SELECT GENERATION_EXPRESSION,HEX(GENERATION_EXPRESSION) AS expression_hex "
                + "FROM information_schema.columns WHERE table_schema=DATABASE() "
                + "AND table_name='t_kds_delivery_event' AND column_name='order_projection_version'");
        System.out.println("WI085_GROUPING_METADATA=" + metadata);
    }

    private void insert(String eventId, long version, String type) {
        db.jdbc.update("INSERT INTO t_kds_delivery_event(event_id,shop_id,order_id,projection_version,"
                        + "event_type,origin_channel,payload_json,occurred_at_ms) VALUES (?,1,91,?,?, 'SYNTH','{}',1)",
                eventId, version, type);
    }

    private void apply() throws Exception {
        try (Connection connection = db.dataSource.getConnection()) {
            KdsDeliveryLineVersionSchemaMigration.apply(connection);
        }
    }

    private int recorded() {
        return db.jdbc.queryForObject("SELECT COUNT(*) FROM t_app_schema_version WHERE version='V061'", Integer.class);
    }

    private void demonstratePositiveUniquenessBreach() {
        assertDoesNotThrow(() -> {
            insert("grouping-positive-a", 42, "ORDER_UPDATED");
            insert("grouping-positive-b", 42, "ORDER_UPDATED");
        }, "真实MySQL反例必须证明两个同订单同正版本事件能够共存");
        assertEquals(2, db.jdbc.queryForObject("SELECT COUNT(*) FROM t_kds_delivery_event "
                + "WHERE order_id=91 AND projection_version=42 AND order_projection_version IS NULL", Integer.class));
    }

    @Test void unrecordedGroupingDriftIsRejectedWithoutStampingVersion() {
        install(WRONG_GROUPING);
        demonstratePositiveUniquenessBreach();
        assertAll("WI085_GROUPING_DRIFT_UNRECORDED",
                () -> assertThrows(IllegalStateException.class, this::apply,
                        "不能把语义不同的括号表达式误认成V061"),
                () -> assertEquals(0, recorded(), "拒绝漂移时不得补记V061版本"),
                () -> assertEquals(2, db.jdbc.queryForObject("SELECT COUNT(*) FROM t_kds_delivery_event", Integer.class),
                        "拒绝漂移不能删除已有事件"));
    }

    @Test void recordedGroupingDriftIsRejectedWithoutRewritingVersion() throws Exception {
        install(WRONG_GROUPING);
        demonstratePositiveUniquenessBreach();
        String checksum = KdsDeliveryLineVersionSchemaMigration.checksum();
        db.jdbc.update("INSERT INTO t_app_schema_version(version,checksum,applied_at) "
                + "VALUES ('V061',?,'2026-01-01 00:00:00')", checksum);
        assertAll("WI085_GROUPING_DRIFT_RECORDED",
                () -> assertThrows(IllegalStateException.class, this::apply,
                        "已有正确脚本checksum也必须拒绝数据库语义漂移"),
                () -> assertEquals(1, recorded()),
                () -> assertEquals(checksum, db.jdbc.queryForObject(
                        "SELECT checksum FROM t_app_schema_version WHERE version='V061'", String.class)),
                () -> assertEquals("2026-01-01 00:00:00", db.jdbc.queryForObject(
                        "SELECT DATE_FORMAT(applied_at,'%Y-%m-%d %H:%i:%s') FROM t_app_schema_version WHERE version='V061'", String.class)),
                () -> assertEquals(2, db.jdbc.queryForObject("SELECT COUNT(*) FROM t_kds_delivery_event", Integer.class)));
    }

    @Test void mysqlCanonicalFormAcceptsSqlWhitespaceAndPreservesCorrectUniqueness() throws Exception {
        install("CASE\n WHEN   event_type = 'ORDER_LINE_STATUS_CHANGED'\n AND projection_version = 0 "
                + "THEN NULL\n ELSE projection_version END");
        assertDoesNotThrow(this::apply);
        assertEquals(1, recorded());
        insert("correct-positive-a", 42, "ORDER_UPDATED");
        assertThrows(DuplicateKeyException.class, () -> insert("correct-positive-b", 42, "ORDER_UPDATED"));
        assertDoesNotThrow(() -> {
            insert("correct-line-a", 0, "ORDER_LINE_STATUS_CHANGED");
            insert("correct-line-b", 0, "ORDER_LINE_STATUS_CHANGED");
        });
        assertEquals(KdsDeliveryLineVersionSchemaMigration.checksum(), db.jdbc.queryForObject(
                "SELECT checksum FROM t_app_schema_version WHERE version='V061'", String.class));
    }
}
