-- V117: T3-01/T3-02/T3-03 AI 经营参谋诊断报告、证据快照与反馈表
-- 兼容 MySQL 5.7+

CREATE TABLE IF NOT EXISTS `v2_saas_ai_diagnosis_report` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '诊断报告主键',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `saas_store_id` BIGINT NOT NULL COMMENT '所属 SaaS 门店 ID',
  `report_type` VARCHAR(24) NOT NULL DEFAULT 'ON_DEMAND' COMMENT '报告类型：ON_DEMAND / DAILY / WEEKLY',
  `from_date` VARCHAR(16) NULL COMMENT '分析起始营业日',
  `to_date` VARCHAR(16) NULL COMMENT '分析结束营业日',
  `source_fingerprint` VARCHAR(64) NOT NULL COMMENT '指标源指纹（缓存与证据溯源）',
  `metric_version` VARCHAR(32) NOT NULL DEFAULT 'metric-v1' COMMENT '指标口径版本',
  `status` VARCHAR(24) NOT NULL DEFAULT 'COMPLETED' COMMENT '状态：COMPLETED / INSUFFICIENT_DATA / FAILED',
  `findings_count` INT NOT NULL DEFAULT 0 COMMENT '命中异常规则数',
  `report_json` MEDIUMTEXT NOT NULL COMMENT '结构化诊断报告 JSON（含 metricId/事实/假设/动作）',
  `feedback_status` VARCHAR(24) NOT NULL DEFAULT 'NONE' COMMENT '商家反馈：NONE / HELPFUL / NOT_HELPFUL',
  `feedback_note` VARCHAR(512) NULL COMMENT '商家反馈备注',
  `created_by` BIGINT NULL COMMENT '触发成员 ID',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_saas_ai_report_cache` (`tenant_id`, `saas_store_id`, `report_type`, `source_fingerprint`),
  KEY `idx_saas_ai_report_created` (`tenant_id`, `saas_store_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS AI 经营参谋诊断报告表';
