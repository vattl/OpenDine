package com.lanf.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;

/**
 * 探测并确保 t_combo 表结构包含 shop_id 列与复合唯一键 uk_combo_dish_shop。
 */
@Slf4j
@Component
public class ComboTableSupport {

    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    private volatile boolean shopIdColumnPresent = true;

    @PostConstruct
    public void ensureSchema() {
        if (jdbcTemplate == null) {
            return;
        }
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                            + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_combo' AND COLUMN_NAME = 'shop_id'",
                    Integer.class);
            if (count == null || count == 0) {
                log.info("Detected missing shop_id on t_combo, executing additive DDL...");
                jdbcTemplate.execute(
                        "ALTER TABLE `t_combo` ADD COLUMN `shop_id` INT NOT NULL DEFAULT 0 COMMENT '门店ID，0表示总部默认模板' AFTER `dish_id`");
            }
            shopIdColumnPresent = true;
        } catch (Exception e) {
            log.warn("ensureSchema shop_id for t_combo check/ddl skipped: {}", e.getMessage());
            try {
                Integer count = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_combo' AND COLUMN_NAME = 'shop_id'",
                        Integer.class);
                shopIdColumnPresent = (count != null && count > 0);
            } catch (Exception ignored) {
                shopIdColumnPresent = false;
            }
        }

        // 索引平滑升级：uk_combo_dish -> uk_combo_dish_shop
        try {
            Integer ukDishCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS "
                            + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_combo' AND INDEX_NAME = 'uk_combo_dish'",
                    Integer.class);
            if (ukDishCount != null && ukDishCount > 0) {
                jdbcTemplate.execute("ALTER TABLE `t_combo` DROP INDEX `uk_combo_dish`");
            }
            Integer ukDishShopCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS "
                            + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_combo' AND INDEX_NAME = 'uk_combo_dish_shop'",
                    Integer.class);
            if (ukDishShopCount == null || ukDishShopCount == 0) {
                jdbcTemplate.execute("ALTER TABLE `t_combo` ADD UNIQUE KEY `uk_combo_dish_shop` (`dish_id`, `shop_id`)");
            }
            Integer idxShopCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS "
                            + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_combo' AND INDEX_NAME = 'idx_combo_shop'",
                    Integer.class);
            if (idxShopCount == null || idxShopCount == 0) {
                jdbcTemplate.execute("ALTER TABLE `t_combo` ADD INDEX `idx_combo_shop` (`shop_id`)");
            }
        } catch (Exception e) {
            log.warn("ensureSchema index migration for t_combo skipped: {}", e.getMessage());
        }
    }

    public boolean hasShopIdColumn() {
        return shopIdColumnPresent;
    }

    public void setShopIdColumnPresent(boolean present) {
        this.shopIdColumnPresent = present;
    }
}
