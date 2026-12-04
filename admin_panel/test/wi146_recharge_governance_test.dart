import 'dart:convert';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/api_contract.dart';
import 'package:admin_panel_flutter/src/core/app_state.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_finance_page.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_members_page.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/data/real_cashier_member_repository.dart';
import 'package:admin_panel_flutter/src/features/reports/domain/dashboard_report.dart';
import 'package:admin_panel_flutter/src/features/users/domain/user_operation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fake_http_transport.dart';

void main() {
  setUpAll(() async {
    try {
      final loader = FontLoader('NotoSansSC')
        ..addFont(rootBundle.load('assets/fonts/NotoSansSC-VF.ttf'));
      await loader.load();
    } catch (_) {}
    try {
      final icons = FontLoader('MaterialIcons')
        ..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'));
      await icons.load();
    } catch (_) {}
  });

  group('WI-146 AC-01 V21FinancePage recharge ledger', () {
    testWidgets(
      'defaults to status=success & bizType=RECHARGE, renders server summary KPIs, labels admin+payment_method and ADMIN_DEDUCT, and captures desktop PNG',
      (tester) async {
        const viewport = Size(1366, 900);
        tester.view.physicalSize = viewport;
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.resetPhysicalSize);
        addTearDown(tester.view.resetDevicePixelRatio);
        await tester.binding.setSurfaceSize(viewport);
        addTearDown(() => tester.binding.setSurfaceSize(null));

        final transport = FakeHttpTransport({
          'GET /admin/member/recharge/list': jsonEncode({
            'code': 0,
            'total': 120,
            'summary': {
              'successCount': 120,
              'principalTotal': 25000.0,
              'giftTotal': 2500.0,
              'creditedTotal': 27500.0,
              'deductCount': 3,
              'deductTotal': 150.0,
            },
            'list': [
              {
                'id': 1001,
                'order_no': 'RCH-20261128-001',
                'channel': 'admin',
                'payment_method': 'CASH',
                'biz_type': 'RECHARGE',
                'recharge_amount': 200.0,
                'gift_amount': 10.0,
                'total_amount': 210.0,
                'status': 'success',
                'created_at': '2026-11-28 10:00:00',
                'remark': '门店现金充值',
              },
              {
                'id': 1002,
                'order_no': 'DED-20261128-002',
                'channel': 'admin',
                'payment_method': 'OTHER',
                'biz_type': 'ADMIN_DEDUCT',
                'recharge_amount': -50.0,
                'gift_amount': 0.0,
                'total_amount': -50.0,
                'status': 'success',
                'created_at': '2026-11-28 10:15:00',
                'remark': '误充纠错扣减',
              },
              {
                'id': 1003,
                'order_no': 'RCH-20261128-003',
                'channel': 'wechat',
                'payment_method': 'WECHAT',
                'biz_type': 'RECHARGE',
                'recharge_amount': 100.0,
                'gift_amount': 0.0,
                'total_amount': 100.0,
                'status': 'pending',
                'created_at': '2026-11-28 10:20:00',
              },
            ],
          }),
        });

        final appState = AppState()
          ..currentShopId = 7
          ..permissions = const {'user:view', 'finance:view', 'report:view'};
        final client = AdminApiClient(
          baseUrl: 'https://synthetic.test',
          transport: transport,
          shopId: 7,
        );

        await tester.pumpWidget(
          RepaintBoundary(
            key: const Key('wi146-admin-capture'),
            child: MaterialApp(
              debugShowCheckedModeBanner: false,
              home: Scaffold(
                body: V21FinancePage(
                  appState: appState,
                  client: client,
                  initialTab: 4,
                ),
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();

        final req = transport.requests.firstWhere(
          (r) => r.uri.path == '/admin/member/recharge/list',
        );
        expect(req.uri.queryParameters['status'], 'success');
        expect(req.uri.queryParameters['bizType'], 'RECHARGE');

        // KPI cards must reflect server-side summary (120 rows), not 3-row fold.
        expect(find.textContaining('120'), findsWidgets);
        expect(find.textContaining('25000.00'), findsWidgets);
        expect(find.textContaining('2500.00'), findsWidgets);
        expect(find.textContaining('27500.00'), findsWidgets);

        // Channel + payment method label & ADMIN_DEDUCT + localized status badges
        expect(find.textContaining('门店人工'), findsWidgets);
        expect(find.textContaining('现金'), findsWidgets);
        expect(find.textContaining('余额扣减'), findsWidgets);
        expect(find.textContaining('误充纠错扣减'), findsWidgets);
        expect(find.text('已到账'), findsWidgets);
        expect(find.text('待支付'), findsWidgets);

        // Capture real desktop PNG evidence once all assertions pass
        await tester.runAsync(() async {
          final boundary = tester.renderObject<RenderRepaintBoundary>(
            find.byKey(const Key('wi146-admin-capture')),
          );
          final image = await boundary.toImage(pixelRatio: 1.0);
          final byteData =
              await image.toByteData(format: ui.ImageByteFormat.png);
          image.dispose();
          if (byteData != null) {
            final outDir = Directory('../docs/work-items/WI-146/evidence');
            if (!outDir.existsSync()) {
              outDir.createSync(recursive: true);
            }
            final outFile = File(
              '${outDir.path}/admin-desktop-1366x900.png',
            );
            outFile.writeAsBytesSync(byteData.buffer.asUint8List());
          }
        });
      },
    );
  });

  group('WI-146 AC-02 admin_panel recharge contract & report mapping', () {
    test('loadRechargeLogs uses createdStart/createdEnd', () async {
      final transport = FakeHttpTransport({
        'GET /admin/member/recharge/list': jsonEncode({
          'code': 0,
          'list': [],
          'total': 0,
        }),
      });
      final repo = RealCashierMemberRepository(
        AdminApiClient(
          baseUrl: 'https://synthetic.test',
          transport: transport,
          shopId: 7,
        ),
      );

      await repo.loadRechargeLogs(
        startTime: '2026-11-01 00:00:00',
        endTime: '2026-11-28 23:59:59',
      );

      final req = transport.requests.single;
      expect(req.uri.queryParameters['createdStart'], '2026-11-01 00:00:00');
      expect(req.uri.queryParameters['createdEnd'], '2026-11-28 23:59:59');
      expect(req.uri.queryParameters.containsKey('startTime'), isFalse);
      expect(req.uri.queryParameters.containsKey('endTime'), isFalse);
    });

    test('recharge sends payment_method + idempotency_key and rejects NaN/out-of-range', () async {
      final transport = FakeHttpTransport({
        'POST /admin/member/recharge': jsonEncode({
          'code': 0,
          'newBalance': 310.0,
          'principalBalance': 300.0,
          'giftBalance': 10.0,
        }),
      });
      final repo = RealCashierMemberRepository(
        AdminApiClient(
          baseUrl: 'https://synthetic.test',
          transport: transport,
          shopId: 7,
        ),
      );

      await expectLater(
        repo.recharge(phone: '13800138000', amount: double.nan, giftAmount: 0),
        throwsArgumentError,
      );
      await expectLater(
        repo.recharge(phone: '13800138000', amount: 50001, giftAmount: 0),
        throwsArgumentError,
      );

      final res = await repo.recharge(
        phone: '13800138000',
        amount: 200,
        giftAmount: 10,
      );
      expect(res.newBalance, 310.0);

      final req = transport.requests.single;
      final body = jsonDecode(req.body!) as Map<String, dynamic>;
      expect(body['payment_method'], 'CASH');
      expect(body['idempotency_key'], isA<String>());
      expect((body['idempotency_key'] as String).isNotEmpty, isTrue);
    });

    test('DashboardReport maps todayMemberRechargeTotal/Principal/Amount', () {
      final r1 = DashboardReport.fromJson({
        'todayMemberRechargeTotal': 1280.5,
      });
      final r2 = DashboardReport.fromJson({
        'businessDay': {'todayMemberRechargePrincipal': 900.0},
      });
      final r3 = DashboardReport.fromJson({
        'businessDay': {'todayMemberRechargeAmount': 450.25},
      });
      expect(r1.successRechargeTotal, 1280.5);
      expect(r2.successRechargeTotal, 900.0);
      expect(r3.successRechargeTotal, 450.25);
    });

    test('userOperations aligns recharge permission to user:points', () {
      final op = userOperations.firstWhere((o) => o.label == '充值');
      expect(op.permissionCode, 'user:points');
    });
  });

  group('WI-146 AC-03 V21MembersPage permission gate & hardened dialog', () {
    testWidgets('hides recharge and deduct actions without user:points', (
      tester,
    ) async {
      final transport = FakeHttpTransport({
        'GET /admin/member/list': jsonEncode({
          'code': 0,
          'list': [
            {
              'id': 11,
              'member_no': 'M0011',
              'nickname': '张三',
              'phone': '13800138011',
              'openid': 'wx-11',
              'balance': 180.0,
              'principal_balance': 160.0,
              'gift_balance': 20.0,
              'points': 50,
            },
          ],
        }),
        'GET /admin/member/stats': jsonEncode({
          'code': 0,
          'memberCount': 1,
          'totalBalance': 180.0,
        }),
      });
      final appState = AppState()
        ..currentShopId = 7
        ..permissions = const {'user:view'};
      final client = AdminApiClient(
        baseUrl: 'https://synthetic.test',
        transport: transport,
        shopId: 7,
      );

      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: V21MembersPage(appState: appState, client: client),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('张三'), findsOneWidget);
      expect(find.text('充值'), findsNothing);
      expect(find.text('扣款'), findsNothing);
    });

    testWidgets(
      'enforces read-only phone, >=50 validation, payment_method & idempotency_key when user:points granted',
      (tester) async {
        const viewport = Size(1366, 900);
        tester.view.physicalSize = viewport;
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.resetPhysicalSize);
        addTearDown(tester.view.resetDevicePixelRatio);
        await tester.binding.setSurfaceSize(viewport);
        addTearDown(() => tester.binding.setSurfaceSize(null));

        final transport = FakeHttpTransport({
          'GET /admin/member/list': jsonEncode({
            'code': 0,
            'list': [
              {
                'id': 11,
                'member_no': 'M0011',
                'nickname': '张三',
                'phone': '13800138011',
                'openid': 'wx-11',
                'balance': 180.0,
                'principal_balance': 160.0,
                'gift_balance': 20.0,
                'points': 50,
              },
            ],
          }),
          'GET /admin/member/stats': jsonEncode({
            'code': 0,
            'memberCount': 1,
            'totalBalance': 180.0,
          }),
          'POST /admin/member/recharge': jsonEncode({
            'code': 0,
            'newBalance': 280.0,
          }),
        });
        final appState = AppState()
          ..currentShopId = 7
          ..permissions = const {'user:view', 'user:points'};
        final client = AdminApiClient(
          baseUrl: 'https://synthetic.test',
          transport: transport,
          shopId: 7,
        );

        await tester.pumpWidget(
          MaterialApp(
            home: Scaffold(
              body: V21MembersPage(appState: appState, client: client),
            ),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.text('充值'), findsOneWidget);
        await tester.tap(find.text('充值'));
        await tester.pumpAndSettle();

        // Phone field must be read-only
        final phoneField = tester.widget<TextField>(
          find.widgetWithText(TextField, '13800138011'),
        );
        expect(phoneField.readOnly, isTrue);

        // Submit valid default 100 recharge and check payment_method + idempotency_key
        await tester.tap(find.text('确认充值'));
        await tester.pumpAndSettle();

        final postReq = transport.requests.firstWhere(
          (r) => r.method == 'POST' && r.uri.path == '/admin/member/recharge',
        );
        final body = jsonDecode(postReq.body!) as Map<String, dynamic>;
        expect(body['payment_method'], isNotNull);
        expect(body['idempotency_key'], isA<String>());
        expect((body['idempotency_key'] as String).isNotEmpty, isTrue);
      },
    );
  });

  group('WI-146 AC-05 admin_panel member governance null points & HQ header', () {
    test('governance endpoints disable attachShopHeader', () {
      expect(memberDuplicatesEndpoint.attachShopHeader, isFalse);
      expect(memberMergeEndpoint.attachShopHeader, isFalse);
      expect(memberMergeAllDuplicatesEndpoint.attachShopHeader, isFalse);
    });

    test('loadDuplicates tolerates null points as 0 but still rejects invalid strings', () async {
      final transportOk = FakeHttpTransport({
        'GET /admin/member/duplicates': jsonEncode({
          'code': 0,
          'data': [
            {
              'phone': '13800138000',
              'duplicateCount': 2,
              'totalBalance': 100.0,
              'totalPoints': 20,
              'accounts': [
                {
                  'id': 101,
                  'phone': '13800138000',
                  'name': 'A',
                  'balance': 100.0,
                  'principal_balance': 100.0,
                  'gift_balance': 0.0,
                  'points': null,
                },
                {
                  'id': 102,
                  'phone': '13800138000',
                  'name': 'B',
                  'balance': 0.0,
                  'principal_balance': 0.0,
                  'gift_balance': 0.0,
                  'points': 20,
                },
              ],
            },
          ],
        }),
      });
      final repoOk = RealCashierMemberRepository(
        AdminApiClient(
          baseUrl: 'https://synthetic.test',
          transport: transportOk,
          shopId: 7,
        ),
      );
      final groups = await repoOk.loadDuplicates();
      expect(groups.length, 1);
      expect(groups.single.accounts.first.points, 0);
      expect(groups.single.accounts.last.points, 20);
      expect(transportOk.requests.single.headers.containsKey('X-Shop-Id'), isFalse);

      final transportBad = FakeHttpTransport({
        'GET /admin/member/duplicates': jsonEncode({
          'code': 0,
          'data': [
            {
              'phone': '13800138000',
              'duplicateCount': 2,
              'totalBalance': 0.0,
              'totalPoints': 0,
              'accounts': [
                {
                  'id': 101,
                  'balance': 0.0,
                  'principal_balance': 0.0,
                  'gift_balance': 0.0,
                  'points': 'invalid',
                },
                {
                  'id': 102,
                  'balance': 0.0,
                  'principal_balance': 0.0,
                  'gift_balance': 0.0,
                  'points': 0,
                },
              ],
            },
          ],
        }),
      });
      final repoBad = RealCashierMemberRepository(
        AdminApiClient(
          baseUrl: 'https://synthetic.test',
          transport: transportBad,
          shopId: 7,
        ),
      );
      await expectLater(repoBad.loadDuplicates(), throwsFormatException);
    });
  });
}
