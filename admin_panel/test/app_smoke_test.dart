import 'dart:convert';

import 'package:admin_panel_flutter/src/app/admin_app.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fake_http_transport.dart';

void main() {
  testWidgets('login renders legacy admin menu groups and entries', (
    tester,
  ) async {
    final transport = FakeHttpTransport({
      'POST /adminLogin': jsonEncode({
        'code': 200,
        'data': {'token': 'jwt-token', 'scope': 'HQ'},
      }),
      'GET /admin/me/permissions': jsonEncode({
        'code': 200,
        'data': {
          'scope': 'HQ',
          'permissions': [
            'statistics:view',
            'user:view',
            'order:view',
            'order:operate',
            'dish:manage',
            'table:manage',
            'kds:config',
            'shop:manage',
            'banner:manage',
            'coupon:manage',
            'daily:settle',
            'material:manage',
            'log:view',
            'admin:manage',
            'payment:config:read',
          ],
        },
      }),
      'GET /admin/me/shops': jsonEncode({
        'code': 200,
        'data': {
          'shops': [
            {'id': 1, 'code': 'HQ001', 'name': '总部店'},
          ],
        },
      }),
      'POST /admin/order/list': jsonEncode({
        'code': 200,
        'data': {'records': [], 'total': 0},
      }),
      'GET /admin/order/todayCount': jsonEncode({'code': 200, 'data': 0}),
    });

    tester.view.physicalSize = const Size(1280, 800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    await tester.pumpWidget(AdminPanelFlutterApp(transport: transport));
    await tester.pumpAndSettle();

    expect(find.text('OpenDine Cloud'), findsOneWidget);
    expect(find.text('登录控制台'), findsOneWidget);
    expect(find.textContaining('云端节点：'), findsOneWidget);
    expect(find.text('后端 API Base URL'), findsNothing);
    expect(find.byType(TextField), findsNWidgets(2));

    await tester.enterText(find.byType(TextField).at(0), 'admin');
    await tester.enterText(find.byType(TextField).at(1), 'pw');
    await tester.ensureVisible(find.text('登录控制台'));
    await tester.tap(find.text('登录控制台'));
    await tester.pumpAndSettle();

    expect(find.text('经营总览'), findsWidgets);
    expect(find.text('订单与外卖'), findsOneWidget);
    expect(find.text('财务与结算'), findsOneWidget);
  });

  testWidgets('WI-151 SaaS login split-screen renders cleanly on desktop viewports and toggles theme', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(1440, 900);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final transport = FakeHttpTransport({});
    await tester.pumpWidget(AdminPanelFlutterApp(transport: transport));
    await tester.pumpAndSettle();

    expect(find.text('OpenDine Cloud'), findsOneWidget);
    expect(find.text('Enterprise SaaS · v2.1'), findsOneWidget);
    expect(find.text('多租户与门店权限隔离'), findsOneWidget);
    expect(find.text('自定义营业切日与实时财务对账'), findsOneWidget);
    expect(find.text('会员资产运营与小程序视觉管控'), findsOneWidget);
    expect(find.text('欢迎登录管理控制台'), findsOneWidget);
    expect(find.textContaining('云端节点：'), findsOneWidget);

    // Toggle dark mode from login top bar
    await tester.tap(find.byIcon(Icons.dark_mode_outlined));
    await tester.pumpAndSettle();
    expect(find.byIcon(Icons.light_mode_outlined), findsOneWidget);

    // Verify 1280x800 compact desktop viewport has zero overflow
    tester.view.physicalSize = const Size(1280, 800);
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);

    // Verify Mode C tabs: 免费试用 & 企业入驻
    await tester.tap(find.text('免费试用'));
    await tester.pumpAndSettle();
    expect(find.text('开通 14 天免费试用'), findsOneWidget);
    expect(find.text('立即开通 14 天试用'), findsOneWidget);

    await tester.tap(find.text('企业入驻'));
    await tester.pumpAndSettle();
    expect(find.text('申请企业正式入驻'), findsOneWidget);
    expect(find.text('提交企业入驻申请'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
