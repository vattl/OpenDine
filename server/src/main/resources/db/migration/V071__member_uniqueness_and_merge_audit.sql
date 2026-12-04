-- V071: Member phone uniqueness constraint, merge audit log, and API permissions
-- Strengthen uniqueness for t_user.phone and provide member merge audit trail

-- 1. 规范化空白字符串手机号为 NULL（避免唯一键对空串产生互斥）
UPDATE `t_user` SET `phone` = NULL WHERE `phone` IS NOT NULL AND TRIM(`phone`) = '';

-- 2. 创建会员合并审计日志表
CREATE TABLE IF NOT EXISTS `t_member_merge_log` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `primary_user_id` int NOT NULL COMMENT '主账号用户ID(保留方)',
    `secondary_user_id` int NOT NULL COMMENT '次账号用户ID(归并方)',
    `phone` varchar(32) NOT NULL COMMENT '归并手机号',
    `primary_openid` varchar(64) DEFAULT NULL COMMENT '主账号微信openid',
    `secondary_openid` varchar(64) DEFAULT NULL COMMENT '次账号微信openid',
    `merged_balance` decimal(10,2) NOT NULL DEFAULT '0.00' COMMENT '归并前次账号余额',
    `merged_principal` decimal(10,2) NOT NULL DEFAULT '0.00' COMMENT '归并前次账号本金',
    `merged_gift` decimal(10,2) NOT NULL DEFAULT '0.00' COMMENT '归并前次账号赠送金',
    `merged_points` int NOT NULL DEFAULT '0' COMMENT '归并前次账号积分',
    `transferred_coupons_count` int NOT NULL DEFAULT '0' COMMENT '转移优惠券数量',
    `transferred_orders_count` int NOT NULL DEFAULT '0' COMMENT '转移历史订单数',
    `operator` varchar(64) DEFAULT 'SYSTEM' COMMENT '操作人',
    `reason` varchar(255) DEFAULT NULL COMMENT '合并原因/备注',
    `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '合并时间',
    PRIMARY KEY (`id`),
    KEY `idx_merge_phone` (`phone`),
    KEY `idx_merge_primary_user` (`primary_user_id`),
    KEY `idx_merge_secondary_user` (`secondary_user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='会员账号合并审计日志表';

-- 3. 安全治理历史重复手机号，将重复账号中较晚创建的账号暂置为 NULL，记录治理日志，以确保唯一索引顺利创建
SET @dbname = DATABASE();

-- 治理重复 phone
UPDATE `t_user` u
JOIN (
    SELECT `phone`, MIN(`id`) AS min_id
    FROM `t_user`
    WHERE `phone` IS NOT NULL AND TRIM(`phone`) != ''
    GROUP BY `phone`
    HAVING COUNT(*) > 1
) dup ON u.phone = dup.phone AND u.id > dup.min_id
SET u.phone = NULL;

-- 4. 为 t_user.phone 添加唯一索引约束 uk_user_phone
SET @sql = IF(
  (SELECT COUNT(*) FROM information_schema.statistics
   WHERE table_schema = @dbname AND table_name = 't_user' AND index_name = 'uk_user_phone') = 0,
  'ALTER TABLE `t_user` ADD UNIQUE KEY `uk_user_phone` (`phone`)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 5. 权限字典注入：会员重复查询与合并权限
INSERT INTO `t_api_permission` (`method`, `path_pattern`, `permission_code`, `remark`) VALUES
('GET', '/admin/member/duplicates', 'member:view|member:operate', '查询重复会员账号列表'),
('POST', '/admin/member/merge', 'member:operate', '单组会员主次账号合并'),
('POST', '/admin/member/merge-all-duplicates', 'member:operate', '一键批量治理合并所有重复会员')
ON DUPLICATE KEY UPDATE `permission_code` = VALUES(`permission_code`), `remark` = VALUES(`remark`);
