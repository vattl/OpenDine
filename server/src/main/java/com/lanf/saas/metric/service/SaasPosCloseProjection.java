package com.lanf.saas.metric.service;

import com.lanf.common.ApiException;
import com.lanf.saas.analytics.ClosedPosReceipts;
import com.lanf.saas.ingestion.entity.SaasFactOrder;
import com.lanf.saas.tenant.service.SaasBusinessCalendar;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** Projects closed, whole-store days using their original ledger watermark and store-local cutoff. */
@Service
public class SaasPosCloseProjection {
    private final JdbcTemplate jdbc;

    public SaasPosCloseProjection(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<SaasFactOrder> days(int shop, SaasBusinessCalendar.Window window, String from, String to) {
        if (!StringUtils.hasText(from) && !StringUtils.hasText(to)) {
            from = jdbc.queryForObject("SELECT MAX(business_day) FROM t_daily_close_snapshot"
                    + " WHERE shop_id=? AND merchant_key='ALL' AND state='CLOSED'", String.class, shop);
            if (from == null) {
                throw invalid("门店尚无完整关账日");
            }
            to = from;
        }
        LocalDate first = parse(StringUtils.hasText(from) ? from : to);
        LocalDate last = parse(StringUtils.hasText(to) ? to : from);
        long span = ChronoUnit.DAYS.between(first, last) + 1;
        if (span < 1 || span > 31) {
            throw invalid("每次同步 1 至 31 个营业日");
        }
        List<Close> closes = jdbc.query("SELECT id,business_day,window_start,window_end,order_count,"
                        + "cutoff_ledger_id,snapshot_hash,financial_bridge_json,total_sales_fen,discount_amount_fen"
                        + " FROM t_daily_close_snapshot WHERE shop_id=? AND merchant_key='ALL' AND state='CLOSED'"
                        + " AND business_day BETWEEN ? AND ? ORDER BY business_day FOR UPDATE",
                (r, i) -> new Close(r), shop, first.toString(), last.toString());
        if (closes.size() != span) {
            throw invalid("所选期间缺少整店关账快照");
        }
        List<SaasFactOrder> facts = new ArrayList<>();
        for (Close close : closes) {
            LocalDate expected = first.plusDays(facts.size());
            if (!expected.equals(close.day) || !close.start.equals(localStart(window, expected))
                    || !close.end.equals(localStart(window, expected.plusDays(1)))) {
                throw invalid("关账快照的窗口与营业日设置不符");
            }
            ClosedPosReceipts.Amounts amounts = ClosedPosReceipts.read(jdbc, shop, close.watermark, close.start,
                    close.end, close.bridge);
            SaasFactOrder fact = new SaasFactOrder();
            fact.setSourceRecordId("close-day:" + expected);
            fact.setExternalOrderNo("POS-CLOSE-" + close.id);
            fact.setBusinessDate(expected.toString());
            fact.setOrderedAt(window.start(expected));
            fact.setChannel("POS");
            fact.setOrderStatus("SETTLED");
            fact.setGrossAmountFen(close.gross);
            fact.setDiscountAmountFen(close.discount);
            fact.setNetAmountFen(amounts.paid);
            fact.setRefundAmountFen(amounts.refunded);
            fact.setObservedOrderCount(close.orders);
            fact.setCloseSnapshotId(close.id);
            fact.setCloseSnapshotSha(close.sha);
            fact.setItemCount(0);
            fact.setSourceVersion(com.lanf.saas.ingestion.service.SaasReportFacts.POS_CLOSE);
            fact.setIngestedAt(new Date());
            facts.add(fact);
        }
        return facts;
    }

    private static LocalDate parse(String date) {
        try {
            return LocalDate.parse(date.trim());
        } catch (java.time.DateTimeException ex) {
            throw invalid("营业日格式应为 YYYY-MM-DD");
        }
    }

    private static LocalDateTime localStart(SaasBusinessCalendar.Window window, LocalDate day) {
        return LocalDateTime.ofInstant(window.start(day).toInstant(), window.getZone());
    }

    private static ApiException invalid(String message) {
        return new ApiException(409, "SAAS_POS_EVIDENCE_INCOMPLETE", message);
    }

    private static final class Close {
        final long id;
        final LocalDate day;
        final LocalDateTime start;
        final LocalDateTime end;
        final int orders;
        final long watermark;
        final String sha;
        final String bridge;
        final long gross;
        final long discount;

        Close(ResultSet row) throws SQLException {
            id = row.getLong("id");
            day = LocalDate.parse(row.getString("business_day"));
            start = row.getObject("window_start", LocalDateTime.class);
            end = row.getObject("window_end", LocalDateTime.class);
            orders = row.getInt("order_count");
            watermark = row.getLong("cutoff_ledger_id");
            sha = row.getString("snapshot_hash");
            bridge = row.getString("financial_bridge_json");
            gross = row.getLong("total_sales_fen");
            discount = row.getLong("discount_amount_fen");
            if (id <= 0 || start == null || end == null || orders < 0 || row.getObject("order_count") == null
                    || watermark < 0 || row.getObject("cutoff_ledger_id") == null || sha == null
                    || !sha.matches("[0-9a-fA-F]{64}") || row.getObject("total_sales_fen") == null
                    || row.getObject("discount_amount_fen") == null || gross < 0 || discount < 0) {
                throw invalid("关账快照佐证不完整");
            }
        }
    }
}
