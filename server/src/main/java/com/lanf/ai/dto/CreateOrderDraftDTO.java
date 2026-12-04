package com.lanf.ai.dto;

import lombok.Data;

import java.util.List;

@Data
public class CreateOrderDraftDTO {
    private String plan_id;
    private String session_id;
    private String table_number;
    /** 用餐方式：dine_in / take_out 或 堂食 / 打包（可选，默认跟随会话） */
    private String dining_mode;
    private String openid;
    /** 用户在方案卡片上调整后的菜品及数量（可选；服务端强制按真实在售菜单重算单价与总价） */
    private List<MealLineItemDTO> items;
}
