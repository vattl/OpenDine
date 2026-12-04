package com.lanf.database;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.util.StreamUtils;

import java.io.InputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Explicit upgrade from the checksummed V1/stable schema. Never called during startup. */
public final class UnifiedSchemaUpgrade {
    private static final int V1_LAST = 106;
    private static final Pattern FILE = Pattern.compile("(V[0-9]{3})__[A-Za-z0-9_]+\\.sql");
    private static final String LOCK = "opendine_fresh_install";

    private UnifiedSchemaUpgrade() {}

    public static void main(String[] args) {
        Map<String, String> env = System.getenv();
        try {
            String url = FreshInstallBootstrap.required(env, "MIGRATION_JDBC_URL");
            String target = FreshInstallBootstrap.required(env, "MIGRATION_CONFIRM_V1_DATABASE");
            if (!url.startsWith("jdbc:mysql:")) throw new IllegalArgumentException("MySQL URL required");
            try (Connection connection = DriverManager.getConnection(url,
                    FreshInstallBootstrap.required(env, "MIGRATION_DB_USER"),
                    FreshInstallBootstrap.required(env, "MIGRATION_DB_PASSWORD"))) {
                upgrade(connection, target);
            }
            System.out.println("Unified schema upgrade complete.");
        } catch (Exception error) {
            // JDBC exceptions can include connection details and SQL. Only our checks are safe to print.
            System.err.println(error instanceof UpgradeRefused ? error.getMessage() :
                    "Upgrade failed (" + error.getClass().getSimpleName() + "). See the last migration stage.");
            System.exit(1);
        }
    }

    static void upgrade(Connection connection, String target) throws Exception {
        if (!connection.getAutoCommit() || !"MySQL".equals(connection.getMetaData().getDatabaseProductName())
                || connection.getMetaData().getDatabaseMajorVersion() < 8 || !target.equals(connection.getCatalog())) {
            throw new UpgradeRefused("Select the confirmed MySQL 8 database with autocommit enabled.");
        }
        JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        if (!Integer.valueOf(1).equals(jdbc.queryForObject("SELECT GET_LOCK(?, 0)", Integer.class, LOCK))) {
            throw new UpgradeRefused("Another schema operation is running.");
        }
        try {
            FreshInstallBootstrap.requireCatalog(connection, target);
            Map<String, byte[]> sql = new TreeMap<>();
            Map<String, String> expected = new HashMap<>();
            for (Resource file : new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/V*.sql")) {
                Matcher name = FILE.matcher(String.valueOf(file.getFilename()));
                if (!name.matches() || sql.containsKey(name.group(1))) throw new UpgradeRefused("Invalid or duplicate packaged migration.");
                byte[] bytes;
                try (InputStream stream = file.getInputStream()) { bytes = StreamUtils.copyToByteArray(stream); }
                FreshInstallBootstrap.validateDatabaseBoundary(bytes);
                sql.put(name.group(1), bytes);
                expected.put(name.group(1), FreshInstallBootstrap.checksum(bytes));
            }
            for (int version = 7; version <= V1_LAST; version++) {
                // V1/stable reserved V077 and never published a migration for that version.
                if (version != 77 && !sql.containsKey(String.format(java.util.Locale.ROOT, "V%03d", version))) {
                    throw new UpgradeRefused("Incomplete V1 migration package.");
                }
            }
            if (!sql.containsKey("V107")) throw new UpgradeRefused("Missing unified migrations.");
            if (!Integer.valueOf(1).equals(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables "
                    + "WHERE table_schema=DATABASE() AND table_name='t_app_schema_version' AND table_type='BASE TABLE'", Integer.class))) {
                throw new UpgradeRefused("Missing V1 history. Use FreshInstallBootstrap only for an empty database.");
            }
            Map<String, String> applied = new HashMap<>();
            jdbc.query("SELECT version, checksum FROM t_app_schema_version", rows -> {
                while (rows.next()) applied.put(rows.getString(1), rows.getString(2));
                return null;
            });
            for (Map.Entry<String, String> entry : applied.entrySet()) {
                if (!entry.getValue().equals(expected.get(entry.getKey()))) {
                    throw new UpgradeRefused("Unknown, changed or incomplete migration in database history. Inspect the backup before retrying.");
                }
            }
            List<String> pending = new ArrayList<>();
            for (String version : sql.keySet()) {
                if (!applied.containsKey(version)) {
                    if (Integer.parseInt(version.substring(1)) <= V1_LAST) throw new UpgradeRefused("Incomplete V1 history: " + version);
                    pending.add(version);
                } else if (!pending.isEmpty()) throw new UpgradeRefused("Non-contiguous upgrade history: " + version);
            }
            if (!applied.containsKey("V107") && jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables "
                    + "WHERE table_schema=DATABASE() AND LEFT(table_name,8)='v2_saas_'", Integer.class) != 0) {
                throw new UpgradeRefused("Untracked V2 tables already exist in the selected database.");
            }
            for (String version : pending) {
                FreshInstallBootstrap.requireCatalog(connection, target);
                System.out.println("Applying " + version);
                // MySQL DDL commits independently. A durable marker prevents replay of a partially run script.
                jdbc.update("INSERT INTO t_app_schema_version(version,checksum) VALUES (?, 'APPLYING')", version);
                FreshInstallBootstrap.executeSql(connection, sql.get(version));
                FreshInstallBootstrap.requireCatalog(connection, target);
                if (jdbc.update("UPDATE t_app_schema_version SET checksum=? WHERE version=? AND checksum='APPLYING'",
                        expected.get(version), version) != 1) throw new UpgradeRefused("Migration receipt changed: " + version);
            }
        } finally {
            jdbc.queryForObject("SELECT RELEASE_LOCK(?)", Integer.class, LOCK);
        }
    }

    private static final class UpgradeRefused extends IllegalStateException {
        UpgradeRefused(String reason) { super(reason); }
    }
}
