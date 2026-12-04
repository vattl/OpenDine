package com.lanf.controller.admin;

import com.lanf.audit.annotation.AuditLog;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.*;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.service.*;
import com.lanf.util.AdminShopRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 库存与成本（收银系统扩展）
 */
@RestController
@RequestMapping("/admin/material")
public class AdminMaterialController {

    @Autowired
    private IMaterialService materialService;
    @Autowired
    private IStockInService stockInService;
    @Autowired
    private IStockOutService stockOutService;
    @Autowired
    private HttpServletRequest request;

    @GetMapping("/list")
    public R list(@RequestParam(required = false) String keyword) {
        Integer sid = AdminShopRequest.getResolvedShopId(request);
        QueryWrapper<Material> q = new QueryWrapper<>();
        if (sid != null) {
            q.eq("shop_id", sid);
        }
        if (keyword != null && !keyword.isEmpty()) {
            q.like("name", keyword);
        }
        q.orderByAsc("id");
        List<Material> list = materialService.list(q);
        return R.ok().put("list", list);
    }

    @PostMapping("/save")
    @AuditLog(module = "material", action = "admin_material_save", target = "#p0.id")
    public R save(@RequestBody Material material) {
        if (material == null) {
            return R.error("参数不能为空");
        }
        if (material.getName() == null || material.getName().trim().isEmpty()) {
            return R.error("原材料名称不能为空");
        }
        material.setName(material.getName().trim());
        if (material.getUnit() == null || material.getUnit().trim().isEmpty()) {
            return R.error("计量单位不能为空");
        }
        material.setUnit(material.getUnit().trim());
        Integer sid = AdminShopRequest.getResolvedShopId(request);
        if (material.getId() != null) {
            Material existing = materialService.getById(material.getId());
            R err = assertMaterialInShop(existing, sid);
            if (err != null) {
                return err;
            }
            if (existing != null) {
                if (material.getStock() == null) {
                    material.setStock(existing.getStock());
                }
                if (material.getUnit_cost() == null) {
                    material.setUnit_cost(existing.getUnit_cost());
                }
            }
        } else {
            if (material.getStock() == null) {
                material.setStock(BigDecimal.ZERO);
            }
            if (material.getUnit_cost() == null) {
                material.setUnit_cost(BigDecimal.ZERO);
            }
        }
        if (material.getUnit_cost() != null && material.getUnit_cost().compareTo(BigDecimal.ZERO) < 0) {
            return R.error("采购单价不能为负数");
        }
        if (sid != null) {
            material.setShop_id(sid);
        }
        materialService.saveOrUpdate(material);
        return R.ok().put("material", material);
    }

    @GetMapping("/delete")
    @AuditLog(module = "material", action = "admin_material_delete", target = "#p0")
    public R delete(@RequestParam Integer id) {
        if (id == null || id <= 0) {
            return R.error("id 不能为空");
        }
        Integer sid = AdminShopRequest.getResolvedShopId(request);
        Material existing = materialService.getById(id);
        R err = assertMaterialInShop(existing, sid);
        if (err != null) {
            return err;
        }
        boolean ok = materialService.removeById(id);
        return ok ? R.ok() : R.error("删除失败");
    }

