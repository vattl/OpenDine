package com.lanf.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.AbstractMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 自动探测并统一加载 .env 文件中的环境变量到 Spring Environment 与 Java System Properties 中。
 * 遵循业界标准 Dotenv 规范，深度支持：
 * 1. 同时兼容解析带双引号（"value"）、带单引号（'value'）与不带引号（value）的值；
 * 2. 双引号内支持特殊字符（如 #, =, 换行符, 转义引号 \" 等），自动剥离双引号外部行尾注释；
 * 3. 不带引号的值自动智能剥离行尾 # 注释；
 * 4. 兼容行首 export KEY=VALUE 语法与空值（KEY= 或 KEY=""）；
 * 5. 优先级探测候选路径：
 *    - JVM 参数 -Denv.file=/path/to/.env
 *    - 当前工作目录 ./.env
 *    - 上级目录 ../.env (在 server 子目录中运行时平滑探测项目根目录)
 *    - 子目录 ./server/.env (在项目根目录启动时平滑探测子目录)
 */
@Slf4j
public class EnvFileLoader implements EnvironmentPostProcessor {

    public static final String PROPERTY_SOURCE_NAME = "dotenvProperties";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> props = loadEnvFile();
        if (!props.isEmpty()) {
            environment.getPropertySources().addFirst(new MapPropertySource(PROPERTY_SOURCE_NAME, props));
            log.info("[ENV_LOADER] Successfully loaded {} environment variables from .env into Spring Environment", props.size());
        }
    }

    /**
     * 允许在 SpringApplication.run() 执行前极早期静态调用
     */
    public static Map<String, Object> loadEarly() {
        return loadEnvFile();
    }

    public static Map<String, Object> loadEnvFile() {
        File envFile = findEnvFile();
        return parseAndApply(envFile, true);
    }

    public static Map<String, Object> parseFileOnly(File envFile) {
        return parseAndApply(envFile, false);
    }

    /**
     * 统一读取环境变量或系统属性（优先读取操作系统环境变量，次选系统属性），并自动剥离可能包含的外围双引号/单引号
     */
    public static String get(String key) {
        return get(key, null);
    }

    public static String get(String key, String defaultValue) {
        if (key == null || key.trim().isEmpty()) {
            return defaultValue;
        }
        String val = System.getenv(key);
        if (val == null || val.trim().isEmpty()) {
            val = System.getProperty(key);
        }
        if (val == null) {
            return defaultValue;
        }
        String cleaned = cleanValue(val);
        return cleaned.isEmpty() && defaultValue != null ? defaultValue : cleaned;
    }

    /**
     * 清理字符串两端可能存在的包裹双引号或单引号
     */
    public static String cleanValue(String val) {
        if (val == null) {
            return "";
        }
        String trimmed = val.trim();
        if (trimmed.length() >= 2) {
            if ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) || (trimmed.startsWith("'") && trimmed.endsWith("'"))) {
                return trimmed.substring(1, trimmed.length() - 1);
            }
        }
        return trimmed;
    }

    /**
     * 解析单行 .env 配置文本，提取 key 与标准值
     */
    public static Map.Entry<String, String> parseLine(String line) {
        if (line == null) {
            return null;
        }
        line = line.trim();
        if (line.isEmpty() || line.startsWith("#")) {
            return null;
        }
        // 兼容 bash 风格 export KEY=VALUE
        if (line.startsWith("export ")) {
            line = line.substring(7).trim();
        }
        int eqIdx = line.indexOf('=');
        if (eqIdx <= 0) {
            return null;
        }
        String key = line.substring(0, eqIdx).trim();
        if (key.isEmpty()) {
            return null;
        }
        String rawValue = line.substring(eqIdx + 1).trim();
        String parsedValue = parseValue(rawValue);
        return new AbstractMap.SimpleEntry<>(key, parsedValue);
    }

    /**
     * 智能解析 .env 的值：
     * - 支持双引号包裹：如 "8080"、"jdbc:mysql://..."、"secret#pass" -> 解析为剥离双引号的值，保留内部 # 特殊字符，支持转义 \"，剥离外部行尾注释；
     * - 支持单引号包裹：如 'value' -> 原样提取单引号内文本；
     * - 支持不带引号（无双引号）：如 8080、db_diancan -> 原样提取，支持剥离行尾 # 注释；
     * - 支持空值：如 KEY= 或 KEY="" 或 KEY='' -> 解析为空字符串 ""。
     */
    public static String parseValue(String raw) {
        if (raw == null) {
            return "";
        }
        raw = raw.trim();
        if (raw.isEmpty()) {
            return "";
        }

        // 1. 双引号包裹格式处理
        if (raw.startsWith("\"")) {
            StringBuilder sb = new StringBuilder();
            boolean escape = false;
            int endIdx = -1;
            for (int i = 1; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (escape) {
                    if (c == 'n') sb.append('\n');
                    else if (c == 'r') sb.append('\r');
                    else if (c == 't') sb.append('\t');
                    else if (c == '"') sb.append('"');
                    else if (c == '\\') sb.append('\\');
                    else sb.append('\\').append(c);
                    escape = false;
                } else if (c == '\\') {
                    escape = true;
                } else if (c == '"') {
                    endIdx = i;
                    break;
                } else {
                    sb.append(c);
                }
            }
            if (endIdx != -1) {
                // 闭合双引号成功，返回双引号内部的值（双引号外部若有 # 注释已被自然忽略）
                return sb.toString();
            } else {
                // 未闭合双引号，兜底剥离首个引号
                return raw.substring(1).trim();
            }
        }

        // 2. 单引号包裹格式处理
        if (raw.startsWith("'")) {
            int endIdx = raw.indexOf('\'', 1);
            if (endIdx != -1) {
                return raw.substring(1, endIdx);
            } else {
                return raw.substring(1).trim();
            }
        }

        // 3. 不带双引号/单引号处理：需检查行尾是否存在独立的 # 注释并予以剥离
        int commentIdx = -1;
        for (int i = 0; i < raw.length(); i++) {
            if (raw.charAt(i) == '#' && (i == 0 || Character.isWhitespace(raw.charAt(i - 1)))) {
                commentIdx = i;
                break;
            }
        }
        if (commentIdx != -1) {
            raw = raw.substring(0, commentIdx).trim();
        }
        return raw;
    }

    private static Map<String, Object> parseAndApply(File envFile, boolean applyToSystemProperties) {
        Map<String, Object> loaded = new LinkedHashMap<>();
        if (envFile == null || !envFile.exists() || !envFile.isFile()) {
            return loaded;
        }

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(envFile), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                Map.Entry<String, String> entry = parseLine(line);
                if (entry == null) {
                    continue;
                }
                String key = entry.getKey();
                String value = entry.getValue();

                loaded.put(key, value);
                if (applyToSystemProperties && System.getProperty(key) == null) {
                    System.setProperty(key, value);
                }
            }
            log.info("[ENV_LOADER] Discovered and loaded .env file from: {}", envFile.getAbsolutePath());
        } catch (Exception e) {
            log.warn("[ENV_LOADER] Failed to read .env file from {}: {}", envFile.getAbsolutePath(), e.getMessage());
        }
        return loaded;
    }

    public static File findEnvFile() {
        String explicit = System.getProperty("env.file");
        if (explicit != null && !explicit.trim().isEmpty()) {
            File f = new File(explicit.trim());
            if (f.exists() && f.isFile()) return f;
        }

        String userDir = System.getProperty("user.dir", ".");
        File[] candidates = new File[] {
                new File(userDir, ".env"),
                new File(userDir, "server/.env"),
                new File(userDir, "../.env"),
                new File(".env"),
                new File("../.env"),
                new File("server/.env")
        };

        for (File candidate : candidates) {
            try {
                if (candidate.exists() && candidate.isFile() && candidate.length() > 0) {
                    return candidate;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }
}
