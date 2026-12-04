import 'dart:convert';

import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_saas_subscription_page.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_saas_super_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fake_http_transport.dart';

void main() {
  testWidgets('V21SaasSuperPage renders AI 经营助手配置 tab and saves/activates store AI config', (tester) async {
    final fakeTransport = FakeHttpTransport({
      'GET /admin/saas/super/tenants': jsonEncode({
        'code': 200,
        'items': [],
        'totalCount': 0,
        'activeCount': 0,
        'totalStores': 1,
        'totalBalanceFen': 0,
      }),
      'GET /admin/saas/super/plans': jsonEncode({
        'code': 200,
        'plans': [],
        'ledger': [],
      }),
      'GET /admin/saas/super/applications': jsonEncode({
        'code': 200,
        'items': [],
        'pendingCount': 0,
      }),
      'GET /admin/saas/super/ai/config': jsonEncode({
        'code': 200,
        'data': {
          'global': {
            'registryEnabled': true,
            'operationsEnabled': true,
            'modelEnabled': true,
            'autoHealthRefresh': true,
            'providerCode': 'DEEPSEEK',
            'apiUrl': 'https://api.deepseek.com/chat/completions',
            'modelName': 'deepseek-chat',
            'apiKeyConfigured': true,
            'apiKeyMasked': 'sk-1****cdef',
            'updatedAt': '2026-12-01 19:00:00',
          },
          'capabilities': [
            {
              'actionId': 'report.overview.read',
              'version': 1,
              'risk': 'READ',
              'description': '查询营业概览',
              'permission': 'report:view',
            },
            {
              'actionId': 'expense.create',
              'version': 1,
              'risk': 'LOW',
              'description': '生成费用提案',
              'permission': 'operations:expense:manage',
            },
          ],
          'stores': [
            {
              'storeId': 10,
              'tenantId': 1,
              'tenantName': '测试连锁',
              'tenantCode': 'TNT-01',
              'storeName': '旗舰店',
              'legacyShopId': 101,
              'sourceMode': 'POS',
              'modelBindingEnabled': false,
              'enabledCapabilities': 0,
              'totalCapabilities': 12,
              'lastHealthCheckedAt': null,
            },
          ],
        },
      }),
      'PUT /admin/saas/super/ai/config': jsonEncode({
        'code': 200,
        'data': {'registryEnabled': true},
      }),
      'POST /admin/saas/super/ai/config/test': jsonEncode({
        'code': 200,
        'data': {
          'ok': true,
          'httpStatus': 200,
          'latencyMs': 186,
          'resolvedEndpoint': 'https://api.deepseek.com/chat/completions',
          'responseModel': 'deepseek-chat',
          'replyPreview': 'OK',
          'promptTokens': 9,
          'completionTokens': 2,
        },
      }),
      'POST /admin/saas/super/ai/stores/10/activate': jsonEncode({
        'code': 200,
        'data': {'syncedCapabilities': 12},
      }),
    });

    final client = AdminApiClient(
      baseUrl: 'https://example.com',
      transport: fakeTransport,
      token: 'test-token',
      shopId: 1,
    );

    tester.view.physicalSize = const Size(1440, 1000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() => tester.view.resetPhysicalSize());

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(body: V21SaasSuperPage(client: client)),
      ),
    );
    await tester.pumpAndSettle();

    // Switch to AI 经营助手配置 tab
    await tester.tap(find.text('AI 经营助手配置'));
    await tester.pumpAndSettle();

    expect(find.text('AI 经营助手全局引擎与大模型配置'), findsOneWidget);
    expect(find.text('密钥已配置 (sk-1****cdef)'), findsOneWidget);
    expect(find.text('report.overview.read'), findsOneWidget);
    expect(find.text('expense.create'), findsOneWidget);

    // Click connectivity test button and verify diagnostic banner
    await tester.tap(find.byKey(const Key('saas-ai-config-test-btn')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('saas-ai-test-result-banner')), findsOneWidget);
    expect(find.text('大模型连通性测试通过'), findsOneWidget);
    expect(find.text('模型回复预览：OK'), findsOneWidget);
    expect(find.text('#10 旗舰店'), findsOneWidget);

    await tester.tap(find.byKey(const Key('saas-ai-config-save-btn')));
    await tester.pumpAndSettle();
    expect(
      fakeTransport.requests.any(
        (r) => r.method == 'PUT' && r.uri.path == '/admin/saas/super/ai/config',
      ),
      isTrue,
    );

    await tester.tap(find.text('一键启用'));
    await tester.pumpAndSettle();
    expect(
      fakeTransport.requests.any(
        (r) =>
            r.method == 'POST' &&
            r.uri.path == '/admin/saas/super/ai/stores/10/activate',
      ),
      isTrue,
    );
  });

  testWidgets('V21SaasSubscriptionPage renders summary KPIs, plans, and executes balance checkout', (tester) async {
    final fakeTransport = FakeHttpTransport({
      'GET /api/saas/v1/me/stores': jsonEncode({
        'code': 200,
        'data': {
          'tenantId': 1,
          'tenantCode': 'TNT-01',
          'stores': [
            {'id': 10, 'name': '旗舰店', 'legacyShopId': 1, 'sourceMode': 'POS'},
          ],
        },
      }),
      'GET /api/saas/v1/billing/summary': jsonEncode({
        'code': 200,
        'data': {
          'tenantId': 1,
          'tenantName': '旗舰店',
          'platformBalanceFen': 500000,
          'planCode': 'PRO',
          'subscriptionStatus': 'ACTIVE',
          'billingCycle': 'YEARLY',
          'expiresAt': '2027-12-01 23:59:59',
          'remainingDays': 365,
          'pendingOrderCount': 0,
        },
      }),
      'GET /api/saas/v1/entitlements': jsonEncode({
        'code': 200,
        'data': {
          'planCode': 'PRO',
          'status': 'ACTIVE',
          'quotas': {'ai.chat.use': 1000},
          'usage': {'ai.chat.use': 12},
        },
      }),
      'GET /api/saas/v1/plans': jsonEncode({
        'code': 200,
        'data': {
          'plans': [
            {
              'planCode': 'PRO',
              'name': '专业版',
              'monthlyPriceFen': 29900,
              'yearlyPriceFen': 299000,
              'description': '含 AI 经营助手与全渠道报表',
            },
          ],
        },
      }),
      'GET /api/saas/v1/billing/orders': jsonEncode({
        'code': 200,
        'data': {'orders': []},
      }),
      'GET /api/saas/v1/notices': jsonEncode({
        'code': 200,
        'data': {'notices': []},
      }),
      'POST /api/saas/v1/billing/orders': jsonEncode({
        'code': 200,
        'data': {
          'order': {'orderNo': 'SB202612020001', 'status': 'CREATED', 'amountFen': 299000},
        },
      }),
      'POST /api/saas/v1/billing/orders/SB202612020001/pay-balance': jsonEncode({
        'code': 200,
        'data': {'orderNo': 'SB202612020001', 'orderStatus': 'PAID'},
      }),
    });

    final client = AdminApiClient(
      baseUrl: 'https://example.com',
      transport: fakeTransport,
      token: 'test-token',
      shopId: 1,
    );

    tester.view.physicalSize = const Size(1440, 1000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() => tester.view.resetPhysicalSize());

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: V21SaasSubscriptionPage(client: client, currentShopId: 1),
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('套餐与权益购买'), findsOneWidget);
    expect(find.text('¥5000.00'), findsOneWidget);
    expect(find.text('365 天'), findsOneWidget);

    await tester.tap(find.byKey(const ValueKey('saas-plan-buy-PRO')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('saas-checkout-pay-balance-btn')));
    await tester.pumpAndSettle();

    expect(
      fakeTransport.requests.any(
        (r) =>
            r.method == 'POST' &&
            r.uri.path == '/api/saas/v1/billing/orders/SB202612020001/pay-balance',
      ),
      isTrue,
    );
  });
}
