import 'dart:convert';

import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/app_state.dart';
import 'package:admin_panel_flutter/src/features/auth/data/access_approval_repository.dart';
import 'package:admin_panel_flutter/src/features/orders/data/real_order_repository.dart';
import 'package:admin_panel_flutter/src/features/orders/presentation/order_console_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fake_http_transport.dart';

void main() {
  testWidgets('OrderConsolePage renders audit header, filter chips, and mini tags', (
    tester,
  ) async {
    final mockOrders = [
      {
        'id': 101,
        'order_no': 'ORD-2026-NORM',
        'table_number': 'A01',
        'total_amount': 120.0,
        'goods_amount': 120.0,
        'discount_amount': 0.0,
        'refund_amount': 0.0,
        'pay_status': 'success',
        'order_type': '堂食',
        'revision': 1,
        'lines': [],
      },
      {
        'id': 102,
        'order_no': 'ORD-2026-REFUND',
        'table_number': 'A02',
        'total_amount': 88.0,
        'goods_amount': 88.0,
        'discount_amount': 0.0,
        'refund_amount': 88.0,
        'pay_status': 'refunded',
        'order_type': '堂食',
        'revision': 1,
        'lines': [],
      },
      {
        'id': 103,
        'order_no': 'ORD-2026-DISCOUNT',
        'table_number': 'B01',
        'total_amount': 70.0,
        'goods_amount': 90.0,
        'discount_amount': 20.0,
        'refund_amount': 0.0,
        'pay_status': 'success',
        'order_type': '外卖',
        'revision': 1,
        'lines': [],
      },
      {
        'id': 104,
        'order_no': 'ORD-2026-REVISED',
        'table_number': 'C03',
        'total_amount': 150.0,
        'goods_amount': 150.0,
        'discount_amount': 0.0,
        'refund_amount': 0.0,
        'pay_status': 'success',
        'order_type': '堂食',
        'revision': 2,
        'lines': [],
      },
    ];

    final transport = FakeHttpTransport({
      'POST /admin/order/list': jsonEncode({
        'code': 200,
        'data': {
          'records': mockOrders,
          'total': 4,
        },
      }),
      'GET /admin/order/todayCount': jsonEncode({'code': 200, 'data': 4}),
      'GET /admin/orderDetail/list': jsonEncode({
        'code': 200,
        'data': {
          'order': mockOrders[1],
          'lines': [],
        },
      }),
    });

    final appState = AppState();
    appState.token = 'jwt-audit-token';
    appState.scope = 'HQ';
    appState.permissions = {'order:view', 'order:operate'};
    appState.shops = [
      const ShopSummary(
        id: 1,
        name: '朝阳大悦城店',
        code: 'CY01',
      ),
    ];
    appState.currentShopId = 1;

    final client = AdminApiClient(
      baseUrl: 'http://api.test',
      transport: transport,
      token: 'jwt-audit-token',
      shopId: 1,
    );
    final orderRepo = RealOrderRepository(client);
    final approvalRepo = AccessApprovalRepository(client);

    await tester.binding.setSurfaceSize(const Size(1440, 900));

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: OrderConsolePage(
            appState: appState,
            repository: orderRepo,
            approvalRepository: approvalRepo,
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    // 1. Verify header title & subtitle
    expect(find.text('订单审计与核对中心'), findsOneWidget);
    expect(find.textContaining('聚焦全渠道订单流水、退款审核、折让改价与反结账追踪'), findsOneWidget);

    // 2. Verify audit filter chips exist
    expect(find.text('财务审计过滤：'), findsOneWidget);
    expect(find.text('退款核查'), findsOneWidget);
    expect(find.text('折让/改价'), findsOneWidget);
    expect(find.text('反结账/重算'), findsOneWidget);

    // 3. Verify audit mini tags in the table
    expect(find.text('退 ￥88.00'), findsOneWidget);
    expect(find.text('折 ￥20.00'), findsOneWidget);
    expect(find.text('Rev 2 反结账'), findsOneWidget);

    // 4. Test audit filtering: tap '退款核查'
    await tester.tap(find.text('退款核查'));
    await tester.pumpAndSettle();

    // In '退款核查' filter, only ORD-2026-REFUND is visible
    expect(find.text('ORD-2026-REFUND'), findsOneWidget);
    expect(find.text('ORD-2026-NORM'), findsNothing);
    expect(find.text('ORD-2026-DISCOUNT'), findsNothing);
    expect(find.text('ORD-2026-REVISED'), findsNothing);

    // 5. Test audit filtering: tap '折让/改价'
    await tester.tap(find.text('折让/改价'));
    await tester.pumpAndSettle();

    expect(find.text('ORD-2026-DISCOUNT'), findsOneWidget);
    expect(find.text('ORD-2026-REFUND'), findsNothing);

    // 6. Tap '退款核查' to display only refunded order
    await tester.tap(find.text('退款核查'));
    await tester.pumpAndSettle();
    expect(find.text('ORD-2026-REFUND'), findsOneWidget);

    // 7. Click '明细' button to inspect drawer
    await tester.tap(find.text('明细'));
    await tester.pumpAndSettle();

    // Verify '财务与操作审计' card in drawer
    expect(find.text('财务与操作审计'), findsOneWidget);
    expect(find.textContaining('【重点审计关注】'), findsOneWidget);
    expect(
      find.byWidgetPredicate(
        (w) => w is RichText && w.text.toPlainText().contains('累计退款金额'),
      ),
      findsWidgets,
    );
    expect(
      find.byWidgetPredicate(
        (w) => w is RichText && w.text.toPlainText().contains('￥88.00（已退款）'),
      ),
      findsWidgets,
    );
  });
}
