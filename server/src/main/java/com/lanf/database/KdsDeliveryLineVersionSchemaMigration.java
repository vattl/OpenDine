package com.lanf.database;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.util.StreamUtils;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** V061显式运维迁移；不注册启动组件，不允许从业务事务隐式执行DDL。 */
public final class KdsDeliveryLineVersionSchemaMigration {
    public static final String RESOURCE = "db/migration/V061__kds_delivery_line_version.sql";
    private static final String LOCK = "lanf_kds_delivery_line_version_schema";
    private static final String EXPECTED_EXPRESSION =
            "casewhenevent_type='order_line_status_changed'andprojection_version=0thennullelseprojection_versionend";
    private KdsDeliveryLineVersionSchemaMigration() { }

    public static void main(String[] args) throws Exception {
        String url = required("MIGRATION_JDBC_URL");
        if (!url.startsWith("jdbc:mysql:")) throw new IllegalArgumentException("必须显式指定MySQL JDBC地址");
        try (Connection connection = DriverManager.getConnection(url,
                required("MIGRATION_DB_USER"), required("MIGRATION_DB_PASSWORD"))) {
            apply(connection);
        }
        System.out.println("V061迁移结构、校验和及版本记录已验证");
    }

    public static void apply(Connection connection) throws Exception {
        if (connection == null || !connection.getAutoCommit()
                || !"MySQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())) {
            throw new IllegalStateException("显式MySQL自动提交连接必需，禁止混入业务事务");
        }
        JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        if (!Integer.valueOf(1).equals(jdbc.queryForObject("SELECT GET_LOCK(?,30)", Integer.class, LOCK))) {
            throw new IllegalStateException("V061迁移锁不可用");
        }
        try {
            jdbc.execute("CREATE TABLE IF NOT EXISTS t_app_schema_version ("
                    + "version VARCHAR(32) PRIMARY KEY,checksum VARCHAR(64) NOT NULL,"
                    + "applied_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP)");
            List<String> applied = jdbc.queryForList(
                    "SELECT checksum FROM t_app_schema_version WHERE version='V061'", String.class);
            String expected = checksum();
            if (!applied.isEmpty() && !expected.equals(applied.get(0))) {
                throw new IllegalStateException("V061已应用校验和不匹配，拒绝覆盖");
            }
            boolean migrated = validateShape(jdbc);
            if (!applied.isEmpty() && !migrated) {
                throw new IllegalStateException("V061版本已记录但结构漂移，拒绝自动修复");
            }
            if (!migrated) {
                ScriptUtils.executeSqlScript(connection, new ClassPathResource(RESOURCE));
                if (!validateShape(jdbc)) throw new IllegalStateException("V061迁移后结构不完整");
            }
            // 单条ALTER原子完成后若进程中断，下次只在结构完全匹配时补记版本。
            if (applied.isEmpty()) {
                jdbc.update("INSERT INTO t_app_schema_version(version,checksum) VALUES ('V061',?)", expected);
            }
        } finally {
            // 获取与释放锁始终在同一物理连接，调用者负责关闭连接。
            jdbc.queryForObject("SELECT RELEASE_LOCK(?)", Integer.class, LOCK);
        }
    }

    /** false仅表示精确匹配的旧结构；其他中间/漂移结构一律拒绝。 */
    private static boolean validateShape(JdbcTemplate jdbc) {
        List<Map<String, Object>> version = column(jdbc, "projection_version");
        if (version.size() != 1 || !"bigint".equalsIgnoreCase(text(version.get(0), "DATA_TYPE"))
                || !"NO".equals(text(version.get(0), "IS_NULLABLE"))) {
            throw new IllegalStateException("projection_version必须保持BIGINT NOT NULL");
        }
        requireIndex(jdbc, "uk_kds_delivery_event_id", "event_id");
        List<Map<String, Object>> generated = column(jdbc, "order_projection_version");
        if (generated.isEmpty()) {
            requireIndex(jdbc, "uk_kds_delivery_order_version", "order_id,projection_version");
            return false;
        }
        Map<String, Object> value = generated.get(0);
        if (generated.size() != 1 || !"bigint".equalsIgnoreCase(text(value, "DATA_TYPE"))
                || !"YES".equals(text(value, "IS_NULLABLE"))
                || !text(value, "EXTRA").toUpperCase(Locale.ROOT).contains("STORED GENERATED")
                || !EXPECTED_EXPRESSION.equals(normalizeExpression(text(value, "GENERATION_EXPRESSION")))) {
            throw new IllegalStateException("V061生成列类型、可空性或表达式漂移");
        }
        requireIndex(jdbc, "uk_kds_delivery_order_version", "order_id,order_projection_version");
        return true;
    }

    private static List<Map<String, Object>> column(JdbcTemplate jdbc, String name) {
        return jdbc.queryForList("SELECT DATA_TYPE,IS_NULLABLE,EXTRA,GENERATION_EXPRESSION "
                + "FROM information_schema.columns WHERE table_schema=DATABASE() "
                + "AND table_name='t_kds_delivery_event' AND column_name=?", name);
    }

    private static void requireIndex(JdbcTemplate jdbc, String name, String expectedColumns) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT COLUMN_NAME,NON_UNIQUE,SUB_PART "
                + "FROM information_schema.statistics WHERE table_schema=DATABASE() "
                + "AND table_name='t_kds_delivery_event' AND index_name=? ORDER BY SEQ_IN_INDEX", name);
        String[] columns = expectedColumns.split(",");
        if (rows.size() != columns.length) throw new IllegalStateException("V061索引形态不匹配: " + name);
        for (int i = 0; i < columns.length; i++) {
            Map<String, Object> row = rows.get(i);
            if (!columns[i].equals(text(row, "COLUMN_NAME"))
                    || ((Number) row.get("NON_UNIQUE")).intValue() != 0 || row.get("SUB_PART") != null) {
                throw new IllegalStateException("V061唯一索引列或前缀漂移: " + name);
            }
        }
    }

    private static String normalizeExpression(String expression) {
        // MySQL8.0元数据会转义字符串边界引号；仅规范这些显示差异，不改写条件。
        return expression.toLowerCase(Locale.ROOT).replace("\\'", "'")
                .replaceAll("(?<![a-z0-9_])_(?:utf8mb4|utf8mb3|utf8|latin1|binary)(?=')", "")
                .replaceAll("[`()\\s]", "");
    }

    private static String text(Map<String, Object> row, String name) {
        Object value = row.get(name);
        return value == null ? "" : value.toString();
    }

    public static String checksum() throws Exception {
        byte[] bytes;
        try (java.io.InputStream input = new ClassPathResource(RESOURCE).getInputStream()) {
            bytes = StreamUtils.copyToByteArray(input);
        }
        byte[] normalized = new String(bytes, StandardCharsets.UTF_8).replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
        StringBuilder hash = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(normalized)) hash.append(String.format("%02x", b & 255));
        return hash.toString();
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.trim().isEmpty()) throw new IllegalStateException("缺少显式迁移环境变量: " + name);
        return value;
    }
}
