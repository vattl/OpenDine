import 'dart:convert';

import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/app_state.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/admin_v21_shell.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/admin_v21_theme.dart';
import 'package:admin_panel_flutter/src/features/auth/domain/auth_models.dart';
import 'package:admin_panel_flutter/src/features/reports/data/report_repository.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

class _StubV21Transport implements HttpTransport {
  final List<({String method, Uri uri, Map<String, String> headers, String? body})>
      calls = [];

  @override
  Future<HttpResponseData> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    String? body,
    List<int>? bodyBytes,
  }) async {
    calls.add((method: method, uri: uri, headers: headers, body: body));
    final path = uri.path;
    Object respBody;

    if (path == '/admin/analytics/commercial/overview') {
      respBody = {
        'code': 0,
        'data': {
          'startDate': '2026-11-18',
          'endDate': '2026-11-24',
          'orderCount': 128,
          'netRevenueFen': 1845600,
          'refundAmountFen': 32000,
          'discountAmountFen': 89000,
          'rechargeAmountFen': 500000,
          'rechargePrincipalFen': 450000,
          'rechargeGiftFen': 50000,
          'distinctCustomerCount': 80,
          'repeatCustomerCount': 32,
          'repeatCustomerRate': 40.0,
          'dailyTrend': [
            {'date': '2026-11-18', 'orderCount': 18, 'netRevenueFen': 240000},
            {'date': '2026-11-19', 'orderCount': 20, 'netRevenueFen': 270000},
            {'date': '2026-11-20', 'orderCount': 16, 'netRevenueFen': 220000},
            {'date': '2026-11-21', 'orderCount': 22, 'netRevenueFen': 310000},
            {'date': '2026-11-22', 'orderCount': 19, 'netRevenueFen': 285600},
            {'date': '2026-11-23', 'orderCount': 17, 'netRevenueFen': 260000},
            {'date': '2026-11-24', 'orderCount': 16, 'netRevenueFen': 260000},
          ],
        },
      };
    } else if (path == '/api/saas/v1/notices') {
      respBody = {
        'code': 0,
        'notices': [
          {
            'id': 11,
            'title': '低库存预警：肥牛卷低于安全线',
            'content': '请及时发起采购入库',
            'read': false,
            'createdAt': '2026-11-24 10:00:00',
          },
        ],
      };
    } else if (path == '/admin/notifications/deliveries') {
      respBody = {'code': 0, 'items': []};
    } else if (path == '/api/saas/v1/me/stores') {
      respBody = {
        'code': 0,
        'stores': [
          {'id': 9, 'name': '春熙路旗舰店'},
        ],
      };
    } else if (path == '/api/saas/v1/ai/conversations') {
      respBody = {'code': 0, 'conversationId': 'conv-v21-1'};
    } else if (path == '/api/saas/v1/operations/proposals') {
      respBody = {'code': 0, 'items': []};
    } else if (path == '/admin/analytics/commercial/coupon-attribution') {
      respBody = {
        'code': 0,
        'data': {
          'totalOrders': 24,
          'totalGmvFen': 360000,
          'totalDiscountFen': 36000,
          'totalNetContributionFen': 324000,
          'roi': 9.0,
          'byCoupon': [
            {
              'couponId': 1,
              'couponName': '午市满80减15券',
              'redeemedOrders': 24,
              'gmvFen': 360000,
              'discountFen': 36000,
              'netContributionFen': 324000,
            },
          ],
          'records': [],
        },
      };
    } else if (path == '/admin/coupon/list') {
      respBody = {'code': 0, 'items': []};
    } else if (path == '/admin/saas/super/tenants') {
      respBody = {
        'code': 0,
        'items': [
          {
            'id': 1,
            'tenantCode': 'TNT-001',
            'name': '川香楼连锁',
            'planCode': 'PRO',
            'storeCount': 3,
            'platformBalanceFen': 125000,
            'status': 'ACTIVE',
          },
        ],
        'totalCount': 1,
        'activeCount': 1,
        'totalStores': 3,
        'totalBalanceFen': 125000,
      };
    } else if (path == '/admin/saas/super/plans') {
      respBody = {
        'code': 0,
        'plans': [
          {
            'id': 1,
            'planCode': 'PRO',
            'name': '专业版',
            'monthlyPriceFen': 19900,
            'yearlyPriceFen': 199900,
          },
        ],
        'ledger': [],
      };
    } else if (path == '/admin/access/policies') {
      respBody = {
        'code': 0,
        'items': [
          {
            'id': 7,
            'policy_code': 'MANAGER_DISCOUNT_80',
            'policy_name': '店长最低8折，超限需超管授权',
            'permission_code': 'order:operate',
            'policy_type': 'MIN_DISCOUNT_RATE',
            'config_json':
                '{"minDiscountRate":0.8,"exceedAction":"REQUIRE_APPROVAL"}',
          },
        ],
      };
    } else if (path == '/admin/access/employees') {
      respBody = {
        'code': 0,
        'items': [
          {'id': 2, 'realName': '张店长', 'userName': 'manager01'},
        ],
      };
    } else if (path == '/admin/access/roles') {
      respBody = {
        'code': 0,
        'items': [
          {
            'id': 3,
            'roleName': '店长',
            'version': 2,
            'editable': 1,
            'permissions': [
              {'id': 10, 'permissionCode': 'order:operate'},
            ],
          },
        ],
      };
    } else if (path == '/admin/rbac/permissions') {
      respBody = {
        'code': 0,
        'items': [
          {
            'id': 10,
            'permission_code': 'order:operate',
            'permission_name': '订单操作',
            'module': '订单',
          },
          {
            'id': 11,
            'permission_code': 'order:view',
            'permission_name': '订单查看',
            'module': '订单',
          },
        ],
      };
    } else if (path == '/admin/access/roles/3' && method == 'PUT') {
      respBody = {'code': 0, 'id': 3, 'version': 3};
    } else if (path == '/admin/payment/merchants') {
      final ch = uri.queryParameters['channel'] ?? 'wechat';
      respBody = {
        'code': 0,
        'channel': ch,
        'owned': ch == 'unionpay'
            ? [
                {
                  'id': 99,
                  'channel': 'unionpay',
                  'merchantKey': 'union_main',
                  'mchId': 'UP-88888',
                  'appId': 'UP-APP-1',
                  'enabled': 1,
                  'remark': '银联云闪付主力商户',
                },
              ]
            : [],
        'inheritedTemplates': [],
      };
    } else if (path == '/admin/member/recharge/list') {
      respBody = {'code': 0, 'items': []};
    } else if (path == '/admin/member/list') {
      respBody = {
        'code': 0,
        'user': [
          {
            'id': 501,
            'openid': 'wx_mem_501',
            'nickname': '王小美',
            'phone': '13800138899',
            'balance': 320.5,
            'points': 180,
          },
        ],
        'total': 1,
      };
    } else if (path == '/admin/member/stats') {
      respBody = {'code': 0, 'memberCount': 42, 'totalBalance': 9800.0};
    } else if (path == '/admin/category/listAll') {
      respBody = {
        'code': 0,
        'categoryList': [
          {'id': 1, 'label': '招牌锅底', 'sorting': 1},
        ],
      };
    } else if (path == '/admin/unit/listAll') {
      respBody = {
        'code': 0,
        'unitList': [
          {'id': 1, 'label': '份'},
        ],
      };
    } else if (path == '/admin/order/invoice/list') {
      respBody = {
        'code': 0,
        'list': [
          {
            'id': 701,
            'order_no': 'ORD-INV-701',
            'buyer_title': '成都云味餐饮有限公司',
            'invoice_amount': 288.0,
            'invoice_status': 'SUCCESS',
          },
        ],
      };
    } else if (path == '/admin/material/list') {
      respBody = {
        'code': 0,
        'list': [
          {
            'id': 801,
            'name': '精品肥牛卷',
            'unit': 'kg',
            'stock': 6.0,
            'alert_threshold': 10.0,
          },
        ],
      };
    } else if (path == '/admin/material/alert') {
      respBody = {
        'code': 0,
        'list': [
          {'id': 801, 'name': '精品肥牛卷'},
        ],
      };
    } else if (path == '/admin/access/evaluate') {
      respBody = {
        'code': 0,
        'outcome': 'REQUIRE_APPROVAL',
        'explanation': '折扣率 0.75 低于策略下限 0.80，需超级管理员现场授权',
      };
    } else {
      respBody = {'code': 0, 'items': [], 'data': {}};
    }

    return HttpResponseData(
      statusCode: 200,
      body: jsonEncode(respBody),
      headers: const {'content-type': 'application/json'},
    );
  }
}

