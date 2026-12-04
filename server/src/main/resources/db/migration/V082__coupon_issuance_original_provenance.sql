-- Future coupon issuance provenance only. Historical unknown source identities stay NULL.
-- Deploy this additive migration before the issuer; do not infer/backfill original ownership.
ALTER TABLE t_user_coupon
    ADD COLUMN source_user_id INT NULL COMMENT 'Original member ID at issuance, immutable provenance',
    ADD COLUMN source_user_openid VARCHAR(128) NULL COMMENT 'Original OpenID at issuance, internal provenance';
