import 'dart:convert';

import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/app_state.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/admin_v21_theme.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_coupons_page.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_finance_page.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_orders_takeout_page.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_overview_page.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_rbac_page.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_time_range_bar.dart';
import 'package:admin_panel_flutter/src/features/auth/domain/auth_models.dart';
import 'package:admin_panel_flutter/src/features/daily_close/presentation/daily_reconciliation_page.dart';
import 'package:admin_panel_flutter/src/features/orders/domain/order_query.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

class _Wi144StubTransport implements HttpTransport {
  final List<({String method, Uri uri, Map<String, String> headers, String? body})>
      calls = [];

  @override
  Future<HttpResponseData> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    String? body,
    List<int>? bodyBytes,
  }) async {
    calls.add((method: method, uri: uri, headers: headers, body: body));
    final path = uri.path;
    Object resp;

    if (path == '/admin/analytics/commercial/overview') {
      resp = {
        'code': 0,
        'data': {
          'startDate': uri.queryParameters['startDate'] ?? '2026-10-22',
          'endDate': uri.queryParameters['endDate'] ?? '2026-10-28',
          'orderCount': 278,
          'netRevenueFen': 6290150,
          'refundAmountFen': 42800,
          'discountAmountFen': 382950,
          'rechargeAmountFen': 680000,
          'rechargePrincipalFen': 600000,
          'rechargeGiftFen': 80000,
          'distinctCustomerCount': 210,
          'repeatCustomerCount': 84,
          'repeatCustomerRate': 40.0,
          'dailyTrend': [
            {'date': '2026-10-27', 'orderCount': 39, 'netRevenueFen': 903000},
            {'date': '2026-10-28', 'orderCount': 46, 'netRevenueFen': 1066000},
          ],
        },
      };
    } else if (path == '/admin/report/overview') {
      final includeStored =
          uri.queryParameters['includeStoredBalance'] != 'false';
      resp = {
        'code': 0,
        'overview': {
          'metadata': {
            'shopId': 1,
            'shopName': '广州老非总店',
            'windowStart': '2026-10-01 04:00:00',
            'windowEnd': '2026-10-29 04:00:00',
            'isSettled': false,
          },
          'unavailable': <String>[],
          'revenue': {
            'revenue': 62901.50,
            'grossTotal': 66731.00,
            'discountTotal': 3829.50,
            'discountRate': '5.74%',
            'orderCount': 278,
            'storedConsume': 1860.00,
            'receivableAmount': 0.00,
          },
          'unsettled': {
            'unsettledTotal': 684.00,
            'unsettledGross': 720.00,
            'unsettledDiscount': 36.00,
            'unsettledOrders': 3,
            'dineInPersons': 11,
            'activeTables': 3,
            'totalTables': 28,
          },
          'operationalKpis': {
            'avgOrderAmount': 226.26,
            'avgTableAmount': 284.50,
            'tableTurnoverRate': 3.42,
            'dinerCount': 918,
            'refundAmount': 428.00,
            'serviceFee': 2754.00,
            'byChannel': {
              'all': {
                'avgOrderAmount': 226.26,
                'avgTableAmount': 284.50,
                'tableTurnoverRate': 3.42,
                'dinerCount': 918,
                'refundAmount': 428.00,
                'serviceFee': 2754.00,
              },
              'delivery': {
                'avgOrderAmount': 98.50,
                'avgTableAmount': 98.50,
                'tableTurnoverRate': 0.00,
                'dinerCount': 62,
                'refundAmount': 30.00,
                'serviceFee': 0.00,
              },
            },
          },
          'discounts': [
            {
              'name': '小程序满减优惠券',
              'count': 64,
              'amount': 1920.00,
              'percentage': '50.1%',
            },
          ],
          'dishSales': {
            'soldQuantity': 3178,
            'dishRevenue': 60147.50,
            'dishDiscountAmount': 3829.50,
            'dishSalesAmount': 63977.00,
            'refundQuantity': 24,
            'refundAmount': 428.00,
            'giftQuantity': 39,
            'giftAmount': 585.00,
            'grossRevenue': 66731.00,
            'otherRevenueDiff': 2754.00,
            'majorCategories': [
              {
                'rank': 1,
                'name': '招牌烧腊与碌鹅',
                'quantity': 986,
                'amount': 28420.00,
                'revenue': 26890.00,
              },
            ],
            'middleCategories': [
              {
                'rank': 1,
                'name': '老非秘制碌鹅(例)',
                'quantity': 412,
                'amount': 16892.00,
                'revenue': 16200.00,
              },
            ],
          },
          'reconciliation': {
            'totalCollections': includeStored ? 68901.50 : 67041.50,
            'bizCollections': includeStored ? 62901.50 : 61041.50,
            'memberRechargeCollections': 6000.00,
            'receivableRepayCollections': 0.00,
            'depositCollections': 0.00,
            'giftCardCollections': 0.00,
            'includeStoredBalance': includeStored,
            'hasAnomaly': false,
            'channelGroups': [
              {
                'seq': 1,
                'name': '在线支付',
                'totalAmount': 61421.50,
                'bizAmount': 55421.50,
                'rechargeAmount': 6000.00,
                'repayAmount': 0.00,
                'subChannels': [
                  {
                    'name': '微信支付',
                    'amount': 52180.50,
                    'bizAmount': 47180.50,
                    'orderCount': 211,
                  },
                  {
                    'name': '支付宝',
                    'amount': 9241.00,
                    'bizAmount': 8241.00,
                    'orderCount': 35,
                  },
                ],
              },
              {
                'seq': 2,
                'name': '现金支付',
                'totalAmount': 5620.00,
                'bizAmount': 5620.00,
                'rechargeAmount': 0.00,
                'repayAmount': 0.00,
                'subChannels': [],
              },
            ],
          },
          'member': {
            'totalMembers': 6034,
            'newMembers': 86,
            'rechargeTotal': 6800.00,
            'rechargePrincipal': 6000.00,
            'rechargeGift': 800.00,
            'memberConsumption': 1860.00,
            'storedBalancePool': 142580.00,
            'activeBalanceMembers': 412,
          },
        },
      };
    } else if (path == '/admin/order/list' && method == 'POST') {
      resp = {
        'code': 0,
        'data': {
          'records': [
            {
              'id': 901,
              'order_no': 'OD202610280921',
              'table_number': 'A08',
              'total_amount': 268.0,
              'goods_amount': 268.0,
              'pay_status': 'success',
              'order_type': '堂食',
            },
          ],
          'total': 1,
        },
      };
    } else if (path == '/admin/order/todayCount') {
      resp = {'code': 0, 'data': 46};
    } else if (path == '/admin/takeout/delivery/list') {
      resp = {
        'code': 0,
        'list': [
          {
            'id': 501,
            'order_id': 902,
            'order_no': 'OD202610280887',
            'dispatch_status': 'delivering',
            'zsq_rider_name': '陈师傅',
            'zsq_rider_phone': '13800009021',
          },
        ],
      };
    } else if (path == '/admin/takeout/delivery/tracking') {
      resp = {
        'code': 0,
        'tracking': {
          'shop': {'lat': 23.1291, 'lng': 113.2644},
          'user': {'lat': 23.1361, 'lng': 113.2744},
          'rider': {
            'name': '陈师傅',
            'phone': '138****9021',
            'lat': 23.1325,
            'lng': 113.2695,
          },
        },
      };
    } else if (path == '/admin/takeout/platforms' && method == 'GET') {
      resp = {
        'code': 0,
        'items': [
          {
            'id': 1,
            'shopId': 1,
            'platformCode': 'ZSQ',
            'platformName': '真省钱聚合运力',
            'integrationType': 'AGGREGATOR',
            'apiBaseUrl': 'https://open.zsq.example.com',
            'baseFeeFen': 500,
            'autoDispatch': true,
            'enabled': true,
            'builtin': true,
            'accountUsername': '15975017545',
            'accountUsernameMasked': '159****7545',
            'hasPassword': true,
            'accountRole': 'merchant',
            'loginMode': 'password',
          },
          {
            'id': 12,
            'shopId': 1,
            'platformCode': 'DADA_DIRECT',
            'platformName': '达达快送（商圈直连）',
            'integrationType': 'DIRECT_API',
            'merchantCode': 'DD_77102',
            'accountUsername': 'dada_shop01',
            'accountUsernameMasked': 'dad****op01',
            'hasPassword': true,
            'baseFeeFen': 600,
            'autoDispatch': false,
            'enabled': true,
            'builtin': false,
          },
        ],
      };
    } else if (path.startsWith('/admin/takeout/platforms/') &&
        method == 'PUT') {
      resp = {'code': 0, 'platform': {'id': 1}};
    } else if (path == '/admin/takeout/config') {
      resp = {
        'code': 0,
        'config': {
          'shop_id': 1,
          'enabled': 1,
          'min_order_amount': 68.00,
          'max_delivery_distance_km': 8.0,
          'free_delivery_threshold': 168.00,
          'free_delivery_max_distance_km': 5.0,
          'delivery_fee': 12.00,
          'lead_time_minutes': 30,
          'delivery_fee_tiers_json':
              '[{"toKm":3,"fee":5},{"toKm":4,"fee":8},{"toKm":5,"fee":10}]',
        },
      };
    } else if (path == '/admin/takeout/config/save' && method == 'POST') {
      resp = {'code': 0, 'config': {}};
    } else if (path == '/admin/order/invoice/list') {
      resp = {
        'code': 200,
        'data': {
          'total': 2,
          'page': 1,
          'limit': 50,
          'metrics': {
            'countWaiting': 2,
            'countSuccess': 18,
            'countPendingScan': 4,
            'countRejected': 1,
          },
          'list': [
            {
              'id': 701,
              'order_no': 'OD202610280921',
              'buyer_title': '广州数智餐饮管理有限公司',
              'buyer_tax_no': '91440101MA59XXXXXX',
              'invoice_amount': 268.00,
              'buyer_phone': '138****8820',
              'invoice_status': 'TITLE_SUBMITTED',
            },
            {
              'id': 702,
              'order_no': 'OD202610270512',
              'buyer_title': '个人（陈先生）',
              'invoice_amount': 156.00,
              'buyer_phone': '139****1029',
              'invoice_status': 'SUCCESS',
            },
          ],
        },
      };
    } else if (path == '/admin/order/invoice/insert-card' && method == 'POST') {
      resp = {'code': 200, 'msg': 'success'};
    } else if (path == '/admin/daily/z-reports') {
      resp = {
        'code': 0,
        'current_business_day': '2026-10-28',
        'next_close_business_day': '2026-10-28',
        'pending_day_count': 1,
        'items': [
          {
            'id': null,
            'snapshot_no': null,
            'business_day': '2026-10-28',
            'close_state': 'PENDING',
            'net_sales_fen': null,
            'order_count': null,
          },
          {
            'id': 47,
            'snapshot_no': 'SNAP-20261027-S1-047',
            'business_day': '2026-10-27',
            'close_state': 'CLOSED',
            'net_sales_fen': 903000,
            'order_count': 39,
            'operator_name': '店长 huadi',
          },
          {
            'id': 46,
            'snapshot_no': 'SNAP-20261026-S1-046',
            'business_day': '2026-10-26',
            'close_state': 'CLOSED',
            'net_sales_fen': 1264500,
            'order_count': 52,
            'operator_name': '收银主管 10018',
          },
        ],
      };
    } else if (path == '/admin/daily/context') {
      final statDate = uri.queryParameters['stat_date'] ?? '2026-10-27';
      final is26 = statDate == '2026-10-26';
      resp = {
        'code': 0,
        'data': {
          'stat_date': statDate,
          'is_already_settled': true,
          'existing_snapshot_no':
              is26 ? 'SNAP-20261026-S1-046' : 'SNAP-20261027-S1-047',
          'settled_at': is26 ? '2026-10-27 04:03:45' : '2026-10-28 04:06:12',
          'operator_name': is26 ? '收银主管 10018' : '店长 huadi',
          'summary': {
            'gross_sales': is26 ? 13490.0 : 9540.0,
            'total_amount': is26 ? 12645.0 : 9030.0,
            'discount_amount': is26 ? 845.0 : 510.0,
            'refund_amount': 0.0,
            'variance': 0.0,
            'order_count': is26 ? 52 : 39,
          },
          'channel_details': [
            {
              'channel': 'wechat',
              'channel_name': '微信支付 APIv3',
              'count': is26 ? 42 : 31,
              'receivable_amount': is26 ? 10415.0 : 7620.0,
              'refund_amount': 0.0,
              'net_amount': is26 ? 10415.0 : 7620.0,
              'variance': 0.0,
            },
          ],
        },
      };
    } else if (path == '/admin/daily/grossProfit') {
      resp = {'code': 0, 'data': {'cost': 3100.0, 'rate': 65.7}};
    } else if (path == '/admin/reconciliation/overview') {
      resp = {
        'code': 0,
        'layer1_order_vs_ledger': {'diff_fen': 0},
        'layer2_ledger_vs_channel': {'imported_batches': 2},
        'layer3_fee_and_settlement': {
          'net_settlement_fen': 6105297,
          'channel_fee_fen': 36853,
        },
        'open_cases_count': 0,
      };
    } else if (path == '/admin/reconciliation/batches') {
      resp = {
        'code': 0,
        'batches': [
          {
            'id': 1,
            'batch_no': 'BAT-20261027-9F2A1C',
            'statement_date': '2026-10-27',
            'channel': 'WECHAT',
            'total_count': 31,
            'total_amount_fen': 762000,
            'total_fee_fen': 4572,
          },
        ],
      };
    } else if (path == '/admin/reconciliation/cases') {
      resp = {'code': 0, 'cases': []};
    } else if (path == '/admin/member/recharge/list') {
      resp = {
        'code': 0,
        'items': [
          {
            'id': 10,
            'order_no': 'RC202610281822',
            'channel': 'wechat',
            'recharge_amount': 1000.0,
            'gift_amount': 150.0,
            'total_amount': 1150.0,
            'status': 'paid',
            'created_at': '2026-10-28 18:22:09',
          },
        ],
      };
    } else if (path == '/admin/coupon/list') {
      resp = {'code': 0, 'items': []};
    } else if (path == '/admin/analytics/commercial/coupon-attribution') {
      resp = {
        'code': 0,
        'data': {
          'totalOrders': 18,
          'totalGmvFen': 286000,
          'totalDiscountFen': 27000,
          'totalNetContributionFen': 259000,
          'roi': 9.59,
          'byCoupon': [],
          'records': [],
        },
      };
    } else if (path == '/admin/access/approvals') {
      resp = {
        'code': 0,
        'items': [
          {
            'id': 31,
            'approvalCode': 'APV-20261028-01',
            'bizType': 'ORDER_DISCOUNT',
            'requesterName': '收银员小李',
            'approverName': '张店长',
            'reason': '老客整单 7.5 折授权',
            'status': 'CONSUMED',
            'createdAt':
                '${v21DateIso(V21TimeRangeValue.resolveBusinessAnchorDate(DateTime.now()))} 19:20:00',
          },
        ],
      };
    } else {
      resp = {'code': 0, 'items': [], 'data': {}};
    }

    return HttpResponseData(
      statusCode: 200,
      body: jsonEncode(resp),
      headers: const {'content-type': 'application/json'},
    );
  }
}

