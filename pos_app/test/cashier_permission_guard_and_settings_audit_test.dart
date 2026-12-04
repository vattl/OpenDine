import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:pos_app/src/features/cashier_settings/data/cashier_settings_repository.dart';
import 'package:pos_app/src/features/cashier_payment/data/cashier_payment_repository.dart';
import 'package:pos_app/src/features/cashier_settings/domain/cashier_settings.dart';
import 'package:pos_app/src/features/cashier_settings/presentation/cashier_permission_guard.dart';
import 'package:pos_app/src/features/cashier_settings/presentation/cashier_settings_catalogue.dart';
import 'package:pos_app/src/features/cashier_settings/presentation/cashier_settings_detail_pages.dart';
import 'package:pos_app/src/features/cashier_settings/presentation/cashier_settings_page.dart';
import 'package:pos_app/src/features/cashier_settings/presentation/cashier_settings_shared.dart';
import 'package:pos_app/src/features/cashier_shell/presentation/cashier_app_theme.dart';

class _MockSettingsRepository implements CashierSettingsRepository {
  @override
  Future<CashierSettingsOverview> loadSettingsOverview() async =>
      const CashierSettingsOverview(
        shopId: 1,
        modules: [
          CashierSettingsModule(
            module: 'store',
            permission: 'store:view',
            permitted: true,
            source: 'SHOP',
            summary: '基础资料',
            alerts: 0,
          ),
          CashierSettingsModule(
            module: 'access',
            permission: 'admin:manage',
            permitted: true,
            source: 'SHOP',
            summary: '员工权限',
            alerts: 0,
          ),
          CashierSettingsModule(
            module: 'logs',
            permission: 'log:view',
            permitted: true,
            source: 'SHOP',
            summary: '日志',
            alerts: 0,
          ),
        ],
      );