void main() {
  AppState buildAuthedState() {
    final state = AppState(initialBaseUrl: 'http://127.0.0.1:28081');
    state.applySession(
      const LoginSession(
        token: 'test-jwt-token',
        scope: 'ALL',
        adminId: 1,
        actorName: 'v2admin',
        displayName: '系统超管',
        isSuperAdmin: true,
        permissions: {
          'statistics:view',
          'report:view',
          'order:view',
          'order:config',
          'daily:view',
          'payment:config:read',
          'dish:manage',
          'material:manage',
          'coupon:manage',
          'user:view',
          'admin:manage',
          'access:view',
          'access:manage',
          'shop:manage',
          'kds:config',
        },
        shops: [ShopSummary(id: 1, name: '总店（测试）', code: 'SHOP-01')],
      ),
    );
    return state;
  }

  testWidgets(
    'renders OpenDine shell (no V2 label), 10 domains, far-right AI dock toggle, KPIs, dynamic policy eval, and SaaS super admin',
    (tester) async {
      tester.view.physicalSize = const Size(1440, 900);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);

      final transport = _StubV21Transport();
      final appState = buildAuthedState();
      final client = AdminApiClient(
        baseUrl: appState.baseUrl,
        transport: transport,
        token: appState.token,
        shopId: appState.currentShopId,
      );

      ThemeMode mode = ThemeMode.light;
      await tester.pumpWidget(
        StatefulBuilder(
          builder: (context, setState) => MaterialApp(
            themeMode: mode,
            theme: V21Colors.buildTheme(Brightness.light),
            darkTheme: V21Colors.buildTheme(Brightness.dark),
            home: AnimatedBuilder(
              animation: appState,
              builder: (_, _) => AdminV21Shell(
                appState: appState,
                client: client,
                reportRepository: ReportRepository(client),
                themeMode: mode,
                onToggleTheme: () => setState(() {
                  mode = mode == ThemeMode.dark
                      ? ThemeMode.light
                      : ThemeMode.dark;
                }),
              ),
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 1. Brand is "OpenDine" without "V2" and zero debug JSON buttons
      expect(find.text('OpenDine'), findsOneWidget);
      expect(find.textContaining('OpenDine V2'), findsNothing);
      expect(find.text('发送请求'), findsNothing);

      // 2. All 10 L1 domains visible in sidebar
      for (final title in const [
        '经营总览',
        '订单与外卖',
        '财务与结算',
        '商品管理',
        '库存与供应链',
        '优惠券中心',
        '会员与营销',
        '员工与权限',
        '门店与后厨',
        'SaaS 超级管理',
      ]) {
        expect(find.text(title), findsWidgets);
      }

      // 3. Commercial Overview renders 5 real KPIs from backend payload
      expect(find.text('¥18456.00'), findsOneWidget); // netRevenueFen
      expect(find.text('40.0%'), findsOneWidget); // repeatCustomerRate
      expect(find.text('¥320.00'), findsOneWidget); // refundAmountFen
      expect(find.text('¥890.00'), findsOneWidget); // discountAmountFen
      expect(find.text('¥5000.00'), findsOneWidget); // rechargeAmountFen

      // 4. Far-Right AI Assistant Dock is open by default and toggles via top-right switch
      expect(
        find.byKey(const ValueKey('persistent-far-right-ai-dock')),
        findsOneWidget,
      );
      await tester.tap(find.byKey(const Key('v21-topbar-ai-dock-switch')));
      await tester.pumpAndSettle();
      expect(
        find.byKey(const ValueKey('persistent-far-right-ai-dock')),
        findsNothing,
      );

      // 5. Top-right global notification bell shows unread count "1"
      expect(find.text('1'), findsWidgets);

      // 6. Switch to 优惠券中心 -> 核销记录与收益归因
      await tester.tap(find.text('优惠券中心'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('核销记录与收益归因'));
      await tester.pumpAndSettle();
      expect(find.text('24 单'), findsWidgets);
      expect(find.text('¥3240.00'), findsWidgets);

      // 7. Switch to 员工与权限 -> 角色精细权限矩阵 saves via PUT /admin/access/roles/{id} with version + integer permissionIds
      await tester.tap(find.text('员工与权限'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('角色精细权限矩阵'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('保存当前角色权限'));
      await tester.pumpAndSettle();
      final rolePut = transport.calls.firstWhere(
        (c) => c.method == 'PUT' && c.uri.path == '/admin/access/roles/3',
      );
      final rolePutJson = jsonDecode(rolePut.body!) as Map<String, dynamic>;
      expect(rolePutJson['version'], 2);
      expect(rolePutJson['permissionIds'], [10]);

      // 7b. 动态限额策略与实时试算 & execute live /admin/access/evaluate
      await tester.tap(find.text('动态限额策略与实时试算'));
      await tester.pumpAndSettle();
      expect(find.text('店长最低8折，超限需超管授权'), findsOneWidget);
      await tester.tap(find.text('执行服务端策略试算'));
      await tester.pumpAndSettle();
      expect(find.text('REQUIRE_APPROVAL'), findsOneWidget);
      expect(
        transport.calls.any((c) => c.uri.path == '/admin/access/evaluate'),
        isTrue,
      );

      // 7c. Switch to 财务与结算 -> 支付、商户与路由 unwraps `owned` across unionpay + 充值流水 sends createdStart/createdEnd
      await tester.tap(find.text('财务与结算'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('支付、商户与路由'));
      await tester.pumpAndSettle();
      expect(find.text('UP-88888'), findsOneWidget);
      await tester.tap(find.text('充值流水'));
      await tester.pumpAndSettle();
      final rechCall = transport.calls.firstWhere(
        (c) => c.uri.path == '/admin/member/recharge/list',
      );
      expect(rechCall.uri.queryParameters.containsKey('createdStart'), isTrue);
      expect(rechCall.uri.queryParameters.containsKey('createdEnd'), isTrue);

      // 7d. Switch to 会员与营销 -> verifies `user` list unwrapping & `memberCount` KPI
      await tester.tap(find.text('会员与营销'));
      await tester.pumpAndSettle();
      expect(find.text('42 人'), findsOneWidget);
      expect(find.text('王小美'), findsOneWidget);
      expect(find.text('13800138899'), findsOneWidget);

      // 7e. Switch to 商品管理 -> 类目与计量单位 verifies `categoryList` & `unitList`
      await tester.tap(find.text('商品管理'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('类目与计量单位'));
      await tester.pumpAndSettle();
      expect(find.text('招牌锅底'), findsOneWidget);
      expect(find.text('排序 1'), findsOneWidget);
      expect(find.text('份'), findsWidgets);

      // 7f. Switch to 订单与外卖 -> 电子发票 verifies `buyer_title`, `invoice_amount`, `invoice_status=SUCCESS`
      await tester.tap(find.text('订单与外卖'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('电子发票'));
      await tester.pumpAndSettle();
      expect(find.text('成都云味餐饮有限公司'), findsOneWidget);
      expect(find.text('¥288.00'), findsOneWidget);
      expect(find.text('已开具 (SUCCESS)'), findsOneWidget);

      // 7g. Switch to 库存与供应链 -> verifies `alert_threshold` triggers low-stock badge
      await tester.tap(find.text('库存与供应链'));
      await tester.pumpAndSettle();
      expect(find.text('精品肥牛卷'), findsOneWidget);
      expect(find.text('10.00'), findsOneWidget);
      expect(find.text('低库存预警'), findsOneWidget);

      // 8. Switch to SaaS 超级管理 -> verify live tenant portfolio & omitted X-Shop-Id header
      await tester.tap(find.text('SaaS 超级管理'));
      await tester.pumpAndSettle();
      expect(find.text('川香楼连锁'), findsOneWidget);
      expect(find.text('¥1250.00'), findsWidgets);
      final superCall = transport.calls.firstWhere(
        (c) => c.uri.path == '/admin/saas/super/tenants',
      );
      expect(superCall.headers.containsKey('X-Shop-Id'), isFalse);

      // 9. Open top-right global notifications drawer & AI Advisor drawer + toggle dark theme cleanly
      await tester.tap(find.byKey(const Key('v21-topbar-notifications-btn')));
      await tester.pumpAndSettle();
      expect(find.textContaining('全局通知中心'), findsOneWidget);
      expect(find.text('低库存预警：肥牛卷低于安全线'), findsOneWidget);
      Navigator.of(tester.element(find.textContaining('全局通知中心'))).pop();
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('v21-topbar-theme-btn')));
      await tester.pumpAndSettle();
      expect(mode, ThemeMode.dark);
    },
  );
}
