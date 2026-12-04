package com.lanf.controller.cashier;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.audit.annotation.AuditLog;
import com.lanf.entity.*;
import com.lanf.service.*;
import com.lanf.util.AdminShopRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.*;

/**
 * 收银端专用菜单控制器 (/cashier/menu/**)。
 * 涵盖收银终端所需的分类目录、菜品列表、快速沽清、套餐明细及单位查询，
 * 严格限制在当前门店 (X-Shop-Id) 上下文内。
 */
@RestController
@RequestMapping("/cashier/menu")
public class CashierMenuController {

    @Autowired
    private ICategoryService categoryService;
    @Autowired
    private IDishService dishService;
    @Autowired
    private com.lanf.mapper.DishShopMapper dishShopMapper;
    @Autowired
    private IComboMealService comboMealService;
    @Autowired
    private IUnitService unitService;
    @Autowired
    private ShopMenuSortService shopMenuSortService;
    @Autowired(required = false)
    private DishMenuPushService dishMenuPushService;
    @Autowired(required = false)
    private com.lanf.saas.tenant.service.TenantIsolationGuard tenantIsolationGuard;
    @Autowired
    private HttpServletRequest request;

    /**
     * 获取当前门店可见的菜品类别列表
     */
    @GetMapping("/categories")
    public R getCategories() {
        QueryWrapper<Category> qw = new QueryWrapper<>();
        qw.orderByAsc("sorting").orderByAsc("id");
        List<Category> list = categoryService.list(qw);
        if (tenantIsolationGuard != null && tenantIsolationGuard.isEnabled()
                && tenantIsolationGuard.currentTenantIdOrNull() != null) {
            Set<Integer> visibleIds = tenantIsolationGuard.findTenantVisibleIds(
                    "t_category", tenantIsolationGuard.currentTenantIdOrNull());
            if (visibleIds != null) {
                list.removeIf(c -> c != null && c.getId() != null && !visibleIds.contains(c.getId()));
            }
        }
        Integer shopId = AdminShopRequest.getResolvedShopId(request);
        if (shopId != null && shopMenuSortService != null) {
            shopMenuSortService.orderCategories(shopId, list);
        }
        Map<String, Object> resultMap = new HashMap<>();
        resultMap.put("categoryList", list);
        return R.ok(resultMap);
    }

    /**
     * 获取当前门店的菜品列表（支持分页与按分类筛选）
     */
    @GetMapping("/dishes")
    public R getDishesFromQuery(@RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize, @RequestParam(required = false) String query) {
        return getDishes(new PageBean(pageNum, pageSize, query));
    }

    @PostMapping("/dishes")
    public R getDishes(@RequestBody(required = false) PageBean pageBean) {
        Integer shopId = AdminShopRequest.getResolvedShopId(request);
        if (shopId == null) return R.error(4001, "缺少门店上下文");
        int page = pageBean == null ? 1 : Math.max(1, pageBean.getPageNum());
        int size = pageBean == null || pageBean.getPageSize() < 1 ? 10 : Math.min(100, pageBean.getPageSize());
        long offset = (long) (page - 1) * size;
        if (offset > Integer.MAX_VALUE) return R.error(400, "页码超出范围");
        Map<String, Object> map = new HashMap<>();
        map.put("shop_id", shopId);
        map.put("start", (int) offset);
        map.put("pageSize", size);
        if (pageBean != null && pageBean.getQuery() != null && !pageBean.getQuery().trim().isEmpty()) {
            map.put("name", pageBean.getQuery().trim());
        }
        List<Dish> list = dishService.list(map);
        Long total = dishService.getTotal(map);
        Map<String, Object> resultMap = new HashMap<>();
        resultMap.put("dishList", list);
        resultMap.put("total", total);
        return R.ok(resultMap);
    }

    /**
     * 前台收银员快速沽清 / 恢复可售
     */
    @PostMapping("/dishes/sale-status")
    @AuditLog(module = "dish", action = "cashier_dish_sale_status", target = "#p0.id")
    public R updateSaleStatus(@RequestBody Dish body) {
        if (body == null || body.getId() == null || body.getSold_out() == null) {
            return R.error("id 与 sold_out 不能为空");
        }
        int so = body.getSold_out();
        if (so != 0 && so != 1) {
            return R.error("sold_out 仅允许 0（可售）或 1（已售罄）");
        }
        Dish d = dishService.getById(body.getId());
        if (d == null) {
            return R.error("菜品不存在");
        }
        Integer shopId = AdminShopRequest.getResolvedShopId(request);
        if (shopId == null) {
            return R.error(4001, "缺少门店上下文，请传 X-Shop-Id 或 X-Shop-Code");
        }
        DishShop link = getOrCreateDishShop(shopId, d.getId(), -1, so);
        if (so == 1) {
            link.setSold_out(1);
            link.setStock(0);
        } else {
            if (link.getStock() != null && link.getStock() <= 0) {
                return R.error("库存为 0，请先补充库存后恢复可售");
            }
            link.setSold_out(0);
        }
        dishShopMapper.updateById(link);
        if (dishMenuPushService != null) {
            dishMenuPushService.notifyCatalogChanged("cashierUpdateSaleStatus", d.getId(), d.getName(), d.isOnsale());
        }
        return R.ok();
    }

    /**
     * 查询菜品关联的套餐结构
     */
    @GetMapping("/combos/by-dish")
    public R getComboByDishId(@RequestParam Integer dishId) {
        if (dishId == null) {
            return R.error("菜品ID不能为空");
        }
        Integer shopId = AdminShopRequest.getResolvedShopId(request);
        Combo c = comboMealService.getByDishId(dishId, shopId);
        if (c == null) {
            return R.ok().put("combo", null);
        }
        return R.ok()
                .put("combo", c)
                .put("definition", comboMealService.buildComboMenuPayload(c.getId()));
    }

    /**
     * 查询菜品计量单位列表
     */
    @GetMapping("/units")
    public R getUnits() {
        List<Unit> list = unitService.list();
        Map<String, Object> resultMap = new HashMap<>();
        resultMap.put("unitList", list);
        return R.ok(resultMap);
    }

    private DishShop getOrCreateDishShop(int shopId, int dishId, int stock, int soldOut) {
        DishShop link = dishShopMapper.selectOne(new QueryWrapper<DishShop>()
                .eq("shop_id", shopId).eq("dish_id", dishId).last("LIMIT 1"));
        if (link != null) {
            return link;
        }
        link = new DishShop();
        link.setShop_id(shopId);
        link.setDish_id(dishId);
        link.setOnsale_override(1);
        link.setSold_out(soldOut >= 0 ? soldOut : 0);
        link.setStock(stock >= 0 ? stock : 100);
        dishShopMapper.insert(link);
        return link;
    }
}
