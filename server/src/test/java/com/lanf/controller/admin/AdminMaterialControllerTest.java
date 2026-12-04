package com.lanf.controller.admin;

import com.lanf.entity.Material;
import com.lanf.entity.R;
import com.lanf.entity.StockIn;
import com.lanf.entity.StockOut;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.inventory.entity.InventoryPurchase;
import com.lanf.inventory.entity.InventorySupplier;
import com.lanf.inventory.entity.InventoryWarehouse;
import com.lanf.inventory.mapper.InventoryPurchaseMapper;
import com.lanf.inventory.mapper.InventorySupplierMapper;
import com.lanf.inventory.mapper.InventoryWarehouseMapper;
import com.lanf.inventory.service.InventoryService;
import com.lanf.mapper.MaterialMapper;
import com.lanf.mapper.StockInMapper;
import com.lanf.service.IMaterialService;
import com.lanf.service.IStockInService;
import com.lanf.service.IStockOutService;
import com.lanf.util.AdminShopRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminMaterialControllerTest {

    private AdminMaterialController controller;
    private IMaterialService materialService;
    private IStockInService stockInService;
    private IStockOutService stockOutService;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        controller = new AdminMaterialController();
        materialService = mock(IMaterialService.class);
        stockInService = mock(IStockInService.class);
        stockOutService = mock(IStockOutService.class);
        request = new MockHttpServletRequest();
        request.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID, 1);
        request.setAttribute(SysInterceptor.ATTR_ADMIN_ID, 7);

        ReflectionTestUtils.setField(controller, "materialService", materialService);
        ReflectionTestUtils.setField(controller, "stockInService", stockInService);
        ReflectionTestUtils.setField(controller, "stockOutService", stockOutService);
        ReflectionTestUtils.setField(controller, "request", request);
    }

    private Material sampleMaterial(int id, String stock, String unitCost) {
        Material m = new Material();
        m.setId(id);
        m.setShop_id(1);
        m.setName("鲜切肥牛卷");
        m.setUnit("kg");
        m.setStock(new BigDecimal(stock));
        m.setUnit_cost(new BigDecimal(unitCost));
        m.setAlert_threshold(new BigDecimal("10"));
        return m;
    }

    @Test
    void inboundUpdatesStockAndMovingWeightedAverageCost() {
        Material m = sampleMaterial(10, "10", "50.0000");
        when(materialService.getById(10)).thenReturn(m);

        Map<String, Object> body = new HashMap<>();
        body.put("material_id", 10);
        body.put("quantity", "10");
        body.put("price", "70");
        body.put("remark", "采购补货");

        R res = controller.inbound(body);
        assertEquals(0, res.get("code"));
        assertEquals(new BigDecimal("20"), m.getStock());
        assertEquals(new BigDecimal("60.0000"), m.getUnit_cost());
        verify(stockInService).save(any(StockIn.class));
        verify(materialService).updateById(m);
    }

    @Test
    void outboundRejectsInsufficientStock() {
        Material m = sampleMaterial(10, "5", "50.0000");
        when(materialService.getById(10)).thenReturn(m);

        Map<String, Object> body = new HashMap<>();
        body.put("material_id", 10);
        body.put("quantity", "8");
        body.put("reason", "consume");

        R res = controller.outbound(body);
        assertNotEquals(0, res.get("code"));
        assertEquals(new BigDecimal("5"), m.getStock());
        verify(stockOutService, never()).save(any(StockOut.class));
    }

    @Test
    void stocktakeLossWritesStockOutAndUpdatesStock() {
        Material m = sampleMaterial(10, "10", "50.0000");
        when(materialService.getById(10)).thenReturn(m);

        Map<String, Object> body = new HashMap<>();
        body.put("material_id", 10);
        body.put("actual_stock", "8.5");
        body.put("remark", "晚班日盘");

        R res = controller.stocktake(body);
        assertEquals(0, res.get("code"));
        assertEquals(new BigDecimal("8.5"), m.getStock());
        assertEquals(new BigDecimal("-1.5"), res.get("delta"));

        ArgumentCaptor<StockOut> captor = ArgumentCaptor.forClass(StockOut.class);
        verify(stockOutService).save(captor.capture());
        assertEquals(new BigDecimal("1.5"), captor.getValue().getQuantity());
        assertEquals("stocktake_loss", captor.getValue().getReason());
    }

    @Test
    void ledgerMergesInboundAndOutboundSortedDesc() {
        Material m = sampleMaterial(10, "10", "56.0000");
        when(materialService.list(any())).thenReturn(Collections.singletonList(m));

        StockIn in = new StockIn();
        in.setId(1L);
        in.setMaterial_id(10);
        in.setQuantity(new BigDecimal("10"));
        in.setPrice(new BigDecimal("56"));
        in.setCreated_at(new Date(1000L));
        when(stockInService.list(any())).thenReturn(Collections.singletonList(in));

        StockOut out = new StockOut();
        out.setId(2L);
        out.setMaterial_id(10);
        out.setQuantity(new BigDecimal("3"));
        out.setReason("consume");
        out.setCreated_at(new Date(2000L));
        when(stockOutService.list(any())).thenReturn(Collections.singletonList(out));

        R res = controller.ledger(10, null, 20);
        assertEquals(0, res.get("code"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) res.get("list");
        assertEquals(2, rows.size());
        assertEquals("OUT", rows.get(0).get("type"));
        assertEquals("IN", rows.get(1).get("type"));
        assertEquals("鲜切肥牛卷", rows.get(0).get("materialName"));
    }

    @Test
    void purchaseReceiveSyncsMaterialStockCostAndStockInLedger() {
        InventoryService invService = new InventoryService();
        InventoryPurchaseMapper purchaseMapper = mock(InventoryPurchaseMapper.class);
        InventoryWarehouseMapper warehouseMapper = mock(InventoryWarehouseMapper.class);
        InventorySupplierMapper supplierMapper = mock(InventorySupplierMapper.class);
        MaterialMapper materialMapper = mock(MaterialMapper.class);
        StockInMapper stockInMapper = mock(StockInMapper.class);

        ReflectionTestUtils.setField(invService, "purchaseMapper", purchaseMapper);
        ReflectionTestUtils.setField(invService, "warehouseMapper", warehouseMapper);
        ReflectionTestUtils.setField(invService, "supplierMapper", supplierMapper);
        ReflectionTestUtils.setField(invService, "materialMapper", materialMapper);
        ReflectionTestUtils.setField(invService, "stockInMapper", stockInMapper);
        ReflectionTestUtils.setField(invService, "objectMapper", new ObjectMapper());

        InventoryPurchase p = new InventoryPurchase();
        p.setId(88L);
        p.setShop_id(1);
        p.setSupplier_id(2L);
        p.setWarehouse_id(3L);
        p.setStatus(InventoryService.PUR_APPROVED);
        p.setItems_json("[{\"materialId\":10,\"qty\":10,\"unit\":\"kg\",\"price\":60}]");
        p.setAudit_json("[{\"action\":\"create\",\"fromStatus\":null,\"toStatus\":\"PENDING_REVIEW\",\"adminId\":7}]");

        InventoryWarehouse wh = new InventoryWarehouse();
        wh.setId(3L);
        wh.setShop_id(1);
        InventorySupplier sup = new InventorySupplier();
        sup.setId(2L);
        sup.setShop_id(1);
        Material mat = sampleMaterial(10, "10", "40.0000");

        when(purchaseMapper.lock(1, 88L)).thenReturn(p);
        when(warehouseMapper.selectById(3L)).thenReturn(wh);
        when(supplierMapper.selectById(2L)).thenReturn(sup);
        when(materialMapper.selectById(10)).thenReturn(mat);
        when(purchaseMapper.credit(anyInt(), anyLong(), anyInt(), any(), any(), anyLong(), anyInt())).thenReturn(1);
        when(purchaseMapper.updateById(any())).thenReturn(1);

        Map<String, Object> result = invService.updatePurchase(1, 88L, Collections.singletonMap("action", "receive"), 7);
        assertEquals(InventoryService.PUR_RECEIVED, result.get("status"));
        assertEquals(new BigDecimal("600.00"), result.get("totalAmount"));
        assertEquals(new BigDecimal("20"), mat.getStock());
        assertEquals(new BigDecimal("50.0000"), mat.getUnit_cost());
        verify(materialMapper).updateById(mat);
        verify(stockInMapper).insert(any(StockIn.class));
        assertNotNull(result.get("items"));
    }
}
