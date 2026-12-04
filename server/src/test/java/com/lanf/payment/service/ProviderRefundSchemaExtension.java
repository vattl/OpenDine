package com.lanf.payment.service;
import org.junit.jupiter.api.extension.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.core.io.ClassPathResource;
import java.lang.reflect.*;
import java.util.*;
import java.nio.file.Paths;
/** Schema-only fixture adaptation: applies real V084, never infers/injects any authenticated outcome. */
public class ProviderRefundSchemaExtension implements BeforeTestExecutionCallback {
 @Override public void beforeTestExecution(ExtensionContext context) throws Exception {
  Class<?> type=context.getRequiredTestClass();String name=type.getName();
  if(!name.startsWith("com.lanf.payment.service.Provider")||!name.endsWith("MySqlTest"))return;
  Field field=null;for(Class<?> c=type;c!=null;c=c.getSuperclass()){try{Field f=c.getDeclaredField("db");if(Modifier.isStatic(f.getModifiers())&&JdbcTemplate.class.isAssignableFrom(f.getType())){field=f;break;}}catch(NoSuchFieldException ignored){}}
  if(field==null)throw new IllegalStateException("owned Provider SQL fixture JdbcTemplate required");field.setAccessible(true);JdbcTemplate db=(JdbcTemplate)field.get(null);
  if(db==null)throw new IllegalStateException("fixture database must initialize before schema-only extension");
  String database=db.queryForObject("SELECT DATABASE()",String.class);if(!Arrays.asList("wi126_protocol","wi126_synthetic").contains(database))throw new IllegalStateException("not owned Provider schema");
  if(!Paths.get(System.getenv("WI126_MYSQL_DATADIR")).toAbsolutePath().normalize().equals(Paths.get(db.queryForObject("SELECT @@datadir",String.class)).toAbsolutePath().normalize()))throw new IllegalStateException("not owned MySQL datadir");
  int count=db.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='t_payment_refund_request' AND column_name IN ('authenticated_closed_at','authenticated_not_found_at')",Integer.class);
  if(count==2)return;if(count!=0)throw new IllegalStateException("partial V084 schema is not usable");
  List<Map<String,Object>> before=db.queryForList("SELECT out_refund_no,status,provider_refund_id FROM t_payment_refund_request ORDER BY id");
  try(java.sql.Connection c=db.getDataSource().getConnection()){ScriptUtils.executeSqlScript(c,new ClassPathResource("db/migration/V084__authenticated_provider_refund_terminal.sql"));}
  List<Map<String,Object>> after=db.queryForList("SELECT out_refund_no,status,provider_refund_id FROM t_payment_refund_request ORDER BY id");if(!before.equals(after))throw new AssertionError("schema upgrade changed existing history");
  if(db.queryForObject("SELECT COUNT(*) FROM t_payment_refund_request WHERE authenticated_closed_at IS NOT NULL OR authenticated_not_found_at IS NOT NULL",Integer.class)!=0)throw new AssertionError("migration must leave all historical outcomes unverified");
  System.out.println("V084_REAL_SCHEMA_UPGRADE_DEFAULTS_UNVERIFIED database="+database+" preservedRows="+before.size());
 }
}
