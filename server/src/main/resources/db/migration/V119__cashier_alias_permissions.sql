-- Only register implemented cashier aliases. Resolve their existing V1 permissions by method.
-- The terminal $ distinguishes GET from POST under the unique path-pattern constraint.
-- Preserve locally configured mappings and leave absent source authorities closed.
INSERT INTO t_api_permission (method, path_pattern, permission_code, remark)
SELECT a.alias_method, a.alias_path, p.permission_code, 'V2 cashier alias'
FROM (
  SELECT 'GET' AS alias_method, '/cashier/menu/categories' AS alias_path, 'GET' AS source_method, '/admin/category/listAll' AS source_path
  UNION ALL
  SELECT 'POST', '/cashier/menu/dishes/sale-status', 'POST', '/admin/dish/updateSaleStatus'
  UNION ALL
  SELECT 'GET', '/cashier/menu/combos/by-dish', 'GET', '/admin/combo/getByDishId'
  UNION ALL
  SELECT 'GET', '/cashier/menu/units', 'GET', '/admin/unit/listAll'
  UNION ALL
  SELECT 'GET', '/cashier/table/list$', 'POST', '/admin/table/list'
  UNION ALL
  SELECT 'POST', '/cashier/table/list', 'POST', '/admin/table/list'
  UNION ALL
  SELECT 'GET', '/cashier/order/list$', 'POST', '/admin/order/list'
  UNION ALL
  SELECT 'POST', '/cashier/order/list', 'POST', '/admin/order/list'
  UNION ALL
  SELECT 'GET', '/cashier/orders/list$', 'POST', '/admin/order/list'
  UNION ALL
  SELECT 'POST', '/cashier/orders/list', 'POST', '/admin/order/list'
  UNION ALL
  SELECT 'GET', '/cashier/report/dashboard', 'GET', '/cashier/report/daily-dashboard'
  UNION ALL
  SELECT 'GET', '/cashier/daily/summary', 'GET', '/admin/daily/summary'
  UNION ALL
  SELECT 'GET', '/cashier/daily/context', 'GET', '/admin/daily/context'
  UNION ALL
  SELECT 'POST', '/cashier/daily/settle', 'POST', '/admin/daily/settle'
  UNION ALL
  SELECT 'GET', '/cashier/daily/z-report', 'GET', '/admin/daily/z-report'
  UNION ALL
  SELECT 'GET', '/cashier/daily/z-reports', 'GET', '/admin/daily/z-reports'
  UNION ALL
  SELECT 'GET', '/cashier/daily/income', 'GET', '/admin/daily/income'
  UNION ALL
  SELECT 'GET', '/cashier/daily/byChannel', 'GET', '/admin/daily/byChannel'
  UNION ALL
  SELECT 'GET', '/cashier/daily/grossProfit', 'GET', '/admin/daily/grossProfit'
  UNION ALL
  SELECT 'GET', '/cashier/daily/pre-check', 'GET', '/admin/daily/pre-check'
  UNION ALL
  SELECT 'POST', '/cashier/daily/void-stale-takeout-orders', 'POST', '/admin/daily/void-stale-takeout-orders'
  UNION ALL
  SELECT 'GET', '/cashier/daily/adjustments$', 'GET', '/admin/daily/adjustments'
  UNION ALL
  SELECT 'POST', '/cashier/daily/adjustments', 'POST', '/admin/daily/adjustments'
  UNION ALL
  SELECT 'POST', '/cashier/daily/reopen', 'POST', '/admin/daily/reopen'
  UNION ALL
  SELECT 'GET', '/cashier/takeout/config', 'GET', '/admin/takeout/config'
  UNION ALL
  SELECT 'POST', '/cashier/takeout/config/save', 'POST', '/admin/takeout/config/save'
  UNION ALL
  SELECT 'GET', '/cashier/takeout/deliveries$', 'GET', '/cashier/takeout/delivery/list'
  UNION ALL
  SELECT 'POST', '/cashier/takeout/deliveries', 'POST', '/cashier/takeout/delivery/list'
  UNION ALL
  SELECT 'GET', '/cashier/takeout/delivery/detail', 'GET', '/admin/takeout/delivery/detail'
  UNION ALL
  SELECT 'GET', '/cashier/takeout/delivery/tracking', 'GET', '/admin/takeout/delivery/tracking'
  UNION ALL
  SELECT 'POST', '/cashier/takeout/delivery/status', 'POST', '/admin/takeout/delivery/status'
  UNION ALL
  SELECT 'POST', '/cashier/takeout/delivery/zsq/dispatch', 'POST', '/admin/takeout/delivery/zsq/dispatch'
  UNION ALL
  SELECT 'POST', '/cashier/takeout/delivery/zsq/redispatch', 'POST', '/admin/takeout/delivery/zsq/redispatch'
  UNION ALL
  SELECT 'POST', '/cashier/takeout/delivery/zsq/sync', 'POST', '/admin/takeout/delivery/zsq/sync'
  UNION ALL
  SELECT 'GET', '/cashier/printing/devices', 'GET', '/admin/printing/devices'
  UNION ALL
  SELECT 'GET', '/cashier/printing/rules', 'GET', '/admin/printing/rules'
  UNION ALL
  SELECT 'GET', '/cashier/printing/jobs', 'GET', '/admin/printing/jobs'
  UNION ALL
  SELECT 'POST', '/cashier/kds/replication/events', 'POST', '/admin/kds/replication/events'
  UNION ALL
  SELECT 'GET', '/admin/shift/current', 'GET', '/cashier/shift/current'
  UNION ALL
  SELECT 'POST', '/admin/shift/start', 'POST', '/cashier/shift/start'
  UNION ALL
  SELECT 'POST', '/admin/shift/handover', 'POST', '/cashier/shift/handover'
  UNION ALL
  SELECT 'POST', '/admin/shift/cash-movement', 'POST', '/cashier/shift/cash-movement'
  UNION ALL
  SELECT 'GET', '/admin/shift/workbench', 'GET', '/cashier/shift/workbench'
  UNION ALL
  SELECT 'GET', '/admin/shift/reports', 'GET', '/cashier/shift/reports'
  UNION ALL
  SELECT 'GET', '/admin/shift/report/*', 'GET', '/cashier/shift/report/*'
  UNION ALL
  SELECT 'GET', '/admin/shift/*/cash-events', 'GET', '/cashier/shift/*/cash-events'
  UNION ALL
  SELECT 'GET', '/admin/report/overview', 'GET', '/cashier/report/overview'
) a
JOIN t_api_permission p ON p.id = (
    SELECT src.id FROM t_api_permission src
    WHERE src.path_pattern IN (a.source_path, CONCAT(a.source_path, '$'))
      AND src.method IN (a.source_method, '*')
    ORDER BY LENGTH(src.path_pattern) DESC, (src.method = a.source_method) DESC
    LIMIT 1
)
WHERE NOT EXISTS (
    SELECT 1 FROM t_api_permission existing
    WHERE existing.path_pattern = a.alias_path OR (
        TRIM(TRAILING '$' FROM existing.path_pattern) = TRIM(TRAILING '$' FROM a.alias_path)
        AND existing.method IN (a.alias_method, '*')
    )
);
