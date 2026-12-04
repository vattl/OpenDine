package com.lanf.saas.analytics;

import com.lanf.common.ApiException;
import com.lanf.entity.Shop;
import com.lanf.saas.TenantAccess;
import com.lanf.saas.billing.SaasBillingEntitlements;
import com.lanf.service.IAdminPermissionService;
import com.lanf.service.IAdminShopAccessService;
import com.lanf.util.ShopBusinessWindowResolver;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Service
class SaasPosSourceService {
    private static final ZoneId POS_TIMEZONE = ZoneId.of("Asia/Shanghai");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");

    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final SaasBillingEntitlements entitlements;
    private final IAdminShopAccessService legacyScope;
    private final IAdminPermissionService legacyPermission;
    private final SaasAnalyticsService analytics;
    private final TransactionTemplate tx;

    SaasPosSourceService(JdbcTemplate jdbc, TenantAccess access, SaasBillingEntitlements entitlements,
                         IAdminShopAccessService legacyScope, IAdminPermissionService legacyPermission,
                         SaasAnalyticsService analytics, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.access = access;
        this.entitlements = entitlements;
        this.legacyScope = legacyScope;
        this.legacyPermission = legacyPermission;
        this.analytics = analytics;
        this.tx = new TransactionTemplate(manager);
        this.tx.setTimeout(15);
    }

    Map<String, Object> binding(int actor, long tenantId, long storeId) {
        return tx.execute(transaction -> {
            ownerStore(actor, tenantId, storeId);
            Binding existing = findBinding(tenantId, storeId);
            if (existing == null || !existing.active) {
                return bindingStatus(false, false);
            }
            if (authorizedLegacyShop(actor, existing.legacyShop) == null) {
                return bindingStatus(true, false);
            }
            return activeBinding(existing.legacyShop);
        });
    }

    Map<String, Object> bind(int actor, long tenantId, long storeId, int legacyShopId) {
        return tx.execute(transaction -> {
            TenantAccess.StoreScope store = ownerStore(actor, tenantId, storeId);
            Shop legacyShop = requireLegacyShop(actor, legacyShopId);
            Binding existing = findBinding(tenantId, storeId);
            if (existing != null && existing.legacyShop != legacyShopId) {
                throw bindingConflict();
            }
            LocalTime legacySettle = ShopBusinessWindowResolver.requireSettleTime(legacyShop);
            if (!store.timezone.equals(POS_TIMEZONE) || !store.settleTime.equals(legacySettle)) {
                Integer batches = jdbc.queryForObject("SELECT COUNT(*) FROM saas_analytics_batch"
                        + " WHERE tenant_id = ? AND store_id = ?", Integer.class, tenantId, storeId);
                if (batches == null || batches != 0) {
                    throw calendarConflict();
                }
                jdbc.update("UPDATE saas_store SET timezone = ?, settle_time = ? WHERE tenant_id = ? AND id = ?",
                        POS_TIMEZONE.getId(), Time.valueOf(legacySettle), tenantId, storeId);
            }
            if (existing == null) {
                try {
                    jdbc.update("INSERT INTO saas_analytics_pos_binding(tenant_id,store_id,legacy_shop_id,status,"
                                    + "authorized_by_admin,authorized_at_ms) VALUES (?,?,?,'ACTIVE',?,?)",
                            tenantId, storeId, legacyShopId, actor, System.currentTimeMillis());
                } catch (DuplicateKeyException e) {
                    throw bindingConflict();
                }
            } else if (!existing.active) {
                jdbc.update("UPDATE saas_analytics_pos_binding SET status = 'ACTIVE', authorized_by_admin = ?,"
                                + " authorized_at_ms = ?, revoked_by_admin = NULL, revoked_at_ms = NULL"
                                + " WHERE tenant_id = ? AND store_id = ?",
                        actor, System.currentTimeMillis(), tenantId, storeId);
            }
            return activeBinding(legacyShopId);
        });
    }

