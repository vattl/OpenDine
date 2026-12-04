-- V059: Allow Multiple Template IDs per Scene in Wechat Subscribe Configuration
-- Enables configuring multiple distinct Wechat Mini Program template IDs under the same scene name (e.g. ORDER_PICKUP)
-- without requiring frontend parameter changes.

-- 1. Add priority column for ordering/routing within same scene
ALTER TABLE `t_subscribe_scene_template` ADD COLUMN `priority` int(11) NOT NULL DEFAULT 0 COMMENT '排序与调度优先级（数值越大优先级越高）' AFTER `remark`;

-- 2. Drop single scene unique constraint and replace with composite (scene_code, template_id) constraint
ALTER TABLE `t_subscribe_scene_template` DROP INDEX `uk_scene_code`;
ALTER TABLE `t_subscribe_scene_template` ADD UNIQUE KEY `uk_scene_template` (`scene_code`, `template_id`);
ALTER TABLE `t_subscribe_scene_template` ADD KEY `idx_scene_active_prio` (`scene_code`, `is_active`, `priority`);
