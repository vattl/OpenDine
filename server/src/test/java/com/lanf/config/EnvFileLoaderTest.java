package com.lanf.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileWriter;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EnvFileLoaderTest {

    @Test
    void testParseFileOnly_withDoubleQuotesAndUnquotedValues(@TempDir Path tempDir) throws Exception {
        File tempEnv = tempDir.resolve(".env.test").toFile();
        try (FileWriter writer = new FileWriter(tempEnv)) {
            writer.write("# 基础配置注释\n");
            writer.write("\n");
            // 1. 不带引号的值
            writer.write("SERVER_PORT=8080\n");
            writer.write("UNQUOTED_WITH_COMMENT=8080 # 端口注释\n");
            writer.write("DB_URL=jdbc:mysql://127.0.0.1:3306/db_diancan?useSSL=false\n");
            writer.write("LLM_MODEL=deepseek-chat\n");

            // 2. 带双引号的值
            writer.write("DB_USERNAME=\"db_diancan\"\n");
            writer.write("DOUBLE_QUOTED_PORT=\"9090\"\n");
            writer.write("DOUBLE_QUOTED_WITH_COMMENT=\"https://api.deepseek.com\" # 行尾注释\n");
            writer.write("DOUBLE_QUOTED_HASH_INSIDE=\"my#secret#password\"\n");
            writer.write("DOUBLE_QUOTED_ESCAPED=\"hello \\\"world\\\"\"\n");
            writer.write("DOUBLE_QUOTED_SPACES=\"Open Dine In Store\"\n");

            // 3. 带单引号的值
            writer.write("SINGLE_QUOTED='single_value'\n");
            writer.write("SINGLE_QUOTED_WITH_HASH='hash#inside'\n");

            // 4. export 风格
            writer.write("export EXPORTED_KEY=\"exported_value\"\n");
            writer.write("export EXPORTED_UNQUOTED=exported_plain\n");

            // 5. 空值
            writer.write("EMPTY_UNQUOTED=\n");
            writer.write("EMPTY_DOUBLE_QUOTED=\"\"\n");
            writer.write("EMPTY_SINGLE_QUOTED=''\n");

            // 6. 异常行
            writer.write("INVALID_LINE_WITHOUT_EQUALS\n");
        }

        Map<String, Object> props = EnvFileLoader.parseFileOnly(tempEnv);

        // 验证不带双引号的值
        assertEquals("8080", props.get("SERVER_PORT"));
        assertEquals("8080", props.get("UNQUOTED_WITH_COMMENT"));
        assertEquals("jdbc:mysql://127.0.0.1:3306/db_diancan?useSSL=false", props.get("DB_URL"));
        assertEquals("deepseek-chat", props.get("LLM_MODEL"));

        // 验证带双引号的值
        assertEquals("db_diancan", props.get("DB_USERNAME"));
        assertEquals("9090", props.get("DOUBLE_QUOTED_PORT"));
        assertEquals("https://api.deepseek.com", props.get("DOUBLE_QUOTED_WITH_COMMENT"));
        assertEquals("my#secret#password", props.get("DOUBLE_QUOTED_HASH_INSIDE"));
        assertEquals("hello \"world\"", props.get("DOUBLE_QUOTED_ESCAPED"));
        assertEquals("Open Dine In Store", props.get("DOUBLE_QUOTED_SPACES"));

        // 验证带单引号的值
        assertEquals("single_value", props.get("SINGLE_QUOTED"));
        assertEquals("hash#inside", props.get("SINGLE_QUOTED_WITH_HASH"));

        // 验证 export 语法
        assertEquals("exported_value", props.get("EXPORTED_KEY"));
        assertEquals("exported_plain", props.get("EXPORTED_UNQUOTED"));

        // 验证空值
        assertEquals("", props.get("EMPTY_UNQUOTED"));
        assertEquals("", props.get("EMPTY_DOUBLE_QUOTED"));
        assertEquals("", props.get("EMPTY_SINGLE_QUOTED"));

        // 验证非法行不被注入
        assertNull(props.get("INVALID_LINE_WITHOUT_EQUALS"));
    }

    @Test
    void testCleanValueHelper() {
        assertEquals("clean", EnvFileLoader.cleanValue("\"clean\""));
        assertEquals("clean", EnvFileLoader.cleanValue("'clean'"));
        assertEquals("plain", EnvFileLoader.cleanValue("plain"));
        assertEquals("", EnvFileLoader.cleanValue("\"\""));
        assertEquals("", EnvFileLoader.cleanValue(""));
        assertEquals("", EnvFileLoader.cleanValue(null));
    }

    @Test
    void testGetHelperWithPropertyFallback() {
        System.setProperty("TEST_ENV_DOUBLE_QUOTED", "\"injected_value\"");
        System.setProperty("TEST_ENV_UNQUOTED", "plain_value");
        try {
            assertEquals("injected_value", EnvFileLoader.get("TEST_ENV_DOUBLE_QUOTED"));
            assertEquals("plain_value", EnvFileLoader.get("TEST_ENV_UNQUOTED"));
            assertEquals("default_val", EnvFileLoader.get("NON_EXISTING_KEY", "default_val"));
        } finally {
            System.clearProperty("TEST_ENV_DOUBLE_QUOTED");
            System.clearProperty("TEST_ENV_UNQUOTED");
        }
    }

    @Test
    void testExplicitEnvFileProperty(@TempDir Path tempDir) throws Exception {
        File customEnv = tempDir.resolve("custom.env").toFile();
        try (FileWriter writer = new FileWriter(customEnv)) {
            writer.write("CUSTOM_KEY=\"custom_value\"\n");
        }

        String oldProp = System.getProperty("env.file");
        try {
            System.setProperty("env.file", customEnv.getAbsolutePath());
            File found = EnvFileLoader.findEnvFile();
            assertNotNull(found);
            assertEquals(customEnv.getAbsolutePath(), found.getAbsolutePath());
        } finally {
            if (oldProp != null) {
                System.setProperty("env.file", oldProp);
            } else {
                System.clearProperty("env.file");
            }
        }
    }

    @Test
    void testDiscoverProjectEnvFile() {
        File found = EnvFileLoader.findEnvFile();
        assertNotNull(found, "Should find .env in working dir or parent dir");
        assertTrue(found.exists());
        assertTrue(found.length() > 0);

        Map<String, Object> props = EnvFileLoader.loadEarly();
        assertFalse(props.isEmpty(), "Loaded props should not be empty");
        assertTrue(props.containsKey("SERVER_PORT") || props.containsKey("DB_URL"));
    }
}
