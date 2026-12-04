package com.lanf.database;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FreshInstallBootstrapTest {
    @Test
    void refusesIncompatibleTerminatorBeforeIndentedFollowingTable() {
        String sql = "CREATE TABLE t_courier_cancellation (\n id INT\n) ENGINE=InnoDB;\n"
                + "  CREATE TABLE keep_me (\n id INT\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;\n"
                + "CREATE TABLE t_courier_dispatch_source (\n id INT\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;\n";
        assertThrows(IllegalArgumentException.class,
                () -> FreshInstallBootstrap.historicalBaseline(sql.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void refusesSnapshotDefinitionThatWouldCrossIntoAnotherTable() {
        String sql = "CREATE TABLE t_courier_cancellation (\n id INT\n) ENGINE=InnoDB;\n"
                + "CREATE TABLE keep_me (\n id INT\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;\n"
                + "CREATE TABLE t_courier_dispatch_source (\n id INT\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;\n";
        assertThrows(IllegalArgumentException.class,
                () -> FreshInstallBootstrap.historicalBaseline(sql.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void refusesDuplicateCourierSnapshotDefinition() {
        String table = "CREATE TABLE t_courier_cancellation (\n id INT\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;\n";
        String source = "CREATE TABLE t_courier_dispatch_source (\n id INT\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;\n";
        assertThrows(IllegalArgumentException.class,
                () -> FreshInstallBootstrap.historicalBaseline((table + table + source).getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void finalSnapshotDoesNotPrecreateVersionedCourierTablesDuringReplay() throws Exception {
        java.nio.file.Path baseline = java.nio.file.Paths.get("..", "deploy", "sql", "init.sql");
        byte[] original = java.nio.file.Files.readAllBytes(baseline);
        byte[] replay;
        try {
            replay = (byte[]) FreshInstallBootstrap.class
                    .getDeclaredMethod("historicalBaseline", byte[].class).invoke(null, (Object) original);
        } catch (NoSuchMethodException beforeFix) {
            replay = original;
        }
        String sql = new String(replay, StandardCharsets.UTF_8);
        assertFalse(sql.contains("CREATE TABLE t_courier_cancellation ("), "V093 owns creation during replay");
        assertFalse(sql.contains("CREATE TABLE t_courier_dispatch_source ("), "V095 owns creation during replay");
        assertTrue(sql.contains("CREATE TABLE"), "Other baseline tables must remain");
        assertArrayEquals(original, java.nio.file.Files.readAllBytes(baseline), "Standalone snapshot stays intact");
    }

    @Test
    void preservesOrdinaryCommentsStringLiteralsAndQuotedIdentifierDecoys() throws Exception {
        byte[] snapshot = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("..", "deploy", "sql", "init.sql"));
        String sql = new String(snapshot, StandardCharsets.UTF_8);
        String decoys = "\n/* CREATE TABLE t_courier_cancellation (id INT); */\n"
                + "-- CREATE TABLE t_courier_dispatch_source (id INT);\n"
                + "# CREATE TABLE t_courier_dispatch_source (id INT);\n"
                + "SELECT 'CREATE TABLE t_courier_cancellation (id INT);';\n"
                + "SELECT \"CREATE TABLE t_courier_cancellation (id INT);\";\n"
                + "SELECT 1 AS `identifier; CREATE TABLE t_courier_cancellation`;\n";
        String projected = new String(FreshInstallBootstrap.historicalBaseline(
                (sql + decoys).getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
        assertTrue(projected.endsWith(decoys));
        assertFalse(projected.contains("CREATE TABLE t_courier_dispatch_source (\n    shop_id"));
        assertFalse(projected.contains("CREATE TABLE t_courier_dispatch_source (\r\n    shop_id"));
    }

    @Test
    void refusesNonCanonicalOrHiddenDefinitionsBeforeProjecting() throws Exception {
        byte[] snapshot = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("..", "deploy", "sql", "init.sql"));
        String sql = new String(snapshot, StandardCharsets.UTF_8);
        String malformed = sql.replace("CREATE TABLE t_courier_dispatch_source (",
                "CREATE TABLE t_courier_dispatch_source ( invalid invalid,");
        assertThrows(IllegalArgumentException.class,
                () -> FreshInstallBootstrap.historicalBaseline(malformed.getBytes(StandardCharsets.UTF_8)));
        String missing = sql.replace("CREATE TABLE t_courier_cancellation (", "CREATE TABLE replacement (");
        assertThrows(IllegalArgumentException.class,
                () -> FreshInstallBootstrap.historicalBaseline(missing.getBytes(StandardCharsets.UTF_8)));

        for (String suffix : new String[] {
                "/*!80000 CREATE TABLE t_courier_cancellation (id INT); */",
                "CREATE /*!99999 other_keyword */ TABLE t_courier_cancellation (id INT);",
                "CREATE TABLE \"t_courier_cancellation\" (id INT);",
                "DELIMITER $\nCREATE TABLE t_courier_cancellation (id INT)$\nDELIMITER ;"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> FreshInstallBootstrap.historicalBaseline((sql + "\n" + suffix).getBytes(StandardCharsets.UTF_8)),
                    suffix);
        }
    }

    @Test
    void refusesWeakOrUnusableInitialCredentialsBeforeDatabaseAccess() {
        assertDoesNotThrow(() -> FreshInstallBootstrap.validateIdentity("owner", "a-random-password-123", "First Shop"));
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.validateIdentity("owner", "short", "Shop"));
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.validateIdentity("owner", " a-random-password-123", "Shop"));
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.validateIdentity("owner", String.join("", Collections.nCopies(25, "密")), "Shop"));
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.validateIdentity("owner'", "a-random-password-123", "Shop"));
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.validateIdentity("owner", "a-random-password-123", " "));
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.required(Collections.emptyMap(), "BOOTSTRAP_ADMIN_PASSWORD"));
    }

    @Test
    void nonemptyOrUnknownDatabaseFailsClosed() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList("SHOW GRANTS FOR CURRENT_USER", String.class))
                .thenReturn(Collections.singletonList("GRANT ALL PRIVILEGES ON `selected`.* TO `installer`@`localhost`"));
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(1);
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.requireEmptyDatabase(jdbc, "selected"));
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(null);
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.requireEmptyDatabase(jdbc, "selected"));
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(0);
        assertDoesNotThrow(() -> FreshInstallBootstrap.requireEmptyDatabase(jdbc, "selected"));
        when(jdbc.queryForList("SHOW EVENTS")).thenThrow(new org.springframework.dao.PermissionDeniedDataAccessException(
                "test diagnostic", new java.sql.SQLException()));
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.requireEmptyDatabase(jdbc, "selected"));
    }

    @Test
    void requiresUnambiguousSchemaGrantsAndRespectsPartialRevokes() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(0);
        when(jdbc.queryForList("SHOW GRANTS FOR CURRENT_USER", String.class)).thenReturn(java.util.Arrays.asList(
                "GRANT CREATE, EVENT ON `test_%`.* TO `installer`@`localhost`",
                "GRANT ALL PRIVILEGES ON `test_db`.* TO `installer`@`localhost`"));
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.requireEmptyDatabase(jdbc, "test_db"));

        when(jdbc.queryForList("SHOW GRANTS FOR CURRENT_USER", String.class)).thenReturn(java.util.Arrays.asList(
                "GRANT SELECT, EXECUTE ON *.* TO `installer`@`localhost`",
                "REVOKE SELECT ON `test_db`.* FROM `installer`@`localhost`"));
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.requireEmptyDatabase(jdbc, "test_db"));

        when(jdbc.queryForList("SHOW GRANTS FOR CURRENT_USER", String.class)).thenReturn(java.util.Arrays.asList(
                "GRANT SELECT, EXECUTE ON `test\\_db`.* TO `installer`@`localhost`",
                "GRANT SELECT ON `other\\_db`.* TO `installer`@`localhost`"));
        assertDoesNotThrow(() -> FreshInstallBootstrap.requireEmptyDatabase(jdbc, "test_db"));
    }

    @Test
    void seedFailureRollsBackEarlierPermissionWritesAndRestoresAutoCommit() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:bootstrap_rollback;MODE=MySQL", "sa", "")) {
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.execute("CREATE TABLE t_api_permission(permission_code VARCHAR(100))");
            jdbc.execute("CREATE TABLE t_permission(permission_code VARCHAR(100) PRIMARY KEY,permission_name VARCHAR(100),module VARCHAR(100))");
            jdbc.update("INSERT INTO t_api_permission VALUES ('order:view')");
            // The following identity write must fail: t_admin intentionally does not exist.
            assertThrows(Exception.class, () -> FreshInstallBootstrap.seedIdentity(connection, "owner", "a-random-password-123", "Shop"));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM t_permission", Integer.class));
            assertTrue(connection.getAutoCommit());
        }
    }

    @Test
    void missingApiRoutesAreSeededWithoutReplacingStrictMappings() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:bootstrap_mappings;MODE=MySQL", "sa", "")) {
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.execute("CREATE TABLE t_api_permission(method VARCHAR(10),path_pattern VARCHAR(255) PRIMARY KEY,permission_code VARCHAR(255))");
            jdbc.update("INSERT INTO t_api_permission VALUES ('PUT','/admin/subscribe/scenes/','admin:super')");
            FreshInstallBootstrap.seedMissingApiMappings(jdbc);
            assertEquals("admin:super", jdbc.queryForObject("SELECT permission_code FROM t_api_permission WHERE path_pattern='/admin/subscribe/scenes/'", String.class));
            assertEquals("GET", jdbc.queryForObject("SELECT method FROM t_api_permission WHERE path_pattern='/user/notifications/sync'", String.class));
            assertEquals("POST", jdbc.queryForObject("SELECT method FROM t_api_permission WHERE path_pattern='/user/notifications/ack'", String.class));
            assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM t_api_permission", Integer.class));
        }
    }

    @Test
    void acceptsUtf8BomWithoutChangingMigrationFiles() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:bootstrap_bom;MODE=MySQL", "sa", "")) {
            FreshInstallBootstrap.executeSql(connection, "\uFEFF-- Existing UTF-8 migration\nCREATE TABLE bom_example(id INT);".getBytes(StandardCharsets.UTF_8));
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM bom_example", Integer.class));
        }
    }

    @Test
    void honorsMysqlDelimiterSectionsWithoutIgnoringErrors() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:bootstrap_delimiter;MODE=MySQL", "sa", "")) {
            FreshInstallBootstrap.executeSql(connection, ("CREATE TABLE sample(id INT PRIMARY KEY);\n"
                    + "DELIMITER $\n$\nINSERT INTO sample VALUES(1)$\n$\nDELIMITER ;\nINSERT INTO sample VALUES(2);").getBytes(StandardCharsets.UTF_8));
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sample", Integer.class));
            assertThrows(Exception.class, () -> FreshInstallBootstrap.executeSql(connection,
                    "INSERT INTO nonexistent VALUES(1);".getBytes(StandardCharsets.UTF_8)));
        }
    }
    @Test
    void rejectsDatabaseControlsBeforeAnyEarlierStatementWrites() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:bootstrap_boundary;MODE=MySQL", "sa", "")) {
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.execute("CREATE TABLE protected_count(id INT)");
            for (String control : new String[] {"USE other_db", "uSe `other_db`", "CREATE/**/DATABASE another",
                    "DROP SCHEMA another", "ALTER DATABASE another CHARACTER SET utf8mb4",
                    "/*!80000 USE another */", "/*! CREATE DATABASE another */"}) {
                assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.executeSql(connection,
                        ("INSERT INTO protected_count VALUES(1); " + control + ";").getBytes(StandardCharsets.UTF_8)), control);
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM protected_count", Integer.class));
            }
        }
    }

    @Test
    void ignoresDatabaseWordsInsideLiteralsQuotedIdentifiersAndInertComments() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:bootstrap_literals;MODE=MySQL", "sa", "")) {
            FreshInstallBootstrap.executeSql(connection, ("-- USE forbidden\n/* CREATE DATABASE forbidden */\n"
                    + "CREATE TABLE words(id INT, `use` VARCHAR(100));\n"
                    + "INSERT INTO words VALUES(1,'DROP DATABASE forbidden');\n"
                    + "INSERT INTO words VALUES(2,'quoted '' USE another');").getBytes(StandardCharsets.UTF_8));
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM words", Integer.class));
            assertDoesNotThrow(() -> FreshInstallBootstrap.validateDatabaseBoundary(
                    "# USE forbidden\n SELECT 'CREATE DATABASE', \"USE another\";".getBytes(StandardCharsets.UTF_8)));
        }
    }

    @Test
    void requiresNonblankAndUnchangedServerCatalog() throws Exception {
        Connection connection = mock(Connection.class);
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.requireCatalog(connection, null));
        assertThrows(IllegalArgumentException.class, () -> FreshInstallBootstrap.requireCatalog(connection, " "));
        when(connection.getCatalog()).thenReturn("another");
        assertThrows(IllegalStateException.class, () -> FreshInstallBootstrap.requireCatalog(connection, "selected"));
        verify(connection, never()).createStatement();
        try (Connection actual = DriverManager.getConnection("jdbc:h2:mem:bootstrap_catalog;MODE=MySQL", "sa", "")) {
            assertDoesNotThrow(() -> FreshInstallBootstrap.requireCatalog(actual, actual.getCatalog()));
            assertThrows(IllegalStateException.class, () -> FreshInstallBootstrap.requireCatalog(actual, "another"));
        }
    }

    @Test
    void verifiesServerDatabaseEvenWhenJdbcReportsExpectedCatalog() throws Exception {
        try (Connection actual = DriverManager.getConnection("jdbc:h2:mem:bootstrap_server_catalog;MODE=MySQL", "sa", "")) {
            Connection cached = (Connection) java.lang.reflect.Proxy.newProxyInstance(
                    Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                        if (method.getName().equals("getCatalog")) return "expected";
                        try { return method.invoke(actual, args); }
                        catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
                    });
            assertThrows(IllegalStateException.class, () -> FreshInstallBootstrap.requireCatalog(cached, "expected"));
        }
    }

    @Test
    void allCurrentBootstrapInputsRemainCompatibleWithBoundaryGuard() throws Exception {
        java.nio.file.Path root = java.nio.file.Paths.get("..").toAbsolutePath().normalize();
        for (String input : new String[] {"deploy/sql/init.sql", "server/docs/db_migration_rbac_v2.sql",
                "server/docs/db_migration_api_permission_full.sql", "server/docs/db_migration_kds_projection_intent.sql",
                "server/docs/db_migration_kds_shared_revision.sql", "server/docs/db_migration_report_job_recovery.sql",
                "server/docs/db_migration_shop_settle_flow.sql"}) {
            assertDoesNotThrow(() -> FreshInstallBootstrap.validateDatabaseBoundary(
                    java.nio.file.Files.readAllBytes(root.resolve(input))), input);
        }
        for (org.springframework.core.io.Resource input : new org.springframework.core.io.support.PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/migration/V*.sql")) {
            try (java.io.InputStream stream = input.getInputStream()) {
                byte[] sql = org.springframework.util.StreamUtils.copyToByteArray(stream);
                assertDoesNotThrow(() -> FreshInstallBootstrap.validateDatabaseBoundary(sql), input.getFilename());
            }
        }
    }

}
