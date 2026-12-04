CREATE TABLE IF NOT EXISTS t_user_identity_anchor (
  physical_openid VARBINARY(256) NOT NULL,
  anchor_user_id INT NULL,
  identity_epoch BIGINT NOT NULL DEFAULT 1,
  status VARCHAR(24) NOT NULL,
  PRIMARY KEY (physical_openid),
  UNIQUE KEY uk_identity_origin (anchor_user_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS t_customer_identity_bootstrap (
  id INT NOT NULL PRIMARY KEY,
  status VARCHAR(24) NOT NULL
) ENGINE=InnoDB;

START TRANSACTION;
INSERT INTO t_customer_identity_bootstrap(id,status) VALUES(1,'PENDING')
ON DUPLICATE KEY UPDATE id=VALUES(id);

-- Bind only a unique live association. Merge audit trails and payer data can
-- disqualify an association; neither source may create ownership of a record.
INSERT INTO t_user_identity_anchor(physical_openid,anchor_user_id,status)
SELECT candidates.key_bytes,
       CASE WHEN candidates.ok=1 THEN candidates.user_id ELSE NULL END,
       CASE WHEN candidates.ok=1 THEN 'ACTIVE' ELSE 'QUARANTINED' END
FROM (
  SELECT k.key_bytes, u.id AS user_id,
    CASE WHEN u.n=1
      AND u.merged_into_user_id IS NULL
      AND NOT EXISTS (SELECT 1 FROM t_member_merge_log m
        WHERE BINARY m.secondary_openid=k.key_bytes
           OR (BINARY m.primary_openid=k.key_bytes AND m.primary_user_id<>u.id))
      AND NOT EXISTS (SELECT 1 FROM t_member_recharge r
        WHERE BINARY r.openid=k.key_bytes AND r.user_id<>u.id)
      THEN 1 ELSE 0 END AS ok
  FROM (
    SELECT BINARY openid AS key_bytes FROM t_user WHERE openid IS NOT NULL
    UNION SELECT BINARY primary_openid FROM t_member_merge_log WHERE primary_openid IS NOT NULL
    UNION SELECT BINARY secondary_openid FROM t_member_merge_log WHERE secondary_openid IS NOT NULL
    UNION SELECT BINARY openid FROM t_member_recharge WHERE openid IS NOT NULL
  ) k
  LEFT JOIN (SELECT BINARY openid AS key_bytes, MIN(id) AS id, COUNT(*) AS n,
      MAX(merged_into_user_id) AS merged_into_user_id FROM t_user GROUP BY BINARY openid) u ON u.key_bytes=k.key_bytes
  WHERE OCTET_LENGTH(k.key_bytes) BETWEEN 1 AND 256
) candidates
JOIN t_customer_identity_bootstrap b ON b.id=1 AND b.status='PENDING';
UPDATE t_customer_identity_bootstrap SET status='COMPLETE' WHERE id=1 AND status='PENDING';
COMMIT;