  @override
  Future<CashierStoreSettings> loadStoreSettings() async =>
      CashierStoreSettings.fromJson({
        'module': 'store',
        'source': 'SHOP',
        'version': 1,
        'basic': {
          'storeId': '1',
          'name': '老肥油边王(松源海鲜街)',
          'code': '1001',
          'phone': '13800138000',
          'address': '广东省江门市',
          'openTime': '09:00',
          'closeTime': '22:00',
          'status': 1,
          'sort': 0,
          'latitude': 22.760231,
          'longitude': 112.973179,
          'remark': '',
          'offlineCollectWechatImagePath': '/image/offline-collect/shop_1_wechat.png',
          'offlineCollectAlipayImagePath': '/image/offline-collect/shop_1_alipay.png',
        },
      });

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

class _MockPaymentRepository implements CashierPaymentRepository {
  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

Widget _wrapWithTokens(Widget child) {
  return MaterialApp(
    theme: CashierAppTheme.light(),
    home: Scaffold(body: child),
  );
}

void main() {
  group('CashierPermissionGuard Dynamic Visibility Tests', () {
    testWidgets('onlySuperAdmin hides component for normal cashier', (tester) async {
      await tester.pumpWidget(
        _wrapWithTokens(
          const CashierPermissionGuard(
            onlySuperAdmin: true,
            permissions: {'cashier:operate', 'order:view'},
            isSuperAdmin: false,
            child: Text('SUPER_ONLY_SECRET'),
          ),
        ),
      );
      expect(find.text('SUPER_ONLY_SECRET'), findsNothing);
    });

    testWidgets('onlySuperAdmin shows component when isSuperAdmin is true', (tester) async {
      await tester.pumpWidget(
        _wrapWithTokens(
          const CashierPermissionGuard(
            onlySuperAdmin: true,
            permissions: {'cashier:operate'},
            isSuperAdmin: true,
            child: Text('SUPER_ONLY_SECRET'),
          ),
        ),
      );
      expect(find.text('SUPER_ONLY_SECRET'), findsOneWidget);
    });

    testWidgets('onlySuperAdmin shows component when admin:super in permissions', (tester) async {
      await tester.pumpWidget(
        _wrapWithTokens(
          const CashierPermissionGuard(
            onlySuperAdmin: true,
            permissions: {'cashier:operate', 'admin:super'},
            isSuperAdmin: false,
            child: Text('SUPER_ONLY_SECRET'),
          ),
        ),
      );
      expect(find.text('SUPER_ONLY_SECRET'), findsOneWidget);
    });

    testWidgets('requiredPermission dynamically controls visibility', (tester) async {
      await tester.pumpWidget(
        _wrapWithTokens(
          const Column(
            children: [
              CashierPermissionGuard(
                requiredPermission: 'dish:edit',
                permissions: {'dish:view'},
                fallback: Text('NO_DISH_EDIT'),
                child: Text('CAN_DISH_EDIT'),
              ),
              CashierPermissionGuard(
                requiredPermission: 'dish:view',
                permissions: {'dish:view'},
                child: Text('CAN_DISH_VIEW'),
              ),
            ],
          ),
        ),
      );
      expect(find.text('CAN_DISH_EDIT'), findsNothing);
      expect(find.text('NO_DISH_EDIT'), findsOneWidget);
      expect(find.text('CAN_DISH_VIEW'), findsOneWidget);
    });

    testWidgets('requiredAny shows child if any permission matches', (tester) async {
      await tester.pumpWidget(
        _wrapWithTokens(
          const CashierPermissionGuard(
            requiredAny: {'order:refund', 'order:cancel'},
            permissions: {'order:cancel'},
            child: Text('REFUND_OR_CANCEL'),
          ),
        ),
      );
      expect(find.text('REFUND_OR_CANCEL'), findsOneWidget);
    });
  });

  group('High-Risk Permissions Audit Matrix Tests', () {
    test('SettingsDestination.employee: high risk sections restricted to admin:super', () {
      final normalSections = SettingsDestination.employee.visibleSections(
        const {'admin:manage'},
        isSuperAdmin: false,
      );
      final normalIds = normalSections.map((s) => s.id).toSet();
      expect(normalIds.contains('employees'), isTrue);
      expect(normalIds.contains('roles'), isTrue);
      expect(normalIds.contains('changes'), isTrue);
      expect(normalIds.contains('approvals'), isTrue);
      // High-risk sections must be HIDDEN
      expect(normalIds.contains('matrix'), isFalse);
      expect(normalIds.contains('api-permissions'), isFalse);
      expect(normalIds.contains('permission-codes'), isFalse);
      expect(normalIds.contains('policies'), isFalse);
      expect(normalIds.contains('shops'), isFalse);

      final superSections = SettingsDestination.employee.visibleSections(
        const {'admin:super'},
        isSuperAdmin: false,
      );
      final superIds = superSections.map((s) => s.id).toSet();
      expect(superIds.contains('matrix'), isTrue);
      expect(superIds.contains('api-permissions'), isTrue);
      expect(superIds.contains('permission-codes'), isTrue);
      expect(superIds.contains('policies'), isTrue);
      expect(superIds.contains('shops'), isTrue);
    });

    test('SettingsDestination.store: inheritance restricted to admin:super', () {
      final normalSections = SettingsDestination.store.visibleSections(
        const {'store:view'},
        isSuperAdmin: false,
      );
      expect(normalSections.any((s) => s.id == 'inheritance'), isFalse);

      final superSections = SettingsDestination.store.visibleSections(
        const {'store:view'},
        isSuperAdmin: true,
      );
      expect(superSections.any((s) => s.id == 'inheritance'), isTrue);
    });

    test('SettingsDestination.log: runtime restricted to admin:super', () {
      final normalSections = SettingsDestination.log.visibleSections(
        const {'log:view'},
        isSuperAdmin: false,
      );
      expect(normalSections.any((s) => s.id == 'runtime'), isFalse);

      final superSections = SettingsDestination.log.visibleSections(
        const {'log:view', 'admin:super'},
        isSuperAdmin: false,
      );
      expect(superSections.any((s) => s.id == 'runtime'), isTrue);
    });

    test('visibleSettingsDestinations: employee, version, log, and notification migrated to admin_panel; apiConsole restricted to super', () {
      const overview = CashierSettingsOverview(shopId: 1, modules: []);

      final normalDestinations = visibleSettingsDestinations(
        overview,
        const {'cashier:operate', 'admin:manage'},
        isSuperAdmin: false,
      );
      expect(normalDestinations.contains(SettingsDestination.version), isFalse);
      expect(normalDestinations.contains(SettingsDestination.apiConsole), isFalse);
      expect(normalDestinations.contains(SettingsDestination.log), isFalse);
      expect(normalDestinations.contains(SettingsDestination.employee), isFalse);
      expect(normalDestinations.contains(SettingsDestination.notification), isFalse);
      expect(normalDestinations.contains(SettingsDestination.store), isFalse);
      expect(normalDestinations.contains(SettingsDestination.saasWorkspace), isFalse);

      final superDestinations = visibleSettingsDestinations(
        overview,
        const {'cashier:operate', 'admin:super'},
        isSuperAdmin: false,
      );
      expect(superDestinations.contains(SettingsDestination.apiConsole), isTrue);
      // 员工权限、版本管理、日志与通知、店铺信息、SaaS工作台已迁移至管理端，前台收银设置不再暴露
      expect(superDestinations.contains(SettingsDestination.version), isFalse);
      expect(superDestinations.contains(SettingsDestination.log), isFalse);
      expect(superDestinations.contains(SettingsDestination.employee), isFalse);
      expect(superDestinations.contains(SettingsDestination.notification), isFalse);
      expect(superDestinations.contains(SettingsDestination.store), isFalse);
      expect(superDestinations.contains(SettingsDestination.saasWorkspace), isFalse);
    });
  });

  group('CashierSettingsPage Dedicated System Settings Tests', () {
    testWidgets('renders client system settings and removes all business module tiles', (tester) async {
      await tester.binding.setSurfaceSize(const Size(1280, 800));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      var navigatedToManage = false;

      await tester.pumpWidget(
        _wrapWithTokens(
          CashierSettingsPage(
            repository: _MockSettingsRepository(),
            paymentRepository: _MockPaymentRepository(),
            storeName: '太原街旗舰店',
            kdsAvailable: true,
            permissions: const {'cashier:operate'},
            isSuperAdmin: false,
            onNavigateToManage: () => navigatedToManage = true,
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 系统设置标题与说明
      expect(find.text('系统设置'), findsOneWidget);
      expect(find.text('收银端客户端设置与设备诊断'), findsOneWidget);

      // 业务管理中台导流卡片
      expect(find.text('业务管理模块已集中移至「管理」中心'), findsOneWidget);
      expect(find.byKey(const Key('settings-go-manage-button')), findsOneWidget);

      // 点击前往管理
      await tester.tap(find.byKey(const Key('settings-go-manage-button')));
      await tester.pump();
      expect(navigatedToManage, isTrue);

      // 账户信息与身份
      expect(find.text('太原街旗舰店'), findsOneWidget);
      expect(find.text('标准操作员'), findsOneWidget);

      // 软件版本与更新卡片
      expect(find.textContaining('老肥家收银系统'), findsOneWidget);

      // 硬件状态
      expect(find.text('局域网运行正常'), findsOneWidget);
      expect(find.text('本地打印机终端支持'), findsOneWidget);

      // 关键断言：绝对不能存在任何业务管理磁贴（例如原先的15个模块）
      expect(find.byKey(const Key('settings-tile-店铺信息')), findsNothing);
      expect(find.byKey(const Key('settings-tile-支付渠道')), findsNothing);
      expect(find.byKey(const Key('settings-tile-员工权限')), findsNothing);
      expect(find.byKey(const Key('settings-tile-版本管理')), findsNothing);
      expect(find.byKey(const Key('settings-tile-接口调试')), findsNothing);
    });

    testWidgets('super admin badge renders correctly on settings page', (tester) async {
      await tester.binding.setSurfaceSize(const Size(1280, 800));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      await tester.pumpWidget(
        _wrapWithTokens(
          CashierSettingsPage(
            repository: _MockSettingsRepository(),
            paymentRepository: _MockPaymentRepository(),
            storeName: '太原街旗舰店',
            kdsAvailable: false,
            permissions: const {'admin:super'},
            isSuperAdmin: true,
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('超级管理员 (admin:super)'), findsOneWidget);
      expect(find.text('需要检查设备连接'), findsOneWidget);
    });
  });

  group('SettingsDetailPage Dynamic Tab Hiding Tests', () {
    testWidgets('SettingsDetailPage for employee hides high risk tabs for normal manager', (tester) async {
      await tester.binding.setSurfaceSize(const Size(1280, 800));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      await tester.pumpWidget(
        _wrapWithTokens(
          SettingsDetailPage(
            repository: _MockSettingsRepository(),
            paymentRepository: _MockPaymentRepository(),
            destination: SettingsDestination.employee,
            storeName: '太原街旗舰店',
            permissions: const {'admin:manage'},
            isSuperAdmin: false,
            onBack: () {},
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 普通管理员可见标签
      expect(find.text('员工'), findsOneWidget);
      expect(find.text('角色'), findsOneWidget);
      expect(find.text('变更记录'), findsOneWidget);
      expect(find.text('审批记录'), findsOneWidget);

      // 高危标签必须全部动态隐藏
      expect(find.text('权限矩阵'), findsNothing);
      expect(find.text('接口权限映射'), findsNothing);
      expect(find.text('权限码管理'), findsNothing);
      expect(find.text('策略中心'), findsNothing);
      expect(find.text('多店授权'), findsNothing);
    });

    testWidgets('SettingsDetailPage for employee displays all tabs for admin:super', (tester) async {
      await tester.binding.setSurfaceSize(const Size(1280, 800));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      await tester.pumpWidget(
        _wrapWithTokens(
          SettingsDetailPage(
            repository: _MockSettingsRepository(),
            paymentRepository: _MockPaymentRepository(),
            destination: SettingsDestination.employee,
            storeName: '太原街旗舰店',
            permissions: const {'admin:manage', 'admin:super'},
            isSuperAdmin: true,
            onBack: () {},
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 全部 9 个标签均可见
      expect(find.text('员工'), findsOneWidget);
      expect(find.text('角色'), findsOneWidget);
      expect(find.text('权限矩阵'), findsOneWidget);
      expect(find.text('接口权限映射'), findsOneWidget);
      expect(find.text('权限码管理'), findsOneWidget);
      expect(find.text('策略中心'), findsOneWidget);
      expect(find.text('多店授权'), findsOneWidget);
      expect(find.text('变更记录'), findsOneWidget);
      expect(find.text('审批记录'), findsOneWidget);
    });
    testWidgets('SettingsDetailPage for store displays migration banner', (tester) async {
      await tester.binding.setSurfaceSize(const Size(1280, 800));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      await tester.pumpWidget(
        _wrapWithTokens(
          SettingsDetailPage(
            repository: _MockSettingsRepository(),
            paymentRepository: _MockPaymentRepository(),
            destination: SettingsDestination.store,
            storeName: '太原街旗舰店',
            permissions: const {'store:view', 'admin:manage'},
            isSuperAdmin: false,
            onBack: () {},
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('「店铺信息与门店配置」已迁移至数字化运营管理后台'), findsOneWidget);
    });

    testWidgets('SettingsDetailPage for saasWorkspace displays migration banner', (tester) async {
      await tester.binding.setSurfaceSize(const Size(1280, 800));
      addTearDown(() => tester.binding.setSurfaceSize(null));

      await tester.pumpWidget(
        _wrapWithTokens(
          SettingsDetailPage(
            repository: _MockSettingsRepository(),
            paymentRepository: _MockPaymentRepository(),
            destination: SettingsDestination.saasWorkspace,
            storeName: '太原街旗舰店',
            permissions: const {'admin:super'},
            isSuperAdmin: true,
            onBack: () {},
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('「SaaS 工作台与订阅计费」已迁移至数字化运营管理后台'), findsOneWidget);
    });
  });
}
