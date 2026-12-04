package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.common.ApiException;
import com.lanf.inventory.service.InventoryService;
import com.lanf.saas.tenant.service.TenantContext;
import com.lanf.service.DishMenuPushService;
import com.lanf.service.IAdminShopAccessService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.lanf.saas.operations.OperationJson.*;

@Service
public class MerchantActionDomains {
    private static final Logger LOG = LoggerFactory.getLogger(MerchantActionDomains.class);
    private final JdbcTemplate jdbc;
    private final InventoryService inventory;
    private final MerchantExpenseService expenses;
    private final DishMenuPushService menuPush;
    private final IAdminShopAccessService shopGrants;
    private final CapabilityRegistry registry;
    private final ObjectMapper mapper;
    private final Map<String,MerchantOperationHandler> handlers = new java.util.LinkedHashMap<>();

    public MerchantActionDomains(JdbcTemplate jdbc, InventoryService inventory, MerchantExpenseService expenses,
                                DishMenuPushService menuPush, IAdminShopAccessService shopGrants,
                                CapabilityRegistry registry, ObjectMapper mapper, List<MerchantOperationHandler> extensions) {
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.expenses = expenses;
        this.menuPush = menuPush;
        this.shopGrants = shopGrants;
        this.registry = registry;
        this.mapper = mapper;
        for (MerchantOperationHandler handler : extensions) {
            if (handlers.put(handler.actionId(), handler) != null) throw new IllegalStateException("Duplicate merchant operation " + handler.actionId());
        }
    }

    Set<String> actionIds() {
        Set<String> ids=new java.util.LinkedHashSet<>();
        for (Map.Entry<String,CapabilitySpec> entry : CapabilitySpec.DEPLOYED.entrySet()) {
            if (!"READ".equals(entry.getValue().text("risk"))) ids.add(entry.getKey());
        }
        return ids;
    }

    Map<String,Object> resourceVersion(TenantContext ctx,String action,Map<String,Object> args) {
        if ("product.price.update".equals(action)) {
            String tenantFilter = DishTenantColumnSupport.tenantFilterSql(jdbc, "d");
            return jdbc.queryForObject("SELECT s.id,s.ai_price_revision,d.ai_price_revision FROM t_dish_shop s JOIN t_dish d ON d.id=s.dish_id "
                    + "WHERE " + tenantFilter + " AND s.shop_id=? AND s.dish_id=? FOR UPDATE",
                    (r,n)->fields("storeProductId",r.getLong(1),"storeVersion",r.getLong(2),"productVersion",r.getLong(3)),
                    ctx.getTenantId(),ctx.getLegacyShopId(),integer(args,"dishId",1));
        }
        MerchantOperationHandler handler=handlers.get(action);
        return handler==null ? java.util.Collections.emptyMap() : handler.resourceVersion(ctx,args);
    }

    Map<String,Object> authorize(TenantContext ctx,String action,String id,int version,String terminal,String token) {
        MerchantOperationHandler handler=handlers.get(action);
        return handler==null ? java.util.Collections.emptyMap() : handler.authorize(ctx,id,version,terminal,token);
    }

    void validate(TenantContext ctx, String action, Map<String,Object> arguments) {
        if (arguments == null || encode(arguments).length() > 16000) throw invalid("提案参数过大或缺失");
        registry.validateArguments(action, mapper.valueToTree(arguments));
        requireStore(ctx,action);
        switch (action) {
            case "expense.create":
                try { LocalDate.parse(text(arguments, "businessDate", 10)); }
                catch (DateTimeParseException e) { throw invalid("营业日格式应为 YYYY-MM-DD"); }
                break;
            case "purchase.create":
                requireOwned("t_inventory_supplier", ctx.getLegacyShopId(), integer(arguments,"supplierId",1));
                requireOwned("t_inventory_warehouse", ctx.getLegacyShopId(), integer(arguments,"warehouseId",1));
                for (Object item : (List<?>)arguments.get("items"))
                    requireOwned("t_material", ctx.getLegacyShopId(), integer(object(item),"materialId",1));
                break;
            case "product.price.update":
                int oldPrice = integer(arguments, "expectedPriceFen", 0);
                if (oldPrice == integer(arguments, "priceFen", 0)) throw invalid("新旧价格相同");
                if (readPrice(ctx,integer(arguments,"dishId",1)).compareTo(BigDecimal.valueOf(oldPrice,2)) != 0)
                    throw conflict("门店商品价格已变化，请刷新报价");
                break;
            default:
                MerchantOperationHandler handler=handlers.get(action);
                if (handler==null) throw missing();
                handler.validate(ctx,arguments);
        }
    }

