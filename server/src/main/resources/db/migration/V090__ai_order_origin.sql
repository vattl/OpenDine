CREATE TABLE t_ai_order_origin (
    resource_kind VARCHAR(12) CHARACTER SET ascii NOT NULL,
    resource_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    physical_openid VARBINARY(256) NOT NULL,
    origin_user_id INT NOT NULL,
    PRIMARY KEY (resource_kind,resource_id)
) ENGINE=InnoDB;
