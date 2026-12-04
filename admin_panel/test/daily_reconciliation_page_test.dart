import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'package:admin_panel_flutter/src/features/daily_close/data/daily_close_repository.dart';
import 'package:admin_panel_flutter/src/features/daily_close/presentation/daily_reconciliation_page.dart';
import 'fake_http_transport.dart';

void main() {
  group('DailyCloseRepository Unit Tests', () {
    test('parses full aggregated context correctly', () async {
      final fakeTransport = FakeHttpTransport({
        'GET /admin/daily/context': jsonEncode({
          'code': 200,
          'data': {
            'stat_date': '2026-11-03',
            'is_already_settled': true,
            'summary': {
              'gross_sales': 18720.0,
              'total_amount': 17890.0,
              'discount_amount': 200.0,
              'refund_amount': 630.0,
              'variance': 0.0,
              'order_count': 142,
            },
            'channel_details': [
              {
                'channel': 'wechat',
                'channel_name': '微信支付',
                'count': 86,
                'receivable_amount': 11520.0,
                'refund_amount': 320.0,
                'net_amount': 11200.0,
                'variance': 0.0,
              },
              {
                'channel': 'cash',
                'channel_name': '现金收款',
                'count': 7,
                'receivable_amount': 900.0,
                'refund_amount': 0.0,
                'net_amount': 900.0,
                'variance': 0.0,
              },
            ],
            'blockers': [],
            'can_settle': false,
            'existing_snapshot_no': 'DSN202611030001',
            'settled_at': '2026-11-04 02:30:00',
            'operator_name': '钟健华',
          },
        }),
        'GET /admin/daily/grossProfit': jsonEncode({
          'code': 200,
          'data': {
            'cost': 6482.0,
            'rate': 64.9,
          },
        }),
      });

      final client = AdminApiClient(
        baseUrl: 'https://example.com',
        transport: fakeTransport,
        token: 'test-token',
        shopId: 1,
      );

      final repo = DailyCloseRepository(client);
      final ctx = await repo.fetchDailyContext(statDate: '2026-11-03');

      expect(ctx.statDate, '2026-11-03');
      expect(ctx.isSettled, isTrue);
      expect(ctx.grossSales, 18720.0);
      expect(ctx.netSales, 17890.0);
      expect(ctx.variance, 0.0);
      expect(ctx.hasVariance, isFalse);
      expect(ctx.orderCount, 142);
      expect(ctx.channels.length, 2);
      expect(ctx.channels.first.netAmount, 11200.0);
      expect(ctx.bomCost, 6482.0);
      expect(ctx.grossProfitRate, 64.9);
      expect(ctx.snapshotNo, 'DSN202611030001');
      expect(ctx.operatorName, '钟健华');
    });

    test('fetches Z-Report successfully', () async {
      final fakeTransport = FakeHttpTransport({
        'GET /admin/daily/z-report': jsonEncode({
          'code': 200,
          'data': {
            'snapshot_no': 'DSN202611030001',
            'business_day': '2026-11-03',
            'is_closed': true,
          },
        }),
      });

      final client = AdminApiClient(
        baseUrl: 'https://example.com',
        transport: fakeTransport,
        token: 'test-token',
        shopId: 1,
      );

      final repo = DailyCloseRepository(client);
      final zRep = await repo.fetchZReport(statDate: '2026-11-03');
      expect(zRep['snapshot_no'], 'DSN202611030001');
      expect(zRep['is_closed'], isTrue);
    });
  });

  group('DailyCloseRecordPage Widget Tests', () {
    testWidgets('renders completed record (已完成日结封账) with KPI cards and channels table without settle buttons', (tester) async {
      final fakeTransport = FakeHttpTransport({
        'GET /admin/daily/context': jsonEncode({
          'code': 200,
          'data': {
            'stat_date': '2026-11-03',
            'is_already_settled': true,
            'existing_snapshot_no': 'DSN2026110300014073',
            'settled_at': '2026-11-04 02:15:30',
            'operator_name': '店长张三',
            'summary': {
              'gross_sales': 18720.0,
              'total_amount': 17890.0,
              'discount_amount': 200.0,
              'refund_amount': 630.0,
              'variance': 0.0,
              'order_count': 142,
            },
            'channel_details': [
              {
                'channel': 'wechat',
                'channel_name': '微信支付',
                'count': 86,
                'receivable_amount': 11520.0,
                'refund_amount': 320.0,
                'net_amount': 11200.0,
                'variance': 0.0,
              },
              {
                'channel': 'cash',
                'channel_name': '现金收款',
                'count': 56,
                'receivable_amount': 6690.0,
                'refund_amount': 0.0,
                'net_amount': 6690.0,
                'variance': 0.0,
              },
            ],
            'blockers': [],
          },
        }),
        'GET /admin/daily/grossProfit': jsonEncode({
          'code': 200,
          'data': {'cost': 6482.0, 'rate': 64.9},
        }),
      });

      final client = AdminApiClient(
        baseUrl: 'https://example.com',
        transport: fakeTransport,
        token: 'test-token',
        shopId: 1,
      );

      tester.view.physicalSize = const Size(1440, 900);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() => tester.view.resetPhysicalSize());

      await tester.pumpWidget(
        MaterialApp(
          home: DailyCloseRecordPage(
            client: client,
            currentShopId: 1,
            initialStatDate: '2026-11-03',
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 1. 验证状态角标
      expect(find.textContaining('已完成日结封账'), findsOneWidget);

      // 2. 验证快照元数据头部
      expect(find.text('权威快照编号：'), findsOneWidget);
      expect(find.text('DSN2026110300014073'), findsOneWidget);
      expect(find.text('封账操作员：'), findsOneWidget);
      expect(find.text('店长张三'), findsOneWidget);

      // 3. 验证核心 KPI
      expect(find.text('订单净销售额 (已扣退款/折扣)'), findsOneWidget);
      expect(find.text('¥17890.00'), findsWidgets);
      expect(find.text('当日理论销售总额'), findsOneWidget);
      expect(find.text('¥18720.00'), findsWidgets);
      expect(find.text('钱箱现金与线上对账一致 (平账)'), findsOneWidget);

      // 4. 验证支付渠道对账明细
      expect(find.text('微信支付'), findsOneWidget);
      expect(find.text('现金收款'), findsOneWidget);

      // 5. 验证绝对不存在执行日结或重开按钮（管理端只查看）
      expect(find.text('执行日结封账'), findsNothing);
      expect(find.text('准备执行每日日结结算'), findsNothing);
      expect(find.text('重开日结'), findsNothing);
      expect(find.text('运行预检并日结'), findsNothing);
    });

    testWidgets('explicitly distinguishes ¥0.00 completed record from empty state and error state', (tester) async {
      final fakeTransport = FakeHttpTransport({
        'GET /admin/daily/context': jsonEncode({
          'code': 200,
          'data': {
            'stat_date': '2026-10-27',
            'is_already_settled': true,
            'existing_snapshot_no': 'DSN2026102700014073',
            'settled_at': '2026-10-28 01:00:00',
            'operator_name': '李四',
            'summary': {
              'gross_sales': 0.0,
              'total_amount': 0.0,
              'discount_amount': 0.0,
              'refund_amount': 0.0,
              'variance': 0.0,
              'order_count': 0,
            },
            'channel_details': [],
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

      tester.view.physicalSize = const Size(1440, 900);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() => tester.view.resetPhysicalSize());

      await tester.pumpWidget(
        MaterialApp(
          home: DailyCloseRecordPage(
            client: client,
            currentShopId: 1,
            initialStatDate: '2026-10-27',
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 1. 验证正常显示为「已完成日结封账」
      expect(find.textContaining('已完成日结封账'), findsOneWidget);
      expect(find.text('DSN2026102700014073'), findsOneWidget);

      // 2. 验证明确呈现 ¥0.00，绝非空白或 NaN
      expect(find.text('权威快照编号：'), findsOneWidget);
      expect(find.text('¥0.00'), findsWidgets);
      expect(find.text('钱箱现金与线上对账一致 (平账)'), findsOneWidget);

      // 3. 验证绝不能显示为「无记录」或「加载失败」
      expect(find.text('无记录'), findsNothing);
      expect(find.text('日结记录加载失败'), findsNothing);
    });

    testWidgets('explicitly distinguishes empty state (无记录) for unclosed day and shows guidance', (tester) async {
      final fakeTransport = FakeHttpTransport({
        'GET /admin/daily/context': jsonEncode({
          'code': 200,
          'data': {
            'stat_date': '2026-11-20',
            'is_already_settled': false,
            'is_reopened': false,
            'summary': {
              'gross_sales': 0.0,
              'total_amount': 0.0,
            },
            'channel_details': [],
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

      tester.view.physicalSize = const Size(1440, 900);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() => tester.view.resetPhysicalSize());

      await tester.pumpWidget(
        MaterialApp(
          home: DailyCloseRecordPage(
            client: client,
            currentShopId: 1,
            initialStatDate: '2026-11-20',
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 1. 验证角标为未日结 / 无已完成记录
      expect(find.text('未日结 / 无已完成记录'), findsOneWidget);

      // 2. 验证展示明确的「无记录」空状态
      expect(find.byKey(const Key('daily-record-empty-title')), findsOneWidget);
      expect(find.text('无记录'), findsOneWidget);
      expect(find.textContaining('暂无已完成的日结封账记录'), findsOneWidget);
      expect(find.textContaining('管理端仅提供日结记录只读查看，不执行日结关账或重开'), findsOneWidget);

      // 3. 验证无执行按钮
      expect(find.text('执行日结封账'), findsNothing);
      expect(find.text('重开日结'), findsNothing);
    });

    testWidgets('explicitly distinguishes load failure (加载失败) and provides retry button', (tester) async {
      final fakeTransport = FakeHttpTransport({
        'GET /admin/daily/context': HttpResponseData(
          statusCode: 500,
          body: jsonEncode({'code': 500, 'msg': '数据库连接超时'}),
        ),
      });

      final client = AdminApiClient(
        baseUrl: 'https://example.com',
        transport: fakeTransport,
        token: 'test-token',
        shopId: 1,
      );

      tester.view.physicalSize = const Size(1440, 900);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() => tester.view.resetPhysicalSize());

      await tester.pumpWidget(
        MaterialApp(
          home: DailyCloseRecordPage(
            client: client,
            currentShopId: 1,
            initialStatDate: '2026-11-03',
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 1. 验证加载失败卡片与错误文案
      expect(find.text('日结记录加载失败'), findsOneWidget);
      expect(find.text('重试'), findsOneWidget);

      // 2. 验证绝不误判为「无记录」或「已完成」
      expect(find.text('无记录'), findsNothing);
      expect(find.text('已完成日结封账'), findsNothing);
    });

    testWidgets('displays POS reopen (已重开) banner with details waiting for re-settlement', (tester) async {
      final fakeTransport = FakeHttpTransport({
        'GET /admin/daily/context': jsonEncode({
          'code': 200,
          'data': {
            'stat_date': '2026-10-28',
            'is_already_settled': false,
            'is_reopened': true,
            'close_state': 'REOPENED',
            'reopened_at': '2026-10-29 10:20:00',
            'reopened_by_name': '主管钟健华',
            'reopen_reason': '收银前台申请补录退款单并核对长短款',
            'reopened_snapshot_no': 'DSN2026102800014328',
            'summary': {
              'gross_sales': 2269.0,
              'total_amount': 2269.0,
              'variance': 0.0,
              'order_count': 12,
            },
            'channel_details': [],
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

      tester.view.physicalSize = const Size(1440, 900);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() => tester.view.resetPhysicalSize());

      await tester.pumpWidget(
        MaterialApp(
          home: DailyCloseRecordPage(
            client: client,
            currentShopId: 1,
            initialStatDate: '2026-10-28',
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 1. 验证重开状态角标
      expect(find.text('已重开 (待重新日结)'), findsOneWidget);

      // 2. 验证重开说明横幅及操作人与原因
      expect(find.text('该营业日日结记录处于重开状态'), findsOneWidget);
      expect(find.textContaining('主管钟健华'), findsOneWidget);
      expect(find.textContaining('收银前台申请补录退款单并核对长短款'), findsOneWidget);
      expect(find.textContaining('待收银端 POS 重新核对并完成重新日结后'), findsOneWidget);

      // 3. 验证管理端绝无执行重开或日结按钮
      expect(find.text('重开日结'), findsNothing);
      expect(find.text('执行日结封账'), findsNothing);
    });

    testWidgets('hides merchant selector when user lacks admin:super permission', (tester) async {
      final fakeTransport = FakeHttpTransport({
        'GET /admin/daily/context': jsonEncode({
          'code': 200,
          'data': {
            'stat_date': '2026-11-03',
            'is_already_settled': true,
            'summary': {'total_amount': 1000.0},
            'channel_details': [],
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

      tester.view.physicalSize = const Size(1440, 900);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() => tester.view.resetPhysicalSize());

      await tester.pumpWidget(
        MaterialApp(
          home: DailyCloseRecordPage(
            client: client,
            currentShopId: 1,
            initialStatDate: '2026-11-03',
            permissions: const {'daily:view'},
            isSuperAdmin: false,
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('商户维度：'), findsNothing);
      expect(find.text('全部商户 (默认合并视图)'), findsNothing);
    });

    testWidgets('shows merchant selector when user has admin:super permission', (tester) async {
      final fakeTransport = FakeHttpTransport({
        'GET /admin/daily/context': jsonEncode({
          'code': 200,
          'data': {
            'stat_date': '2026-11-03',
            'is_already_settled': true,
            'summary': {'total_amount': 1000.0},
            'channel_details': [],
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

      tester.view.physicalSize = const Size(1440, 900);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() => tester.view.resetPhysicalSize());

      await tester.pumpWidget(
        MaterialApp(
          home: DailyCloseRecordPage(
            client: client,
            currentShopId: 1,
            initialStatDate: '2026-11-03',
            permissions: const {'daily:view', 'admin:super'},
            isSuperAdmin: true,
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('商户维度：'), findsOneWidget);
      expect(find.text('全部商户 (默认合并视图)'), findsOneWidget);
    });
  });
}
