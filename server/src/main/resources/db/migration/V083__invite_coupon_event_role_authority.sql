-- Private event-role issuance authority. Do not infer or backfill historical reward state.
-- Quiesce/upgrade all invite coupon writers before trusting the new-row zero defaults.
ALTER TABLE t_invite_record
    ADD COLUMN inviter_user_coupon_id BIGINT NULL DEFAULT NULL COMMENT 'Internal inviter issued user-coupon ID; NULL historical unknown',
    ADD COLUMN invitee_user_coupon_id BIGINT NULL DEFAULT NULL COMMENT 'Internal invitee issued user-coupon ID; NULL historical unknown';

-- Changing defaults affects subsequent inserts only; every pre-existing row stays NULL/unknown.
ALTER TABLE t_invite_record
    ALTER COLUMN inviter_user_coupon_id SET DEFAULT 0,
    ALTER COLUMN invitee_user_coupon_id SET DEFAULT 0;
