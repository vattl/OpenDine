import 'package:pos_app/src/features/mobile/presentation/home_page.dart';
import 'package:pos_app/src/core/admin_api_client.dart';
import 'package:pos_app/src/features/mobile/data/api_providers.dart';
import 'package:pos_app/src/features/mobile/data/auth_state.dart';
import 'package:pos_app/src/features/mobile/data/dashboard_repository.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';

import 'fake_http_transport.dart';

class _ShopReportAuth extends AuthNotifier {
  @override
  AuthState build() => const AuthState(
    token: 'test-token',
    currentShopId: 7,
    permissions: {'report:view'},
    restoring: false,
  );
}

void main() {
  setUpAll(() async {
    final fonts = FontLoader('NotoSansSC')
      ..addFont(rootBundle.load('assets/fonts/NotoSansSC-VF.ttf'));
    await fonts.load();
  });

  testWidgets('home notification action uses the configured router', (
    tester,
  ) async {
    final router = GoRouter(
      initialLocation: '/home',
      routes: [
        GoRoute(path: '/home', builder: (_, __) => const HomePage()),
        GoRoute(
          path: '/notifications',
          builder: (_, __) => const Scaffold(body: Text('通知路由已打开')),
        ),
      ],
    );
    addTearDown(router.dispose);

    await tester.pumpWidget(
      ProviderScope(child: MaterialApp.router(routerConfig: router)),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('通知'));
    await tester.pumpAndSettle();

    expect(find.text('通知路由已打开'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'home renders unavailable store statistics without numeric zero',
    (tester) async {
      tester.view.physicalSize = const Size(390, 844);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      final transport = FakeHttpTransport({
        'GET /cashier/report/daily-dashboard': '''
        {"code":0,"data":{"shopId":7,"businessDay":{"todayRevenue":0},
        "unavailable":["register","weeklyRepurchase","monthlyRepurchase","newCustomerRepurchase"]}}
      ''',
      });
      final repository = MobileDashboardRepository(
        AdminApiClient(
          baseUrl: 'http://api.test',
          transport: transport,
          token: 'test-token',
          shopId: 7,
        ),
      );
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            authProvider.overrideWith(_ShopReportAuth.new),
            dashboardRepositoryProvider.overrideWithValue(repository),
          ],
          child: const MaterialApp(home: HomePage()),
        ),
      );
      await tester.pumpAndSettle();
      await tester.scrollUntilVisible(
        find.text('复购与注册'),
        300,
        scrollable: find.byType(Scrollable).first,
      );
      await tester.pumpAndSettle();
      expect(find.text('暂无门店统计'), findsNWidgets(4));
      expect(find.text('0.0%'), findsNothing);
      expect(transport.requests.single.headers['X-Shop-Id'], '7');
      expect(tester.takeException(), isNull);
    },
  );
}