    Map<String, Object> revoke(int actor, long tenantId, long storeId) {
        return tx.execute(transaction -> {
            ownerStore(actor, tenantId, storeId);
            jdbc.update("UPDATE saas_analytics_pos_binding SET status = 'REVOKED', revoked_by_admin = ?,"
                            + " revoked_at_ms = ? WHERE tenant_id = ? AND store_id = ? AND status = 'ACTIVE'",
                    actor, System.currentTimeMillis(), tenantId, storeId);
            return bindingStatus(false, false);
        });
    }

    Map<String, Object> importClosedDays(int actor, long tenantId, long storeId, String from, String through) {
        SaasAnalyticsService.Window window = SaasAnalyticsService.Window.parse(from, through);
        long dayCount = ChronoUnit.DAYS.between(window.from, window.through) + 1;
        if (dayCount > 31) {
            throw new ApiException(400, "SAAS_INVALID_PERIOD", "每次最多可导入 31 个营业日");
        }
        return tx.execute(transaction -> {
            TenantAccess.StoreScope store = ownerStore(actor, tenantId, storeId);
            Binding binding = findBinding(tenantId, storeId);
            if (binding == null || !binding.active) {
                throw new ApiException(409, "SAAS_POS_NOT_BOUND", "请先授权关联历史 POS 门店");
            }
            Shop legacyShop = requireLegacyShop(actor, binding.legacyShop);
            if (!store.timezone.equals(POS_TIMEZONE)
                    || !store.settleTime.equals(ShopBusinessWindowResolver.requireSettleTime(legacyShop))) {
                throw calendarConflict();
            }
            entitlements.requireFeature(tenantId, storeId, SaasBillingEntitlements.HISTORY);
            List<ClosedWindow> closures = jdbc.query("SELECT id,business_day,window_start,window_end,order_count,"
                            + "cutoff_ledger_id,snapshot_hash,financial_bridge_json FROM t_daily_close_snapshot"
                            + " WHERE shop_id = ? AND merchant_key = 'ALL' AND state = 'CLOSED'"
                            + " AND business_day BETWEEN ? AND ? ORDER BY business_day FOR UPDATE",
                    (row, index) -> new ClosedWindow(row.getLong("id"), LocalDate.parse(row.getString("business_day")),
                            row.getObject("window_start", LocalDateTime.class), row.getObject("window_end", LocalDateTime.class),
                            row.getInt("order_count"), row.getObject("cutoff_ledger_id", Long.class),
                            row.getString("snapshot_hash"), row.getString("financial_bridge_json")),
                    binding.legacyShop, window.from.toString(), window.through.toString());
            if (closures.size() != dayCount) {
                throw new ApiException(409, "SAAS_POS_CLOSE_REQUIRED", "部分营业日缺少整店关账快照");
            }
            List<PosDay> days = new ArrayList<>();
            for (ClosedWindow closure : closures) {
                if (!window.from.plusDays(days.size()).equals(closure.day)
                        || !closure.day.atTime(store.settleTime).equals(closure.start)
                        || !closure.day.plusDays(1).atTime(store.settleTime).equals(closure.end)
                        || closure.id <= 0 || closure.cutoff == null || closure.cutoff < 0 || closure.orderCount < 0
                        || closure.sha == null || !SHA256.matcher(closure.sha).matches()) {
                    throw incompleteEvidence();
                }
                days.add(readClosedDay(binding.legacyShop, closure));
            }
            return analytics.importPosDays(actor, tenantId, storeId, window, binding.legacyShop, days);
        });
    }

    private PosDay readClosedDay(int legacyShopId, ClosedWindow close) {
        ClosedPosReceipts.Amounts amounts = ClosedPosReceipts.read(jdbc, legacyShopId, close.cutoff,
                close.start, close.end, close.bridge);
        return new PosDay(close.day, close.id, close.sha.toLowerCase(Locale.ROOT), close.cutoff, close.orderCount,
                amounts.paid, amounts.refunded);
    }

