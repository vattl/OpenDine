-- V058: Update Pickup, Order Status, Coupon Expiring, and Coupon Received Subscribe Templates
-- Synchronizes live Wechat Official Mini Program templates for:
-- 1. 取餐提醒 (ORDER_PICKUP, Template ID: WFf0k7CN73QIWQnsRIi3WDQlpJzRHDI4AogDrERzbQc, No. 1820)
-- 2. 点餐成功通知 (ORDER_STATUS, Template ID: rdKy-4b7bl5AmmNhkgXlrBOEi0EP5dKFNHCGH6vJgF8, No. 1818)
-- 3. 优惠券过期提醒 (COUPON_EXPIRING, Template ID: QzdgMOFSiEX3Jt04tGg5KNj2CWHmGfsJkJvYElEa9HY, No. 24977)
-- 4. 优惠券到账通知 (COUPON_RECEIVED, Template ID: msJPF0VQAnJnKc-s7mg8KxxH_5bmLOpYNIaJ5ygCLPM, No. 57234)

INSERT INTO `t_subscribe_scene_template` (`scene_code`, `template_id`, `title`, `trigger_point`, `is_active`, `param_mapping_json`, `remark`) VALUES
('ORDER_PICKUP', 'WFf0k7CN73QIWQnsRIi3WDQlpJzRHDI4AogDrERzbQc', '取餐提醒', 'SUBMIT_ORDER', 1,
 '{"thing2":"{shop_name}","character_string4":"{pickup_code}","time21":"{complete_time}","character_string1":"{order_no}","thing11":"餐品已备齐，请速来取餐"}',
 '全单出餐完成时通知顾客前往取餐台取餐'),

('ORDER_STATUS', 'rdKy-4b7bl5AmmNhkgXlrBOEi0EP5dKFNHCGH6vJgF8', '点餐成功通知', 'SUBMIT_ORDER', 1,
 '{"character_string3":"{pickup_code}","phrase5":"{order_status}","thing6":"{shop_name}","time4":"{order_time}","thing9":"{order_remark}"}',
 '顾客下单成功或后厨接单备餐时通知顾客'),

('COUPON_EXPIRING', 'QzdgMOFSiEX3Jt04tGg5KNj2CWHmGfsJkJvYElEa9HY', '优惠券过期提醒', 'PAY_SUCCESS', 1,
 '{"thing1":"{coupon_name}","thing2":"您的优惠券即将过期，请尽快使用","time4":"{expire_time}"}',
 '优惠券临近到期前提醒顾客核销使用'),

('COUPON_RECEIVED', 'msJPF0VQAnJnKc-s7mg8KxxH_5bmLOpYNIaJ5ygCLPM', '优惠券到账通知', 'PAY_SUCCESS', 1,
 '{"thing7":"{shop_name}","thing1":"{coupon_name}","short_thing2":"{coupon_type}","time5":"{expire_time}","thing6":"优惠券已入账，快去使用吧"}',
 '新用户注册、营销发券或消费满赠优惠券到账通知')

ON DUPLICATE KEY UPDATE
  `template_id` = VALUES(`template_id`),
  `title` = VALUES(`title`),
  `trigger_point` = VALUES(`trigger_point`),
  `param_mapping_json` = VALUES(`param_mapping_json`),
  `remark` = VALUES(`remark`);
