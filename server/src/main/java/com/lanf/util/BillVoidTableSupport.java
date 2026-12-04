package com.lanf.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;

/**
 * 探测并确保账单作废与数据一致性基座表结构就绪 (t_order_void, t_order_void_step, t_financial_adjustment)
 */
@Slf4j
@Component
public class BillVoidTableSupport {

    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    private volatile boolean initialized = false;

    @PostConstruct
    public void ensureSchema() {
        if (jdbcTemplate == null || initialized) {
            return;
        }
        try {
            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS `t_order_void` ("
                    + "`id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID', "
                    + "`void_no` VARCHAR(64) NOT NULL COMMENT '作废业务编号（全局唯一）', "
                    + "`order_id` INT NOT NULL COMMENT '原订单主键ID', "
                    + "`order_no` VARCHAR(64) NOT NULL COMMENT '原订单编号', "
                    + "`shop_id` INT NOT NULL COMMENT '门店ID', "
                    + "`status` VARCHAR(32) NOT NULL DEFAULT 'PENDING_CONFIRM' COMMENT '作废状态', "
                    + "`reason` VARCHAR(255) NOT NULL COMMENT '作废原因', "
                    + "`operator_id` INT DEFAULT NULL COMMENT '操作人员ID', "
                    + "`operator_name` VARCHAR(64) DEFAULT NULL COMMENT '操作人员姓名', "
                    + "`order_version` INT NOT NULL DEFAULT 0 COMMENT '发起作废时的订单乐观锁版本', "
                    + "`original_amount_fen` BIGINT NOT NULL DEFAULT 0 COMMENT '原单实收金额(分)', "
                    + "`refund_amount_fen` BIGINT NOT NULL DEFAULT 0 COMMENT '本次应退总金额(分)', "
                    + "`approval_id` BIGINT DEFAULT NULL COMMENT '关联审批记录ID', "
                    + "`approval_info` LONGTEXT DEFAULT NULL COMMENT '审批快照信息', "
                    + "`snapshot_json` LONGTEXT DEFAULT NULL COMMENT '作废前原订单及流水完整快照JSON', "
                    + "`failure_reason` LONGTEXT DEFAULT NULL COMMENT '失败/阻断原因', "
                    + "`completed_at` DATETIME DEFAULT NULL COMMENT '完成作废时间', "
                    + "`created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间', "
                    + "`updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间', "
                    + "PRIMARY KEY (`id`), "
                    + "UNIQUE KEY `uk_void_no` (`void_no`), "
                    + "KEY `idx_order_id` (`order_id`), "
                    + "KEY `idx_order_no` (`order_no`), "
                    + "KEY `idx_shop_status` (`shop_id`, `status`), "
                    + "KEY `idx_created_at` (`created_at`) "
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账单作废工单主表'");

            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS `t_order_void_step` ("
                    + "`id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID', "
                    + "`void_id` BIGINT NOT NULL COMMENT '关联 t_order_void.id', "
                    + "`void_no` VARCHAR(64) NOT NULL COMMENT '作废工单编号', "
                    + "`step_no` INT NOT NULL COMMENT '步骤执行序号', "
                    + "`step_type` VARCHAR(64) NOT NULL COMMENT '步骤类型', "
                    + "`status` VARCHAR(32) NOT NULL DEFAULT 'PENDING' COMMENT '步骤状态', "
                    + "`idempotency_key` VARCHAR(128) NOT NULL COMMENT '步骤唯一幂等键', "
                    + "`target_channel` VARCHAR(32) DEFAULT NULL COMMENT '目标渠道', "
                    + "`amount_fen` BIGINT NOT NULL DEFAULT 0 COMMENT '涉及资金/资产金额(分)', "
                    + "`retry_count` INT NOT NULL DEFAULT 0 COMMENT '重试次数', "
                    + "`out_trade_no` VARCHAR(64) DEFAULT NULL COMMENT '原外部交易流水号', "
                    + "`out_refund_no` VARCHAR(64) DEFAULT NULL COMMENT '外部退款编号/批次号', "
                    + "`result_json` TEXT DEFAULT NULL COMMENT '执行结果快照JSON', "
                    + "`error_message` LONGTEXT DEFAULT NULL COMMENT '错误信息', "
                    + "`executed_at` DATETIME DEFAULT NULL COMMENT '执行时间', "
                    + "`created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间', "
                    + "`updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间', "
                    + "PRIMARY KEY (`id`), "
                    + "UNIQUE KEY `uk_idempotency_key` (`idempotency_key`), "
                    + "KEY `idx_void_id` (`void_id`), "
                    + "KEY `idx_void_no` (`void_no`), "
                    + "KEY `idx_status` (`status`) "
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账单作废执行步骤明细表'");

            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS `t_financial_adjustment` ("
                    + "`id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID', "
                    + "`adjustment_no` VARCHAR(64) NOT NULL COMMENT '调整业务编号（全局唯一）', "
                    + "`order_id` INT NOT NULL COMMENT '原订单主键ID', "
                    + "`order_no` VARCHAR(64) NOT NULL COMMENT '原订单编号', "
                    + "`shop_id` INT NOT NULL COMMENT '门店ID', "
                    + "`merchant_key` VARCHAR(64) NOT NULL DEFAULT 'ALL' COMMENT '商户号路由键', "
                    + "`original_stat_date` DATE NOT NULL COMMENT '原交易所属营业日', "
                    + "`original_shift_id` INT DEFAULT NULL COMMENT '原交易所属班次ID', "
                    + "`adjusted_stat_date` DATE NOT NULL COMMENT '实际记账/调整营业日', "
                    + "`adjusted_shift_id` INT DEFAULT NULL COMMENT '实际记账班次ID', "
                    + "`drawer_session_id` BIGINT DEFAULT NULL COMMENT '发生现金退款的钱箱会话ID', "
                    + "`channel` VARCHAR(32) NOT NULL COMMENT '调整渠道', "
                    + "`adjustment_type` VARCHAR(32) NOT NULL COMMENT '调整类型', "
                    + "`amount_fen` BIGINT NOT NULL COMMENT '调整金额(分)', "
                    + "`reason` VARCHAR(255) NOT NULL COMMENT '调整原因', "
                    + "`void_no` VARCHAR(64) DEFAULT NULL COMMENT '关联作废工单号', "
                    + "`source_ledger_id` BIGINT DEFAULT NULL COMMENT '关联原收支流水ID', "
                    + "`adjustment_ledger_id` BIGINT DEFAULT NULL COMMENT '生成的调整收支流水ID', "
                    + "`created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间', "
                    + "PRIMARY KEY (`id`), "
                    + "UNIQUE KEY `uk_adjustment_no` (`adjustment_no`), "
                    + "KEY `idx_shop_stat_date` (`shop_id`, `adjusted_stat_date`), "
                    + "KEY `idx_order_no` (`order_no`), "
                    + "KEY `idx_void_no` (`void_no`) "
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账务跨期调整记录表'");

            // 升级已有列为 LONGTEXT，避免错误日志超过 500 字符发生 Data truncation
            try {
                jdbcTemplate.execute("ALTER TABLE `t_order_void` MODIFY COLUMN `failure_reason` LONGTEXT DEFAULT NULL COMMENT '失败/阻断原因'");
            } catch (Exception ignored) {}
            try {
                jdbcTemplate.execute("ALTER TABLE `t_order_void_step` MODIFY COLUMN `error_message` LONGTEXT DEFAULT NULL COMMENT '错误信息'");
            } catch (Exception ignored) {}

            initialized = true;
            log.info("BillVoidTableSupport: t_order_void, t_order_void_step, t_financial_adjustment ensureSchema PASS");
        } catch (Exception ex) {
            log.warn("BillVoidTableSupport: ensureSchema error (if DDL permissions restricted, run V069 manually): {}", ex.getMessage());
        }
    }
}
