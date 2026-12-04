-- No inferred owner for historical invitations. Only new, anchored registrations set this key.
ALTER TABLE t_invite_record
    ADD COLUMN verified_invitee_key VARBINARY(256) NULL,
    ADD COLUMN registration_nonce CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD UNIQUE KEY uk_invite_registration_actor (verified_invitee_key);
