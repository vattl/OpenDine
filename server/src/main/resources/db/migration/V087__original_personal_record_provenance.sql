-- Pre-existing records have unknown provenance. Ownership is never inferred by this migration.
ALTER TABLE t_order
    ADD COLUMN origin_user_id INT NULL,
    ADD COLUMN physical_openid VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    ADD COLUMN provenance VARCHAR(24) NOT NULL DEFAULT 'LEGACY_UNPROVEN',
    ADD INDEX ix_original_personal_record (origin_user_id, physical_openid, provenance);
ALTER TABLE t_parking_plate
    ADD COLUMN origin_user_id INT NULL,
    ADD COLUMN physical_openid VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    ADD COLUMN provenance VARCHAR(24) NOT NULL DEFAULT 'LEGACY_UNPROVEN',
    ADD INDEX ix_original_personal_record (origin_user_id, physical_openid, provenance);
ALTER TABLE t_invite_record
    ADD COLUMN origin_user_id INT NULL,
    ADD COLUMN physical_openid VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    ADD COLUMN provenance VARCHAR(24) NOT NULL DEFAULT 'LEGACY_UNPROVEN',
    ADD INDEX ix_original_personal_record (origin_user_id, physical_openid, provenance);
CREATE TABLE t_customer_invite_code_origin (
    invite_code VARBINARY(256) PRIMARY KEY,
    origin_user_id INT NOT NULL,
    physical_openid VARBINARY(256) NOT NULL,
    issued_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB;