    private TenantAccess.StoreScope ownerStore(int actor, long tenantId, long storeId) {
        access.requireActiveTenant(tenantId);
        access.requireOwner(actor, tenantId, false);
        return access.requireStore(actor, tenantId, storeId, TenantAccess.Permission.IMPORT);
    }

    private Shop requireLegacyShop(int actor, int legacyShopId) {
        Shop shop = authorizedLegacyShop(actor, legacyShopId);
        if (shop == null) {
            throw new ApiException(404, "SAAS_POS_SOURCE_NOT_FOUND", "历史 POS 门店不存在或不在授权范围");
        }
        return shop;
    }

    private Shop authorizedLegacyShop(int actor, int legacyShopId) {
        if (!legacyScope.isSuperAdmin(actor)
                && !legacyPermission.getPermissionCodesByAdminId(actor).contains("report:export")) {
            return null;
        }
        return legacyScope.listAccessibleShops(actor).stream()
                .filter(shop -> shop != null && Integer.valueOf(legacyShopId).equals(shop.getId()))
                .findFirst().orElse(null);
    }

    private Binding findBinding(long tenantId, long storeId) {
        List<Binding> bindings = jdbc.query("SELECT legacy_shop_id,status FROM saas_analytics_pos_binding"
                        + " WHERE tenant_id = ? AND store_id = ?",
                (row, index) -> new Binding(row.getInt("legacy_shop_id"), "ACTIVE".equals(row.getString("status"))),
                tenantId, storeId);
        return bindings.isEmpty() ? null : bindings.get(0);
    }

    private static Map<String, Object> activeBinding(int legacyShopId) {
        Map<String, Object> data = bindingStatus(true, true);
        data.put("legacyShopId", legacyShopId);
        return data;
    }

    private static Map<String, Object> bindingStatus(boolean bound, boolean active) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("bound", bound);
        data.put("active", active);
        return data;
    }

    private static ApiException bindingConflict() {
        return new ApiException(409, "SAAS_POS_BINDING_CONFLICT", "该门店已存在历史 POS 关联，无法重复授权");
    }

    private static ApiException calendarConflict() {
        return new ApiException(409, "SAAS_POS_CALENDAR_CONFLICT", "原 POS 与当前门店使用的营业日分界不一致");
    }

    private static ApiException incompleteEvidence() {
        return new ApiException(409, "SAAS_POS_EVIDENCE_INCOMPLETE", "关账快照与可核对的实收退款流水不完整");
    }

    private static final class Binding {
        final int legacyShop;
        final boolean active;

        Binding(int legacyShop, boolean active) {
            this.legacyShop = legacyShop;
            this.active = active;
        }
    }

    private static final class ClosedWindow {
        final long id;
        final LocalDate day;
        final LocalDateTime start;
        final LocalDateTime end;
        final int orderCount;
        final Long cutoff;
        final String sha;
        final String bridge;

        ClosedWindow(long id, LocalDate day, LocalDateTime start, LocalDateTime end, int orderCount, Long cutoff,
                     String sha, String bridge) {
            this.id = id;
            this.day = day;
            this.start = start;
            this.end = end;
            this.orderCount = orderCount;
            this.cutoff = cutoff;
            this.sha = sha;
            this.bridge = bridge;
        }
    }

    static final class PosDay {
        final LocalDate day;
        final long snapshotId;
        final String snapshotSha;
        final long cutoffLedgerId;
        final int orderCount;
        final long paidFen;
        final long refundedFen;

        PosDay(LocalDate day, long snapshotId, String snapshotSha, long cutoffLedgerId, int orderCount, long paidFen,
               long refundedFen) {
            this.day = day;
            this.snapshotId = snapshotId;
            this.snapshotSha = snapshotSha;
            this.cutoffLedgerId = cutoffLedgerId;
            this.orderCount = orderCount;
            this.paidFen = paidFen;
            this.refundedFen = refundedFen;
        }
    }
}
