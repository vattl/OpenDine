import 'dart:convert';

import 'package:pos_app/src/core/admin_api_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/features/reports/domain/business_overview_models.dart';
import 'package:pos_app/src/features/reports/data/business_overview_repository.dart';
import 'package:pos_app/src/features/reports/presentation/cashier_business_overview_page.dart';

import 'fake_http_transport.dart';

void main() {
  group('BusinessOverview Domain Models Test', () {
    test('RevenueCardData calculates net and discounts accurately', () {
      const card = RevenueCardData(
        revenue: 62901.50,
        grossTotal: 66734.10,
        discountTotal: 3832.60,
        discountRate: '5.74%',
        orderCount: 278,
        storedConsume: 1071.28,
        receivableAmount: 1906.00,
      );

      expect(card.revenue, 62901.50);
      expect(card.grossTotal, 66734.10);
      expect(card.discountTotal, 3832.60);
      expect((card.grossTotal - card.discountTotal).toStringAsFixed(2),
          card.revenue.toStringAsFixed(2));
    });

    test('ReconciliationOverviewData invariant holds', () {
      const rec = ReconciliationOverviewData(
        totalCollections: 62901.50,
        bizCollections: 62901.50,
        memberRechargeCollections: 0.00,
        receivableRepayCollections: 0.00,
        depositCollections: 0.00,
        giftCardCollections: 0.00,
        includeStoredBalance: true,
        hasAnomaly: false,
        channelGroups: [],
      );

      final sum = rec.bizCollections +
          rec.memberRechargeCollections +
          rec.receivableRepayCollections +
          rec.depositCollections +
          rec.giftCardCollections;

      expect(rec.totalCollections, sum);
    });

    test('true zero sales remain distinct from unavailable details', () {
      final report = BusinessOverviewReport.fromJson(_snapshot(7));
      expect(report.revenue.revenue, 0);
      expect(report.revenue.orderCount, 0);
      expect(report.available('dishSales'), isFalse);
      expect(report.available('reconciliation.totalCollections'), isFalse);
      expect(report.available('printableText'), isFalse);
    });

    test('BusinessOverviewReport.fromJson parses complete backend payload accurately', () {
      final raw = {
        'code': 0,
        'overview': {
          'metadata': {
            'shopId': 7,
            'shopName': '旗舰店',
            'businessDay': '2026-10-02',
            'windowStart': '2026-10-02 04:30:00',
            'windowEnd': '2026-10-03 04:29:59',
            'generatedAt': '2026-10-03 10:00:00',
            'isSettled': false,
            'reportType': 'BUSINESS_OVERVIEW',
            'operatorName': '收银员01',
            'snapshotNo': 'SNAP-12345',
          },
          'revenue': {
            'revenue': 95.00,
            'grossTotal': 105.00,
            'discountTotal': 10.00,
            'discountRate': '9.52%',
            'orderCount': 1,
            'storedConsume': 0.00,
            'receivableAmount': 0.00,
          },
          'unsettled': {
            'unsettledTotal': 0.00,
            'unsettledGross': 0.00,
            'unsettledDiscount': 0.00,
            'unsettledOrders': 0,
            'dineInPersons': 0,
            'activeTables': 0,
            'totalTables': 16,
          },
          'operationalKpis': {
            'avgOrderAmount': 95.00,
            'avgTableAmount': 95.00,
            'tableTurnoverRate': 0.06,
            'dinerCount': 4,
            'refundAmount': 0.00,
            'serviceFee': 5.00,
          },
          'discounts': [
            {
              'name': '商家折扣与优惠抵扣',
              'count': 1,
              'amount': 10.00,
              'percentage': '100.0%',
            }
          ],
          'dishSales': {
            'soldQuantity': 2,
            'dishRevenue': 95.00,
            'dishDiscountAmount': 0.00,
            'dishSalesAmount': 95.00,
            'refundQuantity': 0,
            'refundAmount': 0.00,
            'giftQuantity': 0,
            'giftAmount': 0.00,
            'grossRevenue': 105.00,
            'otherRevenueDiff': 10.00,
            'majorCategories': [
              {
                'rank': 1,
                'name': '招牌菜',
                'quantity': 2,
                'amount': 95.00,
                'revenue': 95.00,
              }
            ],
            'middleCategories': [],
          },
          'reconciliation': {
            'totalCollections': 95.00,
            'bizCollections': 95.00,
            'memberRechargeCollections': 0.00,
            'receivableRepayCollections': 0.00,
            'depositCollections': 0.00,
            'giftCardCollections': 0.00,
            'includeStoredBalance': true,
            'hasAnomaly': false,
            'channelGroups': [
              {
                'seq': 1,
                'name': '微信支付',
                'totalAmount': 95.00,
                'bizAmount': 95.00,
                'subChannels': [],
              }
            ],
          },
          'member': {
            'totalMembers': 10,
            'newMembers': 0,
            'rechargeTotal': 0.00,
            'rechargePrincipal': 0.00,
            'rechargeGift': 0.00,
            'memberConsumption': 0.00,
            'storedBalancePool': 0.00,
            'activeBalanceMembers': 0,
          },
          'printableText': '小票文本',
        }
      };

      final report = BusinessOverviewReport.fromJson(raw);
      expect(report.metadata.shopName, '旗舰店');
      expect(report.revenue.revenue, 95.00);
      expect(report.revenue.grossTotal, 105.00);
      expect(report.revenue.discountTotal, 10.00);
      expect(report.discounts.first.name, '商家折扣与优惠抵扣');
      expect(report.dishSales.majorCategories.first.name, '招牌菜');
      expect(report.reconciliation.channelGroups.first.name, '微信支付');
      expect(report.rawPrintableText, '小票文本');
    });
  });

  group('BusinessOverviewRepository Test', () {
    test('missing session reports unavailable rather than zero sales', () async {
      const repo = BusinessOverviewRepository(null);
      await expectLater(
        repo.loadOverview(shopId: 7, startDate: '2026-10-01', endDate: '2026-10-02'),
        throwsA(isA<ApiException>()),
      );
    });

    test('overview rejects a response for another shop', () async {
      final transport = FakeHttpTransport({
        'GET /cashier/report/overview': jsonEncode(_snapshot(8)),
      });
      final repo = BusinessOverviewRepository(_client(transport));
      await expectLater(
        repo.loadOverview(shopId: 7, startDate: '2026-10-01', endDate: '2026-10-02'),
        throwsA(isA<ApiException>()),
      );
      expect(transport.requests.single.headers['X-Shop-Id'], '7');
    });
  });

  group('CashierBusinessOverviewPage Widget Test', () {
    testWidgets('retains tabs and distinguishes receipt and metrics availability',
        (WidgetTester tester) async {
      tester.view.physicalSize = const Size(1280, 800);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      final transport = FakeHttpTransport({
        'GET /cashier/report/overview': jsonEncode(_snapshot(7)),
      });
      await tester.pumpWidget(MaterialApp(
        home: CashierBusinessOverviewPage(client: _client(transport), shopId: 7),
      ));
      await tester.pumpAndSettle();

      for (final label in ['营业概况', '营业数据', '菜品销售', '收款对账', '会员数据']) {
        expect(find.text(label), findsOneWidget);
      }
      expect(find.text('0.00'), findsWidgets);
      expect(find.textContaining('04:00:00'), findsOneWidget);
      expect(find.text('未结账统计暂不可用'), findsOneWidget);

      await tester.tap(find.text('菜品销售'));
      await tester.pumpAndSettle();
      expect(find.text('菜品销售统计暂不可用'), findsOneWidget);

      await tester.tap(find.text('收款对账'));
      await tester.pumpAndSettle();
      expect(find.text('总收款'), findsOneWidget);
      expect(find.text('支付渠道明细暂不可用'), findsOneWidget);
      expect(find.text('暂无统计'), findsWidgets);

      await tester.tap(find.text('不计入'));
      await tester.pumpAndSettle();
      expect(transport.requests.last.uri.queryParameters['includeStoredBalance'], 'false');

      await tester.tap(find.text('打印小票'));
      await tester.pumpAndSettle();
      expect(find.text('当前营业概况暂未提供可打印的小票'), findsOneWidget);
      expect(transport.requests.where((request) => request.method == 'POST'), isEmpty);

      // Test Report Explanation dialog
      await tester.tap(find.text('报表说明'));
      await tester.pumpAndSettle();
      expect(find.text('❓ 营业概况与对账口径说明'), findsOneWidget);
      expect(find.text('我知道了'), findsOneWidget);

      // Close dialog
      await tester.tap(find.text('我知道了'));
      await tester.pumpAndSettle();
      expect(find.text('❓ 营业概况与对账口径说明'), findsNothing);
    });
  });
}

AdminApiClient _client(FakeHttpTransport transport) => AdminApiClient(
  baseUrl: 'https://example.com',
  transport: transport,
  token: 'test',
  shopId: 7,
);

Map<String, Object?> _snapshot(int shopId) => {
  'code': 0,
  'data': {
    'metadata': {
      'shopId': shopId,
      'shopName': '测试门店',
      'businessDay': '2026-10-01',
      'windowStart': '2026-10-01 04:00:00',
      'windowEnd': '2026-10-03 04:00:00',
    },
    'revenue': {
      'revenue': 0,
      'grossTotal': 0,
      'discountTotal': 0,
      'orderCount': 0,
    },
    'operationalKpis': {'refundAmount': 0},
    'reconciliation': {'status': 'UNAVAILABLE'},
    'unavailable': ['unsettled', 'dishSales', 'member', 'discounts', 'printableText'],
  },
};
