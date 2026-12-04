import 'dart:convert';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/core/admin_api_client.dart';
import 'package:pos_app/src/core/api_contract.dart';
import 'package:pos_app/src/features/cashier_member/data/real_cashier_member_repository.dart';
import 'package:pos_app/src/features/cashier_member/presentation/cashier_member_page.dart';
import 'package:pos_app/src/features/cashier_shell/presentation/cashier_app_theme.dart';
import 'package:pos_app/src/features/reports/domain/dashboard_report.dart';
import 'package:pos_app/src/features/users/domain/user_operation.dart';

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

  group('WI-146 AC-02 pos_app recharge contract & report mapping', () {
    test('loadRechargeLogs sends createdStart and createdEnd', () async {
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
          'newBalance': 210.0,
          'principalBalance': 200.0,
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

      final result = await repo.recharge(
        phone: '13800138000',
        amount: 200,
        giftAmount: 10,
      );
      expect(result.newBalance, 210.0);

      final body =
          jsonDecode(transport.requests.single.body!) as Map<String, dynamic>;
      expect(body['payment_method'], 'CASH');
      expect(body['idempotency_key'], isA<String>());
      expect((body['idempotency_key'] as String).isNotEmpty, isTrue);
    });

    test('DashboardReport maps todayMemberRechargeTotal/Principal/Amount', () {
      final r1 = DashboardReport.fromJson({
        'todayMemberRechargeTotal': 1520.0,
      });
      final r2 = DashboardReport.fromJson({
        'businessDay': {'todayMemberRechargePrincipal': 1400.0},
      });
      final r3 = DashboardReport.fromJson({
        'businessDay': {'todayMemberRechargeAmount': 320.5},
      });
      expect(r1.successRechargeTotal, 1520.0);
      expect(r2.successRechargeTotal, 1400.0);
      expect(r3.successRechargeTotal, 320.5);
    });

    test('userOperations aligns recharge permission to user:points', () {
      final op = userOperations.firstWhere((o) => o.label == '充值');
      expect(op.permissionCode, 'user:points');
    });

    testWidgets(
      'CashierMemberPage renders ADMIN_DEDUCT distinctly & localized statuses and captures tablet_landscape PNG',
      (tester) async {
        const viewport = Size(1024, 768);
        tester.view.physicalSize = viewport;
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.resetPhysicalSize);
        addTearDown(tester.view.resetDevicePixelRatio);
        await tester.binding.setSurfaceSize(viewport);
        addTearDown(() => tester.binding.setSurfaceSize(null));

        final transport = FakeHttpTransport({
          'POST /admin/order/getUserInfo': jsonEncode({
            'code': 0,
            'total': 1,
            'user': [
              {
                'id': 1,
                'name': '王女士',
                'phone': '13800138000',
                'points': 50,
                'balance': 210.0,
              },
            ],
          }),
          'GET /admin/member/duplicates': jsonEncode({
            'code': 0,
            'data': [
              {
                'phone': '13800138000',
                'duplicateCount': 2,
                'totalBalance': 210.0,
                'totalPoints': 50,
                'accounts': [
                  {
                    'id': 1,
                    'phone': '13800138000',
                    'name': '王女士',
                    'balance': 210.0,
                    'principal_balance': 200.0,
                    'gift_balance': 10.0,
                    'points': null,
                  },
                  {
                    'id': 2,
                    'phone': '13800138000',
                    'name': '王女士(旧)',
                    'balance': 0.0,
                    'principal_balance': 0.0,
                    'gift_balance': 0.0,
                    'points': 50,
                  },
                ],
              },
            ],
          }),
          'GET /admin/member/profile': jsonEncode({
            'code': 0,
            'profile': {
              'user': {
                'id': 1,
                'name': '王女士',
                'phone': '13800138000',
                'openid': 'wx-1',
                'points': 50,
                'balance': 210.0,
                'principal_balance': 200.0,
                'gift_balance': 10.0,
              },
              'orderCount': 3,
              'totalAmount': 350.0,
              'avgOrderValue': 116.67,
            },
          }),
          'GET /admin/member/consumption': jsonEncode({
            'code': 0,
            'list': [],
          }),
          'GET /admin/member/recharge/list': jsonEncode({
            'code': 0,
            'list': [
              {
                'id': 10,
                'order_no': 'RCH-010',
                'channel': 'admin',
                'payment_method': 'CASH',
                'biz_type': 'RECHARGE',
                'recharge_amount': 200.0,
                'gift_amount': 10.0,
                'total_amount': 210.0,
                'status': 'success',
                'created_at': '2026-11-28 09:00:00',
              },
              {
                'id': 11,
                'order_no': 'DED-011',
                'channel': 'admin',
                'payment_method': 'OTHER',
                'biz_type': 'ADMIN_DEDUCT',
                'recharge_amount': -50.0,
                'gift_amount': 0.0,
                'total_amount': -50.0,
                'status': 'success',
                'created_at': '2026-11-28 09:30:00',
                'remark': '错充扣回',
              },
            ],
          }),
          'GET /admin/member/persona-tags': jsonEncode({
            'code': 0,
            'data': {'tags': []},
          }),
        });

        final repo = RealCashierMemberRepository(
          AdminApiClient(
            baseUrl: 'https://synthetic.test',
            transport: transport,
            shopId: 7,
          ),
        );

        await tester.pumpWidget(
          RepaintBoundary(
            key: const Key('wi146-pos-capture'),
            child: MaterialApp(
              debugShowCheckedModeBanner: false,
              theme: CashierAppTheme.light(),
              home: Scaffold(
                body: CashierMemberPage(
                  repository: repo,
                  canRecharge: true,
                  isSuperAdmin: true,
                  currentAccount: 'hq-admin',
                  permissions: const {'user:view', 'user:points', 'member:view'},
                ),
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();

        // Governance banner loads cleanly even with null points!
        expect(find.text('处理重复账号'), findsOneWidget);

        // Search member by phone
        await tester.enterText(find.byType(TextField).first, '13800138000');
        await tester.testTextInput.receiveAction(TextInputAction.done);
        await tester.pumpAndSettle();

        // Switch to 充值记录 tab
        final rechargeTab = find.text('充值记录 (2)');
        expect(rechargeTab, findsOneWidget);
        await tester.tap(rechargeTab);
        await tester.pumpAndSettle();

        expect(find.textContaining('余额扣减'), findsWidgets);
        expect(find.textContaining('错充扣回'), findsWidgets);
        expect(find.text('已到账'), findsWidgets);

        // Capture real tablet_landscape PNG evidence
        await tester.runAsync(() async {
          final boundary = tester.renderObject<RenderRepaintBoundary>(
            find.byKey(const Key('wi146-pos-capture')),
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
              '${outDir.path}/pos-tablet-1024x768.png',
            );
            outFile.writeAsBytesSync(byteData.buffer.asUint8List());
          }
        });
      },
    );
  });

  group('WI-146 AC-05 pos_app member governance null points & HQ header', () {
    test('governance endpoints disable attachShopHeader', () {
      expect(memberDuplicatesEndpoint.attachShopHeader, isFalse);
      expect(memberMergeEndpoint.attachShopHeader, isFalse);
      expect(memberMergeAllDuplicatesEndpoint.attachShopHeader, isFalse);
    });

    test('loadDuplicates tolerates null points as 0', () async {
      final transport = FakeHttpTransport({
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
                  'id': 1,
                  'balance': 0.0,
                  'principal_balance': 0.0,
                  'gift_balance': 0.0,
                  'points': null,
                },
                {
                  'id': 2,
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
      final repo = RealCashierMemberRepository(
        AdminApiClient(
          baseUrl: 'https://synthetic.test',
          transport: transport,
          shopId: 7,
        ),
      );
      final groups = await repo.loadDuplicates();
      expect(groups.single.accounts.first.points, 0);
      expect(transport.requests.single.headers.containsKey('X-Shop-Id'), isFalse);
    });
  });
}
