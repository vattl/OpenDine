-- V057: Update Wechat Subscribe Template Business Mappings and Presets
-- Synchronizes live Wechat Official Mini Program templates for Delivery, Takeout Order, Points Change, Lottery Result, and Refund Result.

-- 1. Insert or update core subscribe scene templates with exact param mappings
INSERT INTO `t_subscribe_scene_template` (`scene_code`, `template_id`, `title`, `trigger_point`, `is_active`, `param_mapping_json`, `remark`) VALUES
('ORDER_DELIVERY', '7r6ZVWy94RfI127ilYeweU4aBFwQge8sEtymKRccaYs', '订单配送通知', 'SUBMIT_ORDER', 1,
 '{"thing3":"{shop_name}","time6":"{delivery_time}","thing7":"{rider_name}","thing10":"{delivery_company}","phrase2":"{order_status}"}',
 '外卖骑手接单与配送状态流转时通知顾客'),

('TAKEOUT_ORDER', 'UqhNpli8NK0gbYXP-i2s6nFtZWGncRGHFDsPZbQk3Qo', '外卖接单成功通知', 'SUBMIT_ORDER', 1,
 '{"thing1":"{shop_name}","character_string6":"{order_no}","thing7":"{user_name}","thing3":"{delivery_address}","thing5":"{order_remark}"}',
 '外卖订单商户接单成功时通知顾客'),

('POINTS_CHANGE', 'yx7sym7pvMW7oNRJvWuvvBtze7oxp3GR2wUz-M3TjE0', '账户积分变动提醒', 'PAY_SUCCESS', 1,
 '{"number8":"{current_points}","character_string2":"{change_points}","date6":"{change_date}","thing4":"{remark}"}',
 '会员消费返积分或积分核销变动时提醒顾客'),

('LOTTERY_RESULT', 'TEFF2bekGkvFWxrWis0nBKnHplW5T485CxlvMwFPdcI', '中奖结果通知', 'MANUAL_PROMPT', 1,
 '{"thing1":"{activity_name}","thing6":"{prize_name}","time7":"{win_time}","thing16":"{shop_name}","thing10":"{remark}"}',
 '活动抽奖中奖结果通知'),

('REFUND_RESULT', 'PEEzdf8MXdRCA_KfVA1phAvVepOwozBHBzFYFd9iQ64', '订单退款通知', 'PAY_SUCCESS', 1,
 '{"amount9":"{refund_amount}","time10":"{refund_time}","phrase11":"退款成功","thing1":"{shop_name}","character_string6":"{order_no}"}',
 '订单退款成功资金原路退回时通知顾客')

ON DUPLICATE KEY UPDATE
  `template_id` = VALUES(`template_id`),
  `title` = VALUES(`title`),
  `trigger_point` = VALUES(`trigger_point`),
  `param_mapping_json` = VALUES(`param_mapping_json`),
  `remark` = VALUES(`remark`);

-- 2. Backfill existing scene templates with default param mapping JSON if currently NULL
UPDATE `t_subscribe_scene_template`
SET `param_mapping_json` = '{"character_string1":"{pickup_code}","phrase2":"已出餐","thing3":"餐品已全部制作完成，请前往取餐","thing4":"{table_tip}"}'
WHERE `scene_code` = 'ORDER_PICKUP' AND (`param_mapping_json` IS NULL OR `param_mapping_json` = '');

UPDATE `t_subscribe_scene_template`
SET `param_mapping_json` = '{"character_string1":"{order_no}","phrase2":"制作中","thing3":"{shop_name}","thing4":"{dish_summary}","time5":"{order_time}"}'
WHERE `scene_code` = 'ORDER_STATUS' AND (`param_mapping_json` IS NULL OR `param_mapping_json` = '');

UPDATE `t_subscribe_scene_template`
SET `param_mapping_json` = '{"thing1":"{coupon_name}","time2":"{expire_time}","thing3":"{shop_name}","thing4":"您的优惠券即将过期，请尽快来店使用"}'
WHERE `scene_code` = 'COUPON_EXPIRING' AND (`param_mapping_json` IS NULL OR `param_mapping_json` = '');
