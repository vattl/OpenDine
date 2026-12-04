-- WI-158: Add ORDER_UNPAID WeChat subscribe scene template (No. 1097, live template ID)
-- and register cashier payment reminder API permissions.

DELETE FROM `t_subscribe_scene_template`
WHERE `scene_code` = 'ORDER_UNPAID' AND `template_id` = '';

INSERT INTO `t_subscribe_scene_template`
  (`scene_code`, `template_id`, `title`, `trigger_point`, `is_active`, `param_mapping_json`, `remark`, `priority`)
VALUES
  ('ORDER_UNPAID', '', '待支付提醒', 'SUBMIT_ORDER', 1,
   '{"thing1":"{shop_name}","character_string3":"{order_no}","amount2":"{order_amount}","time7":"{order_time}","time9":"{bill_date}"}',
   '小程序下单未付款时，收银端手动触发催付提醒（模板编号 1097）',
   90)
ON DUPLICATE KEY UPDATE
  `title` = VALUES(`title`),
  `trigger_point` = VALUES(`trigger_point`),
  `is_active` = VALUES(`is_active`),
  `param_mapping_json` = VALUES(`param_mapping_json`),
  `remark` = VALUES(`remark`),
  `priority` = VALUES(`priority`);

INSERT INTO t_api_permission (method, path_pattern, permission_code) VALUES
('*', '/api/v1/cashier/orders/[^/]+/payment-reminder$', 'order:operate|cashier:operate')
ON DUPLICATE KEY UPDATE method=VALUES(method), permission_code=VALUES(permission_code);
