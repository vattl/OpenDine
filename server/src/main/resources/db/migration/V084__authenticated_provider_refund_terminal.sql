-- Historical FAILED/REJECTED/provider refund IDs are NOT authenticated provider outcomes.
-- No inferred/backfilled terminal evidence. Only verified application observations may set these fields.
ALTER TABLE t_payment_refund_request
 ADD COLUMN authenticated_closed_at DATETIME(6) NULL,
 ADD COLUMN authenticated_not_found_at DATETIME(6) NULL;
