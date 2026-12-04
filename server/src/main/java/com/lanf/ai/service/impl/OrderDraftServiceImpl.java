package com.lanf.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.ai.dto.AiMenuSnapshotDTO;
import com.lanf.ai.dto.AiMenuSnapshotDTO.AiMenuItemDTO;
import com.lanf.ai.dto.CreateOrderDraftDTO;
import com.lanf.ai.dto.MealLineItemDTO;
import com.lanf.ai.dto.SubmitAiOrderDTO;
import com.lanf.ai.entity.DiningSession;
import com.lanf.ai.entity.MealPlan;
import com.lanf.ai.entity.OrderDraft;
import com.lanf.ai.mapper.DiningSessionMapper;
import com.lanf.ai.mapper.MealPlanMapper;
import com.lanf.ai.mapper.OrderDraftMapper;
import com.lanf.ai.service.IAiMenuAdapterService;
import com.lanf.ai.service.IOrderDraftService;
import com.lanf.common.ApiException;
import com.lanf.entity.Order;
import com.lanf.entity.OrderDetail;
import com.lanf.payment.support.PaymentOrderNoUtil;
import com.lanf.service.IOrderService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class OrderDraftServiceImpl implements IOrderDraftService {
    @Autowired private com.lanf.ai.service.AiOrderOrigin origins;
    @Autowired @org.springframework.context.annotation.Lazy private com.lanf.controller.OrderController orders;

    @Autowired
    private OrderDraftMapper draftMapper;

    @Autowired
    private MealPlanMapper mealPlanMapper;

    @Autowired
    private DiningSessionMapper sessionMapper;

    @Autowired
    private IAiMenuAdapterService menuAdapterService;

    @Autowired
    private IOrderService orderService;

    @Autowired
    private com.lanf.service.ITableService tableService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrderDraft createDraft(CreateOrderDraftDTO dto) {
        if (dto == null || dto.getPlan_id() == null) {
            throw new ApiException(400, "BAD_REQUEST", "方案ID不能为空");
        }
        String actor = origins.actor(dto.getOpenid());
        MealPlan plan = mealPlanMapper.selectOne(new QueryWrapper<MealPlan>().eq("plan_id", dto.getPlan_id()));
        if (plan == null) {
            throw new ApiException(404,"RESOURCE_NOT_FOUND","未找到相应记录");
        }

        origins.require("session",plan.getSession_id());
        DiningSession session = sessionMapper.selectOne(new QueryWrapper<DiningSession>().eq("session_id", plan.getSession_id()));
        if (session == null || session.getShop_id() == null || session.getTable_number() == null
                || session.getExpires_at() == null || !session.getExpires_at().after(new Date()))
            throw new ApiException(404,"RESOURCE_NOT_FOUND","未找到相应记录");
        int shopId = session.getShop_id();
        String requestedMode = dto.getDining_mode() != null ? dto.getDining_mode().trim() : session.getDining_mode();
        boolean isTakeOut = "take_out".equalsIgnoreCase(requestedMode) || "打包".equals(requestedMode);
        String tableNumber = isTakeOut ? "666" : session.getTable_number();
        if (!isTakeOut && dto.getTable_number() != null && !dto.getTable_number().trim().isEmpty()
                && !tableNumber.equals(dto.getTable_number().trim())) {
            throw new ApiException(409, "TABLE_CHANGED", "桌台与会话不一致");
        }

        String menuVersion = plan.getMenu_version();
        int priceTotalFen = plan.getPrice_total_fen() != null ? plan.getPrice_total_fen() : 0;
        String itemsSnapshotJson = plan.getLine_items_json();

        // 若用户在方案卡片上调整了份数或删除了菜品，强制基于门店最新在售菜单在服务端重算单价与总价
        if (dto.getItems() != null && !dto.getItems().isEmpty()) {
            AiMenuSnapshotDTO menuSnapshot = menuAdapterService.getStoreMenuSnapshot(shopId);
            if (menuSnapshot == null || menuSnapshot.getMenu_version() == null || menuSnapshot.getItems() == null) {
                throw new ApiException(503, "UPSTREAM_UNAVAILABLE", "无法读取门店在售菜单，请稍后重试");
            }
            Map<Integer, AiMenuItemDTO> menuMap = new HashMap<>();
            for (AiMenuItemDTO m : menuSnapshot.getItems()) {
                if (m != null && m.getDish_id() != null) {
                    menuMap.put(m.getDish_id(), m);
                }
            }
            List<MealLineItemDTO> rebuilt = new ArrayList<>();
            long sumFen = 0;
            for (MealLineItemDTO reqItem : dto.getItems()) {
                if (reqItem == null || reqItem.getDish_id() == null || reqItem.getQuantity() == null || reqItem.getQuantity() <= 0) {
                    continue;
                }
                AiMenuItemDTO current = menuMap.get(reqItem.getDish_id());
                if (current == null || !Boolean.TRUE.equals(current.getActive()) || Boolean.TRUE.equals(current.getSold_out())) {
                    throw new ApiException(409, "OUT_OF_STOCK", "所选菜品已下架或售罄，请重新生成方案");
                }
                int qty = Math.min(99, reqItem.getQuantity());
                if (current.getStock() != null && current.getStock() >= 0 && current.getStock() < qty) {
                    throw new ApiException(409, "OUT_OF_STOCK", "菜品「" + current.getName() + "」库存不足");
                }
                int unitFen = current.getPrice_fen() != null ? current.getPrice_fen() : 0;
                int subFen = unitFen * qty;
                MealLineItemDTO line = new MealLineItemDTO();
                line.setDish_id(current.getDish_id());
                line.setName(current.getName());
                line.setImage(current.getImage());
                line.setUnit(current.getUnit() != null ? current.getUnit() : "份");
                line.setQuantity(qty);
                line.setUnit_price_fen(unitFen);
                line.setSubtotal_fen(subFen);
                line.setSpice_level(reqItem.getSpice_level());
                line.setKitchen_note(reqItem.getKitchen_note());
                line.setAllocated_to(reqItem.getAllocated_to());
                line.setReason(reqItem.getReason());
                rebuilt.add(line);
                sumFen += subFen;
            }
            if (rebuilt.isEmpty()) {
                throw new ApiException(400, "EMPTY_ITEMS", "请至少保留一道有效菜品后再下单");
            }
            try {
                itemsSnapshotJson = objectMapper.writeValueAsString(rebuilt);
            } catch (Exception ex) {
                throw new ApiException(500, "SERIALIZE_ERROR", "保存餐单快照失败");
            }
            priceTotalFen = (int) sumFen;
            menuVersion = menuSnapshot.getMenu_version();
        }

        String draftId = "draft_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        OrderDraft draft = new OrderDraft();
        draft.setDraft_id(draftId);
        draft.setPlan_id(plan.getPlan_id());
        draft.setSession_id(plan.getSession_id());
        draft.setShop_id(shopId);
        draft.setTable_number(tableNumber);
        draft.setOpenid(actor);
        draft.setMenu_version(menuVersion);
        draft.setPrice_total_fen(priceTotalFen);
        draft.setItems_snapshot_json(itemsSnapshotJson);
        draft.setValidation_status("PENDING");

        // 草稿 5 分钟有效
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.MINUTE, 5);
        draft.setExpires_at(cal.getTime());
        draft.setCreated_at(new Date());
        draft.setUpdated_at(new Date());

        if (draftMapper.insert(draft) != 1) throw new IllegalStateException("保存草稿失败");
        origins.record("draft",draftId);
        return draft;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrderDraft validateDraft(String draftId) {
        OrderDraft draft = ownedDraft(draftId);
        if (draft.getFormal_order_no() != null) return draft;
        return validateOwned(draft);
    }

    private OrderDraft ownedDraft(String draftId) {
        origins.require("draft",draftId);
        OrderDraft draft = draftMapper.selectOne(new QueryWrapper<OrderDraft>().eq("draft_id",draftId).last("FOR UPDATE"));
        if (draft == null) throw new ApiException(404,"RESOURCE_NOT_FOUND","未找到相应记录");
        origins.require("session",draft.getSession_id());
        return draft;
    }

    private OrderDraft validateOwned(OrderDraft draft) {
        if (draft.getExpires_at() != null && draft.getExpires_at().before(new Date())) {
            draft.setValidation_status("EXPIRED");
            draft.setUpdated_at(new Date());
            draftMapper.updateById(draft);
            return draft;
        }

        // 读取最新菜单快照
        AiMenuSnapshotDTO menuSnapshot = menuAdapterService.getStoreMenuSnapshot(draft.getShop_id());
        if (menuSnapshot == null || menuSnapshot.getMenu_version() == null) {
            draft.setValidation_status("UPSTREAM_UNAVAILABLE");
            draft.setUpdated_at(new Date());
            draftMapper.updateById(draft);
            return draft;
        }

        // 1. 校准菜单版本 Hash 是否发生变动
        if (!menuSnapshot.getMenu_version().equals(draft.getMenu_version())) {
            draft.setValidation_status("PRICE_CHANGED");
            draft.setUpdated_at(new Date());
            draftMapper.updateById(draft);
            return draft;
        }

        // 2. 校准具体菜品在售状态与库存充足度
        Map<Integer, AiMenuItemDTO> itemMap = new HashMap<>();
        for (AiMenuItemDTO m : menuSnapshot.getItems()) {
            itemMap.put(m.getDish_id(), m);
        }

        try {
            List<MealLineItemDTO> items = objectMapper.readValue(draft.getItems_snapshot_json(),
                    new TypeReference<List<MealLineItemDTO>>() {});

            if (items == null || items.isEmpty()) throw new IllegalArgumentException("空餐单");
            long totalFen = 0;
            for (MealLineItemDTO item : items) {
                if (item.getQuantity() == null || item.getQuantity() <= 0) throw new IllegalArgumentException("数量错误");
                AiMenuItemDTO current = itemMap.get(item.getDish_id());
                if (current == null || !Boolean.TRUE.equals(current.getActive()) || Boolean.TRUE.equals(current.getSold_out())) {
                    draft.setValidation_status("OUT_OF_STOCK");
                    draft.setUpdated_at(new Date());
                    draftMapper.updateById(draft);
                    return draft;
                }
                if (current.getPrice_fen() == null || !current.getPrice_fen().equals(item.getUnit_price_fen())
                        || item.getSubtotal_fen() == null || item.getSubtotal_fen() != (long)current.getPrice_fen()*item.getQuantity()) {
                    draft.setValidation_status("PRICE_CHANGED");
                    draftMapper.updateById(draft);
                    return draft;
                }
                totalFen += item.getSubtotal_fen();
                if (current.getStock() != null && current.getStock() >= 0 && current.getStock() < item.getQuantity()) {
                    draft.setValidation_status("OUT_OF_STOCK");
                    draft.setUpdated_at(new Date());
                    draftMapper.updateById(draft);
                    return draft;
                }
            }
            if (draft.getPrice_total_fen() == null || totalFen != draft.getPrice_total_fen())
                throw new IllegalArgumentException("总额不匹配");
        } catch (Exception e) {
            throw new ApiException(409,"INVALID_DRAFT","菜品快照无效，请重新生成方案");
        }

        draft.setValidation_status("PASSED");
        draft.setUpdated_at(new Date());
        draftMapper.updateById(draft);
        return draft;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Order submitOrder(SubmitAiOrderDTO dto) {
        if (dto == null || dto.getDraft_id() == null) {
            throw new ApiException(400, "BAD_REQUEST", "草稿ID不能为空");
        }
        if (dto.getIdempotency_key() == null || dto.getIdempotency_key().trim().isEmpty()) {
            throw new ApiException(400, "IDEMPOTENCY_KEY_REQUIRED", "下单必须携带幂等键 (idempotency_key)");
        }

        String actor = origins.actor(dto.getOpenid());
        OrderDraft draft = ownedDraft(dto.getDraft_id());
        if (draft.getFormal_order_no() != null) {
            if (!dto.getIdempotency_key().equals(draft.getIdempotency_key()))
                throw new ApiException(409,"DRAFT_ALREADY_SUBMITTED","草稿已提交");
            return receipt(draft.getFormal_order_no(), actor);
        }
        if (draftMapper.selectCount(new QueryWrapper<OrderDraft>().eq("idempotency_key",dto.getIdempotency_key())) > 0)
            throw new ApiException(409,"IDEMPOTENCY_KEY_USED","请更换幂等键");
        validateOwned(draft);
        if (!"PASSED".equals(draft.getValidation_status()))
            throw new ApiException(409,"ORDER_VALIDATION_FAILED","草稿已过期或菜品价格库存已变动");
        if (dto.getTable_number() != null && !draft.getTable_number().equals(dto.getTable_number()))
            throw new ApiException(409,"TABLE_CHANGED","桌台与草稿不一致");
        String mode = dto.getDineInOrTakeOut() == null ? "堂食" : dto.getDineInOrTakeOut();
        if (!"堂食".equals(mode) && !"打包".equals(mode)) throw new ApiException(400,"INVALID_MODE","请选择堂食或打包");

        if ("堂食".equals(mode)) {
            com.lanf.entity.Table table = tableService.getOne(new QueryWrapper<com.lanf.entity.Table>()
                    .eq("shop_id",draft.getShop_id()).eq("number",draft.getTable_number()).last("LIMIT 1 FOR UPDATE"));
            if (table == null || !Integer.valueOf(0).equals(table.getStatus())
                    || (table.getOrder_no() != null && !table.getOrder_no().trim().isEmpty()))
                throw new ApiException(409,"TABLE_UNAVAILABLE","桌台不可开单，已有餐次请使用加入码加菜");
        }
        com.lanf.dto.OrderDTO command = new com.lanf.dto.OrderDTO();
        command.setOrder_no(PaymentOrderNoUtil.generateOrderNo());
        command.setShop_id(draft.getShop_id());
        command.setOpenid(actor);
        command.setTable_number("打包".equals(mode) ? "666" : draft.getTable_number());
        command.setDineInOrTakeOut(mode);
        command.setRemark(dto.getRemark());
        command.setSett_amount(draft.getPrice_total_fen() != null ? draft.getPrice_total_fen() / 100.0 : 0.0);
        int partySize = 1;
        if (sessionMapper != null && draft.getSession_id() != null) {
            DiningSession linkedSession = sessionMapper.selectOne(new QueryWrapper<DiningSession>().eq("session_id", draft.getSession_id()));
            if (linkedSession != null && linkedSession.getParty_size() != null && linkedSession.getParty_size() > 0) {
                partySize = linkedSession.getParty_size();
            }
        }
        command.setNumber_of_diners(String.valueOf(partySize));
        List<OrderDetail> lines = new ArrayList<>();
        try {
            for (MealLineItemDTO item : objectMapper.readValue(draft.getItems_snapshot_json(),new TypeReference<List<MealLineItemDTO>>() {})) {
                OrderDetail line = new OrderDetail();
                line.setDish_id(item.getDish_id());
                line.setName(item.getName());
                line.setImage(item.getImage());
                line.setUnit(item.getUnit());
                line.setQuantity(String.valueOf(item.getQuantity()));
                line.setTotal_price(item.getSubtotal_fen()/100.0);
                line.setSelectedSpicy(item.getSpice_level());
                line.setRemark(item.getKitchen_note());
                lines.add(line);
            }
        } catch (java.io.IOException ex) { throw new ApiException(409,"INVALID_DRAFT","菜品快照无效"); }
        command.setGoods_list(lines);
        com.lanf.entity.R result = orders.createAiDraft(command,com.lanf.service.OrderRecordOrigin.currentRequest());
        if (!Integer.valueOf(0).equals(result.get("code")) || command.getId()==null || !draft.getShop_id().equals(command.getShop_id()))
            throw new ApiException(409,"ORDER_NOT_CREATED","订单未创建，请重新确认餐次");
        draft.setFormal_order_no(command.getOrder_no());
        draft.setValidation_status("CONFIRMED");
        draft.setIdempotency_key(dto.getIdempotency_key());
        draft.setUpdated_at(new Date());
        if (draftMapper.updateById(draft) != 1) throw new IllegalStateException("更新草稿失败");
        return receipt(command.getOrder_no(),actor);
    }

    private Order receipt(String no,String actor) {
        Order order = orderService.getOne(com.lanf.service.OrderRecordOrigin.scoped(actor)
                .eq("order_no",no).select("id","order_no","sett_amount","transac_status","table_number","shop_id","dineInOrTakeOut"));
        if (order == null) throw new ApiException(404,"RESOURCE_NOT_FOUND","未找到相应记录");
        return order;
    }
}
