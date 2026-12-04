-- A phone recorded before official verification supplies no grant authority.
ALTER TABLE t_user
    ADD COLUMN credential_epoch BIGINT NOT NULL DEFAULT 1,
    ADD COLUMN official_verified_phone VARCHAR(64) NULL,
    ADD COLUMN official_phone_verified_at DATETIME(6) NULL,
    ADD COLUMN member_access_protected TINYINT NOT NULL DEFAULT 0;

-- A historical merge is evidence of protected assets, never proof of phone ownership.
UPDATE t_user SET member_access_protected = 1 WHERE merged_into_user_id IS NOT NULL;
UPDATE t_user owner
JOIN t_user source ON source.merged_into_user_id = owner.id
SET owner.member_access_protected = 1;

CREATE TABLE t_user_identity_grant (
    grant_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    physical_openid VARBINARY(256) NOT NULL,
    source_user_id INT NOT NULL,
    owner_user_id INT NOT NULL,
    identity_epoch BIGINT NOT NULL,
    owner_epoch BIGINT NOT NULL,
    verified_phone VARCHAR(64) NOT NULL,
    issued_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    revoked_at DATETIME(6) NULL,
    INDEX idx_customer_grant_owner (owner_user_id, revoked_at),
    INDEX idx_customer_grant_actor (physical_openid, revoked_at)
) ENGINE=InnoDB;

-- Cover SQL writers, including manual edits. A phone round trip cannot revive an old grant.
DELIMITER $$
CREATE TRIGGER trg_member_identity_epoch BEFORE UPDATE ON t_user
FOR EACH ROW
BEGIN
    IF NOT (BINARY OLD.phone <=> BINARY NEW.phone)
       OR NOT (OLD.merged_into_user_id <=> NEW.merged_into_user_id)
       OR NOT (OLD.member_access_protected <=> NEW.member_access_protected)
       OR NOT (BINARY OLD.openid <=> BINARY NEW.openid) THEN
        SET NEW.credential_epoch = OLD.credential_epoch + 1;
    END IF;
    IF NOT (BINARY OLD.phone <=> BINARY NEW.phone) OR NOT (BINARY OLD.openid <=> BINARY NEW.openid)
       OR NOT (OLD.merged_into_user_id <=> NEW.merged_into_user_id) THEN
        SET NEW.official_verified_phone = NULL;
        SET NEW.official_phone_verified_at = NULL;
    END IF;
END$$
CREATE TRIGGER trg_member_merge_grant_revoke AFTER INSERT ON t_member_merge_log
FOR EACH ROW
BEGIN
    UPDATE t_user SET member_access_protected=1,credential_epoch=credential_epoch+1
    WHERE id IN (NEW.primary_user_id,NEW.secondary_user_id);
    UPDATE t_user_identity_grant SET revoked_at=CURRENT_TIMESTAMP(6)
    WHERE owner_user_id IN (NEW.primary_user_id,NEW.secondary_user_id) AND revoked_at IS NULL;
END$$
DELIMITER ;
