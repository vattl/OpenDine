ALTER TABLE v2_saas_fact_order ADD COLUMN cost_amount_fen BIGINT NULL,
    ADD COLUMN observed_order_count INT NULL,
    ADD COLUMN close_snapshot_id BIGINT NULL,
    ADD COLUMN close_snapshot_sha VARCHAR(64) NULL;

INSERT INTO t_api_permission (method, path_pattern, permission_code, remark)
SELECT 'POST', '/api/saas/v1/imports/xlsx', 'shop:manage|admin:manage', 'SaaS XLSX 订单导入'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM t_api_permission
    WHERE method = 'POST' AND path_pattern = '/api/saas/v1/imports/xlsx');
