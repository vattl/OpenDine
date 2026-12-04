package com.lanf.database;

import com.lanf.util.AdminPasswordUtil;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Operator-run, empty-database-only installer. Never invoked by application startup. */
public final class FreshInstallBootstrap {
    private FreshInstallBootstrap() { }

    public static void main(String[] args) {
        org.slf4j.Logger rootLogger = org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        if (rootLogger instanceof ch.qos.logback.classic.Logger) {
            ((ch.qos.logback.classic.Logger) rootLogger).setLevel(ch.qos.logback.classic.Level.INFO);
        }
        try {
            Map<String, String> env = System.getenv();
            String username = required(env, "BOOTSTRAP_ADMIN_USERNAME");
            String password = required(env, "BOOTSTRAP_ADMIN_PASSWORD");
            String shop = required(env, "BOOTSTRAP_SHOP_NAME");
            validateIdentity(username, password, shop);
            String url = required(env, "MIGRATION_JDBC_URL");
            if (!url.startsWith("jdbc:mysql:")) {
                throw new BootstrapInputException("MIGRATION_JDBC_URL must select a MySQL database");
            }
            if (!"YES".equals(required(env, "BOOTSTRAP_CONFIRM_EMPTY_DATABASE"))) {
                throw new BootstrapInputException("Set BOOTSTRAP_CONFIRM_EMPTY_DATABASE=YES only for a new empty database");
            }
            Path repository = Paths.get(required(env, "BOOTSTRAP_REPOSITORY_ROOT"));
            try (Connection connection = DriverManager.getConnection(url,
                    required(env, "MIGRATION_DB_USER"), required(env, "MIGRATION_DB_PASSWORD"))) {
                initialize(connection, repository, username, password, shop);
            }
            System.out.println("Fresh installation complete. Administrator created; first shop is closed for ordering.");
        } catch (Exception failure) {
            // JDBC exceptions can contain SQL and connection details. Do not print secrets or a raw stack trace.
            System.err.println("Bootstrap FAILED (" + failure.getClass().getSimpleName()
                    + "). Check the last stage above. Existing/partially initialized databases are never overwritten.");
            if (failure instanceof BootstrapInputException) System.err.println(failure.getMessage());
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.sql.SQLException) {
                    java.sql.SQLException sql = (java.sql.SQLException) cause;
                    String state = sql.getSQLState();
                    System.err.println("MySQL diagnostic: SQLState="
                            + (state != null && state.matches("[A-Za-z0-9]+") ? state : "unknown")
                            + ", vendorCode=" + sql.getErrorCode());
                    break;
                }
            }
            System.exit(1);
        }
    }

    static String required(Map<String, String> env, String key) {
        String value = env.get(key);
        if (value == null || value.trim().isEmpty()) {
            throw new BootstrapInputException("Missing " + key);
        }
        return value;
    }

    static void validateIdentity(String username, String password, String shop) {
        if (!username.matches("[A-Za-z0-9_.-]{3,22}")) {
            throw new BootstrapInputException("Administrator username must be 3-22 ASCII letters/digits/._-");
        }
        int passwordBytes = password.getBytes(StandardCharsets.UTF_8).length;
        if (passwordBytes < 16 || passwordBytes > 72 || !password.equals(password.trim())) {
            throw new BootstrapInputException("Administrator password must be 16-72 UTF-8 bytes without surrounding whitespace");
        }
        if (shop.trim().isEmpty() || shop.length() > 64) {
            throw new BootstrapInputException("Shop name must contain 1-64 characters");
        }
    }

    // SHOW GRANTS FOR CURRENT_USER includes active roles. Only schema-wide or global
    // privilege rows prove visibility of objects whose names and definers are unknown.
    private static final Pattern DATABASE_GRANT = Pattern.compile(
            "^(GRANT|REVOKE) ([A-Z_ ]+(?:, [A-Z_ ]+)*) ON (\\*|[\"](?:[^\"]|\"\")*[\"]|"
                    + "`(?:[^`]|``)*`|[\\p{L}\\p{N}_$]+)\\.\\* (?:TO|FROM) ");
    private static final String METADATA_REFUSAL =
            "Cannot verify complete target database metadata visibility; initialization refused before writing anything.";

    static void requireEmptyDatabase(JdbcTemplate jdbc, String catalog) {
        try {
            if (!hasCatalogVisibility(jdbc.queryForList("SHOW GRANTS FOR CURRENT_USER", String.class), catalog)) {
                throw new BootstrapInputException(METADATA_REFUSAL);
            }
            Integer routines = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM information_schema.routines "
                    + "WHERE BINARY routine_schema = BINARY DATABASE())", Integer.class);
            if (routines == null) throw new BootstrapInputException(METADATA_REFUSAL);
            if (routines != 0 || !jdbc.queryForList("SHOW FULL TABLES").isEmpty()
                    || !jdbc.queryForList("SHOW EVENTS").isEmpty()) {
                throw new BootstrapInputException(
                        "Target database is not empty; initialization refused before writing anything.");
            }
        } catch (DataAccessException failure) {
            throw new BootstrapInputException(METADATA_REFUSAL, failure);
        }
    }

    private static boolean hasCatalogVisibility(List<String> grants, String catalog) {
        Set<String> global = new HashSet<>();
        Set<String> local = new HashSet<>();
        Set<String> revoked = new HashSet<>();
        int matchingDatabaseGrants = 0;
        for (String statement : grants) {
            Matcher grant = DATABASE_GRANT.matcher(statement);
            if (!grant.find()) continue;
            boolean isGrant = "GRANT".equals(grant.group(1));
            String scope = grant.group(3);
            List<String> privileges = Arrays.asList(grant.group(2).split(", "));
            if ("*".equals(scope)) {
                if (isGrant) addVisibilityPrivileges(global, privileges);
                continue;
            }
            String databasePattern = unquoteGrantCatalog(scope);
            String literalDatabase = databasePattern.replace("\\_", "_").replace("\\%", "%");
            if (isGrant) {
                if (possiblyMatchesCatalog(databasePattern, catalog)) matchingDatabaseGrants++;
                if (catalog.equals(literalDatabase)) addVisibilityPrivileges(local, privileges);
            } else if (catalog.equalsIgnoreCase(literalDatabase)) {
                addVisibilityPrivileges(revoked, privileges);
            }
        }
        // MySQL may use only the first matching database-level wildcard grant. SHOW GRANTS
        // does not establish which one supplied access when the scopes overlap.
        if (matchingDatabaseGrants > 1) local.clear();
        global.removeAll(revoked);
        boolean globalRoutineVisibility = global.contains("SELECT") || global.contains("SHOW_ROUTINE");
        local.addAll(global);
        local.removeAll(revoked);
        return local.contains("SELECT") && (globalRoutineVisibility || local.contains("CREATE ROUTINE")
                || local.contains("ALTER ROUTINE") || local.contains("EXECUTE"));
    }

    private static void addVisibilityPrivileges(Set<String> destination, List<String> privileges) {
        destination.addAll(privileges);
        if (privileges.contains("ALL PRIVILEGES")) {
            destination.addAll(Arrays.asList("SELECT", "CREATE ROUTINE", "ALTER ROUTINE", "EXECUTE"));
        }
    }

    private static String unquoteGrantCatalog(String scope) {
        char quote = scope.charAt(0);
        if (quote == '`' || quote == '"') {
            return scope.substring(1, scope.length() - 1).replace("" + quote + quote, String.valueOf(quote));
        }
        return scope;
    }

    private static boolean possiblyMatchesCatalog(String grantPattern, String catalog) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < grantPattern.length(); i++) {
            char token = grantPattern.charAt(i);
            if (token == '\\' && i + 1 < grantPattern.length()) {
                regex.append(Pattern.quote(String.valueOf(grantPattern.charAt(++i))));
            } else if (token == '%') {
                regex.append(".*");
            } else if (token == '_') {
                regex.append('.');
            } else {
                regex.append(Pattern.quote(String.valueOf(token)));
            }
        }
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL)
                .matcher(catalog).matches();
    }

    public static void initialize(Connection connection, Path repository, String username,
                                  String password, String shop) throws Exception {
        validateIdentity(username, password, shop);
        JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        System.out.println("Stage: verify empty MySQL 8 database and acquire bootstrap lock");
        if (!connection.getMetaData().getDatabaseProductName().equals("MySQL")
                || connection.getMetaData().getDatabaseMajorVersion() < 8 || connection.getCatalog() == null
                || connection.getCatalog().trim().isEmpty()) {
            throw new BootstrapInputException("Select an empty MySQL 8 database");
        }
        String selectedCatalog = connection.getCatalog();
        requireCatalog(connection, selectedCatalog);
        Integer locked = jdbc.queryForObject("SELECT GET_LOCK('opendine_fresh_install',0)", Integer.class);
        if (!Integer.valueOf(1).equals(locked)) {
            throw new IllegalStateException("Another bootstrap holds the lock");
        }
        try {
            requireEmptyDatabase(jdbc, selectedCatalog);
            Path schema = repository.resolve("deploy/sql/init.sql");
            Path rbac = repository.resolve("server/docs/db_migration_rbac_v2.sql");
            Path api = repository.resolve("server/docs/db_migration_api_permission_full.sql");
            Path projection = repository.resolve("server/docs/db_migration_kds_projection_intent.sql");
            Path revision = repository.resolve("server/docs/db_migration_kds_shared_revision.sql");
            Path reportRecovery = repository.resolve("server/docs/db_migration_report_job_recovery.sql");
            Path shopFlow = repository.resolve("server/docs/db_migration_shop_settle_flow.sql");
            for (Path input : Arrays.asList(schema, rbac, api, projection, revision, reportRecovery, shopFlow)) {
                if (!Files.isRegularFile(input)) throw new BootstrapInputException("Missing bootstrap SQL input");
            }
            Resource[] migrations = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:db/migration/V*.sql");
            Arrays.sort(migrations, Comparator.comparing(Resource::getFilename));
            if (migrations.length == 0) throw new IllegalStateException("No versioned migrations in JAR");
            Set<String> migrationVersions = new HashSet<>();
            for (Resource resource : migrations) {
                String name = resource.getFilename();
                if (name == null || !name.matches("V[0-9]+__.+\\.sql")
                        || !migrationVersions.add(name.substring(0, name.indexOf("__")))) {
                    throw new BootstrapInputException("Invalid or duplicate migration version in packaged SQL");
                }
            }
            // Snapshot and validate every input before the first DDL write. Never reread a
            // validated path later: replacement during installation must not bypass validation.
            Map<Path, byte[]> inputs = new LinkedHashMap<>();
            for (Path input : Arrays.asList(schema, rbac, api, projection, revision, reportRecovery, shopFlow)) {
                byte[] sql = Files.readAllBytes(input);
                validateDatabaseBoundary(sql);
                inputs.put(input, sql);
            }
            Map<Resource, byte[]> migrationInputs = new LinkedHashMap<>();
            for (Resource resource : migrations) {
                try (java.io.InputStream stream = resource.getInputStream()) {
                    byte[] sql = org.springframework.util.StreamUtils.copyToByteArray(stream);
                    validateDatabaseBoundary(sql);
                    migrationInputs.put(resource, sql);
                }
            }
            requireCatalog(connection, selectedCatalog);
            byte[] baseline = historicalBaseline(inputs.get(schema));
            System.out.println("Stage: import fresh-install baseline");
            executeSql(connection, baseline);
            System.out.println("Stage: seed role catalog");
            executeSql(connection, inputs.get(rbac));
            System.out.println("Stage: seed API permission catalog");
            executeSql(connection, inputs.get(api));
            jdbc.update("INSERT INTO t_role(role_code,role_name,remark,sort_order,version) VALUES ('super_admin','System administrator','Fresh installation owner',0,1)");
            for (Resource resource : migrations) {
                String name = resource.getFilename();
                String version = name.substring(0, name.indexOf("__"));
                System.out.println("Stage: apply " + name);
                requireCatalog(connection, selectedCatalog);
                switch (version) {
                    case "V007": AuditSchemaMigration.apply(connection); break;
                    case "V008": KdsCloudAuthoritySchemaMigration.apply(connection); break;
                    case "V009": KdsDeviceTokenSchemaMigration.apply(connection); break;
                    case "V010": KdsCloudAuthorityFailClosedSchemaMigration.apply(connection); break;
                    case "V011": KdsDevicePairingSchemaMigration.apply(connection); break;
                    case "V012": KdsV2RetentionArchiveSchemaMigration.apply(connection); break;
                    default:
                        byte[] sql = migrationInputs.get(resource);
                        executeSql(connection, sql);
                        jdbc.update("INSERT INTO t_app_schema_version(version,checksum) VALUES (?,?)", version, checksum(sql));
                }
                requireCatalog(connection, selectedCatalog);
            }
            // These explicit historical prerequisites have no V-number. Do not invent version markers.
            for (Path input : Arrays.asList(projection, revision, reportRecovery, shopFlow)) {
                System.out.println("Stage: apply explicit prerequisite " + input.getFileName());
                executeSql(connection, inputs.get(input));
            }
            requireCatalog(connection, selectedCatalog);
            seedMissingApiMappings(jdbc);
            System.out.println("Stage: create administrator and first shop transactionally");
            seedIdentity(connection, username, password, shop);
            System.out.println("Stage: verify payment and KDS readiness");
            new PaymentSchemaReadiness(jdbc).verify();
            new com.lanf.kds.service.KdsV2SchemaReadiness(jdbc).run(null);
            new com.lanf.kds.delivery.CashierKdsProjectionIntentReadiness(jdbc).run(null);
            new com.lanf.kds.replication.KdsReplicationSchemaReadinessValidator(jdbc).run(null);
            jdbc.queryForList("SELECT run_token,lease_until FROM t_report_export_job WHERE 1=0");
            jdbc.queryForList("SELECT shift_required,settle_required FROM t_shop WHERE 1=0");
            if (!Integer.valueOf(1).equals(jdbc.queryForObject("SELECT COUNT(*) FROM t_report_job_admission WHERE id=1", Integer.class))) {
                throw new IllegalStateException("Report recovery admission row is missing");
            }
            requireCatalog(connection, selectedCatalog);
        } finally {
            jdbc.queryForObject("SELECT RELEASE_LOCK('opendine_fresh_install')", Integer.class);
        }
    }

    static void seedMissingApiMappings(JdbcTemplate jdbc) {
        // Current controller/inventory routes absent from historical SQL. INSERT IGNORE never
        // replaces a stricter existing mapping, and this runs only after the empty-database guard.
        for (String[] mapping : new String[][] {
                {"PUT", "/admin/subscribe/scenes/", "settings:manage|order:operate"},
                {"*", "/admin/subscribe/", "settings:manage|order:operate"},
                {"GET", "/user/notifications/sync", "user:notification|cashier:operate"},
                {"POST", "/user/notifications/ack", "user:notification|cashier:operate"}}) {
            jdbc.update("INSERT IGNORE INTO t_api_permission(method,path_pattern,permission_code) VALUES (?,?,?)",
                    mapping[0], mapping[1], mapping[2]);
        }
    }

    static void seedIdentity(Connection connection, String username, String password, String shop) throws Exception {
        boolean previousAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        try {
            // Mappings can refer to permission atoms absent from the legacy catalog. Materialize them
            // only for this new installation, without rewriting the database-authoritative mappings.
            for (String expression : jdbc.queryForList("SELECT DISTINCT permission_code FROM t_api_permission", String.class)) {
                for (String code : expression.split("\\|")) {
                    code = code.trim();
                    if (!code.isEmpty()) jdbc.update("INSERT IGNORE INTO t_permission(permission_code,permission_name,module) VALUES (?,?,'System')", code, code);
                }
            }
            jdbc.update("INSERT INTO t_admin(userName,password,real_name,account_status) VALUES (?,?,?,'ACTIVE')",
                    username, AdminPasswordUtil.encode(password), username);
            Integer adminId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Integer.class);
            jdbc.update("INSERT INTO t_admin_role(admin_id,role_id) SELECT ?,id FROM t_role WHERE role_code='super_admin'", adminId);
            jdbc.update("INSERT IGNORE INTO t_role_permission(role_id,permission_id) SELECT r.id,p.id FROM t_role r CROSS JOIN t_permission p WHERE r.role_code='super_admin'");
            jdbc.update("INSERT INTO t_shop(name,code,status,ordering_open) VALUES (?,'FIRST',1,0)", shop);
            Integer shopId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Integer.class);
            jdbc.update("INSERT INTO t_admin_shop(admin_id,shop_id) VALUES (?,?)", adminId, shopId);
            jdbc.update("INSERT INTO t_kds_shop_authority(shop_id,authority_mode,protocol_version) VALUES (?,'cloud',2)", shopId);
            // Historical migrations include demonstration update policies and template identifiers.
            jdbc.update("UPDATE t_admin_app_version SET enabled=0 WHERE download_url IS NULL OR download_url=''");
            jdbc.update("UPDATE t_subscribe_scene_template SET is_active=0");
            connection.commit();
        } catch (Exception failure) {
            connection.rollback();
            throw failure;
        } finally {
            connection.setAutoCommit(previousAutoCommit);
        }
    }

    private static final String COURIER_CANCELLATION = "t_courier_cancellation";
    private static final String COURIER_DISPATCH_SOURCE = "t_courier_dispatch_source";
    // SHA-256 of the original CREATE statement from its first token through its semicolon, using LF.
    private static final String CANCELLATION_DEFINITION =
            "1e72a23cbf578892f50edc9a52d6f4ef25686b0a71d8d1045d71a4cd44add50d";
    private static final String DISPATCH_SOURCE_DEFINITION =
            "99834b2e0213e1ad39dfe17c6b8cee6f3172c551b6d7100fa2d99a4e8928459a";

    /**
     * The standalone snapshot carries the final courier tables. The immutable V093-V095
     * migrations own their creation during replay, so remove only the original two CREATEs.
     */
    static byte[] historicalBaseline(byte[] bytes) throws Exception {
        validateDatabaseBoundary(bytes);
        String sql = new String(bytes, StandardCharsets.UTF_8);
        if (Arrays.stream(sql.split("\n")).anyMatch(FreshInstallBootstrap::isDelimiterDirective)) {
            throw new BootstrapInputException("Bootstrap baseline must use the standard SQL statement delimiter");
        }

        // Spring drops block comments before executing the snapshot. Also inspect MySQL's
        // executable-comment form so it cannot introduce a second target CREATE definition.
        courierDefinitions(sql, true);
        Map<String, SqlRange> definitions = courierDefinitions(sql, false);
        requireOriginalDefinition(sql, definitions, COURIER_CANCELLATION, CANCELLATION_DEFINITION);
        requireOriginalDefinition(sql, definitions, COURIER_DISPATCH_SOURCE, DISPATCH_SOURCE_DEFINITION);

        StringBuilder baseline = new StringBuilder(sql);
        List<SqlRange> ranges = new ArrayList<>(definitions.values());
        ranges.sort(Comparator.comparingInt((SqlRange range) -> range.start).reversed());
        for (SqlRange range : ranges) {
            int end = range.end;
            if (sql.startsWith("\r\n", end)) end += 2;
            else if (sql.startsWith("\n", end)) end++;
            baseline.delete(range.start, end);
        }
        return baseline.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, SqlRange> courierDefinitions(String sql, boolean inspectExecutableComments) {
        List<SqlToken> tokens = new ArrayList<>();
        scanBaselineTokens(sql, 0, sql.length(), inspectExecutableComments, tokens);
        Map<String, SqlRange> definitions = new LinkedHashMap<>();
        int first = 0;
        for (int position = 0; position <= tokens.size(); position++) {
            if (position < tokens.size() && !tokens.get(position).symbol(";")) continue;
            List<SqlToken> statement = tokens.subList(first, position);
            first = position + 1;
            String table = courierTable(statement);
            if (table == null) continue;
            if (definitions.containsKey(table)) {
                throw new BootstrapInputException("Duplicate courier snapshot definition: " + table);
            }
            if (position == tokens.size()) {
                throw new BootstrapInputException("Unterminated courier snapshot definition: " + table);
            }
            definitions.put(table, new SqlRange(statement.get(0).start, tokens.get(position).end));
        }
        return definitions;
    }

    private static void requireOriginalDefinition(String sql, Map<String, SqlRange> definitions,
                                                  String table, String originalHash) throws Exception {
        SqlRange range = definitions.get(table);
        if (range == null) {
            throw new BootstrapInputException("Expected courier snapshot definition is missing: " + table);
        }
        byte[] definition = sql.substring(range.start, range.end).getBytes(StandardCharsets.UTF_8);
        if (!originalHash.equals(checksum(definition))) {
            throw new BootstrapInputException("Incompatible courier snapshot definition: " + table);
        }
    }

    private static final class SqlRange {
        final int start;
        final int end;

        SqlRange(int start, int end) {
            this.start = start;
            this.end = end;
        }
    }

    private static String courierTable(List<SqlToken> statement) {
        if (!keyword(statement, 0, "CREATE")) return null;
        int index = keyword(statement, 1, "TEMPORARY") ? 2 : 1;
        if (!keyword(statement, index, "TABLE")) return null;
        index++;
        if (keyword(statement, index, "IF")) {
            if (!keyword(statement, index + 1, "NOT") || !keyword(statement, index + 2, "EXISTS")) {
                throw new BootstrapInputException("Invalid CREATE TABLE clause in bootstrap baseline");
            }
            index += 3;
        }
        if (index + 1 < statement.size() && statement.get(index + 1).symbol(".")) index += 2;
        if (index >= statement.size()) return null;
        SqlToken name = statement.get(index);
        if (name.kind != TokenKind.WORD && name.kind != TokenKind.IDENTIFIER) return null;
        String table = name.value.toLowerCase(Locale.ROOT);
        return COURIER_CANCELLATION.equals(table) || COURIER_DISPATCH_SOURCE.equals(table) ? table : null;
    }

    private static boolean keyword(List<SqlToken> statement, int index, String keyword) {
        return index < statement.size() && statement.get(index).kind == TokenKind.WORD
                && keyword.equalsIgnoreCase(statement.get(index).value);
    }

    private enum TokenKind { WORD, IDENTIFIER, LITERAL, SYMBOL }

    private static final class SqlToken {
        final TokenKind kind;
        final String value;
        final int start;
        final int end;

        SqlToken(TokenKind kind, String value, int start, int end) {
            this.kind = kind;
            this.value = value;
            this.start = start;
            this.end = end;
        }

        boolean symbol(String value) {
            return kind == TokenKind.SYMBOL && this.value.equals(value);
        }
    }

    private static void scanBaselineTokens(String sql, int first, int end, boolean inspectExecutableComments,
                                           List<SqlToken> result) {
        for (int i = first; i < end;) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c) || (i == 0 && c == '\uFEFF')) {
                i++;
            } else if (c == '#' || (c == '-' && i + 2 < end && sql.charAt(i + 1) == '-'
                    && Character.isWhitespace(sql.charAt(i + 2)))) {
                while (i < end && sql.charAt(i) != '\r' && sql.charAt(i) != '\n') i++;
            } else if (c == '/' && i + 1 < end && sql.charAt(i + 1) == '*') {
                int close = sql.indexOf("*/", i + 2);
                if (close < 0 || close >= end) throw new BootstrapInputException("Unterminated bootstrap SQL comment");
                int body = i + 2;
                if (inspectExecutableComments && body < close && sql.charAt(body) == '!') {
                    body++;
                    while (body < close && Character.isDigit(sql.charAt(body))) body++;
                    scanBaselineTokens(sql, body, close, true, result);
                }
                i = close + 2;
            } else if (c == '\'' || c == '"' || c == '`') {
                int start = i++;
                StringBuilder value = new StringBuilder();
                boolean closed = false;
                while (i < end) {
                    char current = sql.charAt(i++);
                    if (current == c) {
                        if (i == end || sql.charAt(i) != c) {
                            closed = true;
                            break;
                        }
                        i++;
                    } else if (current == '\\' && c != '`' && i < end) {
                        current = sql.charAt(i++);
                    }
                    value.append(current);
                }
                if (!closed) throw new BootstrapInputException("Unterminated quote in bootstrap baseline");
                TokenKind kind = c == '\'' ? TokenKind.LITERAL : TokenKind.IDENTIFIER;
                result.add(new SqlToken(kind, value.toString(), start, i));
            } else if (isSqlWord(c)) {
                int start = i++;
                while (i < end && isSqlWord(sql.charAt(i))) i++;
                result.add(new SqlToken(TokenKind.WORD, sql.substring(start, i), start, i));
            } else {
                result.add(new SqlToken(TokenKind.SYMBOL, String.valueOf(c), i, i + 1));
                i++;
            }
        }
    }

    private static boolean isSqlWord(char value) {
        return Character.isLetterOrDigit(value) || value == '_' || value == '$' || value >= '\u0080';
    }

    /** Honor mysql-client DELIMITER directives in immutable migration V026. */
    static void executeSql(Connection connection, byte[] bytes) {
        validateDatabaseBoundary(bytes);
        String catalog;
        try {
            catalog = connection.getCatalog();
        } catch (java.sql.SQLException failure) {
            throw new IllegalStateException("Cannot verify installation database", failure);
        }
        requireCatalog(connection, catalog);
        String delimiter = ";";
        StringBuilder section = new StringBuilder();
        String script = new String(bytes, StandardCharsets.UTF_8).replace("\r\n", "\n");
        // UTF-8 BOM is an encoding marker, not a MySQL token. Keep original bytes for checksums.
        if (script.startsWith("\uFEFF")) script = script.substring(1);
        for (String line : script.split("\n", -1)) {
            if (isDelimiterDirective(line)) {
                executeSection(connection, section.toString(), delimiter, catalog);
                section.setLength(0);
                delimiter = line.trim().substring("DELIMITER ".length()).trim();
            } else {
                section.append(line).append('\n');
            }
        }
        executeSection(connection, section.toString(), delimiter, catalog);
    }

    private static boolean isDelimiterDirective(String line) {
        return line.trim().toUpperCase(Locale.ROOT).startsWith("DELIMITER ");
    }

    private static void executeSection(Connection connection, String sql, String delimiter, String catalog) {
        requireCatalog(connection, catalog);
        if (!sql.trim().isEmpty()) {
            ScriptUtils.executeSqlScript(connection,
                    new EncodedResource(new ByteArrayResource(sql.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8),
                    false, false, "--", delimiter, "/*", "*/");
        }
        requireCatalog(connection, catalog);
    }

    static void requireCatalog(Connection connection, String expected) {
        if (expected == null || expected.trim().isEmpty()) {
            throw new BootstrapInputException("Select an explicit installation database");
        }
        try {
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            if (!expected.equals(connection.getCatalog())
                    || !expected.equals(jdbc.queryForObject("SELECT DATABASE()", String.class))) {
                throw new IllegalStateException("Installation database changed; refusing further writes");
            }
        } catch (java.sql.SQLException failure) {
            throw new IllegalStateException("Cannot verify installation database", failure);
        }
    }

    private static final Pattern DATABASE_CONTROL = Pattern.compile(
            "(?i)\\b(?:USE|(?:CREATE|ALTER|DROP)\\s+(?:DATABASE|SCHEMA))\\b");

    static void validateDatabaseBoundary(byte[] bytes) {
        if (DATABASE_CONTROL.matcher(sqlTokens(new String(bytes, StandardCharsets.UTF_8))).find()) {
            throw new BootstrapInputException("Bootstrap SQL must not create, alter, drop or switch databases");
        }
    }

    /** Extract control tokens; literals/identifiers and inert comments cannot issue commands.
     * MySQL executable comments are inspected, even though ScriptUtils strips block comments.
     * Trusted repository migrations remain required; this is not an untrusted-SQL sandbox.
     */
    private static String sqlTokens(String sql) {
        StringBuilder tokens = new StringBuilder();
        for (int i = 0; i < sql.length();) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                char quote = c;
                tokens.append(' ');
                i++;
                while (i < sql.length()) {
                    char q = sql.charAt(i++);
                    if (q == '\\' && quote != '`' && i < sql.length()) { i++; continue; }
                    if (q == quote) {
                        if (i < sql.length() && sql.charAt(i) == quote) { i++; continue; }
                        break;
                    }
                }
            } else if (c == '#' || (c == '-' && i + 2 < sql.length()
                    && sql.charAt(i + 1) == '-' && Character.isWhitespace(sql.charAt(i + 2)))) {
                while (i < sql.length() && sql.charAt(i) != '\n') i++;
                tokens.append(' ');
            } else if (c == '/' && i + 1 < sql.length() && sql.charAt(i + 1) == '*') {
                int end = sql.indexOf("*/", i + 2);
                if (end < 0) throw new BootstrapInputException("Unterminated bootstrap SQL comment");
                int body = i + 2;
                if (body < end && sql.charAt(body) == '!') {
                    body++;
                    while (body < end && Character.isDigit(sql.charAt(body))) body++;
                    tokens.append(' ').append(sqlTokens(sql.substring(body, end))).append(' ');
                } else {
                    tokens.append(' ');
                }
                i = end + 2;
            } else {
                tokens.append(c);
                i++;
            }
        }
        return tokens.toString();
    }

    static String checksum(byte[] bytes) throws Exception {
        byte[] normalized = new String(bytes, StandardCharsets.UTF_8).replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
        StringBuilder result = new StringBuilder();
        for (byte value : MessageDigest.getInstance("SHA-256").digest(normalized)) result.append(String.format("%02x", value & 255));
        return result.toString();
    }

    private static final class BootstrapInputException extends IllegalArgumentException {
        private BootstrapInputException(String message) { super(message); }
        private BootstrapInputException(String message, Throwable cause) { super(message, cause); }
    }
}
