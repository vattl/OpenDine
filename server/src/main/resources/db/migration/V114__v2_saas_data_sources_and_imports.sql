-- V114: T2-01/T2-02 数据来源、导入批次、行级报错、字段映射与规范订单事实表
-- 兼容 MySQL 5.7+

CREATE TABLE IF NOT EXISTS `v2_saas_data_source` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '数据源主键',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `saas_store_id` BIGINT NOT NULL COMMENT '所属 SaaS 门店 ID',
  `source_type` VARCHAR(32) NOT NULL COMMENT '来源类型：INTERNAL_POS / CSV_IMPORT / EXCEL_IMPORT / EXTERNAL_API',
  `external_provider` VARCHAR(48) NOT NULL DEFAULT 'GENERIC_CSV' COMMENT '外部提供方：OPENDINE_POS / GENERIC_CSV / MEITUAN / ELEME / KERUYUN',
  `source_name` VARCHAR(128) NOT NULL COMMENT '数据源名称',
  `scope` VARCHAR(64) NOT NULL DEFAULT 'ORDERS' COMMENT '采集范围：ORDERS / ITEMS / PAYMENTS',
  `authorization_status` VARCHAR(24) NOT NULL DEFAULT 'ACTIVE' COMMENT '授权状态：ACTIVE / REVOKED / PENDING',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_source_store_type_provider` (`saas_store_id`, `source_type`, `external_provider`),
  KEY `idx_saas_source_tenant_store` (`tenant_id`, `saas_store_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 经营数据源表';

CREATE TABLE IF NOT EXISTS `v2_saas_import_mapping` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '字段映射主键',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `saas_store_id` BIGINT NOT NULL COMMENT '所属 SaaS 门店 ID',
  `source_id` BIGINT NOT NULL COMMENT '关联数据源 ID',
  `mapping_name` VARCHAR(128) NOT NULL COMMENT '映射模板名称',
  `mapping_version` INT NOT NULL DEFAULT 1 COMMENT '映射版本号',
  `field_mapping_json` TEXT NOT NULL COMMENT '列名到规范字段映射 JSON',
  `status` VARCHAR(24) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE / ARCHIVED',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_saas_mapping_source` (`source_id`, `status`, `mapping_version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 导入字段映射模板表';

CREATE TABLE IF NOT EXISTS `v2_saas_import_batch` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '导入批次主键',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `saas_store_id` BIGINT NOT NULL COMMENT '所属 SaaS 门店 ID',
  `source_id` BIGINT NOT NULL COMMENT '数据源 ID',
  `mapping_id` BIGINT NULL COMMENT '字段映射模板 ID',
  `mapping_version` INT NOT NULL DEFAULT 1 COMMENT '使用的映射版本',
  `file_name` VARCHAR(255) NOT NULL COMMENT '上传文件名',
  `file_sha256` VARCHAR(64) NOT NULL COMMENT '文件内容 SHA-256 摘要（幂等防重传）',
  `object_key` VARCHAR(255) NULL COMMENT '对象存储键',
  `cover_from` VARCHAR(16) NULL COMMENT '覆盖起始营业日 YYYY-MM-DD',
  `cover_to` VARCHAR(16) NULL COMMENT '覆盖结束营业日 YYYY-MM-DD',
  `status` VARCHAR(24) NOT NULL DEFAULT 'CREATED' COMMENT '批次状态：CREATED / PARSING / PREVIEW_READY / COMMITTED / FAILED / ROLLED_BACK',
  `total_rows` INT NOT NULL DEFAULT 0 COMMENT '总数据行数',
  `valid_rows` INT NOT NULL DEFAULT 0 COMMENT '有效行数',
  `error_rows` INT NOT NULL DEFAULT 0 COMMENT '错误行数',
  `duplicate_rows` INT NOT NULL DEFAULT 0 COMMENT '跨批/同批去重跳过行数',
  `error_summary` VARCHAR(512) NULL COMMENT '批次级错误摘要',
  `created_by` BIGINT NULL COMMENT '发起成员 ID',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `committed_at` DATETIME(3) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_import_store_sha256` (`saas_store_id`, `file_sha256`),
  KEY `idx_saas_import_tenant_store` (`tenant_id`, `saas_store_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 数据导入批次表';

CREATE TABLE IF NOT EXISTS `v2_saas_import_row_error` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '行错误主键',
  `batch_id` BIGINT NOT NULL COMMENT '所属导入批次 ID',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `row_num` INT NOT NULL COMMENT '原始文件行号（1-based，含表头或数据行序号）',
  `error_code` VARCHAR(48) NOT NULL COMMENT '错误码：MISSING_FIELD / INVALID_AMOUNT / INVALID_DATE / DUPLICATE_IN_FILE',
  `error_message` VARCHAR(512) NOT NULL COMMENT '可读错误原因',
  `raw_row_json` TEXT NULL COMMENT '原始行内容 JSON',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_saas_row_error_batch` (`batch_id`, `row_num`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 导入行级错误明细表';

CREATE TABLE IF NOT EXISTS `v2_saas_fact_order` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '规范订单事实主键',
  `tenant_id` BIGINT NOT NULL COMMENT '所属租户 ID',
  `saas_store_id` BIGINT NOT NULL COMMENT '所属 SaaS 门店 ID',
  `source_id` BIGINT NOT NULL COMMENT '数据来源 ID',
  `batch_id` BIGINT NULL COMMENT '导入批次 ID（内部 POS 投影可为空）',
  `source_record_id` VARCHAR(128) NOT NULL COMMENT '来源侧唯一记录 ID（按门店+来源去重）',
  `external_order_no` VARCHAR(128) NOT NULL COMMENT '外部/POS 订单号',
  `business_date` VARCHAR(16) NOT NULL COMMENT '归属营业日 YYYY-MM-DD',
  `ordered_at` DATETIME(3) NOT NULL COMMENT '下单时间',
  `channel` VARCHAR(32) NOT NULL DEFAULT 'POS' COMMENT '渠道：POS / DINE_IN / TAKEOUT / MEITUAN / ELEME / OTHER',
  `order_status` VARCHAR(24) NOT NULL DEFAULT 'PAID' COMMENT '状态：PAID / REFUNDED / PARTIAL_REFUND / CANCELLED',
  `gross_amount_fen` BIGINT NOT NULL DEFAULT 0 COMMENT '订单应收总额（分）',
  `discount_amount_fen` BIGINT NOT NULL DEFAULT 0 COMMENT '优惠总额（分）',
  `net_amount_fen` BIGINT NOT NULL DEFAULT 0 COMMENT '实收净额（分）',
  `refund_amount_fen` BIGINT NOT NULL DEFAULT 0 COMMENT '退款总额（分）',
  `item_count` INT NOT NULL DEFAULT 1 COMMENT '菜品/商品件数',
  `source_version` VARCHAR(32) NOT NULL DEFAULT 'v1' COMMENT '来源适配器版本',
  `ingested_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_saas_fact_order_source_record` (`saas_store_id`, `source_id`, `source_record_id`),
  KEY `idx_saas_fact_order_store_bdate` (`tenant_id`, `saas_store_id`, `business_date`),
  KEY `idx_saas_fact_order_batch` (`batch_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SaaS 统一规范订单事实表';
