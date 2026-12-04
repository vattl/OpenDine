package com.lanf.saas.operations.domains;

import com.lanf.common.ApiException;
import com.lanf.saas.operations.DishTenantColumnSupport;
import com.lanf.saas.operations.MerchantOperationHandler;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.service.DishMenuPushService;
import com.lanf.util.AfterCommitExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component("v21DishStockAdjustment")
public class DishStockAdjustment implements MerchantOperationHandler {
    private final JdbcTemplate jdbc;
    private final DishMenuPushService menu;

    public DishStockAdjustment(JdbcTemplate jdbc, DishMenuPushService menu) {
        this.jdbc = jdbc;
        this.menu = menu;
    }

    public String actionId() { return "inventory.adjustDishStock"; }

    public void validate(TenantContext ctx, Map<String, Object> args) {
        check(ctx, args, false);
    }

    @Override
    public Map<String, Object> resourceVersion(TenantContext ctx, Map<String, Object> args) {
        Map<String, Object> row = check(ctx, args, false);
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("stock", ((Number) row.get("stock")).intValue());
        version.put("lastLogId", row.get("lastLogId"));
        return version;
    }

    private Map<String, Object> check(TenantContext ctx, Map<String, Object> args, boolean lock) {
        int shop = OperationArguments.shop(ctx);
        long dish = OperationArguments.integer(args, "dishId", 1, Integer.MAX_VALUE);
        long before = OperationArguments.integer(args, "expectedStock", 0, Integer.MAX_VALUE);
        long lastLog = OperationArguments.integer(args, "lastLogId", 0, Long.MAX_VALUE);
        long delta = OperationArguments.integer(args, "delta", -100000, 100000);
        OperationArguments.text(args, "reason", 160);
        if (delta == 0 || before + delta < 0 || before + delta > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("库存调整数量无效");
        }
        String tenantFilter = DishTenantColumnSupport.tenantFilterSql(jdbc, "d");
        String sql = "SELECT ds.stock, COALESCE(ds.name_override,d.name) AS dish_name "
                + "FROM t_dish_shop ds JOIN t_dish d ON d.id=ds.dish_id "
                + "WHERE " + tenantFilter + " AND ds.shop_id=? AND ds.dish_id=? AND ds.stock_enabled=1";
        List<Map<String, Object>> rows = jdbc.queryForList(sql + (lock ? " FOR UPDATE" : ""), ctx.getTenantId(), shop, dish);
        if (rows.size() != 1 || !(rows.get(0).get("stock") instanceof Number)) {
            throw new IllegalArgumentException("找不到本店启用库存跟踪的菜品");
        }
        List<Long> logs = jdbc.queryForList("SELECT id FROM t_dish_stock_log WHERE shop_id=? AND dish_id=? "
                + "ORDER BY id DESC LIMIT 1" + (lock ? " FOR UPDATE" : ""), Long.class, shop, dish);
        long latest = logs.isEmpty() ? 0L : logs.get(0);
        if (((Number) rows.get(0).get("stock")).longValue() != before || latest != lastLog) {
            throw new ApiException(409, "STALE_PROPOSAL", "菜品库存记录已变更");
        }
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("stock", rows.get(0).get("stock"));
        snapshot.put("dish_name", rows.get(0).get("dish_name"));
        snapshot.put("lastLogId", latest);
        return snapshot;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, Object> execute(TenantContext ctx, String proposalId, Map<String, Object> args) {
        Map<String, Object> row = check(ctx, args, true);
        int shop = OperationArguments.shop(ctx);
        int dish = ((Number) args.get("dishId")).intValue();
        int before = ((Number) row.get("stock")).intValue();
        int delta = ((Number) args.get("delta")).intValue();
        int after = Math.addExact(before, delta);
        String name = String.valueOf(row.get("dish_name"));
        if (jdbc.update("UPDATE t_dish_shop SET sold_out=CASE WHEN ?=0 THEN 1 "
                + "WHEN stock=0 AND ?>0 THEN 0 ELSE sold_out END, stock=?, updated_at=CURRENT_TIMESTAMP "
                + "WHERE shop_id=? AND dish_id=? AND stock=? AND stock_enabled=1",
                after, after, after, shop, dish, before) != 1) {
            throw new ApiException(409, "STALE_PROPOSAL", "菜品库存记录已变更");
        }
        jdbc.update("INSERT INTO t_dish_stock_log (shop_id,dish_id,dish_name,change_type,delta,stock_before,stock_after,operator_id,remark,created_at) "
                + "VALUES (?,?,?,'ADMIN_MANUAL',?,?,?,?,?,CURRENT_TIMESTAMP)",
                shop, dish, name, delta, before, after, String.valueOf(ctx.getAdminId()), OperationArguments.text(args, "reason", 160));
        Map<String, Object> receipt = jdbc.queryForMap("SELECT l.id AS stockLogId,l.dish_id AS dishId,l.stock_before AS beforeStock,"
                + "l.stock_after AS afterStock,l.delta,l.remark FROM t_dish_stock_log l "
                + "WHERE l.id=LAST_INSERT_ID() AND l.shop_id=? AND l.dish_id=?", shop, dish);
        AfterCommitExecutor.execute("merchant-stock-adjustment", () -> menu.notifyCatalogChanged("refresh", null, null, null));
        return receipt;
    }
}
