package com.lanf.config;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiPermissionMappingAuthorityContractTest {

    private static final Pattern SQL_MAPPING = Pattern.compile(
            "\\('\\*',\\s*'([^']+)',\\s*'([^']+)'\\)");

    @Test
    void historicalAuthoritySnapshotAndMcpForwardMigrationRemainCompatible() throws Exception {
        String sql = migration();
        Matcher matcher = SQL_MAPPING.matcher(sql);
        Map<String, String> migrationMappings = new LinkedHashMap<>();
        while (matcher.find()) {
            migrationMappings.put(matcher.group(1), matcher.group(2));
        }

        // Historical V041 is immutable, rather than rewritten to match a later application inventory.
        byte[] bytes=sql.replace("\r\n","\n").getBytes(StandardCharsets.UTF_8);
        StringBuilder digest=new StringBuilder();
        for(byte b:java.security.MessageDigest.getInstance("SHA-256").digest(bytes)) digest.append(String.format("%02x",b&255));
        assertEquals("937e3280d7062f07dc590e409bd3accc1b413927af18d60caa2935ec88439407",digest.toString());
        assertFalse(migrationMappings.isEmpty());
        String mcp = new String(Files.readAllBytes(Paths.get("src/main/resources/db/migration/V075__mcp_strategy_commands.sql")),StandardCharsets.UTF_8);
        Map<String,String> additions=new LinkedHashMap<>();
        additions.put("/admin/mcp/v1/tools","ai:ops:view"); additions.put("/admin/mcp/v1/config","ai:ops:view");
        additions.put("/admin/mcp/v1/strategy","ai:ops:view"); additions.put("/admin/mcp/v1/strategy/preview","ai:strategy:manage");
        additions.put("/admin/mcp/v1/tools/","ai:ops:view"); additions.put("/admin/mcp/v1/chat","ai:ops:view");
        for(Map.Entry<String,String> entry:additions.entrySet()) {
            assertTrue(mcp.contains("'"+entry.getKey()+"','"+entry.getValue()+"'"));
            assertEquals(entry.getValue(),ApiPermissionMapping.inventory().get(entry.getKey()));
        }
        assertTrue(Files.exists(Paths.get("src/main/resources/db/migration/V074__member_merge_owner.sql")));
    }

    @Test
    void sensitivePermissionSeedUsesTheBaselineRemarkColumn() throws Exception {
        String sql = migration();

        assertTrue(sql.contains("(permission_code, permission_name, module, remark, sort_order)"),
                "t_permission seed columns must match the baseline schema");
        assertFalse(sql.contains("(permission_code, permission_name, module, description, sort_order)"),
                "t_permission has no description column");
    }

    private static String migration() throws Exception {
        return new String(Files.readAllBytes(Paths.get(
                "src/main/resources/db/migration/V041__authorization_mapping_authority.sql")),
                StandardCharsets.UTF_8);
    }
}
