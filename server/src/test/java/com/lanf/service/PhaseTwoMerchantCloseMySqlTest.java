package com.lanf.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.mapper.CashMovementMapper;
import com.lanf.mapper.DrawerSessionMapper;
import com.lanf.mapper.DailyStatMapper;
import com.lanf.mapper.MemberRechargeMapper;
import com.lanf.mapper.PaymentLedgerMapper;
import com.lanf.payment.service.OrderLedgerConsistencyService;
import com.lanf.security.JwtTokenService;
import com.lanf.service.impl.DailyStatServiceImpl;
import com.lanf.service.impl.IOrderServiceImpl;
import com.lanf.service.impl.MemberRechargeServiceImpl;
import com.lanf.mapper.AdminMapper;
import com.lanf.mapper.DailyAdjustmentMapper;
import com.lanf.mapper.DailyCloseSnapshotMapper;
import com.lanf.mapper.ShopMapper;
import com.lanf.service.impl.IAdminServiceImpl;
import com.lanf.service.impl.DailyCloseServiceImpl;
import com.lanf.service.impl.ShopServiceImpl;
import java.lang.reflect.Proxy;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PhaseTwoMerchantCloseMySqlTest {
    private static <T> T mapper(SqlSessionTemplate session, Class<T> type) {
        if (!session.getConfiguration().hasMapper(type)) {
            session.getConfiguration().addMapper(type);
        }
        return session.getMapper(type);
    }

    private static DailyCloseServiceImpl reportService(JointMemberWalletPrivacyFixture f) {
        SqlSessionTemplate session = (SqlSessionTemplate) ReflectionTestUtils.getField(
                Proxy.getInvocationHandler(f.userMapper), "sqlSession");
        ShopServiceImpl shops = new ShopServiceImpl();
        ReflectionTestUtils.setField(shops, "baseMapper", mapper(session, ShopMapper.class));
        IAdminServiceImpl admins = new IAdminServiceImpl();
        ReflectionTestUtils.setField(admins, "baseMapper", mapper(session, AdminMapper.class));
        DailyCloseServiceImpl service = new DailyCloseServiceImpl();
        ReflectionTestUtils.setField(service, "shopService", shops);
        ReflectionTestUtils.setField(service, "adminService", admins);
        ReflectionTestUtils.setField(service, "snapshotMapper", mapper(session, DailyCloseSnapshotMapper.class));
        ReflectionTestUtils.setField(service, "adjustmentMapper", mapper(session, DailyAdjustmentMapper.class));
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "paymentLedgerMapper", mapper(session, PaymentLedgerMapper.class));
        ReflectionTestUtils.setField(service, "cashMovementMapper", mapper(session, CashMovementMapper.class));
        ReflectionTestUtils.setField(service, "drawerSessionMapper", mapper(session, DrawerSessionMapper.class));
        ReflectionTestUtils.setField(service, "orderLedgerConsistencyService", new OrderLedgerConsistencyService(f.ledgers));
        ReflectionTestUtils.setField(service, "jwtTokenService", new JwtTokenService("0123456789abcdef0123456789abcdef", ""));
        IOrderServiceImpl orders = new IOrderServiceImpl();
        ReflectionTestUtils.setField(orders, "baseMapper", f.orders);
        ReflectionTestUtils.setField(service, "orderService", orders);
        MemberRechargeServiceImpl recharges = new MemberRechargeServiceImpl();
        ReflectionTestUtils.setField(recharges, "baseMapper", mapper(session, MemberRechargeMapper.class));
        ReflectionTestUtils.setField(service, "memberRechargeService", recharges);
        DailyStatServiceImpl stats = new DailyStatServiceImpl();
        ReflectionTestUtils.setField(stats, "baseMapper", mapper(session, DailyStatMapper.class));
        ReflectionTestUtils.setField(service, "dailyStatService", stats);
        return service;
    }

    private static void snapshot(JointMemberWalletPrivacyFixture f, String day, String merchant, int fen) {
        f.jdbc.update("INSERT INTO t_daily_close_snapshot "
                        + "(snapshot_no, shop_id, business_day, merchant_key, window_start, window_end, "
                        + "total_sales_fen, net_sales_fen, operator_id) "
                        + "VALUES (?,1,?,?,TIMESTAMP(?,'04:00'),TIMESTAMP(?,'04:00') + INTERVAL 1 DAY,?,?,1)",
                f.token.substring(0, 10) + day + merchant, day, merchant, day, day, fen, fen);
    }

    private static void verify(DailyCloseServiceImpl service, String day, String merchant, int fen) {
        Map<String, Object> report = service.generateZReport(1, day, merchant);
        assertEquals("Z_REPORT", report.get("report_type"));
        assertEquals(day, report.get("business_day"));
        assertEquals(merchant, report.get("merchant_key"), "Requested merchant scope for " + day);
        Map<?, ?> sales = (Map<?, ?>) report.get("sales_summary");
        assertEquals(fen, ((Number) sales.get("net_sales_fen")).intValue());
    }

    private void verifyDays(boolean consolidated) throws Exception {
        try (JointMemberWalletPrivacyFixture f = new JointMemberWalletPrivacyFixture()) {
            f.rollbackOnly(() -> {
                DailyCloseServiceImpl service = reportService(f);
                String[] days = {"2025-07-11", "2025-07-12"};
                for (int i = 0; i < days.length; i++) {
                    snapshot(f, days[i], "ALL", 3000 + i * 300);
                    snapshot(f, days[i], "default", 1000 + i * 100);
                    snapshot(f, days[i], "small_amount", 2000 + i * 200);
                }
                for (int i = 0; i < days.length; i++) {
                    if (consolidated) {
                        verify(service, days[i], "ALL", 3000 + i * 300);
                    } else {
                        verify(service, days[i], "default", 1000 + i * 100);
                        verify(service, days[i], "small_amount", 2000 + i * 200);
                    }
                }
            });
        }
    }

    @Test void twoMerchantsCanCloseTheSameBusinessDayInSequence() throws Exception {
        try (JointMemberWalletPrivacyFixture f = new JointMemberWalletPrivacyFixture()) {
            f.rollbackOnly(() -> {
                DailyCloseServiceImpl service = reportService(f);
                String day = "2025-07-11";
                for (String merchant : new String[]{"small_amount", "default"}) {
                    Map<String, Object> precheck = service.precheck(1, 1, day);
                    String token = (String) precheck.get("precheck_token");
                    org.junit.jupiter.api.Assertions.assertNotNull(token,
                            () -> merchant + " precheck after previous settlement: " + precheck.get("blockers"));
                    service.settle(1, 1, day, token, null, false, f.token + merchant, merchant);
                    assertEquals(true, service.settle(1, 1, day, token, null, false,
                            f.token + merchant, merchant).get("idempotent"));
                    org.junit.jupiter.api.Assertions.assertThrows(com.lanf.common.ApiException.class,
                            () -> service.settle(1, 1, day, token, null, false,
                                    f.token + merchant + "duplicate", merchant));
                    assertEquals(1, f.jdbc.queryForObject("SELECT COUNT(*) FROM t_daily_close_snapshot "
                            + "WHERE shop_id=1 AND business_day=? AND merchant_key=? AND state='CLOSED'",
                            Integer.class, day, merchant));
                }
            });
        }
    }

    @Test void closingAnotherMerchantPreservesReopenedSnapshot() throws Exception {
        try (JointMemberWalletPrivacyFixture f = new JointMemberWalletPrivacyFixture()) {
            f.rollbackOnly(() -> {
                String day = "2025-07-11";
                snapshot(f, day, "small_amount", 2000);
                f.jdbc.update("UPDATE t_daily_close_snapshot SET state='REOPENED' WHERE shop_id=1 AND business_day=?", day);
                Map<String, Object> original = f.jdbc.queryForMap("SELECT * FROM t_daily_close_snapshot WHERE shop_id=1 AND business_day=?", day);
                DailyCloseServiceImpl service = reportService(f);
                String token = (String) service.precheck(1, 1, day).get("precheck_token");
                org.junit.jupiter.api.Assertions.assertNotNull(token);
                service.settle(1, 1, day, token, null, false, f.token + "default", "default");
                assertEquals(original, f.jdbc.queryForMap("SELECT * FROM t_daily_close_snapshot WHERE id=?", original.get("id")));
                assertEquals(1, f.jdbc.queryForObject("SELECT COUNT(*) FROM t_daily_close_snapshot WHERE shop_id=1 AND business_day=? AND merchant_key='default' AND state='CLOSED'", Integer.class, day));
            });
        }
    }

    @Test void consolidatedCloseStillBlocksGlobalPrecheck() throws Exception {
        try (JointMemberWalletPrivacyFixture f = new JointMemberWalletPrivacyFixture()) {
            f.rollbackOnly(() -> {
                snapshot(f, "2025-07-11", "ALL", 3000);
                Map<String, Object> precheck = reportService(f).precheck(1, 1, "2025-07-11");
                org.junit.jupiter.api.Assertions.assertNull(precheck.get("precheck_token"));
                org.junit.jupiter.api.Assertions.assertTrue(precheck.get("blockers").toString()
                        .contains("DAILY_ALREADY_SETTLED"));
            });
        }
    }

    @Test void namedMerchantsReadTheirOwnClosedDays() throws Exception {
        verifyDays(false);
    }

    @Test void consolidatedClosedDayUsesItsOwnSnapshot() throws Exception {
        verifyDays(true);
    }
}
