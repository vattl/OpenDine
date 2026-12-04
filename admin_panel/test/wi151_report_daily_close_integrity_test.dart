import 'dart:convert';

import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/features/daily_close/domain/daily_close_models.dart';
import 'package:admin_panel_flutter/src/features/daily_close/presentation/daily_reconciliation_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fake_http_transport.dart';

void main() {
  group('WI-151 DailyCloseContext & DailyChannelDetail accounting integrity', () {
    test('parses backend channel_details success_count and *_fen fields accurately', () {
      final ctx = DailyCloseContext.fromMap({
        'stat_date': '2026-10-15',
        'is_already_settled': true,
        'summary': {
          'gross_sales_fen': 6696741,
          'discount_amount_fen': 55090,
          'refund_amount_fen': 9400,
          'net_sales_fen': 6632251,
          'order_count': 693,
          'total_cash_variance': 0.0,
        },
        'channel_details': [
          {
            'code': 'wechat',
            'label': '微信支付',
            'success_count': 520,
            'refund_count': 3,
            'gross_amount_fen': 5100000,
            'refund_amount_fen': 9400,
            'net_amount_fen': 5090600,
          },
          {
            'code': 'cash',
            'label': '现金支付',
            'success_count': 173,
            'refund_count': 0,
            'net_amount_fen': 1541651,
          },
        ],
      });

      expect(ctx.grossSales, closeTo(66967.41, 0.001));
      expect(ctx.netSales, closeTo(66322.51, 0.001));
      expect(ctx.discountAmount, closeTo(550.90, 0.001));
      expect(ctx.refundAmount, closeTo(94.00, 0.001));
      expect(
        ctx.grossSales - ctx.discountAmount - ctx.refundAmount,
        closeTo(ctx.netSales, 0.001),
      );

      expect(ctx.channels.length, 2);
      final wx = ctx.channels[0];
      expect(wx.channelName, '微信支付');
      expect(wx.count, 520);
      expect(wx.receivableAmount, closeTo(51000.00, 0.001));
      expect(wx.refundAmount, closeTo(94.00, 0.001));
      expect(wx.netAmount, closeTo(50906.00, 0.001));

      final cash = ctx.channels[1];
      expect(cash.channelName, '现金支付');
      expect(cash.count, 173);
      expect(cash.netAmount, closeTo(15416.51, 0.001));
      expect(cash.receivableAmount, closeTo(15416.51, 0.001));
    });

    test('grossSales fallback includes refundAmount when gross_sales missing', () {
      final ctx = DailyCloseContext.fromMap({
        'stat_date': '2026-10-16',
        'is_already_settled': false,
        'summary': {
          'total_amount': 800.0,
          'discount_amount': 50.0,
          'refund_amount': 30.0,
          'order_count': 10,
        },
      });
      expect(ctx.grossSales, closeTo(880.0, 0.001));
    });

    test('parses complete metrics and verification summary accurately', () {
      final ctx = DailyCloseContext.fromMap({
        'stat_date': '2026-11-30',
        'is_already_settled': true,
        'summary': {
          'gross_sales_fen': 71400,
          'discount_amount_fen': 0,
          'refund_amount_fen': 0,
          'net_sales_fen': 71400,
          'order_count': 13,
          'total_collections_fen': 102400,
          'total_cash_variance': 0.0,
          'financial_bridge': {
            'payment_ledger_net_fen': 82400,
            'wallet_principal_tender_fen': 5000,
            'wallet_gift_tender_fen': 1000,
            'unlinked_payment_net_fen': 11000,
          },
          'member_recharge_summary': {
            'success_count': 2,
            'principal_fen': 15000,
            'gift_fen': 2000,
          },
          'receivable_summary': {
            'charged_fen': 0,
            'collected_fen': 5000,
            'outstanding_fen': 3000,
          },
        },
        'drawer_summary': {
          'sessions_count': 2,
          'opening_float_fen': 20000,
          'counted_cash_fen': 20000,
        },
        'channel_details': [
          {
            'code': 'wechat_qr',
            'label': '微信收款码',
            'success_count': 3,
            'net_amount_fen': 18600,
          },
          {
            'code': 'wechat',
            'label': '微信支付',
            'success_count': 10,
            'net_amount_fen': 63600,
          },
          {
            'code': 'alipay_qr',
            'label': '支付宝收款码',
            'success_count': 1,
            'net_amount_fen': 200,
          },
        ],
        'verification': {
          'all_passed': false,
          'passed_count': 4,
          'failed_count': 1,
          'channel_sum_fen': 82400,
          'channel_vs_net_sales_diff_fen': 11000,
          'unlinked_payment_net_fen': 11000,
          'checks': [
            {
              'code': 'NO_UNLINKED_LEDGER',
              'title': '无孤立支付流水',
              'formula': '未关联有效订单的支付流水净额 = 0',
              'left_fen': 11000,
              'right_fen': 0,
              'diff_fen': 11000,
              'passed': false,
              'detail': '存在 1 笔未关联有效订单的孤立支付流水',
            },
          ],
          'unlinked_payment_facts': [
            {
              'ledger_no': 'PL-ORPHAN-110',
              'order_no': 'ORD-ORPHAN-999',
              'amount_fen': 11000,
              'reason': 'NOT_IN_ELIGIBLE_SALES_WINDOW',
            },
          ],
        },
      });

      expect(ctx.totalCollections, closeTo(1024.0, 0.001));
      expect(ctx.paymentLedgerNet, closeTo(824.0, 0.001));
      expect(ctx.walletPrincipalTender, closeTo(50.0, 0.001));
      expect(ctx.walletGiftTender, closeTo(10.0, 0.001));
      expect(ctx.rechargeCount, 2);
      expect(ctx.rechargePrincipal, closeTo(150.0, 0.001));
      expect(ctx.rechargeGift, closeTo(20.0, 0.001));
      expect(ctx.receivableCollected, closeTo(50.0, 0.001));
      expect(ctx.receivableOutstanding, closeTo(30.0, 0.001));
      expect(ctx.drawerSessionCount, 2);
      expect(ctx.openingFloat, closeTo(200.0, 0.001));
      expect(ctx.countedCash, closeTo(200.0, 0.001));
      expect(ctx.channelNetSum, closeTo(824.0, 0.001));
      expect(ctx.channelCountSum, 14);
      expect(ctx.channelVsNetSalesDiff, closeTo(110.0, 0.001));
      expect(ctx.allChecksPassed, isFalse);
      expect(ctx.verification?.unlinkedFacts.length, 1);
      expect(ctx.verification?.unlinkedFacts.first.ledgerNo, 'PL-ORPHAN-110');
    });

    testWidgets('DailyCloseRecordPage flags 714 vs 824 (+110.00) discrepancy with verification matrix and channel total row', (tester) async {
      final fakeTransport = FakeHttpTransport({
        'GET /admin/daily/context': jsonEncode({
          'code': 200,
          'data': {
            'stat_date': '2026-11-30',
            'is_already_settled': true,
            'existing_snapshot_no': 'DSN2026113000013345',
            'settled_at': '2026-12-01 02:02:03',
            'operator_name': '梁伟铭',
            'summary': {
              'gross_sales_fen': 71400,
              'discount_amount_fen': 0,
              'refund_amount_fen': 0,
              'net_sales_fen': 71400,
              'order_count': 13,
              'total_cash_variance': 0.0,
            },
            'channel_details': [
              {
                'code': 'wechat_qr',
                'label': '微信收款码',
                'success_count': 3,
                'net_amount_fen': 18600,
              },
              {
                'code': 'wechat',
                'label': '微信支付',
                'success_count': 10,
                'net_amount_fen': 63600,
              },
              {
                'code': 'alipay_qr',
                'label': '支付宝收款码',
                'success_count': 1,
                'net_amount_fen': 200,
              },
            ],
            'verification': {
              'all_passed': false,
              'passed_count': 4,
              'failed_count': 1,
              'channel_sum_fen': 82400,
              'channel_vs_net_sales_diff_fen': 11000,
              'unlinked_payment_net_fen': 11000,
              'checks': [
                {
                  'code': 'NO_UNLINKED_LEDGER',
                  'title': '无孤立支付流水',
                  'formula': '未关联有效订单的支付流水净额 = 0',
                  'left_fen': 11000,
                  'right_fen': 0,
                  'diff_fen': 11000,
                  'passed': false,
                  'detail': '存在 1 笔未关联有效订单的孤立支付流水',
                },
              ],
              'unlinked_payment_facts': [
                {
                  'ledger_no': 'PL-ORPHAN-110',
                  'order_no': 'ORD-ORPHAN-999',
                  'amount_fen': 11000,
                  'reason': 'NOT_IN_ELIGIBLE_SALES_WINDOW',
                },
              ],
            },
          },
        }),
        'GET /admin/daily/grossProfit': jsonEncode({'code': 200, 'data': {}}),
      });

      final client = AdminApiClient(
        baseUrl: 'https://example.com',
        transport: fakeTransport,
        token: 'test-token',
        shopId: 1,
      );

      tester.view.physicalSize = const Size(1440, 1100);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() => tester.view.resetPhysicalSize());

      await tester.pumpWidget(
        MaterialApp(
          home: DailyCloseRecordPage(
            client: client,
            currentShopId: 1,
            initialStatDate: '2026-11-30',
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.byKey(const Key('daily-close-discrepancy-banner')), findsOneWidget);
      expect(find.textContaining('824.00'), findsWidgets);
      expect(find.textContaining('+¥110.00'), findsWidgets);
      expect(find.text('完整日结财务指标总览'), findsOneWidget);
      expect(find.text('财务交叉验证矩阵'), findsOneWidget);
      expect(find.text('无孤立支付流水'), findsOneWidget);
      expect(find.textContaining('PL-ORPHAN-110'), findsOneWidget);
      expect(find.text('合计'), findsOneWidget);
      expect(find.text('14 笔'), findsOneWidget);
      expect(find.text('较订单净销 +¥110.00'), findsOneWidget);
    });
  });
}
