package com.lanf.saas.operations.domains;

import com.lanf.ai.dto.DishFoodProfileInputDTO;
import com.lanf.ai.service.IDishFoodProfileService;
import com.lanf.saas.operations.DishTenantColumnSupport;
import com.lanf.saas.operations.MerchantOperationHandler;
import com.lanf.saas.tenant.service.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * SaaS V2.1 AI 经营助手写能力：批量设置当前门店菜品的 AI 配餐画像（写入 t_dish_food_profile）。
 */
@Component("v21DishAiProfileBatchUpdate")
public class DishAiProfileBatchUpdate implements MerchantOperationHandler {
    private final JdbcTemplate jdbc;
    private final IDishFoodProfileService dishFoodProfileService;

    public DishAiProfileBatchUpdate(JdbcTemplate jdbc, IDishFoodProfileService dishFoodProfileService) {
        this.jdbc = jdbc;
        this.dishFoodProfileService = dishFoodProfileService;
    }

    @Override
    public String actionId() {
        return "dish.aiProfile.batchSet";
    }

    @Override
    public void validate(TenantContext ctx, Map<String, Object> args) {
        parseAndValidate(ctx, args);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, Object> execute(TenantContext ctx, String proposalId, Map<String, Object> args) {
        int shopId = OperationArguments.shop(ctx);
        String reason = OperationArguments.text(args, "reason", 160);
        List<DishFoodProfileInputDTO> inputs = parseAndValidate(ctx, args);
        int applied = dishFoodProfileService.batchSaveProfiles(shopId, inputs);

        List<Integer> dishIds = new ArrayList<>();
        for (DishFoodProfileInputDTO dto : inputs) {
            dishIds.add(dto.getDish_id());
        }

        // 查询菜品名称以便返回直观中文回执
        Map<Integer, String> dishNameMap = loadDishNames(shopId, dishIds);
        List<String> dishLabels = new ArrayList<>();
        for (Integer id : dishIds) {
            String nm = dishNameMap.get(id);
            dishLabels.add(nm != null && !nm.isEmpty() ? (nm + "(#" + id + ")") : ("#" + id));
        }

        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("shopId", shopId);
        receipt.put("appliedCount", applied);
        receipt.put("dishIds", dishIds);
        receipt.put("dishLabels", dishLabels);
        receipt.put("reason", reason);
        return receipt;
    }

    private Map<Integer, String> loadDishNames(int shopId, List<Integer> dishIds) {
        Map<Integer, String> map = new LinkedHashMap<>();
        if (dishIds == null || dishIds.isEmpty()) return map;
        try {
            String placeholders = String.join(",", java.util.Collections.nCopies(dishIds.size(), "?"));
            List<Object> params = new ArrayList<>();
            params.add(shopId);
            params.addAll(dishIds);
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT d.id, COALESCE(ds.name_override, d.name) AS dish_name "
                            + "FROM t_dish d LEFT JOIN t_dish_shop ds ON ds.dish_id = d.id AND ds.shop_id = ? "
                            + "WHERE d.id IN (" + placeholders + ")",
                    params.toArray());
            for (Map<String, Object> r : rows) {
                Object idObj = r.get("id");
                Object nmObj = r.get("dish_name");
                if (idObj instanceof Number && nmObj != null) {
                    map.put(((Number) idObj).intValue(), nmObj.toString().trim());
                }
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    private List<DishFoodProfileInputDTO> parseAndValidate(TenantContext ctx, Map<String, Object> args) {
        int shopId = OperationArguments.shop(ctx);
        OperationArguments.text(args, "reason", 160);
        Object rawProfiles = args != null ? args.get("profiles") : null;
        if (!(rawProfiles instanceof List) || ((List<?>) rawProfiles).isEmpty()) {
            throw new IllegalArgumentException("profiles 不能为空");
        }
        List<?> rows = (List<?>) rawProfiles;
        if (rows.size() > 60) {
            throw new IllegalArgumentException("单次最多批量配置 60 道菜品画像");
        }

        // 读取本门店可管理的有效菜品集合（兼容 v2_saas_tenant_id 与历史 tenant_id 列）
        String tenantFilter = DishTenantColumnSupport.tenantFilterSql(jdbc, "d");
        Set<Integer> validDishIds = new LinkedHashSet<>();
        List<Integer> shopDishes = jdbc.queryForList(
                "SELECT ds.dish_id FROM t_dish_shop ds JOIN t_dish d ON d.id = ds.dish_id "
                        + "WHERE ds.shop_id = ? AND " + tenantFilter,
                Integer.class, shopId, ctx.getTenantId());
        if (shopDishes != null && !shopDishes.isEmpty()) {
            validDishIds.addAll(shopDishes);
        } else {
            List<Integer> tenantDishes = jdbc.queryForList(
                    "SELECT d.id FROM t_dish d WHERE " + tenantFilter,
                    Integer.class, ctx.getTenantId());
            if (tenantDishes != null) {
                validDishIds.addAll(tenantDishes);
            }
        }

        List<DishFoodProfileInputDTO> out = new ArrayList<>();
        for (Object obj : rows) {
            if (!(obj instanceof Map)) {
                throw new IllegalArgumentException("画像条目格式无效");
            }
            Map<String, Object> row = (Map<String, Object>) obj;
            int dishId = (int) OperationArguments.integer(row, "dishId", 1, Integer.MAX_VALUE);
            if (!validDishIds.isEmpty() && !validDishIds.contains(dishId)) {
                throw new IllegalArgumentException("菜品 ID " + dishId + " 不属于当前门店");
            }
            Object nonSpicyObj = row.get("nonSpicyAvailable");
            if (!(nonSpicyObj instanceof Boolean)) {
                throw new IllegalArgumentException("dishId=" + dishId + " 缺少布尔字段 nonSpicyAvailable");
            }

            DishFoodProfileInputDTO dto = new DishFoodProfileInputDTO();
            dto.setShop_id(shopId);
            dto.setDish_id(dishId);
            dto.setNon_spicy_available(Boolean.TRUE.equals(nonSpicyObj) ? 1 : 0);
            dto.setSpice_options(asStringList(row.get("spiceOptions"), 8));
            dto.setVerified_allergens(asStringList(row.get("verifiedAllergens"), 12));
            if (row.get("crossContactRisk") instanceof Boolean) {
                dto.setCross_contact_risk(Boolean.TRUE.equals(row.get("crossContactRisk")) ? 1 : 0);
            }
            if (row.get("isSuitableFitness") instanceof Boolean) {
                dto.setIs_suitable_fitness(Boolean.TRUE.equals(row.get("isSuitableFitness")) ? 1 : 0);
            }
            if (row.get("caloriesKcal") instanceof Number) {
                dto.setCalories_kcal(BigDecimal.valueOf(((Number) row.get("caloriesKcal")).doubleValue()));
            }
            if (row.get("proteinG") instanceof Number) {
                dto.setProtein_g(BigDecimal.valueOf(((Number) row.get("proteinG")).doubleValue()));
            }
            if (row.get("fatG") instanceof Number) {
                dto.setFat_g(BigDecimal.valueOf(((Number) row.get("fatG")).doubleValue()));
            }
            if (row.get("edibleWeightG") instanceof Number) {
                dto.setEdible_weight_g(((Number) row.get("edibleWeightG")).intValue());
            }
            out.add(dto);
        }
        return out;
    }

    private List<String> asStringList(Object raw, int maxSize) {
        if (!(raw instanceof List)) {
            return null;
        }
        List<String> list = new ArrayList<>();
        for (Object item : (List<?>) raw) {
            if (item == null) continue;
            String s = item.toString().trim();
            if (!s.isEmpty() && !list.contains(s)) {
                list.add(s);
                if (list.size() >= maxSize) break;
            }
        }
        return list;
    }
}
