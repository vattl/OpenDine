package com.lanf.saas.operations.domains;

import com.lanf.common.ApiException;
import com.lanf.saas.operations.MerchantOperationHandler;
import com.lanf.saas.tenant.service.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

@Component("v21StaffSchedule")
public class StaffSchedule implements MerchantOperationHandler {
    private final JdbcTemplate jdbc;

    public StaffSchedule(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public String actionId() { return "staff.scheduleShift"; }

    public void validate(TenantContext ctx, Map<String, Object> args) {
        check(ctx, args, false);
    }

    private long[] check(TenantContext ctx, Map<String, Object> args, boolean lock) {
        long member = OperationArguments.integer(args, "memberId", 1, Long.MAX_VALUE);
        Instant start;
        Instant end;
        try {
            start = OffsetDateTime.parse(OperationArguments.text(args, "startsAt", 40)).toInstant();
            end = OffsetDateTime.parse(OperationArguments.text(args, "endsAt", 40)).toInstant();
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("排班时间须带时区偏移", ex);
        }
        if (start.getNano() % 1_000_000 != 0 || end.getNano() % 1_000_000 != 0
                || !end.isAfter(start) || Duration.between(start, end).compareTo(Duration.ofHours(24)) > 0) {
            throw new IllegalArgumentException("班次长度须大于零且最多 24 小时");
        }
        OperationArguments.text(args, "job", 80);
        String membership = "SELECT m.id FROM v2_saas_member m JOIN v2_saas_member_store ms ON ms.member_id=m.id "
                + "JOIN v2_saas_store s ON s.id=ms.saas_store_id AND s.tenant_id=m.tenant_id "
                + "WHERE m.tenant_id=? AND s.id=? AND m.id=? AND m.status='ACTIVE' AND s.status='ACTIVE'";
        List<Long> ids = jdbc.queryForList(membership + (lock ? " FOR UPDATE" : ""), Long.class,
                ctx.getTenantId(), ctx.getSaasStoreId(), member);
        if (ids.size() != 1) throw new IllegalArgumentException("成员不在该门店的有效排班名单内");
        // Locking the membership row serializes shifts for the same person, even across stores.
        List<String> conflicts = jdbc.queryForList("SELECT proposal_id FROM v2_saas_staff_shift WHERE tenant_id=? AND member_id=? "
                + "AND start_ms < ? AND end_ms > ? LIMIT 1" + (lock ? " FOR UPDATE" : ""),
                String.class, ctx.getTenantId(), member, end.toEpochMilli(), start.toEpochMilli());
        if (!conflicts.isEmpty()) throw new ApiException(409, "STALE_PROPOSAL", "成员已有重叠班次");
        return new long[]{start.toEpochMilli(), end.toEpochMilli()};
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, Object> execute(TenantContext ctx, String proposalId, Map<String, Object> args) {
        long[] times = check(ctx, args, true);
        jdbc.update("INSERT INTO v2_saas_staff_shift (proposal_id,tenant_id,store_id,member_id,start_ms,end_ms,job,created_by) "
                + "VALUES (?,?,?,?,?,?,?,?)", proposalId, ctx.getTenantId(), ctx.getSaasStoreId(), args.get("memberId"),
                times[0], times[1], OperationArguments.text(args, "job", 80), ctx.getAdminId());
        return jdbc.queryForMap("SELECT proposal_id AS proposalId,member_id AS memberId,start_ms AS startsAtMs,"
                + "end_ms AS endsAtMs,job FROM v2_saas_staff_shift WHERE tenant_id=? AND store_id=? AND proposal_id=?",
                ctx.getTenantId(), ctx.getSaasStoreId(), proposalId);
    }
}
