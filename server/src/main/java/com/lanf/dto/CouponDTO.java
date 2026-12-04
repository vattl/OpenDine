package com.lanf.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.util.Date;


@Data
public class CouponDTO {
    private Long id;
    private String coupon_name;
    private String coupon_type;
    private BigDecimal discount_value;
    private BigDecimal min_amount;
    private String apply_dining_type;
    private String description;
    private Date start_time;
    private Date end_time;
    private Integer stock;
    private Integer validity_time;
    private Integer center_visible;
    private Integer per_user_limit;
    private Integer received_count;
    private Boolean has_received; // 是否已达限领上限
    private String claim_condition_type;
    private Integer claim_condition_value;
    private String claim_condition_label;
    private Boolean eligible; // 当前用户是否满足领取条件
    private String ineligible_reason;
    private String guide_action; // none / bind_phone / edit_profile / order / invite
    private Integer current_progress;
    private Integer target_progress;
    private Boolean has_dish_limit; // 是否仅限部分指定菜品可用
    private Boolean has_shop_limit; // 是否限制指定门店可用
}