    @PostMapping("/inbound")
    @Transactional(rollbackFor = Exception.class)
    @AuditLog(module = "material", action = "admin_material_inbound")
    public R inbound(@RequestBody Map<String, Object> body) {
        Integer materialId = body != null && body.get("material_id") != null ? ((Number) body.get("material_id")).intValue() : null;
        if (materialId == null) {
            return R.error("原材料id不能为空");
        }
        BigDecimal quantity = body != null && body.get("quantity") != null ? new BigDecimal(body.get("quantity").toString()) : null;
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
            return R.error("入库数量必须大于0");
        }
        Integer adminId = (Integer) request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        BigDecimal price = body != null && body.get("price") != null && !body.get("price").toString().trim().isEmpty()
                ? new BigDecimal(body.get("price").toString().trim()) : null;
        if (price != null && price.compareTo(BigDecimal.ZERO) < 0) {
            return R.error("入库单价不能为负数");
        }
        BigDecimal totalAmount = body != null && body.get("total_amount") != null && !body.get("total_amount").toString().trim().isEmpty()
                ? new BigDecimal(body.get("total_amount").toString().trim()) : (price != null ? price.multiply(quantity) : null);
        Material m0 = materialService.getById(materialId);
        if (m0 == null) {
            return R.error("原材料不存在");
        }
        R shopErr = assertMaterialInShop(m0, AdminShopRequest.getResolvedShopId(request));
        if (shopErr != null) {
            return shopErr;
        }
        BigDecimal oldStock = m0.getStock() != null ? m0.getStock() : BigDecimal.ZERO;
        BigDecimal newStock = oldStock.add(quantity);
        if (price != null && newStock.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal effectiveOldStock = oldStock.compareTo(BigDecimal.ZERO) > 0 ? oldStock : BigDecimal.ZERO;
            BigDecimal oldCost = (m0.getUnit_cost() != null && m0.getUnit_cost().compareTo(BigDecimal.ZERO) > 0)
                    ? m0.getUnit_cost() : price;
            BigDecimal weighted = effectiveOldStock.multiply(oldCost)
                    .add(quantity.multiply(price))
                    .divide(effectiveOldStock.add(quantity), 4, RoundingMode.HALF_UP);
            m0.setUnit_cost(weighted);
        }
        StockIn in = new StockIn();
        in.setMaterial_id(materialId);
        in.setQuantity(quantity);
        in.setPrice(price);
        in.setTotal_amount(totalAmount);
        in.setRemark((String) (body != null ? body.get("remark") : null));
        in.setOperator_id(adminId);
        in.setShop_id(AdminShopRequest.getResolvedShopId(request));
        stockInService.save(in);
        m0.setStock(newStock);
        materialService.updateById(m0);
        return R.ok().put("material", m0);
    }

    @PostMapping("/outbound")
    @Transactional(rollbackFor = Exception.class)
    @AuditLog(module = "material", action = "admin_material_outbound")
    public R outbound(@RequestBody Map<String, Object> body) {
        Integer materialId = body != null && body.get("material_id") != null ? ((Number) body.get("material_id")).intValue() : null;
        if (materialId == null) {
            return R.error("原材料id不能为空");
        }
        BigDecimal quantity = body != null && body.get("quantity") != null ? new BigDecimal(body.get("quantity").toString()) : null;
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
            return R.error("出库数量必须大于0");
        }
        Integer adminId = (Integer) request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        Material m0 = materialService.getById(materialId);
        if (m0 == null) {
            return R.error("原材料不存在");
        }
        R shopErr = assertMaterialInShop(m0, AdminShopRequest.getResolvedShopId(request));
        if (shopErr != null) {
            return shopErr;
        }
        BigDecimal currentStock = m0.getStock() != null ? m0.getStock() : BigDecimal.ZERO;
        if (currentStock.compareTo(quantity) < 0) {
            return R.error("库存不足：当前可用 " + currentStock.stripTrailingZeros().toPlainString()
                    + (m0.getUnit() != null ? " " + m0.getUnit() : ""));
        }
        StockOut out = new StockOut();
        out.setMaterial_id(materialId);
        out.setQuantity(quantity);
        out.setReason((String) (body != null && body.get("reason") != null ? body.get("reason") : "consume"));
        out.setRemark((String) (body != null ? body.get("remark") : null));
        out.setOperator_id(adminId);
        out.setShop_id(AdminShopRequest.getResolvedShopId(request));
        stockOutService.save(out);
        m0.setStock(currentStock.subtract(quantity));
        materialService.updateById(m0);
        return R.ok().put("material", m0);
    }

    /**
     * 盘点校核：按实盘数量自动计算盘盈/盘亏并写入入库或出库流水。
     */
    @PostMapping("/stocktake")
    @Transactional(rollbackFor = Exception.class)
    @AuditLog(module = "material", action = "admin_material_stocktake")
    public R stocktake(@RequestBody Map<String, Object> body) {
        if (body == null || body.get("material_id") == null || body.get("actual_stock") == null) {
            return R.error("material_id 与 actual_stock 不能为空");
        }
        Integer materialId = ((Number) body.get("material_id")).intValue();
        BigDecimal actualStock = new BigDecimal(body.get("actual_stock").toString().trim());
        if (actualStock.compareTo(BigDecimal.ZERO) < 0) {
            return R.error("实盘库存不能为负数");
        }
        Material m0 = materialService.getById(materialId);
        if (m0 == null) {
            return R.error("原材料不存在");
        }
        Integer sid = AdminShopRequest.getResolvedShopId(request);
        R shopErr = assertMaterialInShop(m0, sid);
        if (shopErr != null) {
            return shopErr;
        }
        BigDecimal currentStock = m0.getStock() != null ? m0.getStock() : BigDecimal.ZERO;
        BigDecimal delta = actualStock.subtract(currentStock);
        Integer adminId = (Integer) request.getAttribute(SysInterceptor.ATTR_ADMIN_ID);
        String rawRemark = body.get("remark") != null ? body.get("remark").toString().trim() : "";
        String remark = rawRemark.isEmpty() ? "库存盘点校核" : rawRemark;

        if (delta.compareTo(BigDecimal.ZERO) > 0) {
            StockIn in = new StockIn();
            in.setMaterial_id(materialId);
            in.setQuantity(delta);
            in.setPrice(m0.getUnit_cost());
            in.setTotal_amount(m0.getUnit_cost() != null ? m0.getUnit_cost().multiply(delta) : null);
            in.setRemark("盘点盘盈：" + remark);
            in.setOperator_id(adminId);
            in.setShop_id(sid);
            stockInService.save(in);
        } else if (delta.compareTo(BigDecimal.ZERO) < 0) {
            StockOut out = new StockOut();
            out.setMaterial_id(materialId);
            out.setQuantity(delta.abs());
            out.setReason("stocktake_loss");
            out.setRemark("盘点盘亏：" + remark);
            out.setOperator_id(adminId);
            out.setShop_id(sid);
            stockOutService.save(out);
        }
        m0.setStock(actualStock);
        materialService.updateById(m0);
        return R.ok()
                .put("material", m0)
                .put("previousStock", currentStock)
                .put("actualStock", actualStock)
                .put("delta", delta);
    }

    /**
     * 合并查询原材料入库/出库流水，按时间倒序返回。
     */
    @GetMapping("/ledger")
    public R ledger(
            @RequestParam(required = false) Integer materialId,
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "50") int limit) {
        Integer sid = AdminShopRequest.getResolvedShopId(request);
        int boundedLimit = Math.min(Math.max(limit, 1), 200);
        String normType = type == null ? "" : type.trim().toUpperCase();

        QueryWrapper<Material> mq = new QueryWrapper<>();
        if (sid != null) {
            mq.eq("shop_id", sid);
        }
        Map<Integer, Material> materialMap = new HashMap<>();
        for (Material m : materialService.list(mq)) {
            materialMap.put(m.getId(), m);
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        if (normType.isEmpty() || "IN".equals(normType)) {
            QueryWrapper<StockIn> iq = new QueryWrapper<>();
            if (sid != null) {
                iq.eq("shop_id", sid);
            }
            if (materialId != null) {
                iq.eq("material_id", materialId);
            }
            iq.orderByDesc("id").last("LIMIT " + boundedLimit);
            for (StockIn in : stockInService.list(iq)) {
                Material m = materialMap.get(in.getMaterial_id());
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", in.getId());
                row.put("type", "IN");
                row.put("materialId", in.getMaterial_id());
                row.put("materialName", m != null ? m.getName() : ("原料 #" + in.getMaterial_id()));
                row.put("unit", m != null ? m.getUnit() : "");
                row.put("quantity", in.getQuantity());
                row.put("price", in.getPrice());
                row.put("totalAmount", in.getTotal_amount());
                row.put("reason", "inbound");
                row.put("remark", in.getRemark());
                row.put("operatorId", in.getOperator_id());
                row.put("createdAt", in.getCreated_at());
                rows.add(row);
            }
        }
        if (normType.isEmpty() || "OUT".equals(normType)) {
            QueryWrapper<StockOut> oq = new QueryWrapper<>();
            if (sid != null) {
                oq.eq("shop_id", sid);
            }
            if (materialId != null) {
                oq.eq("material_id", materialId);
            }
            oq.orderByDesc("id").last("LIMIT " + boundedLimit);
            for (StockOut out : stockOutService.list(oq)) {
                Material m = materialMap.get(out.getMaterial_id());
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", out.getId());
                row.put("type", "OUT");
                row.put("materialId", out.getMaterial_id());
                row.put("materialName", m != null ? m.getName() : ("原料 #" + out.getMaterial_id()));
                row.put("unit", m != null ? m.getUnit() : "");
                row.put("quantity", out.getQuantity());
                row.put("price", m != null ? m.getUnit_cost() : null);
                row.put("totalAmount", null);
                row.put("reason", out.getReason());
                row.put("remark", out.getRemark());
                row.put("operatorId", out.getOperator_id());
                row.put("createdAt", out.getCreated_at());
                rows.add(row);
            }
        }

        rows.sort(Comparator.comparing((Map<String, Object> r) -> {
            Object d = r.get("createdAt");
            return d instanceof Date ? ((Date) d).getTime() : 0L;
        }).reversed());
        if (rows.size() > boundedLimit) {
            rows = new ArrayList<>(rows.subList(0, boundedLimit));
        }
        return R.ok().put("list", rows).put("total", rows.size());
    }

    @GetMapping("/alert")
    public R alert() {
        Integer sid = AdminShopRequest.getResolvedShopId(request);
        QueryWrapper<Material> q = new QueryWrapper<Material>()
                .apply("alert_threshold IS NOT NULL AND stock <= alert_threshold");
        if (sid != null) {
            q.eq("shop_id", sid);
        }
        List<Material> list = materialService.list(q);
        return R.ok().put("list", list);
    }

    private R assertMaterialInShop(Material m, Integer sid) {
        if (sid == null || m == null) {
            return null;
        }
        if (m.getShop_id() != null && !m.getShop_id().equals(sid)) {
            return R.error(4003, "原料不属于当前门店");
        }
        return null;
    }
}
