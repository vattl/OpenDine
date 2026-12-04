CREATE TABLE IF NOT EXISTS v2_saas_staff_shift (
    proposal_id VARCHAR(64) NOT NULL,
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    start_ms BIGINT NOT NULL,
    end_ms BIGINT NOT NULL,
    job VARCHAR(80) NOT NULL,
    created_by BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (proposal_id),
    KEY ix_staff_shift_member_window (tenant_id, member_id, start_ms, end_ms),
    KEY ix_staff_shift_store_time (tenant_id, store_id, start_ms)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO t_permission (permission_code, permission_name, module, remark, sort_order)
SELECT 'operations:staff:schedule', '安排门店班次', 'operations', '按授权门店为已绑定成员排班', 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_permission WHERE permission_code='operations:staff:schedule');
