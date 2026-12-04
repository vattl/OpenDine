package com.lanf.saas.analytics;

import com.lanf.common.ApiException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class SaasAnalyticsCsv {
    static final int MAX_BYTES = 1024 * 1024;
    static final int MAX_ROWS = 5000;
    static final String HEADER = "externalOrderId,completedAt,paidFen,refundedFen,costFen";

    private SaasAnalyticsCsv() {}

    static byte[] readBounded(InputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int count;
        while ((count = input.read(chunk)) != -1) {
            if (buffer.size() + count > MAX_BYTES) {
                throw new ApiException(413, "SAAS_IMPORT_TOO_LARGE", "CSV 文件不能超过 1 MiB");
            }
            buffer.write(chunk, 0, count);
        }
        return buffer.toByteArray();
    }

    static List<Sale> parse(byte[] bytes, LocalDate from, LocalDate through, ZoneId zone, LocalTime close) {
        requireSize(bytes);
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw invalid("CSV 必须使用 UTF-8");
        }
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        String[] lines = text.split("\\r?\\n", MAX_ROWS + 3);
        int last = lines.length - 1;
        if (lines[last].isEmpty()) {
            last--;
        }
        if (last < 1 || last > MAX_ROWS || !HEADER.equals(lines[0])) {
            throw invalid("CSV 表头须匹配模板，且须有 1 至 5000 条订单");
        }
        List<Sale> sales = new ArrayList<>();
        Set<String> orderIds = new HashSet<>();
        for (int line = 1; line <= last; line++) {
            String[] fields = lines[line].split(",", -1);
            if (fields.length != 5 || !fields[0].matches("[A-Za-z0-9._:/-]{1,128}")) {
                throw invalidRow(line);
            }
            try {
                Instant completedAt = Instant.parse(fields[1]);
                LocalDate day = businessDay(completedAt, zone, close);
                long paid = fen(fields[2]);
                long refunded = fen(fields[3]);
                Long cost = fields[4].isEmpty() ? null : fen(fields[4]);
                String orderId = sha256(fields[0].getBytes(StandardCharsets.US_ASCII));
                if (refunded > paid || day.isBefore(from) || day.isAfter(through) || !orderIds.add(orderId)) {
                    throw invalidRow(line);
                }
                sales.add(new Sale(orderId, completedAt.toEpochMilli(), day, paid, refunded, cost));
            } catch (DateTimeException | ArithmeticException | NumberFormatException e) {
                throw invalidRow(line);
            }
        }
        return sales;
    }

    static void requireSize(byte[] bytes) {
        if (bytes == null || bytes.length > MAX_BYTES) {
            throw new ApiException(413, "SAAS_IMPORT_TOO_LARGE", "CSV 文件不能超过 1 MiB");
        }
    }

    static LocalDate businessDay(Instant time, ZoneId zone, LocalTime close) {
        ZonedDateTime local = time.atZone(zone);
        LocalDate date = local.toLocalDate();
        return local.toLocalTime().isBefore(close) ? date.minusDays(1) : date;
    }

    static String sha256(byte[] bytes) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            char[] hex = "0123456789abcdef".toCharArray();
            StringBuilder value = new StringBuilder(hash.length * 2);
            for (byte part : hash) {
                value.append(hex[(part & 0xFF) >>> 4]).append(hex[part & 0xF]);
            }
            return value.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static long fen(String amount) {
        if (!amount.matches("[0-9]{1,12}")) {
            throw new NumberFormatException("Invalid amount");
        }
        return Long.parseLong(amount);
    }

    private static ApiException invalidRow(int index) {
        return invalid("第 " + (index + 1) + " 行包含无效日期、金额或重复订单");
    }

    private static ApiException invalid(String message) {
        return new ApiException(400, "SAAS_INVALID_CSV", message);
    }

    static final class Sale {
        final String externalRefHash;
        final long closedAtMs;
        final LocalDate businessDay;
        final long paidFen;
        final long refundedFen;
        final Long costFen;

        Sale(String externalRefHash, long closedAtMs, LocalDate businessDay, long paidFen,
             long refundedFen, Long costFen) {
            this.externalRefHash = externalRefHash;
            this.closedAtMs = closedAtMs;
            this.businessDay = businessDay;
            this.paidFen = paidFen;
            this.refundedFen = refundedFen;
            this.costFen = costFen;
        }
    }
}
