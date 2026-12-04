package com.lanf.kds.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.lanf.entity.Dish;
import com.lanf.entity.DishShop;
import com.lanf.entity.Order;
import com.lanf.entity.OrderDetail;
import com.lanf.kds.entity.KdsShopConfig;
import com.lanf.mapper.DishShopMapper;
import com.lanf.order.OrderDetailQuantityParser;
import com.lanf.order.RefundStockAction;
import com.lanf.service.DishMenuPushService;
import com.lanf.service.IDishService;
import com.lanf.service.IOperationLogService;
import com.lanf.service.IOrderDetailService;
import com.lanf.service.IOrderService;
import com.lanf.service.impl.OrderDetailRefundService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.Map;

@Service
public class KdsLackService {

    @Autowired
    private IOrderDetailService orderDetailService;
    @Autowired
    private IOrderService orderService;
    @Autowired
    private IDishService dishService;
    @Autowired
    private DishShopMapper dishShopMapper;
    @Autowired
    private KdsConfigService configService;
    @Autowired
    private IOperationLogService operationLogService;
    @Autowired
    private DishMenuPushService dishMenuPushService;
    @Autowired
    private OrderDetailRefundService refundService;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reportLack(int shopId, int detailId, String screenTag, String remark) {
        return reportLack(shopId, detailId, null, screenTag, remark, true);
    }

