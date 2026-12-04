-- Add recommend_tag support on t_dish and per-shop override on t_dish_shop
ALTER TABLE t_dish
    ADD COLUMN recommend_tag VARCHAR(32) NULL COMMENT '推荐标签（非空即展示在小程序点餐侧栏推荐）';

ALTER TABLE t_dish_shop
    ADD COLUMN recommend_tag_override VARCHAR(32) NULL COMMENT '门店覆盖推荐标签（NULL回退总部，空串表示门店取消推荐）';
