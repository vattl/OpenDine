import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/core/admin_api_client.dart';
import 'package:pos_app/src/features/auth/data/auth_repository.dart';
import 'package:pos_app/src/features/auth/data/cashier_account_storage.dart';
import 'package:pos_app/src/features/auth/domain/auth_models.dart';
import 'package:pos_app/src/features/auth/presentation/cashier_login_page.dart';
import 'package:pos_app/src/features/auth/presentation/unassigned_shop_view.dart';

class _FakeAuthRepository implements AuthRepository {
  _FakeAuthRepository();

  @override
  AdminApiClient get client => throw UnimplementedError();

  @override
  Future<LoginSession> login({
    required String username,
    required String password,
  }) async =>
      throw UnimplementedError();

  @override
  Future<LoginSession> restoreSession(String token, {String actorName = ''}) =>
      throw UnimplementedError();
}

void main() {
  testWidgets('CashierLoginPage does NOT provide store registration or onboarding entries', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(1440, 960);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);

    final repo = _FakeAuthRepository();
    final accountStorage = CashierAccountStorage(MemoryAccountKeyValueStorage());

    await tester.pumpWidget(
      MaterialApp(
        home: CashierLoginPage(
          repository: repo,
          accountStorage: accountStorage,
          onLoggedIn: (_) {},
        ),
      ),
    );
    await tester.pumpAndSettle();

    // 收银端严禁出现注册或初始化门店入口
    expect(find.text('首次使用？注册账号并初始化门店'), findsNothing);
    expect(find.byIcon(Icons.storefront_outlined), findsNothing);
    expect(
      find.text('提示：如遇工号或门店未分配，请联系商户管理员在 SaaS 管理端创建与授权'),
      findsOneWidget,
    );
  });

  testWidgets('UnassignedShopView blocks unassigned cashier and provides logout and refresh', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(1280, 900);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);

    var loggedOut = false;
    var refreshed = false;

    await tester.pumpWidget(
      MaterialApp(
        home: UnassignedShopView(
          actorName: '张收银员',
          onLogout: () => loggedOut = true,
          onRefresh: () => refreshed = true,
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('未关联有效门店'), findsOneWidget);
    expect(find.textContaining('张收银员'), findsOneWidget);
    expect(find.textContaining('SaaS 管理平台'), findsOneWidget);

    await tester.tap(find.text('退出登录'));
    await tester.pumpAndSettle();
    expect(loggedOut, isTrue);

    await tester.tap(find.text('刷新重试'));
    await tester.pumpAndSettle();
    expect(refreshed, isTrue);
  });
}