    /**
     * 缺货：回写点餐明细（退菜/减量）、作废 KDS 工单，并按门店配置或显式参数联动当前门店售罄。
     * 缺货场景绝不回补库存（使用 OUT_OF_STOCK 或 NO_RESTORE）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reportLack(int shopId, int detailId, Integer quantity, String screenTag,
                                          String remark, boolean applySoldOut) {
        return reportLackInternal(shopId, detailId, quantity, screenTag, remark, applySoldOut ? null : Boolean.FALSE);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reportLackWithSoldOut(int shopId, int detailId, Integer quantity, String screenTag,
                                                     String remark, Boolean explicitSoldOut) {
        return reportLackInternal(shopId, detailId, quantity, screenTag, remark, explicitSoldOut);
    }

    private Map<String, Object> reportLackInternal(int shopId, int detailId, Integer quantity, String screenTag,
                                                   String remark, Boolean explicitSoldOut) {
        OrderDetail detail = requireDetail(detailId);
        Order order = requireOrder(shopId, detail);
        Dish dish = resolveDish(shopId, detail);
        int refundQty = resolveRefundQty(detail, quantity);
        boolean setSoldOut = explicitSoldOut != null ? explicitSoldOut : shouldSetSoldOut(shopId);
        RefundStockAction stockAction = setSoldOut ? RefundStockAction.OUT_OF_STOCK : RefundStockAction.NO_RESTORE;
        refundToOrdering(order, detail, refundQty, stockAction, "kds:" + (screenTag != null ? screenTag : ""), remark);
        if (setSoldOut && dish != null && dish.getId() != null) {
            markDishSoldOut(shopId, dish);
        }
        logAction(shopId, detailId, dish, screenTag, remark, "item_lack", refundQty);
        Map<String, Object> result = new HashMap<>();
        result.put("detail_id", detailId);
        result.put("refund_quantity", refundQty);
        result.put("sold_out_applied", setSoldOut && dish != null);
        result.put("dish_id", dish != null ? dish.getId() : null);
        result.put("line_status", detail.getLine_status());
        return result;
    }

    /**
     * 退菜：同步点餐系统并作废 KDS 工单（不默认联动售罄，除非显式 sold_out=1）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> refundDish(int shopId, int detailId, Integer quantity, String screenTag, String remark) {
        return refundDish(shopId, detailId, quantity, screenTag, remark, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> refundDish(int shopId, int detailId, Integer quantity, String screenTag,
                                          String remark, boolean applySoldOut) {
        OrderDetail detail = requireDetail(detailId);
        Order order = requireOrder(shopId, detail);
        Dish dish = resolveDish(shopId, detail);
        int refundQty = resolveRefundQty(detail, quantity);
        boolean setSoldOut = applySoldOut;
        RefundStockAction stockAction = setSoldOut ? RefundStockAction.OUT_OF_STOCK : RefundStockAction.RESTORE;
        refundToOrdering(order, detail, refundQty, stockAction, "kds:" + (screenTag != null ? screenTag : ""), remark);
        if (setSoldOut && dish != null && dish.getId() != null) {
            markDishSoldOut(shopId, dish);
        }
        logAction(shopId, detailId, dish, screenTag, remark, "item_refund", refundQty);
        Map<String, Object> result = new HashMap<>();
        result.put("detail_id", detailId);
        result.put("refund_quantity", refundQty);
        result.put("sold_out_applied", setSoldOut && dish != null);
        result.put("dish_id", dish != null ? dish.getId() : null);
        result.put("line_status", detail.getLine_status());
        return result;
    }

    private void refundToOrdering(Order order, OrderDetail detail, int refundQty,
                                  RefundStockAction stockAction, String operator, String remark) {
        int currentQty = OrderDetailQuantityParser.parsePositive(detail.getQuantity());
        if (refundQty >= currentQty) {
            refundService.refundFullLine(detail, order, stockAction, operator, remark);
        } else {
            refundService.refundPartial(detail, order, refundQty, stockAction, operator, remark);
        }
        OrderDetail fresh = orderDetailService.getById(detail.getId());
        if (fresh != null) {
            detail.setQuantity(fresh.getQuantity());
            detail.setLine_status(fresh.getLine_status());
            detail.setTotal_price(fresh.getTotal_price());
        }
    }

    private static int resolveRefundQty(OrderDetail detail, Integer quantity) {
        int currentQty = OrderDetailQuantityParser.parsePositive(detail.getQuantity());
        if (quantity == null || quantity <= 0 || quantity >= currentQty) {
            return currentQty;
        }
        return quantity;
    }

    private boolean shouldSetSoldOut(int shopId) {
        KdsShopConfig cfg = configService.getOrDefault(shopId);
        return cfg.getLack_sets_sold_out() != null && cfg.getLack_sets_sold_out() == 1;
    }

    private OrderDetail requireDetail(int detailId) {
        OrderDetail detail = orderDetailService.getById(detailId);
        if (detail == null) {
            throw new IllegalArgumentException("明细不存在");
        }
        return detail;
    }

    private Order requireOrder(int shopId, OrderDetail detail) {
        Order order = orderService.getById(detail.getMId());
        if (order == null) {
            throw new IllegalArgumentException("订单不存在");
        }
        if (order.getShop_id() != null && !order.getShop_id().equals(shopId)
                && !(shopId == 1 && order.getShop_id() == null)) {
            throw new IllegalArgumentException("无权操作其他门店的订单明细");
        }
        return order;
    }

    private Dish resolveDish(int shopId, OrderDetail detail) {
        if (detail.getDish_id() != null && detail.getDish_id() > 0) {
            Dish byId = dishService.getById(detail.getDish_id());
            if (byId != null) {
                return byId;
            }
        }
        if (!StringUtils.hasText(detail.getName())) {
            return null;
        }
        String trimmed = detail.getName().trim();
        java.util.List<Dish> candidates = dishService.list(new QueryWrapper<Dish>().eq("name", trimmed));
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        for (Dish c : candidates) {
            if (c.getId() == null) continue;
            DishShop ds = dishShopMapper.selectOne(new QueryWrapper<DishShop>()
                    .eq("shop_id", shopId)
                    .eq("dish_id", c.getId())
                    .last("LIMIT 1"));
            if (ds != null) {
                return c;
            }
        }
        return candidates.get(0);
    }

    private void markDishSoldOut(int shopId, Dish dish) {
        DishShop ds = dishShopMapper.selectOne(new QueryWrapper<DishShop>()
                .eq("shop_id", shopId)
                .eq("dish_id", dish.getId())
                .last("LIMIT 1"));
        if (ds != null) {
            dishShopMapper.update(null, new UpdateWrapper<DishShop>()
                    .eq("shop_id", shopId)
                    .eq("dish_id", dish.getId())
                    .set("stock", 0)
                    .set("stock_enabled", 1)
                    .set("sold_out", 1));
        } else {
            DishShop created = new DishShop();
            created.setShop_id(shopId);
            created.setDish_id(dish.getId());
            created.setStock(0);
            created.setStock_enabled(1);
            created.setSold_out(1);
            created.setUpdated_at(new java.util.Date());
            dishShopMapper.insert(created);
        }
        dishMenuPushService.notifyCatalogChanged("kds_lack", dish.getId(), dish.getName(), dish.isOnsale());
    }

    private void logAction(int shopId, int detailId, Dish dish, String screenTag, String remark,
                           String action, int refundQty) {
        String snapshot = "{\"detail_id\":" + detailId + ",\"dish_id\":" + (dish != null ? dish.getId() : "null")
                + ",\"screen_tag\":\"" + (screenTag != null ? screenTag : "") + "\",\"remark\":\""
                + (remark != null ? remark.replace("\"", "'") : "") + "\",\"refund_quantity\":" + refundQty + "}";
        operationLogService.recordSystem(shopId, "kds", action, String.valueOf(detailId), snapshot);
    }
}
