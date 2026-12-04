package com.lanf.saas.operations;

import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 兼容线上 MySQL（t_dish.v2_saas_tenant_id）与历史 H2 测试库（t_dish.tenant_id）的租户列解析器。
 * <p>
 * 线上存量单店菜品可能尚未回填 v2_saas_tenant_id（值为 NULL），均通过 t_dish_shop.shop_id 进行强门店隔离；
 * 若已绑定租户 ID，则严格校验与当前 TenantContext 一致，阻断跨租户写入。
 */
public final class DishTenantColumnSupport {
    private static final Map<DataSource, String> CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private DishTenantColumnSupport() {
    }

    public static String tenantFilterSql(JdbcTemplate jdbc, String tableAlias) {
        String col = resolveTenantColumn(jdbc);
        if (col.isEmpty()) {
            return "(? IS NOT NULL)";
        }
        String qualified = (tableAlias != null && !tableAlias.isEmpty()) ? (tableAlias + "." + col) : col;
        return "(" + qualified + " = ? OR " + qualified + " IS NULL)";
    }

    public static String resolveTenantColumn(JdbcTemplate jdbc) {
        if (jdbc == null || jdbc.getDataSource() == null) {
            return "v2_saas_tenant_id";
        }
        DataSource ds = jdbc.getDataSource();
        String cached = CACHE.get(ds);
        if (cached != null) {
            return cached;
        }
        Set<String> cols = readDishColumns(ds);
        String resolved;
        if (cols.contains("v2_saas_tenant_id")) {
            resolved = "v2_saas_tenant_id";
        } else if (cols.contains("tenant_id")) {
            resolved = "tenant_id";
        } else {
            resolved = "";
        }
        CACHE.put(ds, resolved);
        return resolved;
    }

    private static Set<String> readDishColumns(DataSource ds) {
        Set<String> cols = new HashSet<>();
        try (Connection conn = ds.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            String catalog = conn.getCatalog();
            for (String tableName : new String[]{"t_dish", "T_DISH"}) {
                try (ResultSet rs = meta.getColumns(catalog, null, tableName, null)) {
                    while (rs.next()) {
                        String name = rs.getString("COLUMN_NAME");
                        if (name != null) {
                            cols.add(name.trim().toLowerCase());
                        }
                    }
                }
                if (!cols.isEmpty()) {
                    break;
                }
            }
        } catch (Exception ignored) {
            // 回退默认线上列名
            cols.add("v2_saas_tenant_id");
        }
        return cols;
    }
}
