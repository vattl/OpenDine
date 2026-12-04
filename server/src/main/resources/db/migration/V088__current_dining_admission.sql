CREATE TABLE t_dining_invitation (
    code_hash BINARY(32) PRIMARY KEY,
    order_id INT NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    remaining_uses TINYINT UNSIGNED NOT NULL,
    INDEX idx_dining_invite_order (order_id)
) ENGINE=InnoDB;
CREATE TABLE t_dining_participant (
    order_id INT NOT NULL,
    physical_openid VARBINARY(256) NOT NULL,
    anchor_user_id INT NOT NULL,
    PRIMARY KEY (order_id, physical_openid)
) ENGINE=InnoDB;
DELIMITER $$
CREATE TRIGGER trg_dining_close AFTER UPDATE ON t_order FOR EACH ROW
BEGIN
    IF OLD.transac_status='unsettled' AND (NOT (NEW.transac_status <=> OLD.transac_status)
        OR NOT (NEW.shop_id <=> OLD.shop_id) OR NOT (NEW.table_number <=> OLD.table_number)
        OR NOT (NEW.dineInOrTakeOut <=> OLD.dineInOrTakeOut)) THEN
        DELETE FROM t_dining_invitation WHERE order_id=OLD.id;
        DELETE FROM t_dining_participant WHERE order_id=OLD.id;
    END IF;
END$$
DELIMITER ;