AppState _buildAuthedAppState() {
  final state = AppState(initialBaseUrl: 'http://127.0.0.1:28081');
  state.applySession(
    const LoginSession(
      token: 'wi144-jwt-token',
      scope: 'ALL',
      adminId: 10242,
      actorName: 'huadi',
      displayName: '店长 huadi',
      isSuperAdmin: true,
      permissions: {
        'statistics:view',
        'report:view',
        'order:view',
        'order:operate',
        'order:config',
        'daily:view',
        'payment:config:read',
        'coupon:manage',
        'user:view',
        'admin:manage',
        'access:view',
        'access:manage',
      },
      shops: [ShopSummary(id: 1, name: '广州老非总店', code: 'SHOP-01')],
    ),
  );
  return state;
}

void main() {
  group('WI-144 Unit Contracts', () {
    test('V21TimeRangeValue resolves presets and OrderQuery serializes startTime/endTime', () {
      final anchor = DateTime(2026, 10, 28, 15, 30);
      final today = V21TimeRangeValue.fromPreset(V21TimePreset.today, now: anchor);
      expect(today.startIso, '2026-10-28');
      expect(today.endIso, '2026-10-28');
      expect(today.startDateTimeText, '2026-10-28 00:00:00');
      expect(today.endDateTimeText, '2026-10-28 23:59:59');

      final days7 = V21TimeRangeValue.fromPreset(V21TimePreset.days7, now: anchor);
      expect(days7.startIso, '2026-10-22');
      expect(days7.endIso, '2026-10-28');
      expect(days7.daySpan, 7);

      final lastMonth = V21TimeRangeValue.fromPreset(V21TimePreset.lastMonth, now: anchor);
      expect(lastMonth.startIso, '2026-09-01');
      expect(lastMonth.endIso, '2026-09-30');

      const defaultQuery = OrderQuery();
      expect(defaultQuery.toRequestBody().containsKey('startTime'), isFalse);

      final timedQuery = defaultQuery.copyWith(
        startTime: today.startIso,
        endTime: today.endIso,
      );
      final body = timedQuery.toRequestBody();
      expect(body['startTime'], '2026-10-28');
      expect(body['endTime'], '2026-10-28');
    });

    test('V21TimeRangeValue shifts business anchor to previous calendar day before settle_time (00:30 < 04:00)', () {
      // 2026-11-30 00:30 尚未到默认 04:00 切日时间，当前营业日应为 2026-11-29
      final afterMidnight = DateTime(2026, 11, 30, 0, 30);
      final today = V21TimeRangeValue.fromPreset(
        V21TimePreset.today,
        now: afterMidnight,
      );
      expect(today.startIso, '2026-11-29');
      expect(today.endIso, '2026-11-29');

      final yesterday = V21TimeRangeValue.fromPreset(
        V21TimePreset.yesterday,
        now: afterMidnight,
      );
      expect(yesterday.startIso, '2026-11-28');
      expect(yesterday.endIso, '2026-11-28');

      final days7 = V21TimeRangeValue.fromPreset(
        V21TimePreset.days7,
        now: afterMidnight,
      );
      expect(days7.startIso, '2026-11-23');
      expect(days7.endIso, '2026-11-29');

      // 到达 04:00 切日时间后，切入 2026-11-30 营业日
      final atSettle = DateTime(2026, 11, 30, 4, 0);
      final todayAfterSettle = V21TimeRangeValue.fromPreset(
        V21TimePreset.today,
        now: atSettle,
      );
      expect(todayAfterSettle.startIso, '2026-11-30');
      expect(todayAfterSettle.endIso, '2026-11-30');

      // 支持自定义切日时间（例如 05:30）
      final customBefore = V21TimeRangeValue.fromPreset(
        V21TimePreset.today,
        now: DateTime(2026, 11, 30, 5, 15),
        settleTime: '营业日 05:30 切日',
      );
      expect(customBefore.startIso, '2026-11-29');
    });

    test('V21DistanceFeeTier & V21TakeoutFeePreviewCalculator compute tiers and live fees accurately', () {
      final tiers = V21DistanceFeeTier.parseJsonString(
        '[{"toKm":3,"fee":5},{"toKm":4,"fee":8},{"toKm":5,"fee":10}]',
      );
      expect(tiers.length, 3);
      expect(tiers[0].fromKm, 0.0);
      expect(tiers[1].fromKm, 3.0);
      expect(tiers[2].fromKm, 4.0);
      expect(
        V21DistanceFeeTier.encodeTiersJson(tiers),
        '[{"toKm":3.0,"fee":5.0},{"toKm":4.0,"fee":8.0},{"toKm":5.0,"fee":10.0}]',
      );

      expect(
        V21TakeoutFeePreviewCalculator.preview(
          distanceKm: 3.6,
          orderAmount: 96.0,
          minOrderAmount: 68.0,
          maxDeliveryDistanceKm: 8.0,
          freeDeliveryThreshold: 168.0,
          freeDeliveryMaxDistanceKm: 5.0,
          fallbackDeliveryFee: 12.0,
          tiers: tiers,
        ),
        '¥8.00（命中 3.0~4.0km 阶梯）',
      );

      expect(
        V21TakeoutFeePreviewCalculator.preview(
          distanceKm: 4.5,
          orderAmount: 188.0,
          minOrderAmount: 68.0,
          maxDeliveryDistanceKm: 8.0,
          freeDeliveryThreshold: 168.0,
          freeDeliveryMaxDistanceKm: 5.0,
          fallbackDeliveryFee: 12.0,
          tiers: tiers,
        ),
        contains('¥0.00'),
      );
    });
  });

  group('WI-144 Widget & Adaptive Suites', () {
    testWidgets(
      'V21TimeRangeBar opens V21DualCalendarRangeDialog and applies custom range cleanly at 1280x800',
      (tester) async {
        tester.view.physicalSize = const Size(1280, 800);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.resetPhysicalSize);

        final anchor = DateTime(2026, 10, 28, 12, 0);
        V21TimeRangeValue current =
            V21TimeRangeValue.fromPreset(V21TimePreset.days7, now: anchor);

        await tester.pumpWidget(
          StatefulBuilder(
            builder: (ctx, setState) => MaterialApp(
              theme: V21Colors.buildTheme(Brightness.light),
              home: Scaffold(
                body: Padding(
                  padding: const EdgeInsets.all(16),
                  child: V21TimeRangeBar(
                    value: current,
                    referenceNow: anchor,
                    onChanged: (next) => setState(() => current = next),
                  ),
                ),
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.text('2026-10-22 ~ 2026-10-28'), findsOneWidget);

        // Open dual-month calendar dialog
        await tester.tap(find.byKey(const Key('v21-timebar-date-trigger')));
        await tester.pumpAndSettle();

        expect(find.text('选择查询时间范围（营业日口径）'), findsOneWidget);
        expect(find.text('2026 年 9 月'), findsOneWidget);
        expect(find.text('2026 年 10 月'), findsOneWidget);

        // Pick 2026-09-15 ~ 2026-10-05 across the two side-by-side months
        await tester.tap(find.byKey(const ValueKey('v21-cal-day-2026-09-15')));
        await tester.pump();
        await tester.tap(find.byKey(const ValueKey('v21-cal-day-2026-10-05')));
        await tester.pump();
        await tester.tap(find.byKey(const Key('v21-cal-apply-btn')));
        await tester.pumpAndSettle();

        expect(current.preset, V21TimePreset.custom);
        expect(current.startIso, '2026-09-15');
        expect(current.endIso, '2026-10-05');
        expect(find.text('2026-09-15 ~ 2026-10-05'), findsOneWidget);
      },
    );

    testWidgets(
      'V21OverviewPage renders clean L2 bar and 4-tab V21BusinessReportView using /admin/report/overview only',
      (tester) async {
        tester.view.physicalSize = const Size(1280, 800);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.resetPhysicalSize);

        final transport = _Wi144StubTransport();
        final appState = _buildAuthedAppState();
        final client = AdminApiClient(
          baseUrl: appState.baseUrl,
          transport: transport,
          token: appState.token,
          shopId: appState.currentShopId,
        );

        await tester.pumpWidget(
          MaterialApp(
            theme: V21Colors.buildTheme(Brightness.light),
            home: Scaffold(
              body: V21OverviewPage(
                appState: appState,
                client: client,
                onOpenAdvisor: () {},
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();

        // Tab 0: 经营大屏严格展示实收净额与会员充值实收本金（不含虚拟赠金）
        expect(find.text('实收净额'), findsOneWidget);
        expect(find.text('会员充值实收'), findsOneWidget);
        expect(find.text('¥6000.00'), findsOneWidget);
        expect(find.text('¥6800.00'), findsNothing);
        final dashCall = transport.calls.firstWhere(
          (c) => c.uri.path == '/admin/analytics/commercial/overview',
        );

        // Switch to Tab 1: 经营报表（自动继承经营大屏当前时间区间，保证指标对齐）
        await tester.tap(find.text('经营报表'));
        await tester.pumpAndSettle();
        final repCall = transport.calls.firstWhere(
          (c) => c.uri.path == '/admin/report/overview',
        );
        expect(
          repCall.uri.queryParameters['startDate'],
          dashCall.uri.queryParameters['startDate'],
        );
        expect(
          repCall.uri.queryParameters['endDate'],
          dashCall.uri.queryParameters['endDate'],
        );

        // Tab 1: 营业数据 (Hero + Unsettled + Channel KPI switch)
        expect(find.text('62901.50'), findsOneWidget);
        expect(find.text('66731.00'), findsOneWidget);
        expect(find.text('684.00'), findsOneWidget);
        expect(find.text('小程序满减优惠券'), findsOneWidget);

        await tester.tap(find.text('外卖'));
        await tester.pumpAndSettle();
        expect(find.text('¥98.50'), findsWidgets);

        // Tab 2: 菜品销售 (8 KPIs + major/middle category switch)
        await tester.tap(find.byKey(const ValueKey('v21-report-subtab-2')));
        await tester.pumpAndSettle();
        expect(find.text('3178'), findsOneWidget);
        expect(find.text('招牌烧腊与碌鹅'), findsOneWidget);
        await tester.tap(find.text('菜品中类 / 热销单品'));
        await tester.pumpAndSettle();
        expect(find.text('老非秘制碌鹅(例)'), findsOneWidget);

        // Tab 3: 收款对账 (includeStoredBalance toggle + expandable channel tree)
        await tester.tap(find.byKey(const ValueKey('v21-report-subtab-3')));
        await tester.pumpAndSettle();
        expect(find.text('68901.50'), findsOneWidget);
        expect(find.textContaining('微信支付 (211 笔)'), findsOneWidget);

        await tester.tap(find.text('不计入储值消费'));
        await tester.pumpAndSettle();
        expect(find.text('67041.50'), findsOneWidget);
        expect(
          transport.calls.any(
            (c) =>
                c.uri.path == '/admin/report/overview' &&
                c.uri.queryParameters['includeStoredBalance'] == 'false',
          ),
          isTrue,
        );

        // Tab 4: 会员数据
        await tester.tap(find.byKey(const ValueKey('v21-report-subtab-4')));
        await tester.pumpAndSettle();
        expect(find.text('6034 人'), findsOneWidget);
        expect(find.text('¥142580.00'), findsOneWidget);

        // Zero /cashier/* requests
        expect(
          transport.calls.where((c) => c.uri.path.startsWith('/cashier/')),
          isEmpty,
        );
      },
    );

    testWidgets(
      'V21OrdersTakeoutPage supports ZSQ credential modal, distance fee tier save, and invoice card repush',
      (tester) async {
        tester.view.physicalSize = const Size(1440, 900);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.resetPhysicalSize);

        final transport = _Wi144StubTransport();
        final appState = _buildAuthedAppState();
        final client = AdminApiClient(
          baseUrl: appState.baseUrl,
          transport: transport,
          token: appState.token,
          shopId: appState.currentShopId,
        );

        await tester.pumpWidget(
          MaterialApp(
            theme: V21Colors.buildTheme(Brightness.light),
            home: Scaffold(
              body: V21OrdersTakeoutPage(
                appState: appState,
                client: client,
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();

        // Tab 0 (OrderConsolePage) sent startTime & endTime defaulting to today
        final orderListCall = transport.calls.firstWhere(
          (c) => c.method == 'POST' && c.uri.path == '/admin/order/list',
        );
        final orderBody =
            jsonDecode(orderListCall.body!) as Map<String, dynamic>;
        expect(orderBody.containsKey('startTime'), isTrue);
        expect(orderBody['startTime'], orderBody['endTime']);

        // Switch to Tab 2: 配送运力与距离配送费
        await tester.tap(find.text('配送运力与距离配送费'));
        await tester.pumpAndSettle();

        expect(find.text('账号：159****7545'), findsOneWidget);
        expect(find.text('密码已加密存储'), findsWidgets);

        // Open ZSQ credential modal & submit PUT /admin/takeout/platforms/1
        await tester.tap(find.byKey(const Key('v21-config-zsq-btn')));
        await tester.pumpAndSettle();
        await tester.enterText(
          find.byKey(const Key('v21-zsq-username-input')),
          '15975018888',
        );
        await tester.enterText(
          find.byKey(const Key('v21-zsq-password-input')),
          'NewSecret#2026',
        );
        await tester.tap(find.byKey(const Key('v21-zsq-save-btn')));
        await tester.pumpAndSettle();

        final zsqPut = transport.calls.firstWhere(
          (c) => c.method == 'PUT' && c.uri.path == '/admin/takeout/platforms/1',
        );
        final zsqPutJson = jsonDecode(zsqPut.body!) as Map<String, dynamic>;
        expect(zsqPutJson['accountUsername'], '15975018888');
        expect(zsqPutJson['accountPassword'], 'NewSecret#2026');

        // Add a distance tier row and save takeout fee config
        await tester.ensureVisible(find.byKey(const Key('v21-add-tier-btn')));
        await tester.tap(find.byKey(const Key('v21-add-tier-btn')));
        await tester.pumpAndSettle();
        await tester.ensureVisible(
          find.byKey(const Key('v21-save-takeout-tiers-btn')),
        );
        await tester.tap(find.byKey(const Key('v21-save-takeout-tiers-btn')));
        await tester.pumpAndSettle();

        final cfgSave = transport.calls.firstWhere(
          (c) =>
              c.method == 'POST' && c.uri.path == '/admin/takeout/config/save',
        );
        final cfgSaveJson = jsonDecode(cfgSave.body!) as Map<String, dynamic>;
        final savedTiers =
            jsonDecode(cfgSaveJson['delivery_fee_tiers_json'] as String)
                as List<dynamic>;
        expect(savedTiers.length, 4);

        // Switch to Tab 3: 电子发票
        await tester.tap(find.text('电子发票'));
        await tester.pumpAndSettle();
        expect(find.text('2 笔'), findsOneWidget); // countWaiting
        expect(find.text('18 笔'), findsOneWidget); // countSuccess
        expect(find.text('广州数智餐饮管理有限公司'), findsOneWidget);
        expect(find.text('重推微信卡包'), findsOneWidget);

        await tester.tap(find.text('重推微信卡包'));
        await tester.pumpAndSettle();
        expect(
          transport.calls.any(
            (c) =>
                c.method == 'POST' &&
                c.uri.path == '/admin/order/invoice/insert-card',
          ),
          isTrue,
        );
      },
    );

    testWidgets(
      'DailyCloseRecordPage & Finance/Coupons/RBAC wire V21TimeRangeBar and browse historical Z-reports read-only',
      (tester) async {
        tester.view.physicalSize = const Size(1440, 900);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.resetPhysicalSize);

        final transport = _Wi144StubTransport();
        final appState = _buildAuthedAppState();
        final client = AdminApiClient(
          baseUrl: appState.baseUrl,
          transport: transport,
          token: appState.token,
          shopId: appState.currentShopId,
        );

        await tester.pumpWidget(
          MaterialApp(
            theme: V21Colors.buildTheme(Brightness.light),
            home: DailyCloseRecordPage(
              client: client,
              currentShopId: 1,
              permissions: appState.permissions,
              isSuperAdmin: true,
            ),
          ),
        );
        await tester.pumpAndSettle();

        // Today (2026-10-28) is PENDING, yet 2026-10-27 settled snapshot auto-displays!
        expect(find.text('共 2 份不可变封账快照'), findsOneWidget);
        expect(find.text('SNAP-20261027-S1-047'), findsOneWidget);
        expect(find.text('¥9030.00'), findsWidgets);
        expect(find.text('执行日结封账'), findsNothing);
        expect(find.text('重开日结'), findsNothing);

        // Select 2026-10-26 snapshot in left master list
        await tester.tap(
          find.byKey(const ValueKey('daily-snapshot-item-2026-10-26')),
        );
        await tester.pumpAndSettle();
        expect(find.text('SNAP-20261026-S1-046'), findsOneWidget);
        expect(find.text('¥12645.00'), findsWidgets);

        // Verify V21FinancePage reconciliation start_date & end_date
        await tester.pumpWidget(
          MaterialApp(
            theme: V21Colors.buildTheme(Brightness.light),
            home: Scaffold(
              body: V21FinancePage(
                appState: appState,
                client: client,
                initialTab: 1,
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();
        final reconCall = transport.calls.firstWhere(
          (c) => c.uri.path == '/admin/reconciliation/overview',
        );
        expect(reconCall.uri.queryParameters.containsKey('start_date'), isTrue);
        expect(reconCall.uri.queryParameters.containsKey('end_date'), isTrue);
        expect(find.text('BAT-20261027-9F2A1C'), findsOneWidget);

        // Verify V21CouponsPage attribution startDate & endDate
        await tester.pumpWidget(
          MaterialApp(
            theme: V21Colors.buildTheme(Brightness.light),
            home: Scaffold(
              body: V21CouponsPage(appState: appState, client: client),
            ),
          ),
        );
        await tester.pumpAndSettle();
        await tester.tap(find.text('核销记录与收益归因'));
        await tester.pumpAndSettle();
        final attrCall = transport.calls.firstWhere(
          (c) => c.uri.path == '/admin/analytics/commercial/coupon-attribution',
        );
        expect(attrCall.uri.queryParameters.containsKey('startDate'), isTrue);
        expect(attrCall.uri.queryParameters.containsKey('endDate'), isTrue);

        // Verify V21RbacPage approvals tab
        await tester.pumpWidget(
          MaterialApp(
            theme: V21Colors.buildTheme(Brightness.light),
            home: Scaffold(
              body: V21RbacPage(appState: appState, client: client),
            ),
          ),
        );
        await tester.pumpAndSettle();
        await tester.tap(find.text('现场审批记录'));
        await tester.pumpAndSettle();
        expect(find.text('APV-20261028-01'), findsOneWidget);
      },
    );

    testWidgets(
      'DailyCloseRecordPage does not surface HTTP 409 out-of-sequence error when selected range has no archived snapshots',
      (tester) async {
        tester.view.physicalSize = const Size(1440, 900);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        final appState = _buildAuthedAppState();
        final transport = _DailyCloseEmptyAnd409Transport();
        final client = AdminApiClient(
          baseUrl: appState.baseUrl,
          transport: transport,
          token: appState.token,
          shopId: appState.currentShopId,
        );

        await tester.pumpWidget(
          MaterialApp(
            theme: V21Colors.buildTheme(Brightness.light),
            home: DailyCloseRecordPage(
              client: client,
              currentShopId: 1,
              permissions: appState.permissions,
              isSuperAdmin: true,
            ),
          ),
        );
        await tester.pumpAndSettle();

        // Must never block admin with HTTP 409 sequential daily-close error
        expect(find.textContaining('必须按营业日顺序日结'), findsNothing);
        expect(find.text('日结记录加载失败'), findsNothing);
        expect(find.text('所选区间暂无已封账快照'), findsOneWidget);
        expect(find.text('执行日结封账'), findsNothing);
      },
    );
  });
}

class _DailyCloseEmptyAnd409Transport implements HttpTransport {
  @override
  Future<HttpResponseData> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    String? body,
    List<int>? bodyBytes,
  }) async {
    if (uri.path == '/admin/daily/z-reports') {
      return HttpResponseData(
        statusCode: 200,
        body: jsonEncode({
          'code': 0,
          'current_business_day': '2026-11-28',
          'items': [
            {'business_day': '2026-11-28', 'close_state': 'PENDING'},
          ],
        }),
      );
    }
    return HttpResponseData(
      statusCode: 409,
      body: jsonEncode({
        'code': 409,
        'msg': '必须按营业日顺序日结，请先完成 2026-10-29',
        'error_code': 'DAILY_CLOSE_OUT_OF_SEQUENCE',
      }),
    );
  }
}
