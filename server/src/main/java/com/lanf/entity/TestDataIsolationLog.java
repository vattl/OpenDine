package com.lanf.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 测试数据隔离与恢复审计日志实体 (t_test_data_isolation_log)
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("t_test_data_isolation_log")
public class TestDataIsolationLog {

    public static final String ACTION_ISOLATE = "ISOLATE";
    public static final String ACTION_RESTORE = "RESTORE";
    public static final String ACTION_MARK_SINGLE = "MARK_SINGLE";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Integer shop_id;

    private String action_type;

    private Integer operator_id;

    private String operator_name;

    private Integer affected_order_count;

    private Long affected_amount_fen;

    private Long affected_cash_fen;

    private Integer rollback_member_assets;

    private String order_ids_json;

    private String remark;

    private Date created_at;
}