    void requireStore(TenantContext ctx, String action) {
        CapabilitySpec definition = CapabilitySpec.DEPLOYED.get(action);
        if (definition == null) throw missing();
        if (!definition.accepts("preconditions","POS_MAPPED_STORE")) return;
        if (ctx.getLegacyShopId() == null || ctx.getLegacyShopId() <= 0)
            throw new ApiException(403, "OPERATION_STORE_DENIED", "缺少当前 POS 门店授权");
        if (shopGrants.isSuperAdmin(ctx.getAdminId())) return;
        Set<Integer> stores = shopGrants.listAccessibleShopIds(ctx.getAdminId());
        if (stores == null || !stores.contains(ctx.getLegacyShopId()))
            throw new ApiException(403, "OPERATION_STORE_DENIED", "缺少当前 POS 门店授权");
    }

    /** 仅允许 manifest 显式声明 autoExecute=true 的非敏感数据写能力在 ReAct 内直调落库并返回真实回执 */
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public Map<String, Object> executeDirect(TenantContext ctx, String action, String traceId, Map<String, Object> args) {
        CapabilitySpec definition = CapabilitySpec.DEPLOYED.get(action);
        if (definition == null || !definition.autoExecute()) {
            throw new ApiException(403, "DIRECT_WRITE_NOT_ALLOWED", "该写操作须经人工确认提案，禁止直调");
        }
        return execute(ctx, action, "direct-" + traceId, args);
    }

    private void requireOwned(String table, int shop, int id) {
        // All three table names are constants at the call sites. Lock the ownership row until commit.
        List<Integer> rows = jdbc.queryForList("SELECT id FROM " + table + " WHERE shop_id=? AND id=? FOR UPDATE",
                Integer.class, shop, id);
        if (rows.size() != 1) throw missing();
    }

    private BigDecimal readPrice(TenantContext ctx, int dish) {
        String tenantFilter = DishTenantColumnSupport.tenantFilterSql(jdbc, "d");
        List<BigDecimal> prices = jdbc.queryForList("SELECT COALESCE(s.unitprice,d.unitprice) FROM t_dish_shop s "
                        + "JOIN t_dish d ON d.id=s.dish_id WHERE " + tenantFilter + " AND s.shop_id=? AND s.dish_id=? FOR UPDATE",
                BigDecimal.class, ctx.getTenantId(), ctx.getLegacyShopId(), dish);
        if (prices.size() != 1 || prices.get(0) == null) throw missing();
        return prices.get(0);
    }

    Map<String,Object> execute(TenantContext ctx, String action, String proposalId, Map<String,Object> args) {
        validate(ctx, action, args);
        switch (action) {
            case "expense.create": return expenses.record(ctx, proposalId, args);
            case "purchase.create":
                Map<String,Object> purchase = new java.util.LinkedHashMap<>(args);
                purchase.put("commandKey",proposalId);
                Map<String,Object> created = inventory.createPurchase(ctx.getLegacyShopId(), purchase, ctx.getAdminId());
                return jdbc.queryForObject("SELECT id,status,supplier_id,warehouse_id,items_json FROM t_inventory_purchase WHERE shop_id=? AND id=?",
                        (r,n) -> fields("purchaseId", r.getLong("id"), "status", r.getString("status"),
                                "supplierId", r.getLong("supplier_id"), "warehouseId", r.getLong("warehouse_id"),
                                "items", decode("{\"items\":" + r.getString("items_json") + "}").get("items")),
                        ctx.getLegacyShopId(), created.get("id"));
            case "product.price.update":
                int dish = integer(args,"dishId",1);
                BigDecimal next = BigDecimal.valueOf(integer(args,"priceFen",0),2);
                if (jdbc.update("UPDATE t_dish_shop SET unitprice=?,updated_at=CURRENT_TIMESTAMP WHERE shop_id=? AND dish_id=?",
                        next, ctx.getLegacyShopId(), dish) != 1) throw conflict("更新门店价格失败");
                BigDecimal stored = readPrice(ctx,dish);
                if (stored.compareTo(next) != 0) throw conflict("数据库价格与请求不一致");
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCommit() {
                        try { menuPush.notifyCatalogChanged("save_update", dish, null, null); }
                        catch (RuntimeException e) { LOG.warn("Menu invalidation failed after committing proposal {}", proposalId, e); }
                    }
                });
                return fields("dishId", dish, "shopId", ctx.getLegacyShopId(), "priceFen", stored.movePointRight(2).intValueExact());
            default:
                MerchantOperationHandler handler=handlers.get(action);
                if (handler==null) throw missing();
                return handler.execute(ctx,proposalId,args);
        }
    }
}
