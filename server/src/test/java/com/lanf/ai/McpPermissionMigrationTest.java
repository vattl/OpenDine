package com.lanf.ai;
import com.lanf.config.ApiPermissionMapping;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class McpPermissionMigrationTest {
 @Test void exactMethodsPathsAndPermissionsMatchProtectedContract() throws Exception {
  String sql=new String(Files.readAllBytes(Paths.get("src/main/resources/db/migration/V075__mcp_strategy_commands.sql")),StandardCharsets.UTF_8);
  Matcher matcher=Pattern.compile("\\('(GET|POST)',\\s*'([^']+)',\\s*'([^']+)',").matcher(sql);
  Map<String,String> actual=new LinkedHashMap<>();while(matcher.find())actual.put(matcher.group(1)+" "+matcher.group(2),matcher.group(3));
  Map<String,String> expected=new LinkedHashMap<>();
  expected.put("GET /admin/mcp/v1/tools","ai:ops:view");expected.put("GET /admin/mcp/v1/config","ai:ops:view");
  expected.put("GET /admin/mcp/v1/strategy","ai:ops:view");expected.put("POST /admin/mcp/v1/strategy/preview","ai:strategy:manage");
  expected.put("POST /admin/mcp/v1/tools/","ai:ops:view");expected.put("POST /admin/mcp/v1/chat","ai:ops:view");assertEquals(expected,actual);
  Map<String,String> inventory=new LinkedHashMap<>();ApiPermissionMapping.inventory().forEach((path,code)->{if(path.startsWith("/admin/mcp/"))inventory.put(path,code);});
  Map<String,String> paths=new LinkedHashMap<>();actual.forEach((methodPath,code)->paths.put(methodPath.substring(methodPath.indexOf(' ')+1),code));assertEquals(paths,inventory);
  assertTrue(sql.contains("'ai:strategy:manage:approve'"));assertTrue(sql.contains("COLLATE ascii_bin"));assertTrue(sql.contains("PRIMARY KEY (shop_id,idempotency_key)"));
 }
}
