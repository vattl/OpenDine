CREATE TABLE IF NOT EXISTS t_member_phone_guard (
  phone_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  epoch BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (phone_key)
) ENGINE=InnoDB;
