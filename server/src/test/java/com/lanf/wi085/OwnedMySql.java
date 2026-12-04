package com.lanf.wi085;

import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 只允许调度方拥有的 WI-085 合成实例；每个夹具创建新 schema 并保留证据数据。 */
public final class OwnedMySql {
    public final DriverManagerDataSource dataSource;
    public final JdbcTemplate jdbc;
    public final String schema;

    public OwnedMySql() throws Exception {
        String manifest = System.getProperty("wi085.ownedManifest");
        if (manifest == null) throw new IllegalStateException("必须通过 WI-085 桥接器指定实例证明");
        Path path = Paths.get(manifest).toRealPath();
        JsonNode owner = new ObjectMapper().readTree(Files.readAllBytes(path));
        if (!"WI-085_LOCAL_SYNTHETIC_ONLY".equals(owner.path("scope").asText())
                || !"127.0.0.1".equals(owner.path("host").asText())
                || owner.path("port").asInt() != 59240 || !owner.path("mysqlx_disabled").asBoolean()
                || !"root".equals(owner.path("test_user").asText())) {
            throw new IllegalStateException("拒绝非拥有的本地合成实例");
        }
        String base = "jdbc:mysql://127.0.0.1:59240/";
        String options = "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai&connectTimeout=3000&socketTimeout=10000";
        try (Connection connection = DriverManager.getConnection(base + options, "root", "")) {
            try (java.sql.Statement st = connection.createStatement();
                 java.sql.ResultSet rs = st.executeQuery("SELECT @@server_uuid,@@datadir,@@port,@@version")) {
                if (!rs.next() || !owner.path("server_uuid").asText().equals(rs.getString(1))
                        || !Paths.get(owner.path("datadir").asText()).toRealPath().equals(Paths.get(rs.getString(2)).toRealPath())
                        || rs.getInt(3) != 59240 || !rs.getString(4).startsWith("8.0.")) {
                    throw new IllegalStateException("MySQL UUID/目录/版本与拥有证明不符，未创建schema");
                }
            }
            schema = "wi085_test_" + UUID.randomUUID().toString().replace("-", "");
            try (java.sql.Statement st = connection.createStatement()) {
                st.execute("CREATE DATABASE `" + schema + "` CHARACTER SET utf8mb4");
            }
        }
        dataSource = new DriverManagerDataSource(base + schema + options, "root", "");
        jdbc = new JdbcTemplate(dataSource);
        System.out.println("WI085_SCHEMA=" + schema);
    }

    /** 执行生产 wrapper 实际生成的参数化 SQL，不在测试重写过滤规则。 */
    public static BoundSql bind(AbstractWrapper<?, ?, ?> wrapper, String expression) {
        Pattern pattern = Pattern.compile("#\\{(?:ew\\.)?paramNameValuePairs\\.(MPGENVAL\\d+)\\}");
        Matcher matcher = pattern.matcher(expression);
        List<Object> args = new ArrayList<>();
        StringBuffer sql = new StringBuffer();
        while (matcher.find()) {
            args.add(wrapper.getParamNameValuePairs().get(matcher.group(1)));
            matcher.appendReplacement(sql, "?");
        }
        matcher.appendTail(sql);
        if (sql.indexOf("#{") >= 0) throw new IllegalArgumentException("存在未绑定的生产 SQL 参数");
        return new BoundSql(sql.toString(), args.toArray());
    }

    /** 新依赖尚未落地时不伪造字段；旧行为断言仍能运行并失败。 */
    public static void injectWhenDeclared(Object target, String field, Object value) {
        if (ReflectionUtils.findField(target.getClass(), field) != null) ReflectionTestUtils.setField(target, field, value);
    }

    public static final class BoundSql {
        public final String sql;
        public final Object[] args;
        BoundSql(String sql, Object[] args) { this.sql = sql; this.args = args; }
    }
}
